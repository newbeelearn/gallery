package com.newbeelearn.gallery

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.google.ai.edge.gallery.MainActivity
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerViewModel
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import com.google.ai.edge.gallery.ui.theme.GalleryTheme
import com.google.ai.edge.gallery.ui.theme.SystemBars
import com.newbeelearn.gallery.bridge.EngineHost
import com.newbeelearn.gallery.bridge.ModelCatalog
import com.newbeelearn.gallery.server.ServerController
import com.newbeelearn.gallery.server.ServerState
import com.newbeelearn.gallery.ui.ChatViewModel
import com.newbeelearn.gallery.ui.ForkApp
import com.newbeelearn.gallery.ui.ForkTheme
import com.newbeelearn.gallery.ui.Tab
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/** The app's own screen. Upstream's [MainActivity] is only opened from the Labs list. */
@AndroidEntryPoint
class ForkActivity : ComponentActivity() {
  @Inject lateinit var engine: EngineHost
  @Inject lateinit var server: ServerController

  private val models: ModelManagerViewModel by viewModels()
  private val chat: ChatViewModel by viewModels()
  private val skills: SkillManagerViewModel by viewModels()
  private val mcp: McpManagerViewModel by viewModels()

  private val tab = mutableStateOf(Tab.CHAT)
  private var labsOpened = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    SystemBars.configureEdgeToEdge(window)
    ModelCatalog.load(models, this)
    chat.attach(this, mcp, skills)
    openTabFrom(intent)

    lifecycleScope.launch {
      models.uiState.collect { state ->
        if (!state.loadingModelAllowlist) {
          val onPhone = ModelCatalog.onPhone(state)
          engine.setCatalog(onPhone)
          if (onPhone.isNotEmpty() && onPhone.none { it.name == chat.settings.value.model }) {
            chat.updateSettings { it.copy(model = onPhone.first().name) }
          }
        }
      }
    }

    setContent {
      // Upstream's theme supplies what its reused parts need; ForkTheme sets this app's look.
      GalleryTheme {
        ForkTheme {
          ForkApp(
            tab = tab.value,
            onTab = { tab.value = it },
            models = models,
            chat = chat,
            skills = skills,
            mcp = mcp,
            engine = engine,
            server = server,
            onOpenLab = ::openLab,
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    openTabFrom(intent)
  }

  private fun openTabFrom(intent: Intent?) {
    if (intent?.getStringExtra(EXTRA_TAB) == "server") tab.value = Tab.SERVER
  }

  override fun onStart() {
    super.onStart()
    models.setAppInForeground(true)
    if (labsOpened) {
      labsOpened = false
      // Models may have been downloaded or deleted there.
      ModelCatalog.load(models, this)
    }
  }

  override fun onStop() {
    models.setAppInForeground(false)
    super.onStop()
  }

  /** Opens upstream's app, at the feature with [taskId] if given. */
  private fun openLab(taskId: String?) {
    val intent = Intent(this, MainActivity::class.java)
    if (taskId != null) intent.data = Uri.parse("com.google.ai.edge.gallery://$taskId")
    labsOpened = true
    lifecycleScope.launch {
      // Upstream loads its own copy of a model, and two rarely fit in memory.
      if (server.state.value !is ServerState.Running) engine.unload()
      startActivity(intent)
    }
  }

  companion object {
    const val EXTRA_TAB = "tab"
  }
}
