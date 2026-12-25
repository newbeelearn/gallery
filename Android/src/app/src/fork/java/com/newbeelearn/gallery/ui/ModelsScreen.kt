@file:OptIn(ExperimentalMaterial3Api::class)

package com.newbeelearn.gallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.ConfigKeys
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.ModelDownloadStatus
import com.google.ai.edge.gallery.data.ModelDownloadStatusType
import com.google.ai.edge.gallery.ui.common.DownloadAndTryButton
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import com.newbeelearn.gallery.bridge.EngineHost
import com.newbeelearn.gallery.bridge.EngineState
import com.newbeelearn.gallery.bridge.ModelCatalog
import kotlinx.coroutines.launch

@Composable
fun ModelsScreen(
  models: ModelManagerViewModel,
  engine: EngineHost,
  onChat: (String) -> Unit,
  onBrowse: () -> Unit,
) {
  val state by models.uiState.collectAsStateWithLifecycle()
  val engineState by engine.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var deleting by remember { mutableStateOf<Model?>(null) }
  val all = ModelCatalog.languageModels(state)
  val inMemory = (engineState as? EngineState.Ready)?.model

  Scaffold(topBar = { TopAppBar(title = { Text("Models") }) }) { padding ->
    LazyColumn(
      Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
      contentPadding = PaddingValues(16.dp, 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (state.loadingModelAllowlist) {
        item { CircularProgressIndicator(Modifier.padding(24.dp)) }
      } else if (state.loadingModelAllowlistError.isNotEmpty()) {
        item {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("The model list could not be read.")
            Button(onClick = { ModelCatalog.load(models, context) }) { Text("Try again") }
          }
        }
      }
      items(all, key = { it.name }) { model ->
        ModelCard(
          model = model,
          status = state.modelDownloadStatus[model.name],
          inMemory = model.name == inMemory,
          tight = models.isModelMemoryLow(model),
          models = models,
          onChat = { onChat(model.name) },
          onDelete = { deleting = model },
          onUnload = { engine.scope.launch { engine.unload() } },
        )
      }
      item {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
          Text("More models", style = MaterialTheme.typography.titleMedium)
          Text(
            "Search Hugging Face, open a .litertlm file from this phone, or get speech models.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
          )
          OutlinedButton(onClick = onBrowse) { Text("Browse and import") }
        }
      }
    }
  }

  deleting?.let { model ->
    AlertDialog(
      onDismissRequest = { deleting = null },
      title = { Text("Delete ${model.displayName.ifEmpty { model.name }}?") },
      text = { Text("You'll have to download it again to use it.") },
      confirmButton = {
        TextButton(
          onClick = {
            deleting = null
            engine.scope.launch {
              if ((engine.state.value as? EngineState.Ready)?.model == model.name) engine.unload()
              kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { models.deleteModel(model) }
            }
          }
        ) {
          Text("Delete")
        }
      },
      dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } },
    )
  }
}

@Composable
private fun ModelCard(
  model: Model,
  status: ModelDownloadStatus?,
  inMemory: Boolean,
  tight: Boolean,
  models: ModelManagerViewModel,
  onChat: () -> Unit,
  onDelete: () -> Unit,
  onUnload: () -> Unit,
) {
  val downloaded = status?.status == ModelDownloadStatusType.SUCCEEDED
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(18.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(model.displayName.ifEmpty { model.name }, style = MaterialTheme.typography.titleMedium)
          Text(
            details(model),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (downloaded) {
          IconButton(onClick = onDelete) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete") }
        }
      }
      if (tight) {
        Text(
          "This phone has less memory than this model needs, so it may not load.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.tertiary,
          modifier = Modifier.padding(top = 6.dp),
        )
      }
      status?.errorMessage?.takeIf { it.isNotEmpty() && status.status == ModelDownloadStatusType.FAILED }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      }
      Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (downloaded) {
          Button(onClick = onChat) { Text("Chat") }
          if (inMemory) OutlinedButton(onClick = onUnload) { Text("Free memory") }
        } else {
          // Upstream's button also handles licenses, sign-in, pausing and mobile data.
          DownloadAndTryButton(
            task = models.getTaskById(BuiltInTaskId.LLM_CHAT),
            model = model,
            enabled = true,
            downloadStatus = status?.status,
            downloadProgress =
              status?.takeIf { it.totalBytes > 0 }?.let { it.receivedBytes.toFloat() / it.totalBytes } ?: 0f,
            modelManagerViewModel = models,
            onClicked = {},
            canShowTryIt = false,
          )
        }
      }
    }
  }
}

private fun details(model: Model): String {
  val gigabytes = model.downloadInfo.sizeInBytes / 1e9
  return listOfNotNull(
      "%.1f GB".format(gigabytes).takeIf { model.downloadInfo.sizeInBytes > 0 },
      "text",
      "pictures".takeIf { model.supportImage },
      "voice".takeIf { model.supportAudio },
      "thinking".takeIf { model.configs.any { config -> config.key == ConfigKeys.ENABLE_THINKING } },
    )
    .joinToString(" · ")
}
