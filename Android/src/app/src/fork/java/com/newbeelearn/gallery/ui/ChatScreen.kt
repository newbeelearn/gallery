@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.newbeelearn.gallery.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerBottomSheet
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerBottomSheet
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerViewModel
import com.google.ai.edge.gallery.data.ConfigKeys
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.tools.ProgressPanelStatus
import com.google.ai.edge.gallery.ui.common.ConfigDialog
import com.google.ai.edge.gallery.ui.common.GalleryWebView
import com.google.ai.edge.gallery.ui.common.MarkdownText
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import com.newbeelearn.gallery.bridge.EngineHost
import com.newbeelearn.gallery.bridge.EngineState
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
  chat: ChatViewModel,
  models: ModelManagerViewModel,
  skills: SkillManagerViewModel,
  mcp: McpManagerViewModel,
  engine: EngineHost,
  onGetModels: () -> Unit,
) {
  val state by chat.state.collectAsStateWithLifecycle()
  val settings by chat.settings.collectAsStateWithLifecycle()
  val history by chat.history.collectAsStateWithLifecycle(emptyList())
  val onPhone by engine.catalog.collectAsStateWithLifecycle()
  val engineState by engine.state.collectAsStateWithLifecycle()
  val modelsState by models.uiState.collectAsStateWithLifecycle()
  val model = onPhone.firstOrNull { it.name == settings.model }
  val drawer = rememberDrawerState(DrawerValue.Closed)
  val snackbar = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  var editingModel by remember { mutableStateOf(false) }
  var showSkills by remember { mutableStateOf(false) }
  var showMcp by remember { mutableStateOf(false) }

  LaunchedEffect(state.notice) {
    state.notice?.let {
      snackbar.showSnackbar(it)
      chat.noticeShown()
    }
  }
  BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

  ModalNavigationDrawer(
    drawerState = drawer,
    drawerContent = {
      ModalDrawerSheet {
        Text("Chats", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(24.dp, 20.dp))
        if (history.isEmpty()) {
          Text(
            "Your chats are kept here, on this phone only.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp),
          )
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp)) {
          items(history, key = { it.sessionId }) { session ->
            NavigationDrawerItem(
              label = { Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
              selected = session.sessionId == state.sessionId,
              onClick = {
                chat.open(session)
                scope.launch { drawer.close() }
              },
              badge = {
                IconButton(onClick = { chat.delete(session) }) {
                  Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${session.title}")
                }
              },
            )
          }
        }
      }
    },
  ) {
    Scaffold(
      snackbarHost = { SnackbarHost(snackbar) },
      topBar = {
        CenterAlignedTopAppBar(
          navigationIcon = {
            IconButton(onClick = { scope.launch { drawer.open() } }) {
              Icon(Icons.Outlined.Menu, contentDescription = "Chats")
            }
          },
          title = {
            ModelPicker(
              current = model,
              models = onPhone,
              enabled = !state.running,
              onPick = { name -> chat.updateSettings { it.copy(model = name) } },
              onSettings = { editingModel = true },
              onGetModels = onGetModels,
            )
          },
          actions = {
            IconButton(onClick = { chat.newChat() }, enabled = !state.running && state.items.isNotEmpty()) {
              Icon(Icons.Outlined.EditNote, contentDescription = "New chat")
            }
          },
        )
      },
    ) { padding ->
      Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding()) {
        val loading = engineState as? EngineState.Loading
        AnimatedVisibility(loading != null) {
          Column(Modifier.fillMaxWidth()) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
              "Loading ${loading?.model.orEmpty()}…",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(16.dp, 6.dp),
            )
          }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
          when {
            state.items.isNotEmpty() -> Messages(state, onRetry = chat::retry)
            model != null -> Welcome(model, settings.tools, onPrompt = chat::send)
            modelsState.loadingModelAllowlist ->
              CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> NoModel(onGetModels)
          }
        }
        if (model != null) {
          Composer(
            state = state,
            settings = settings,
            model = model,
            chat = chat,
            onSkills = { showSkills = true },
            onMcp = { showMcp = true },
          )
        }
      }
    }
  }

  if (editingModel && model != null) {
    ModelSettingsDialog(model, onDismiss = { editingModel = false }) { needsReload ->
      chat.toolsChanged()
      if (needsReload) engine.scope.launch { engine.reload() }
    }
  }
  if (showSkills) {
    SkillManagerBottomSheet(
      agentTools = chat.agentTools,
      skillManagerViewModel = skills,
      onDismiss = { changed ->
        showSkills = false
        if (changed) chat.toolsChanged()
      },
    )
  }
  if (showMcp) {
    McpManagerBottomSheet(
      mcpManagerViewModel = mcp,
      onDismiss = { changed ->
        showMcp = false
        if (changed) chat.toolsChanged()
      },
    )
  }
}

