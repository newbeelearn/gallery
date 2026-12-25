package com.newbeelearn.gallery.bridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.google.ai.edge.gallery.agent.AgentEvent
import com.google.ai.edge.gallery.agent.AgentExecutionContext
import com.google.ai.edge.gallery.agent.AgentRequest
import com.google.ai.edge.gallery.agent.AgentRuntimeConfig
import com.google.ai.edge.gallery.agent.Attachment
import com.google.ai.edge.gallery.agent.DefaultAgentRuntimeExecutor
import com.google.ai.edge.gallery.agent.sessions.LlmSessionManager
import com.google.ai.edge.gallery.common.ImageUtils
import com.google.ai.edge.gallery.customtasks.agentchat.AgentTools
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerViewModel
import com.google.ai.edge.gallery.data.Accelerator
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.ConfigKeys
import com.google.ai.edge.gallery.data.DEFAULT_TEMPERATURE
import com.google.ai.edge.gallery.data.DEFAULT_TOPK
import com.google.ai.edge.gallery.data.DEFAULT_TOPP
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.THOUGHT_CHANNEL
import com.google.ai.edge.gallery.runtime.runtimeHelper
import com.google.ai.edge.gallery.skills.ConversationSkillsProvider
import com.google.ai.edge.gallery.skills.SkillPromptFormatter
import com.google.ai.edge.gallery.tools.RuntimeToolDispatcher
import com.google.ai.edge.gallery.tools.ToolDefinition
import com.google.ai.edge.gallery.tools.ToolsProvider
import com.google.ai.edge.gallery.ui.llmchat.LlmModelInstance
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ToolCall
import com.google.ai.edge.litertlm.ToolChoice
import com.google.ai.edge.litertlm.ToolProvider
import com.google.ai.edge.litertlm.tool
import com.newbeelearn.gallery.server.ApiException
import com.newbeelearn.gallery.server.ApiMessage
import com.newbeelearn.gallery.server.ApiRole
import com.newbeelearn.gallery.server.ApiToolCall
import com.newbeelearn.gallery.server.ChatRequest
import com.newbeelearn.gallery.server.Completion
import com.newbeelearn.gallery.server.Delta
import com.newbeelearn.gallery.server.Json
import com.newbeelearn.gallery.server.ModelBackend
import com.newbeelearn.gallery.server.Part
import com.newbeelearn.gallery.server.ServedModel
import com.newbeelearn.gallery.server.ToolChoiceMode
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.CancellationException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "ForkEngineHost"

sealed interface EngineState {
  data object Idle : EngineState

  data class Loading(val model: String) : EngineState

  data class Ready(val model: String) : EngineState

  data class Failed(val model: String, val message: String) : EngineState
}

data class HistoryMessage(
  val fromUser: Boolean,
  val text: String,
  val images: List<Bitmap> = emptyList(),
)

/** What a chat's conversation in the engine was set up with. A change means a new conversation. */
data class ChatSetup(
  val sessionId: String,
  val model: String,
  val systemPrompt: String,
  val toolsEnabled: Boolean,
  /** Changed by the chat when the selected skills, MCP servers or model settings change. */
  val revision: Int,
)

/**
 * Owns the one model that is in memory, and runs everything on it one request at a time: the chat
 * screen's turns and the API server's requests.
 *
 * This class and the rest of this package are the only fork code that calls upstream's engine
 * classes, so upstream changes to those are fixed here.
 */
