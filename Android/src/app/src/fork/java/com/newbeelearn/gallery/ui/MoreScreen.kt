@file:OptIn(ExperimentalMaterial3Api::class)

package com.newbeelearn.gallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.ai.edge.gallery.BuildConfig
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerBottomSheet
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerBottomSheet
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerViewModel
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.proto.Theme
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import com.google.ai.edge.gallery.ui.theme.ThemeSettings
import com.newbeelearn.gallery.bridge.ModelCatalog

/** Upstream features that this app doesn't list: the chat covers them, or their library is gone. */
private val HIDDEN_LABS =
  setOf(
    BuiltInTaskId.LLM_CHAT,
    BuiltInTaskId.LLM_TEST,
    BuiltInTaskId.LLM_ASK_IMAGE,
    BuiltInTaskId.LLM_ASK_AUDIO,
    BuiltInTaskId.LLM_AGENT_CHAT,
    BuiltInTaskId.LLM_XR_LANGUAGE_TEACHER,
  )

private enum class Dialog {
  PROMPT,
  TOKEN,
  SKILLS,
  MCP,
  DELETE_CHATS,
}

@Composable
fun MoreScreen(
  models: ModelManagerViewModel,
  chat: ChatViewModel,
  skills: SkillManagerViewModel,
  mcp: McpManagerViewModel,
  onOpenLab: (String?) -> Unit,
) {
  val modelsState by models.uiState.collectAsStateWithLifecycle()
  val chatState by chat.state.collectAsStateWithLifecycle()
  val settings by chat.settings.collectAsStateWithLifecycle()
  val browser = LocalUriHandler.current
  var dialog by remember { mutableStateOf<Dialog?>(null) }
  var hasToken by remember { mutableStateOf(models.validStoredAccessToken() != null) }

  Scaffold(topBar = { TopAppBar(title = { Text("More") }) }) { padding ->
    Column(
      Modifier.fillMaxSize()
        .padding(top = padding.calculateTopPadding())
        .verticalScroll(rememberScrollState())
        .padding(bottom = 24.dp)
    ) {
      Header("Chat")
      Item("Instructions", settings.systemPrompt.ifBlank { "Tell the model how to answer in every chat" }) {
        dialog = Dialog.PROMPT
      }
      Item("Skills", "Things the model can do when Tools is on") { dialog = Dialog.SKILLS }
      Item("MCP servers", "Connect tools that run elsewhere") { dialog = Dialog.MCP }
      Item("Delete all chats", "Chats are only stored on this phone") { dialog = Dialog.DELETE_CHATS }

      Header("App")
      ThemeChoice(models)
      Item("Hugging Face token", if (hasToken) "Saved" else "Only needed for models that ask you to sign in") {
        dialog = Dialog.TOKEN
      }
      Item(
        "Check for new models",
        if (modelsState.loadingModelAllowlist) "Checking…" else "Gets the newest model list from Google's GitHub page",
      ) {
        ModelCatalog.refresh(models)
      }

      Header("Labs")
      Text(
        "Google's experiments, as they come. They open in their original screens and unload the chat's model.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
      )
      // Reads upstream's own list, so features that upstream adds show up here by themselves.
      for (task in modelsState.tasks.filter { it.id !in HIDDEN_LABS && it.models.isNotEmpty() }) {
        Item(task.label, task.shortDescription.ifEmpty { task.description }, enabled = !chatState.running) {
          onOpenLab(task.id)
        }
      }
      Item("All of Google's screens", "The original app", enabled = !chatState.running) { onOpenLab(null) }

      Header("About")
      Item(
        "Gallery ${BuildConfig.FORK_VERSION}",
        "Based on Google AI Edge Gallery ${BuildConfig.VERSION_NAME}, under the Apache 2.0 license. Not made or endorsed by Google.",
      ) {
        browser.openUri("https://github.com/newbeelearn/gallery")
      }
    }
  }

  when (dialog) {
    Dialog.PROMPT ->
      TextDialog(
        title = "Instructions",
        hint = "For example: Answer briefly, in simple English.",
        initial = settings.systemPrompt,
        onDismiss = { dialog = null },
      ) { text ->
        chat.updateSettings { it.copy(systemPrompt = text) }
      }
    Dialog.TOKEN ->
      TextDialog(
        title = "Hugging Face token",
        hint = "Starts with hf_. Leave it empty to remove the saved one.",
        initial = "",
        secret = true,
        onDismiss = { dialog = null },
      ) { text ->
        if (text.isBlank()) models.clearAccessToken()
        else models.saveAccessToken(text, "", System.currentTimeMillis() + TEN_YEARS_MS)
        hasToken = text.isNotBlank()
      }
    Dialog.SKILLS ->
      SkillManagerBottomSheet(
        agentTools = chat.agentTools,
        skillManagerViewModel = skills,
        onDismiss = { changed ->
          dialog = null
          if (changed) chat.toolsChanged()
        },
      )
    Dialog.MCP ->
      McpManagerBottomSheet(
        mcpManagerViewModel = mcp,
        onDismiss = { changed ->
          dialog = null
          if (changed) chat.toolsChanged()
        },
      )
    Dialog.DELETE_CHATS ->
      AlertDialog(
        onDismissRequest = { dialog = null },
        title = { Text("Delete all chats?") },
        text = { Text(if (chatState.running) "Stop the current reply first." else "This can't be undone.") },
        confirmButton = {
          TextButton(
            enabled = !chatState.running,
            onClick = {
              dialog = null
              chat.deleteAll()
            },
          ) {
            Text("Delete")
          }
        },
        dismissButton = { TextButton(onClick = { dialog = null }) { Text("Keep") } },
      )
    null -> {}
  }
}

private const val TEN_YEARS_MS = 10L * 365 * 24 * 3600 * 1000

@Composable
private fun Header(text: String) {
  HorizontalDivider(Modifier.padding(top = 12.dp))
  Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(16.dp, 14.dp, 16.dp, 6.dp),
  )
}

@Composable
private fun Item(title: String, detail: String, enabled: Boolean = true, onClick: () -> Unit) {
  Column(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(16.dp, 12.dp)) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    Text(
      detail,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 3,
    )
  }
}

@Composable
private fun ThemeChoice(models: ModelManagerViewModel) {
  val options = listOf(Theme.THEME_AUTO to "Phone's theme", Theme.THEME_LIGHT to "Light", Theme.THEME_DARK to "Dark")
  val current = ThemeSettings.themeOverride.value
  Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), horizontalArrangement = Arrangement.Center) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
      options.forEachIndexed { index, (theme, label) ->
        SegmentedButton(
          selected = current == theme || (theme == Theme.THEME_AUTO && current == Theme.THEME_UNSPECIFIED),
          onClick = {
            ThemeSettings.themeOverride.value = theme
            models.saveThemeOverride(theme)
          },
          shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
          label = { Text(label) },
        )
      }
    }
  }
}

@Composable
private fun TextDialog(
  title: String,
  hint: String,
  initial: String,
  secret: Boolean = false,
  onDismiss: () -> Unit,
  onSave: (String) -> Unit,
) {
  var text by remember { mutableStateOf(initial) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        supportingText = { Text(hint) },
        singleLine = secret,
        minLines = if (secret) 1 else 4,
        visualTransformation =
          if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      TextButton(
        onClick = {
          onSave(text.trim())
          onDismiss()
        }
      ) {
        Text("Save")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
