package com.newbeelearn.gallery.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.ai.edge.gallery.agent.AgentEvent
import com.google.ai.edge.gallery.agent.sessions.LlmSessionManager
import com.google.ai.edge.gallery.customtasks.agentchat.AgentTools
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.decodeBase64ToBitmap
import com.google.ai.edge.gallery.proto.ChatMessageProto
import com.google.ai.edge.gallery.proto.ChatSessionProto
import com.google.ai.edge.gallery.proto.ChatSideProto
import com.google.ai.edge.gallery.skills.ConversationSkillsProvider
import com.google.ai.edge.gallery.tools.AskInfoToolAction
import com.google.ai.edge.gallery.tools.AskMcpToolCallPermissionAction
import com.google.ai.edge.gallery.tools.AskSensitiveDataPermissionAction
import com.google.ai.edge.gallery.tools.CallJsToolAction
import com.google.ai.edge.gallery.tools.PermissionResult
import com.google.ai.edge.gallery.tools.ProgressPanelStatus
import com.google.ai.edge.gallery.tools.RequestPermissionToolAction
import com.google.ai.edge.gallery.tools.SensitiveDataDecision
import com.google.ai.edge.gallery.tools.ToolAction
import com.newbeelearn.gallery.bridge.ChatSetup
import com.newbeelearn.gallery.bridge.EngineHost
import com.newbeelearn.gallery.bridge.HistoryMessage
import com.newbeelearn.gallery.bridge.SkillRunner
import com.newbeelearn.gallery.bridge.VoiceRecorder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ToolStep(val title: String, val status: ProgressPanelStatus)

data class WebResult(val url: String, val iframe: Boolean, val aspectRatio: Float)

data class ChatItem(
  val id: Long,
  val fromUser: Boolean,
  val text: String = "",
  val thinking: String = "",
  val images: List<Bitmap> = emptyList(),
  val imagePaths: List<String> = emptyList(),
  val hasAudio: Boolean = false,
  /** The name of an attached text file; its content is in [fileText]. */
  val fileName: String = "",
  val fileText: String = "",
  val steps: List<ToolStep> = emptyList(),
  val web: WebResult? = null,
  val error: String? = null,
  val running: Boolean = false,
) {
  /** The text the model gets for this message. */
  val prompt: String
    get() = if (fileText.isEmpty()) text else "File `$fileName`:\n```\n$fileText\n```\n\n$text".trim()
}

data class Draft(
  val images: List<Bitmap> = emptyList(),
  val audio: ByteArray? = null,
  val fileName: String = "",
  val fileText: String = "",
) {
  val isEmpty: Boolean
    get() = images.isEmpty() && audio == null && fileText.isEmpty()
}

data class ChatUiState(
  val sessionId: String,
  val items: List<ChatItem> = emptyList(),
  val running: Boolean = false,
  val draft: Draft = Draft(),
  val recordingSeconds: Int? = null,
  val notice: String? = null,
)

data class ChatPrefs(
  val model: String = "",
  val tools: Boolean = false,
  val thinking: Boolean = false,
  val systemPrompt: String = "",
)