@Singleton
class EngineHost
@Inject
constructor(
  @ApplicationContext private val context: Context,
  private val sessions: LlmSessionManager,
  private val agentTools: AgentTools,
  private val skills: ConversationSkillsProvider,
) : ModelBackend {

  /** Outlives screens, so that a turn is never abandoned halfway while the engine runs. */
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  private val _state = MutableStateFlow<EngineState>(EngineState.Idle)
  val state: StateFlow<EngineState> = _state.asStateFlow()

  /** The language models on the phone. Kept up to date by the app while it is open. */
  private val _catalog = MutableStateFlow<List<Model>>(emptyList())
  val catalog: StateFlow<List<Model>> = _catalog.asStateFlow()

  /** The model that API requests get when none is loaded and they don't name one. */
  @Volatile var preferredModel: String = ""

  private val mutex = Mutex()
  // Guarded by mutex; volatile for reads that only need a recent value.
  @Volatile private var loaded: Model? = null
  private var activeChat: ChatSetup? = null
  @Volatile private var toolsEnabled = false

  private val toolsProvider =
    object : ToolsProvider {
      override fun getAvailableTools(): List<ToolDefinition> =
        if (toolsEnabled) agentTools.getAvailableTools() else emptyList()

      override fun registerTool(tool: ToolDefinition) = agentTools.registerTool(tool)

      override fun unregisterTool(tool: ToolDefinition) = agentTools.unregisterTool(tool)
    }

  private val executor =
    DefaultAgentRuntimeExecutor(
      skillsProvider = skills,
      toolsProvider = toolsProvider,
      toolDispatcher = RuntimeToolDispatcher(),
      llmSessionManager = sessions,
    )

  fun setCatalog(models: List<Model>) {
    // Keep the object of the loaded model, so that changes to its settings reach the engine.
    val current = loaded
    _catalog.value = models.map { if (current != null && it.name == current.name) current else it }
  }

  fun newSessionId(): String = java.util.UUID.randomUUID().toString()

  // Loading ---------------------------------------------------------------------------------------

  /** Loads [name], replacing the model in memory. Errors are reported through [state]. */
  suspend fun load(name: String) {
    mutex.withLock {
      try {
        ensureLoaded(name)
      } catch (e: ApiException) {
        Log.w(TAG, "Loading $name failed: ${e.message}")
      }
    }
  }

  suspend fun unload() {
    mutex.withLock { unloadLocked() }
  }

  /** Loads the model again, for settings that only take effect then. */
  suspend fun reload() {
    mutex.withLock {
      val name = loaded?.name ?: return
      unloadLocked()
      try {
        ensureLoaded(name)
      } catch (e: ApiException) {
        Log.w(TAG, "Reloading $name failed: ${e.message}")
      }
    }
  }

  private suspend fun ensureLoaded(name: String): Model {
    loaded?.let { if (it.name == name && it.instance != null) return it }
    val model =
      _catalog.value.firstOrNull { it.name == name }
        ?: throw ApiException(404, "The model `$name` is not on this phone.", code = "model_not_found")
    unloadLocked()
    _state.value = EngineState.Loading(name)
    var error = tryLoad(model)
    if (
      error != null &&
        model.currentAccelerator == Accelerator.GPU &&
        Accelerator.CPU in model.backendSpec.accelerators
    ) {
      Log.w(TAG, "The GPU can't run $name, trying the CPU: $error")
      val before = model.configValues
      model.configValues = before + (ConfigKeys.ACCELERATOR.label to Accelerator.CPU.label)
      error = tryLoad(model)
      if (error != null) model.configValues = before
    }
    if (error != null) {
      _state.value = EngineState.Failed(name, error)
      throw ApiException(500, "Loading `$name` failed: $error", "server_error")
    }
    loaded = model
    _state.value = EngineState.Ready(name)
    return model
  }

  /** Returns null when the model was loaded, or what went wrong. */
  private suspend fun tryLoad(model: Model): String? =
    try {
      model.runtimeHelper.loadModel(
        context = context,
        model = model,
        taskId = BuiltInTaskId.LLM_CHAT,
        supportImage = model.supportImage,
        supportAudio = model.supportAudio,
      )
    } catch (e: CancellationException) {
      _state.value = EngineState.Idle
      throw e
    } catch (e: Exception) {
      e.message ?: "Unknown error"
    }

  private suspend fun unloadLocked() {
    val model = loaded
    loaded = null
    activeChat = null
    if (model?.instance != null) {
      withContext(NonCancellable + Dispatchers.IO) { model.runtimeHelper.cleanUp(model) {} }
    }
    _state.value = EngineState.Idle
  }

  // Chat screen -----------------------------------------------------------------------------------

  /**
   * Runs one chat turn. The flow must be collected to its end; use [stopChat] to end it early.
   *
   * @param history the messages before this turn, to rebuild the conversation when needed.
   */
  fun chat(
    setup: ChatSetup,
    history: List<HistoryMessage>,
    input: String,
    images: List<Bitmap>,
    audio: List<ByteArray>,
    thinking: Boolean,
  ): Flow<AgentEvent> = flow {
    mutex.withLock {
      val model =
        try {
          ensureLoaded(setup.model)
        } catch (e: ApiException) {
          emit(AgentEvent.Error(e.message.orEmpty()))
          return@withLock
        }
      try {
        if (activeChat != setup) {
          activeChat = null
          startConversation(model, setup, history)
          activeChat = setup
        } else {
          compactIfNeeded(setup, model)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        emit(AgentEvent.Error("Could not start the conversation: ${e.message}"))
        return@withLock
      }
      emitAll(
        executor.executeStream(
          AgentExecutionContext(),
          AgentRequest(
            query = input,
            attachments =
              images.map { Attachment.ImageBitmap(it) } + audio.map { Attachment.AudioBytes(it) },
            metadata =
              mapOf(
                AgentRequest.SESSION_ID to setup.sessionId,
                AgentRequest.LITERTLM_EXTRA_CONTEXT to
                  mapOf("enable_thinking" to thinking.toString()),
              ),
          ),
        )
      )
    }
  }

  fun stopChat() {
    executor.interrupt()
  }

  /** Makes the next chat turn rebuild its conversation, for example after a stopped reply. */
  suspend fun forgetConversation() {
    mutex.withLock { activeChat = null }
  }

  private suspend fun startConversation(
    model: Model,
    setup: ChatSetup,
    history: List<HistoryMessage>,
  ) {
    toolsEnabled = setup.toolsEnabled
    val systemPrompt = if (setup.toolsEnabled) promptWithTools(setup.systemPrompt, model) else setup.systemPrompt
    executor.resetSession(
      AgentRuntimeConfig(
        model = model,
        taskId = CHAT_TASK_ID,
        sessionId = setup.sessionId,
        actionChannel = if (setup.toolsEnabled) agentTools.sendActionChannel else null,
        supportImage = model.supportImage,
        supportAudio = model.supportAudio,
        enableConversationConstrainedDecoding = setup.toolsEnabled,
        systemInstruction = systemPrompt.ifBlank { null },
        initialMessages =
          history.map { message ->
            val parts =
              message.images.filter { model.supportImage }.map { Content.ImageBytes(ImageUtils.encodeTga(it)) } +
                Content.Text(message.text)
            if (message.fromUser) Message.user(Contents.of(parts)) else Message.model(message.text)
          },
      )
    )
  }

  private suspend fun compactIfNeeded(setup: ChatSetup, model: Model) {
    try {
      sessions.compactContextIfNeeded(sessionId = setup.sessionId, model = model)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Compacting the conversation failed", e)
    }
  }

  private suspend fun promptWithTools(systemPrompt: String, model: Model): String {
    skills.loadSkills(SkillManagerViewModel.getDefaultDisabledSkills(model))
    val skillList = SkillPromptFormatter.formatAvailableSkills(skills.getAvailableSkills())
    val mcpTools = agentTools.mcpManagerViewModel.getToolsPrompt()
    return buildString {
      append(systemPrompt.ifBlank { "You are a helpful assistant that runs on the user's phone." })
      append("\n\n")
      append(TOOLS_PROMPT)
      if (skillList.isNotEmpty()) append("\n\nSkills:\n\n").append(skillList)
      if (mcpTools.isNotEmpty()) append("\n\n").append(MCP_PROMPT).append("\n\n").append(mcpTools)
    }
  }

  // API server ------------------------------------------------------------------------------------

  override fun models(): List<ServedModel> {
    val first = loaded?.name ?: preferredModel
    return _catalog.value
      .sortedByDescending { it.name == first }
      .map { ServedModel(it.name, vision = it.supportImage, audio = it.supportAudio) }
  }

  override fun generate(request: ChatRequest, onDelta: (Delta) -> Boolean): Completion =
    try {
      runBlocking {
        mutex.withLock {
          val name =
            request.model?.takeIf { it.isNotEmpty() }
              ?: models().firstOrNull()?.id
              ?: throw ApiException(503, "No model is downloaded yet.", "server_error", "no_model")
          runApiRequest(ensureLoaded(name), request, onDelta)
        }
      }
    } catch (e: InterruptedException) {
      throw ApiException(503, "The server was stopped.", "server_error")
    }

  private sealed interface ApiEvent {
    class Received(val message: Message) : ApiEvent

    data object Done : ApiEvent

    class Failed(val error: Throwable) : ApiEvent
  }

  private suspend fun runApiRequest(
    model: Model,
    request: ChatRequest,
    onDelta: (Delta) -> Boolean,
  ): Completion {
    val instance =
      model.instance as? LlmModelInstance
        ?: throw ApiException(500, "`${model.name}` can't be used by the server.", "server_error")
    // The last message, or the last group of tool results, is sent; the rest is the history.
    val lastTurnStart =
      request.messages.indexOfLast { it.role != ApiRole.TOOL }.let {
        if (request.messages.last().role == ApiRole.TOOL) it + 1 else request.messages.size - 1
      }
    val history = toEngineMessages(request.messages.subList(0, lastTurnStart), model)
    val turn =
      toEngineMessages(request.messages.subList(lastTurnStart, request.messages.size), model).single()

    val conversation = createApiConversation(instance, model, request, history)
    val events = Channel<ApiEvent>(Channel.UNLIMITED)
    var finished = false
    try {
      conversation.sendMessageStream(
        message = turn,
        callback =
          object : MessageCallback {
            override fun onMessage(message: Message) {
              events.trySend(ApiEvent.Received(message))
            }

            override fun onDone() {
              events.trySend(ApiEvent.Done)
            }

            override fun onError(throwable: Throwable) {
              events.trySend(ApiEvent.Failed(throwable))
            }
          },
        extraContext = mapOf("enable_thinking" to request.thinking),
        maxOutputToken = request.maxTokens,
        responseFormat = request.jsonSchema?.let { ResponseFormat.json(it) },
        toolChoice =
          when (val choice = request.toolChoice) {
            ToolChoiceMode.Auto -> null
            ToolChoiceMode.Required -> ToolChoice.Required
            is ToolChoiceMode.Function -> ToolChoice.ForcedFunction(choice.name)
          },
      )
      var tokens = 0
      var filledContext = false
      var wanted = true
      for (event in events) {
        when (event) {
          is ApiEvent.Received -> {
            val message = event.message
            message.finishReason?.let { filledContext = it == "max_tokens" }
            val deltas = toDeltas(message)
            if (deltas.isNotEmpty()) tokens++
            for (delta in deltas) {
              if (wanted && !onDelta(delta)) {
                wanted = false
                conversation.cancelProcess()
              }
            }
          }
          ApiEvent.Done -> break
          is ApiEvent.Failed -> {
            finished = true
            if (wanted || event.error !is CancellationException) {
              throw ApiException(500, event.error.message ?: "Generation failed.", "server_error")
            }
            break
          }
        }
      }
      finished = true
      val total = runCatching { conversation.getTokenCount() }.getOrDefault(0)
      return Completion(
        model = model.name,
        hitLimit = filledContext || (request.maxTokens != null && tokens >= request.maxTokens),
        promptTokens = (total - tokens).coerceAtLeast(0),
        completionTokens = tokens,
      )
    } catch (e: CancellationException) {
      throw e // Also an IllegalStateException, but the engine still has to be stopped below.
    } catch (e: IllegalStateException) {
      finished = true
      throw ApiException(500, e.message ?: "Generation failed.", "server_error")
    } finally {
      withContext(NonCancellable) {
        if (!finished) {
          runCatching { conversation.cancelProcess() }
          withTimeoutOrNull(10_000) {
            for (event in events) if (event !is ApiEvent.Received) break
          }
        }
        runCatching { conversation.close() }
      }
    }
  }

  private fun toDeltas(message: Message): List<Delta> = buildList {
    val thought = message.channels[THOUGHT_CHANNEL]
    if (!thought.isNullOrEmpty()) add(Delta.Thinking(thought))
    val text = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
    // Control tokens that upstream's chat hides as well.
    if (text.isNotEmpty() && !text.startsWith("<ctrl")) add(Delta.Text(text))
    if (message.toolCalls.isNotEmpty()) {
      add(
        Delta.ToolCalls(
          message.toolCalls.map { ApiToolCall(it.name, Json.fromValue(it.arguments).asJsonObject) }
        )
      )
    }
  }

  private fun createApiConversation(
    instance: LlmModelInstance,
    model: Model,
    request: ChatRequest,
    history: List<Message>,
  ): Conversation {
    val system =
      request.messages.filter { it.role == ApiRole.SYSTEM }.joinToString("\n\n") { it.text }
    val tools: List<ToolProvider> =
      request.tools.map { apiTool ->
        tool(
          object : OpenApiTool {
            override fun getToolDescriptionJsonString(): String = apiTool.schema.toString()

            // Never called: the client runs its own tools.
            override fun execute(paramsJsonString: String): String = "{}"
          }
        )
      }
    val config =
      ConversationConfig(
        systemInstruction = system.takeIf { it.isNotBlank() }?.let { Contents.of(it) },
        initialMessages = history,
        tools = tools,
        samplerConfig = samplerFor(model, request),
        automaticToolCalling = false,
        enableResponseFormat = request.jsonSchema != null,
      )
    val mustCall = request.toolChoice != ToolChoiceMode.Auto
    return try {
      createConversation(instance, config, constrained = mustCall)
    } catch (e: Exception) {
      if (instance.conversation == null) throw startError(e)
      // Some models only allow one conversation at a time. The chat screen's is rebuilt from its
      // messages on its next turn.
      Log.i(TAG, "Closing the chat's conversation for an API request", e)
      activeChat = null
      synchronized(instance.conversationLock) {
        runCatching { instance.conversation?.close() }
        instance.conversation = null
      }
      try {
        createConversation(instance, config, constrained = mustCall)
      } catch (e: Exception) {
        throw startError(e)
      }
    }
  }

  private fun startError(e: Exception) =
    ApiException(500, "Could not start the conversation: ${e.message}", "server_error")

  @OptIn(ExperimentalApi::class)
  private fun createConversation(
    instance: LlmModelInstance,
    config: ConversationConfig,
    constrained: Boolean,
  ): Conversation {
    ExperimentalFlags.enableConversationConstrainedDecoding = constrained
    return try {
      instance.engine.createConversation(config)
    } finally {
      ExperimentalFlags.enableConversationConstrainedDecoding = false
    }
  }

  private fun samplerFor(model: Model, request: ChatRequest): SamplerConfig? {
    val accelerator = model.currentAccelerator
    if (accelerator == Accelerator.NPU || accelerator == Accelerator.TPU) return null
    val temperature =
      request.temperature
        ?: model.getFloatConfigValue(ConfigKeys.TEMPERATURE, DEFAULT_TEMPERATURE).toDouble()
    return SamplerConfig(
      // Temperature 0 asks for the most likely token every time.
      topK =
        if (temperature == 0.0) 1
        else request.topK ?: model.getIntConfigValue(ConfigKeys.TOPK, DEFAULT_TOPK),
      topP = request.topP ?: model.getFloatConfigValue(ConfigKeys.TOPP, DEFAULT_TOPP).toDouble(),
      temperature = if (temperature == 0.0) 1.0 else temperature,
      seed = request.seed ?: 0,
    )
  }

  /** Converts messages, joining neighboring tool results into one message. Skips system ones. */
  private fun toEngineMessages(messages: List<ApiMessage>, model: Model): List<Message> {
    val result = mutableListOf<Message>()
    var toolResults = mutableListOf<Content>()
    fun flushToolResults() {
      if (toolResults.isNotEmpty()) {
        result += Message.tool(Contents.of(toolResults))
        toolResults = mutableListOf()
      }
    }
    for (message in messages) {
      if (message.role == ApiRole.TOOL) {
        val text = message.text
        toolResults += Content.ToolResponse(message.toolName, Json.parseObject(text)?.let(Json::toValue) ?: text)
        continue
      }
      flushToolResults()
      when (message.role) {
        ApiRole.USER -> result += Message.user(Contents.of(toEngineParts(message.parts, model)))
        ApiRole.ASSISTANT ->
          result +=
            Message.model(
              contents = Contents.of(listOf(Content.Text(message.text))),
              toolCalls =
                message.toolCalls.map { call ->
                  ToolCall(
                    call.name,
                    call.arguments.entrySet().associate { it.key to Json.toValue(it.value) },
                  )
                },
            )
        else -> {}
      }
    }
    flushToolResults()
    return result
  }

  private fun toEngineParts(parts: List<Part>, model: Model): List<Content> =
    parts.map { part ->
      when (part) {
        is Part.Text -> Content.Text(part.text)
        is Part.Image -> {
          if (!model.supportImage) throw ApiException(400, "`${model.name}` can't read images.")
          val bitmap =
            decodeImage(part.bytes) ?: throw ApiException(400, "An image could not be decoded.")
          Content.ImageBytes(ImageUtils.encodeTga(bitmap))
        }
        is Part.Audio -> {
          if (!model.supportAudio) throw ApiException(400, "`${model.name}` can't read audio.")
          Content.AudioBytes(part.bytes)
        }
      }
    }

  companion object {
    /** Marks this app's chats in upstream's chat history. */
    const val CHAT_TASK_ID = "fork_chat"
    private const val MAX_IMAGE_SIZE = 1024

    /** Decodes an image file, scaled down to what the models can use. */
    fun decodeImage(bytes: ByteArray): Bitmap? {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      val largest = maxOf(bounds.outWidth, bounds.outHeight)
      if (largest <= 0) return null
      var sample = 1
      while (largest / (sample * 2) >= MAX_IMAGE_SIZE) sample *= 2
      val options = BitmapFactory.Options().apply { inSampleSize = sample }
      val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
      return scaleDown(bitmap)
    }

    fun scaleDown(bitmap: Bitmap): Bitmap {
      val largest = maxOf(bitmap.width, bitmap.height)
      if (largest <= MAX_IMAGE_SIZE) return bitmap
      val scale = MAX_IMAGE_SIZE.toFloat() / largest
      return Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * scale).toInt().coerceAtLeast(1),
        (bitmap.height * scale).toInt().coerceAtLeast(1),
        true,
      )
    }

    private val TOOLS_PROMPT =
      """
      Answer directly from what you know whenever you can. You also have tools for things you can't do yourself.

      A skill is a set of instructions for one kind of task. Only when the request clearly matches a skill below:
      1. Call `load_skill` with the exact skill name.
      2. Follow its instructions exactly. Call other tools only when the instructions name them.
      3. Reply with the result in a sentence or two.
      If no skill matches, just answer. Never make up skill names, tool names or tool results.
      """
        .trimIndent()

    private val MCP_PROMPT =
      """
      These external tools are available too. To use one, call `run_mcp_tool` with its exact server URL and tool name, and an `input` that matches its schema.
      """
        .trimIndent()
  }
}