@Composable
private fun ModelPicker(
  current: Model?,
  models: List<Model>,
  enabled: Boolean,
  onPick: (String) -> Unit,
  onSettings: () -> Unit,
  onGetModels: () -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  Box {
    TextButton(onClick = { open = true }, enabled = enabled) {
      Text(
        current?.let { it.displayName.ifEmpty { it.name } } ?: "No model",
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 200.dp),
      )
      Icon(Icons.Outlined.ExpandMore, contentDescription = "Choose a model")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      for (model in models) {
        DropdownMenuItem(
          text = { Text(model.displayName.ifEmpty { model.name }) },
          leadingIcon = {
            if (model == current) Icon(Icons.Outlined.Check, contentDescription = "Selected")
          },
          onClick = {
            open = false
            onPick(model.name)
          },
        )
      }
      if (current != null) {
        DropdownMenuItem(
          text = { Text("Model settings") },
          leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
          onClick = {
            open = false
            onSettings()
          },
        )
      }
      DropdownMenuItem(
        text = { Text("Get more models") },
        leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null) },
        onClick = {
          open = false
          onGetModels()
        },
      )
    }
  }
}

@Composable
fun ModelSettingsDialog(model: Model, onDismiss: () -> Unit, onChanged: (needsReload: Boolean) -> Unit) {
  // Thinking has its own switch in the chat.
  val configs = model.configs.filter { it.key != ConfigKeys.ENABLE_THINKING }
  ConfigDialog(
    title = model.displayName.ifEmpty { model.name },
    configs = configs,
    initialValues = model.configValues,
    onDismissed = onDismiss,
    onOk = { values, _, _ ->
      val changed =
        configs.filter { values[it.key.label]?.toString() != model.configValues[it.key.label]?.toString() }
      if (changed.isNotEmpty()) {
        model.prevConfigValues = model.configValues
        model.configValues = model.configValues + values
        onChanged(changed.any { it.needReinitialization })
      }
      onDismiss()
    },
  )
}

@Composable
private fun NoModel(onGetModels: () -> Unit) {
  Column(
    Modifier.fillMaxSize().padding(32.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text("Get a model to start", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Text(
      "Models run on this phone. Once one is downloaded, chats work without the internet.",
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
    )
    Button(onClick = onGetModels) { Text("See models") }
  }
}

@Composable
private fun Welcome(model: Model, tools: Boolean, onPrompt: (String) -> Unit) {
  val ideas =
    if (tools) {
      listOf(
        "Show Tokyo on a map",
        "What does Wikipedia say about the Rosetta Stone?",
        "Make a QR code for https://example.com",
      )
    } else {
      listOf(
        "Explain how a heat pump works",
        "Write a polite note asking a neighbor to turn the music down",
        "Give me five dinner ideas with lentils",
      )
    }
  Column(
    Modifier.fillMaxSize().padding(24.dp),
    verticalArrangement = Arrangement.Bottom,
  ) {
    Text("What's on your mind?", style = MaterialTheme.typography.headlineMedium)
    Text(
      "${model.displayName.ifEmpty { model.name }} runs on this phone. Nothing you type leaves it" +
        if (tools) " unless a tool needs the internet." else ".",
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(top = 6.dp, bottom = 16.dp),
    )
    for (idea in ideas) SuggestionChip(onClick = { onPrompt(idea) }, label = { Text(idea) })
  }
}

@Composable
private fun Messages(state: ChatUiState, onRetry: () -> Unit) {
  val list = rememberLazyListState()
  val atEnd by remember {
    derivedStateOf {
      val info = list.layoutInfo
      val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
      last.index == info.totalItemsCount - 1 && last.offset + last.size <= info.viewportEndOffset + 160
    }
  }
  val last = state.items.lastOrNull()
  // Follow the reply as it grows, unless the user scrolled up to read.
  LaunchedEffect(state.items.size) { list.scrollToItem(state.items.size) }
  LaunchedEffect(last?.text, last?.thinking, last?.steps?.size) {
    if (atEnd) list.scrollToItem(state.items.size)
  }
  LazyColumn(
    state = list,
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp, 8.dp),
    verticalArrangement = Arrangement.spacedBy(18.dp),
  ) {
    items(state.items, key = { it.id }) { item ->
      if (item.fromUser) {
        UserMessage(item)
      } else {
        Reply(item, canRetry = item == last && !state.running, onRetry = onRetry)
      }
    }
    item(key = "end") { Spacer(Modifier.size(1.dp)) }
  }
}

@Composable
private fun UserMessage(item: ChatItem) {
  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (item.images.isNotEmpty()) {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (image in item.images) {
          Image(
            image.asImageBitmap(),
            contentDescription = "Attached picture",
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(132.dp).clip(MaterialTheme.shapes.medium),
          )
        }
      }
    }
    if (item.hasAudio) AttachmentLabel(Icons.Outlined.GraphicEq, "Voice recording")
    if (item.fileName.isNotEmpty()) AttachmentLabel(Icons.AutoMirrored.Outlined.Article, item.fileName)
    if (item.text.isNotEmpty()) {
      Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
        modifier = Modifier.padding(start = 48.dp),
      ) {
        SelectionContainer { Text(item.text, Modifier.padding(16.dp, 11.dp)) }
      }
    }
  }
}