@HiltViewModel
class ChatViewModel
@Inject
constructor(
  @ApplicationContext private val context: Context,
  private val engine: EngineHost,
  private val sessions: LlmSessionManager,
  val agentTools: AgentTools,
  private val conversationSkills: ConversationSkillsProvider,
) : ViewModel() {
  private val prefs = context.getSharedPreferences("fork_chat", Context.MODE_PRIVATE)

  private val _state = MutableStateFlow(ChatUiState(engine.newSessionId()))
  val state: StateFlow<ChatUiState> = _state.asStateFlow()

  private val _settings =
    MutableStateFlow(
      ChatPrefs(
        model = prefs.getString("model", "").orEmpty(),
        tools = prefs.getBoolean("tools", false),
        thinking = prefs.getBoolean("thinking", false),
        systemPrompt = prefs.getString("system", "").orEmpty(),
      )
    )
  val settings: StateFlow<ChatPrefs> = _settings.asStateFlow()

  val history: Flow<List<ChatSessionProto>> =
    sessions.chatSessions.map { all -> all.filter { it.taskId == EngineHost.CHAT_TASK_ID } }

  /** The question from a tool that waits for the user, if any. */
  private val _question = MutableStateFlow<ToolAction?>(null)
  val question: StateFlow<ToolAction?> = _question.asStateFlow()

  internal val skillRunner = SkillRunner(context)
  private val recorder = VoiceRecorder()
  private var revision = 0
  private var turn: Job? = null
  private var stopping = false
  private var toolsReady = false
  private var nextId = 1L

  init {
    engine.preferredModel = _settings.value.model
    // Upstream's agent chat may have left skills pinned for its own conversation.
    conversationSkills.setSessionSkillNames(null)
  }

  /** Gives upstream's tools what they need from the open screen. */
  fun attach(activity: Context, mcp: McpManagerViewModel, skills: SkillManagerViewModel) {
    agentTools.context = activity
    agentTools.skillsProvider = conversationSkills
    agentTools.dataStoreRepository = skills.skillManager.dataStoreRepository
    agentTools.mcpManagerViewModel = mcp
    agentTools.taskId = EngineHost.CHAT_TASK_ID
    if (!toolsReady) {
      toolsReady = true
      viewModelScope.launch(Dispatchers.IO) {
        conversationSkills.loadSkills(SkillManagerViewModel.getDefaultDisabledSkills(null))
        mcp.loadMcpServers()
        toolsChanged()
      }
    }
  }

  fun updateSettings(change: (ChatPrefs) -> ChatPrefs) {
    _settings.update(change)
    val now = _settings.value
    engine.preferredModel = now.model
    prefs.edit {
      putString("model", now.model)
      putBoolean("tools", now.tools)
      putBoolean("thinking", now.thinking)
      putString("system", now.systemPrompt)
    }
  }

  /** Call when the selected skills, MCP tools or model settings changed. */
  fun toolsChanged() {
    revision++
  }

  // Attachments -----------------------------------------------------------------------------------

  fun addImages(uris: List<Uri>) {
    viewModelScope.launch {
      val bitmaps =
        withContext(Dispatchers.IO) {
          uris.mapNotNull { uri ->
            try {
              context.contentResolver.openInputStream(uri)?.use { EngineHost.decodeImage(it.readBytes()) }
            } catch (_: IOException) {
              null
            }
          }
        }
      if (bitmaps.size < uris.size) notify("Some pictures could not be opened.")
      updateDraft { it.copy(images = (it.images + bitmaps).take(MAX_IMAGES)) }
    }
  }

  fun removeImage(image: Bitmap) = updateDraft { it.copy(images = it.images - image) }

  fun addTextFile(uri: Uri) {
    viewModelScope.launch {
      val loaded =
        withContext(Dispatchers.IO) {
          try {
            val name =
              context.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file.txt"
            val buffer = ByteArray(MAX_FILE_BYTES + 1)
            var size = 0
            context.contentResolver.openInputStream(uri)?.use { input ->
              while (size < buffer.size) {
                val count = input.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
              }
            }
            name to buffer.copyOf(size)
          } catch (_: IOException) {
            null
          }
        }
      val bytes = loaded?.second
      when {
        bytes == null || bytes.isEmpty() -> notify("The file could not be opened.")
        bytes.size > MAX_FILE_BYTES -> notify("The file is too long. The limit is ${MAX_FILE_BYTES / 1000} KB of text.")
        bytes.any { it == 0.toByte() } -> notify("Only text files can be attached.")
        else -> updateDraft { it.copy(fileName = loaded.first, fileText = String(bytes, Charsets.UTF_8)) }
      }
    }
  }

  fun removeFile() = updateDraft { it.copy(fileName = "", fileText = "") }

  fun removeAudio() = updateDraft { it.copy(audio = null) }

  fun toggleRecording() {
    if (_state.value.recordingSeconds != null) {
      recorder.stop()
      return
    }
    _state.update { it.copy(recordingSeconds = 0) }
    viewModelScope.launch {
      try {
        val audio = recorder.record { seconds -> _state.update { it.copy(recordingSeconds = seconds) } }
        if (audio == null) notify("Nothing was recorded.") else updateDraft { it.copy(audio = audio) }
      } finally {
        _state.update { it.copy(recordingSeconds = null) }
      }
    }
  }

  private fun updateDraft(change: (Draft) -> Draft) = _state.update { it.copy(draft = change(it.draft)) }

  private fun notify(message: String) = _state.update { it.copy(notice = message) }

  fun noticeShown() = _state.update { it.copy(notice = null) }

  // Turns -----------------------------------------------------------------------------------------

  fun send(text: String) {
    val draft = _state.value.draft
    if (_state.value.running || (text.isBlank() && draft.isEmpty)) return
    val message =
      ChatItem(
        id = nextId++,
        fromUser = true,
        text = text.trim(),
        images = draft.images,
        hasAudio = draft.audio != null,
        fileName = draft.fileName,
        fileText = draft.fileText,
      )
    _state.update { it.copy(items = it.items + message, draft = Draft()) }
    runTurn(message, draft.audio)
  }

  /** Asks again for the last reply. */
  fun retry() {
    if (_state.value.running) return
    val items = _state.value.items
    val index = items.indexOfLast { it.fromUser }
    if (index < 0) return
    if (items[index].hasAudio) {
      notify("Recordings aren't kept, so please record again.")
      return
    }
    toolsChanged() // The old reply is still in the engine's conversation, so rebuild that.
    _state.update { it.copy(items = items.take(index + 1)) }
    runTurn(items[index], null)
  }

  private fun runTurn(message: ChatItem, audio: ByteArray?) {
    val settings = _settings.value
    val tools = settings.tools && toolsReady
    val before =
      _state.value.items.takeWhile { it.id != message.id }.filter { it.error == null && it.prompt.isNotBlank() }
    val setup =
      ChatSetup(
        sessionId = _state.value.sessionId,
        model = settings.model,
        systemPrompt = settings.systemPrompt,
        toolsEnabled = tools,
        revision = revision,
      )
    val reply = ChatItem(id = nextId++, fromUser = false, running = true)
    _state.update { it.copy(items = it.items + reply, running = true) }
    stopping = false

    // In the engine's scope, so that leaving the app doesn't cut a turn off halfway.
    turn =
      engine.scope.launch {
        val actions = launch { if (tools) answerTools() }
        var failed = false
        try {
          engine
            .chat(
              setup = setup,
              history = before.map { HistoryMessage(it.fromUser, it.prompt, it.images) },
              input = message.prompt,
              images = message.images,
              audio = listOfNotNull(audio),
              thinking = settings.thinking,
            )
            .collect { event ->
              if (event is AgentEvent.Error) failed = true
              updateItem(reply.id) { it.with(event) }
            }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          failed = true
          updateItem(reply.id) { it.copy(error = e.message ?: "Something went wrong.") }
        } finally {
          actions.cancel()
          dismissQuestion()
        }
        if (tools) showToolResults(reply.id)
        if (stopping || failed) engine.forgetConversation()
        updateItem(reply.id) { item ->
          item.copy(
            running = false,
            error = item.error ?: "The model gave no answer.".takeIf { !stopping && item.text.isBlank() && item.web == null && item.images.isEmpty() },
            steps =
              item.steps.map {
                if (it.status == ProgressPanelStatus.IN_PROGRESS) it.copy(status = ProgressPanelStatus.CANCELLED) else it
              },
          )
        }
        save(setup.sessionId, settings.model)
        _state.update { it.copy(running = false) }
      }
  }

  private fun ChatItem.with(event: AgentEvent): ChatItem =
    when (event) {
      is AgentEvent.StreamToken ->
        copy(text = text + event.token, thinking = thinking + event.thinking.orEmpty())
      is AgentEvent.ToolProgress -> {
        val progress = event.progress
        val step = ToolStep(progress.titleFor(), progress.status)
        val last = steps.lastOrNull()
        val updates =
          last?.status == ProgressPanelStatus.IN_PROGRESS &&
            (progress.status != ProgressPanelStatus.IN_PROGRESS || last.title == step.title)
        copy(steps = if (updates) steps.dropLast(1) + step else steps + step)
      }
      is AgentEvent.Error -> copy(error = event.errorMessage)
      else -> this
    }

  fun stop() {
    if (!_state.value.running) return
    stopping = true
    dismissQuestion()
    engine.stopChat()
  }

  private fun updateItem(id: Long, change: (ChatItem) -> ChatItem) =
    _state.update { state -> state.copy(items = state.items.map { if (it.id == id) change(it) else it }) }

  // Tools -----------------------------------------------------------------------------------------

  private suspend fun answerTools() {
    for (action in agentTools.receiveActionChannel) {
      if (stopping) {
        refuse(action)
        continue
      }
      if (action is CallJsToolAction) {
        skillRunner.run(action)
      } else {
        _question.value = action
        try {
          waitForAnswer(action)
        } finally {
          refuse(action)
          _question.value = null
        }
      }
    }
  }

  private suspend fun waitForAnswer(action: ToolAction) {
    when (action) {
      is AskInfoToolAction -> action.result.join()
      is RequestPermissionToolAction -> action.result.join()
      is AskMcpToolCallPermissionAction -> action.result.join()
      is AskSensitiveDataPermissionAction -> action.result.join()
    }
  }

  /** Does nothing for an action that was answered already. */
  private fun refuse(action: ToolAction) {
    when (action) {
      is CallJsToolAction -> action.result.complete("{\"error\": \"Stopped.\"}")
      is AskInfoToolAction -> action.result.complete("")
      is RequestPermissionToolAction -> action.result.complete(false)
      is AskMcpToolCallPermissionAction -> action.result.complete(PermissionResult.DENY)
      is AskSensitiveDataPermissionAction -> action.result.complete(SensitiveDataDecision.DENY)
    }
  }

  private fun dismissQuestion() {
    _question.value?.let(::refuse)
  }

  private fun showToolResults(itemId: Long) {
    val image = agentTools.resultImageToShow?.base64?.let { decodeBase64ToBitmap(it) }
    val web =
      agentTools.resultWebviewToShow?.let { result ->
        result.url?.let { WebResult(it, result.iframe == true, result.aspectRatio ?: 1.333f) }
      }
    agentTools.resultImageToShow = null
    agentTools.resultWebviewToShow = null
    if (image != null || web != null) {
      updateItem(itemId) { it.copy(images = it.images + listOfNotNull(image), web = web ?: it.web) }
    }
  }

  // History ---------------------------------------------------------------------------------------

  fun newChat() {
    if (_state.value.running) return
    _state.value = ChatUiState(engine.newSessionId())
  }

  fun open(session: ChatSessionProto) {
    if (_state.value.running) return
    viewModelScope.launch {
      val items =
        withContext(Dispatchers.IO) {
          session.messagesList.mapNotNull { message ->
            if (message.messageType != "TEXT") return@mapNotNull null
            ChatItem(
              id = nextId++,
              fromUser = message.side == ChatSideProto.CHAT_SIDE_USER,
              text = message.content,
              images = message.imageFilePathsList.mapNotNull { BitmapFactory.decodeFile(it) },
              imagePaths = message.imageFilePathsList,
            )
          }
        }
      _state.value = ChatUiState(session.sessionId, items)
    }
  }

  fun delete(session: ChatSessionProto) {
    if (session.sessionId == _state.value.sessionId) {
      if (_state.value.running) return
      newChat()
    }
    viewModelScope.launch { sessions.deleteSession(session.sessionId) }
  }

  fun deleteAll() {
    if (_state.value.running) return
    newChat()
    viewModelScope.launch {
      for (session in sessions.listSessions(EngineHost.CHAT_TASK_ID)) sessions.deleteSession(session.sessionId)
    }
  }

  private suspend fun save(sessionId: String, model: String) {
    val kept = _state.value.items.filter { it.prompt.isNotBlank() || it.images.isNotEmpty() }
    val messages =
      kept.map { item ->
        val paths =
          if (item.imagePaths.isNotEmpty() || item.images.isEmpty()) item.imagePaths
          else sessions.cacheSessionImages(sessionId, item.images)
        if (paths != item.imagePaths) updateItem(item.id) { it.copy(imagePaths = paths) }
        ChatMessageProto.newBuilder()
          .setMessageType("TEXT")
          .setContent(item.prompt)
          .setSide(if (item.fromUser) ChatSideProto.CHAT_SIDE_USER else ChatSideProto.CHAT_SIDE_MODEL)
          .setIsMarkdown(!item.fromUser)
          .addAllImageFilePaths(paths)
          .build()
      }
    if (messages.isEmpty()) return
    sessions.saveSessionHistory(
      sessionId = sessionId,
      messages = messages,
      originalModel = model,
      taskId = EngineHost.CHAT_TASK_ID,
    )
  }

  override fun onCleared() {
    recorder.stop()
    stop()
  }

  private companion object {
    const val MAX_IMAGES = 4
    const val MAX_FILE_BYTES = 40_000
  }
}
