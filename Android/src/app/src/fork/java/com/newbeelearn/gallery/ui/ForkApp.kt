package com.newbeelearn.gallery.ui

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.McpToolCallPermissionDialog
import com.google.ai.edge.gallery.customtasks.agentchat.SecretEditorDialog
import com.google.ai.edge.gallery.customtasks.agentchat.SensitiveDataPermissionDialog
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerViewModel
import com.google.ai.edge.gallery.tools.AskInfoToolAction
import com.google.ai.edge.gallery.tools.AskMcpToolCallPermissionAction
import com.google.ai.edge.gallery.tools.AskSensitiveDataPermissionAction
import com.google.ai.edge.gallery.tools.PermissionResult
import com.google.ai.edge.gallery.tools.RequestPermissionToolAction
import com.google.ai.edge.gallery.ui.common.GalleryWebView
import com.google.ai.edge.gallery.ui.common.MobileDataDownloadConfirmationHost
import com.google.ai.edge.gallery.ui.modelmanager.GlobalModelManager
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import com.newbeelearn.gallery.bridge.EngineHost
import com.newbeelearn.gallery.server.ServerController

enum class Tab(val label: String, val icon: ImageVector) {
  CHAT("Chat", Icons.Outlined.ChatBubbleOutline),
  MODELS("Models", Icons.Outlined.ViewInAr),
  SERVER("Server", Icons.Outlined.Dns),
  MORE("More", Icons.Outlined.MoreHoriz),
}

@Composable
fun ForkApp(
  tab: Tab,
  onTab: (Tab) -> Unit,
  models: ModelManagerViewModel,
  chat: ChatViewModel,
  skills: SkillManagerViewModel,
  mcp: McpManagerViewModel,
  engine: EngineHost,
  server: ServerController,
  onOpenLab: (String?) -> Unit,
) {
  var browsingModels by remember { mutableStateOf(false) }

  // First, so that everything else is drawn over it.
  SkillWebView(chat)

  if (browsingModels) {
    // Upstream's full model manager: imports, Hugging Face search and speech models.
    BackHandler { browsingModels = false }
    GlobalModelManager(
      viewModel = models,
      navigateUp = { browsingModels = false },
      onModelSelected = { _, model ->
        browsingModels = false
        chat.updateSettings { it.copy(model = model.name) }
        onTab(Tab.CHAT)
      },
      onBenchmarkClicked = {},
      tosViewModel = hiltViewModel(),
      supplementaryModelsViewModel = hiltViewModel(),
    )
  } else {
    BackHandler(enabled = tab != Tab.CHAT) { onTab(Tab.CHAT) }
    Scaffold(
      bottomBar = {
        NavigationBar {
          for (item in Tab.entries) {
            NavigationBarItem(
              selected = item == tab,
              onClick = { onTab(item) },
              icon = { Icon(item.icon, contentDescription = null) },
              label = { Text(item.label) },
            )
          }
        }
      }
    ) { padding ->
      // Only the bottom is used up here: each screen's own top bar makes room for the status bar.
      val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
      Box(Modifier.fillMaxSize().padding(bottom).consumeWindowInsets(bottom)) {
        when (tab) {
          Tab.CHAT ->
            ChatScreen(
              chat = chat,
              models = models,
              skills = skills,
              mcp = mcp,
              engine = engine,
              onGetModels = { onTab(Tab.MODELS) },
            )
          Tab.MODELS ->
            ModelsScreen(
              models = models,
              engine = engine,
              onChat = { name ->
                chat.updateSettings { it.copy(model = name) }
                onTab(Tab.CHAT)
              },
              onBrowse = { browsingModels = true },
            )
          Tab.SERVER -> ServerScreen(server = server, engine = engine, onGetModels = { onTab(Tab.MODELS) })
          Tab.MORE ->
            MoreScreen(models = models, chat = chat, skills = skills, mcp = mcp, onOpenLab = onOpenLab)
        }
      }
    }
  }

  MobileDataDownloadConfirmationHost(modelManagerViewModel = models)
  ToolQuestions(chat, mcp)
}

/**
 * The web view that runs the scripts of skills, hidden behind the app. It stays when the tab
 * changes. A web view that isn't clipped can paint over the whole window, so keep the clip.
 */
@Composable
private fun SkillWebView(chat: ChatViewModel) {
  val runner = chat.skillRunner
  Box(Modifier.size(300.dp).clipToBounds()) {
    GalleryWebView(
      modifier = Modifier.fillMaxSize(),
      onWebViewCreated = { view: WebView -> runner.webView = view },
      customWebViewClient = runner.client,
    )
  }
  DisposableEffect(runner) { onDispose { runner.webView = null } }
}

/** Asks the user what a running tool needs to know. */
@Composable
private fun ToolQuestions(chat: ChatViewModel, mcp: McpManagerViewModel) {
  val question by chat.question.collectAsStateWithLifecycle()
  when (val action = question) {
    is AskInfoToolAction -> {
      var value by remember(action) { mutableStateOf("") }
      SecretEditorDialog(
        title = action.dialogTitle,
        fieldLabel = action.fieldLabel,
        value = value,
        onValueChange = { value = it },
        onDone = { action.result.complete(value) },
        onDismiss = { action.result.complete("") },
      )
    }
    is RequestPermissionToolAction -> {
      val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
          action.result.complete(it)
        }
      LaunchedEffect(action) { launcher.launch(action.permission) }
    }
    is AskMcpToolCallPermissionAction ->
      McpToolCallPermissionDialog(
        serverUrl = action.serverUrl,
        toolName = action.toolName,
        argument = action.argument,
        onResult = { result ->
          if (result == PermissionResult.ALWAYS_ALLOW && action.serverUrl.isNotEmpty()) {
            mcp.setMcpToolAlwaysAllow(action.serverUrl, action.toolName, true)
          }
          action.result.complete(result)
        },
      )
    is AskSensitiveDataPermissionAction ->
      SensitiveDataPermissionDialog(request = action.request, onResult = { action.result.complete(it) })
    else -> {}
  }
}