@Composable
private fun AttachmentLabel(icon: ImageVector, text: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
      text,
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(start = 6.dp),
    )
  }
}

@Composable
private fun Reply(item: ChatItem, canRetry: Boolean, onRetry: () -> Unit) {
  val context = LocalContext.current
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (item.thinking.isNotBlank()) Thinking(item)
    for (step in item.steps) StepRow(step)
    if (item.text.isNotBlank()) {
      if (item.running) MarkdownText(item.text) else SelectionContainer { MarkdownText(item.text) }
    } else if (item.running && item.thinking.isBlank() && item.steps.isEmpty()) {
      CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    }
    for (image in item.images) {
      Image(
        image.asImageBitmap(),
        contentDescription = "Picture made by a tool",
        modifier = Modifier.widthIn(max = 320.dp).clip(MaterialTheme.shapes.medium),
      )
    }
    item.web?.let { web ->
      GalleryWebView(
        modifier = Modifier.fillMaxWidth().aspectRatio(web.aspectRatio.coerceIn(0.4f, 4f)).clip(MaterialTheme.shapes.medium),
        initialUrl = web.url,
        useIframeWrapper = web.iframe,
        preventParentScrolling = true,
        allowRequestPermission = true,
      )
    }
    item.error?.let { error ->
      Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
      ) {
        Row(Modifier.padding(14.dp, 12.dp)) {
          Icon(Icons.Outlined.ErrorOutline, contentDescription = null)
          Text(error, Modifier.padding(start = 10.dp))
        }
      }
    }
    if (!item.running) {
      Row {
        if (item.text.isNotBlank()) SmallAction(Icons.Outlined.ContentCopy, "Copy") { context.copyText(item.text) }
        if (canRetry) SmallAction(Icons.Outlined.Refresh, "Try again", onRetry)
      }
    }
  }
}

@Composable
private fun SmallAction(icon: ImageVector, label: String, onClick: () -> Unit) {
  IconButton(onClick = onClick) {
    Icon(icon, contentDescription = label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun Thinking(item: ChatItem) {
  var open by rememberSaveable(item.id) { mutableStateOf(false) }
  Column {
    Row(
      Modifier.clip(MaterialTheme.shapes.small).clickable { open = !open }.padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(Icons.Outlined.Psychology, contentDescription = null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(
        if (item.running && item.text.isBlank()) "Thinking…" else "Thoughts",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 6.dp),
      )
      Icon(
        if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
        contentDescription = if (open) "Hide" else "Show",
        Modifier.size(18.dp),
      )
    }
    AnimatedVisibility(open) {
      MarkdownText(item.thinking, smallFontSize = true, textColor = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun StepRow(step: ToolStep) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    when (step.status) {
      ProgressPanelStatus.IN_PROGRESS -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
      ProgressPanelStatus.COMPLETED ->
        Icon(Icons.Outlined.Check, "Done", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
      else -> Icon(Icons.Outlined.Close, "Not done", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
    }
    Text(
      step.title,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(start = 8.dp),
    )
  }
}

@Composable
private fun Composer(
  state: ChatUiState,
  settings: ChatPrefs,
  model: Model,
  chat: ChatViewModel,
  onSkills: () -> Unit,
  onMcp: () -> Unit,
) {
  val context = LocalContext.current
  var text by rememberSaveable { mutableStateOf("") }
  var attaching by remember { mutableStateOf(false) }
  val pickImages =
    rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(4)) { chat.addImages(it) }
  val pickFile =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(chat::addTextFile) }
  val askMicrophone =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) chat.toggleRecording()
    }
  val draft = state.draft
  val canThink = model.configs.any { it.key == ConfigKeys.ENABLE_THINKING }
  val canSend = !state.running && state.recordingSeconds == null && (text.isNotBlank() || !draft.isEmpty)

  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(26.dp),
    modifier = Modifier.fillMaxWidth().padding(12.dp, 8.dp),
  ) {
    Column(Modifier.padding(8.dp)) {
      if (!draft.isEmpty) {
        Row(
          Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          for (image in draft.images) {
            Box {
              Image(
                image.asImageBitmap(),
                contentDescription = "Attached picture",
                contentScale = ContentScale.Crop,
                modifier = Modifier.padding(top = 4.dp).size(64.dp).clip(MaterialTheme.shapes.small),
              )
              Surface(
                onClick = { chat.removeImage(image) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                modifier = Modifier.align(Alignment.TopEnd).size(24.dp),
              ) {
                Icon(Icons.Outlined.Close, contentDescription = "Remove picture", Modifier.padding(4.dp))
              }
            }
          }
          if (draft.audio != null) DraftChip("Voice recording", chat::removeAudio)
          if (draft.fileText.isNotEmpty()) DraftChip(draft.fileName, chat::removeFile)
        }
      }
      TextField(
        value = text,
        onValueChange = { text = it },
        placeholder = {
          Text(state.recordingSeconds?.let { "Recording… $it s of 30" } ?: "Message")
        },
        maxLines = 6,
        colors =
          TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
          ),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
      )
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
          IconButton(onClick = { attaching = true }) { Icon(Icons.Outlined.Add, contentDescription = "Attach") }
          DropdownMenu(expanded = attaching, onDismissRequest = { attaching = false }) {
            if (model.supportImage) {
              DropdownMenuItem(
                text = { Text("Pictures") },
                leadingIcon = { Icon(Icons.Outlined.Image, contentDescription = null) },
                onClick = {
                  attaching = false
                  pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
              )
            }
            DropdownMenuItem(
              text = { Text("Text file") },
              leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Article, contentDescription = null) },
              onClick = {
                attaching = false
                pickFile.launch(arrayOf("text/*", "application/json", "application/xml", "application/octet-stream"))
              },
            )
            DropdownMenuItem(
              text = { Text("Choose skills") },
              leadingIcon = { Icon(Icons.Outlined.Build, contentDescription = null) },
              onClick = {
                attaching = false
                onSkills()
              },
            )
            DropdownMenuItem(
              text = { Text("Choose MCP servers") },
              leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
              onClick = {
                attaching = false
                onMcp()
              },
            )
          }
        }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Toggle("Tools", Icons.Outlined.Build, settings.tools, !state.running) {
            chat.updateSettings { it.copy(tools = !it.tools) }
          }
          if (canThink) {
            Toggle("Think", Icons.Outlined.Psychology, settings.thinking, !state.running) {
              chat.updateSettings { it.copy(thinking = !it.thinking) }
            }
          }
        }
        if (model.supportAudio && !state.running) {
          IconButton(
            onClick = {
              val granted =
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                  PackageManager.PERMISSION_GRANTED
              if (granted) chat.toggleRecording() else askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            }
          ) {
            if (state.recordingSeconds != null) {
              Icon(Icons.Outlined.Stop, contentDescription = "Stop recording", tint = MaterialTheme.colorScheme.error)
            } else {
              Icon(Icons.Outlined.Mic, contentDescription = "Record your voice")
            }
          }
        }
        if (state.running) {
          FilledIconButton(onClick = chat::stop) { Icon(Icons.Outlined.Stop, contentDescription = "Stop") }
        } else {
          FilledIconButton(
            enabled = canSend,
            onClick = {
              chat.send(text)
              text = ""
            },
          ) {
            Icon(Icons.Outlined.ArrowUpward, contentDescription = "Send")
          }
        }
        Spacer(Modifier.width(4.dp))
      }
    }
  }
}

@Composable
private fun Toggle(label: String, icon: ImageVector, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
  FilterChip(
    selected = on,
    onClick = onClick,
    enabled = enabled,
    label = { Text(label) },
    leadingIcon = { Icon(icon, contentDescription = null, Modifier.size(16.dp)) },
  )
}

@Composable
private fun DraftChip(label: String, onRemove: () -> Unit) {
  InputChip(
    selected = false,
    onClick = onRemove,
    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp)) },
    trailingIcon = { Icon(Icons.Outlined.Close, contentDescription = "Remove", Modifier.size(16.dp)) },
  )
}

fun Context.copyText(text: String) {
  getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
}
