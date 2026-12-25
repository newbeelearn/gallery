@file:OptIn(ExperimentalMaterial3Api::class)

package com.newbeelearn.gallery.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.newbeelearn.gallery.bridge.EngineHost
import com.newbeelearn.gallery.server.ServerController
import com.newbeelearn.gallery.server.ServerService
import com.newbeelearn.gallery.server.ServerSettings
import com.newbeelearn.gallery.server.ServerState
import java.text.DateFormat
import java.util.Date

@Composable
fun ServerScreen(server: ServerController, engine: EngineHost, onGetModels: () -> Unit) {
  val state by server.state.collectAsStateWithLifecycle()
  val settings by server.settings.collectAsStateWithLifecycle()
  val log by server.log.collectAsStateWithLifecycle()
  val onPhone by engine.catalog.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val running = state as? ServerState.Running
  // The server runs either way; the permission only decides whether its notification shows.
  val askNotifications =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      ServerService.start(context)
    }

  Scaffold(topBar = { TopAppBar(title = { Text("API server") }) }) { padding ->
    Column(
      Modifier.fillMaxSize()
        .padding(top = padding.calculateTopPadding())
        .verticalScroll(rememberScrollState())
        .padding(16.dp, 8.dp),
      verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      Surface(
        color =
          if (running != null) MaterialTheme.colorScheme.primaryContainer
          else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(if (running != null) "Running" else "Off", style = MaterialTheme.typography.headlineSmall)
          if (running != null) {
            for (address in running.addresses) CopyRow(address)
            OutlinedButton(onClick = { ServerService.stop(context) }) { Text("Stop server") }
          } else {
            Text("Lets other apps use your models through the OpenAI API format.")
            (state as? ServerState.Failed)?.let { Text(it.message, color = MaterialTheme.colorScheme.error) }
            if (onPhone.isEmpty()) {
              Text("Download a model first.")
              Button(onClick = onGetModels) { Text("See models") }
            } else {
              Button(
                onClick = {
                  if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                  else ServerService.start(context)
                }
              ) {
                Text("Start server")
              }
            }
          }
        }
      }

      Settings(server, settings, enabled = running == null)
      Examples(running, settings, onPhone.firstOrNull()?.name ?: "default")

      if (log.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Latest requests", style = MaterialTheme.typography.titleMedium)
          val time = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
          for (entry in log.take(20)) {
            Text(
              "${time.format(Date(entry.timeMs))}  ${entry.status}  ${entry.line}  ${"%.1f".format(entry.durationMs / 1000.0)} s  ${entry.client}",
              style = MaterialTheme.typography.bodySmall,
              fontFamily = FontFamily.Monospace,
              color =
                if (entry.status in 200..299) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.error,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun Settings(server: ServerController, settings: ServerSettings, enabled: Boolean) {
  val context = LocalContext.current
  var port by remember { mutableStateOf(settings.port.toString()) }
  var showKey by remember { mutableStateOf(false) }
  val portValid = port.toIntOrNull()?.let { it in 1024..65535 } == true
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("Settings", style = MaterialTheme.typography.titleMedium)
    if (!enabled) {
      Text("Stop the server to change these.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // The whole row switches, and screen readers read the text with the switch.
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier.toggleable(settings.network, enabled = enabled, role = Role.Switch) { on ->
          server.update { it.copy(network = on) }
        },
    ) {
      Column(Modifier.weight(1f).padding(end = 16.dp)) {
        Text("Allow other devices")
        Text(
          if (settings.network) {
            "Devices on your network can connect with the API key. The connection isn't encrypted, so use a network you trust."
          } else {
            "Only apps on this phone can connect. They don't need a key."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(
        checked = settings.network,
        enabled = enabled,
        onCheckedChange = null,
      )
    }
    if (settings.network) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text("API key")
          Text(
            if (showKey) settings.apiKey else "sk-" + "•".repeat(16),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = { showKey = !showKey }) {
          Icon(
            if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
            contentDescription = if (showKey) "Hide key" else "Show key",
          )
        }
        IconButton(onClick = { context.copyText(settings.apiKey) }) {
          Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy key")
        }
        IconButton(onClick = { server.replaceKey() }, enabled = enabled) {
          Icon(Icons.Outlined.Refresh, contentDescription = "Make a new key")
        }
      }
    }
    OutlinedTextField(
      value = port,
      onValueChange = { value ->
        port = value.filter { it.isDigit() }.take(5)
        port.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { number -> server.update { it.copy(port = number) } }
      },
      label = { Text("Port") },
      isError = !portValid,
      supportingText = { if (!portValid) Text("Use a number from 1024 to 65535.") },
      singleLine = true,
      enabled = enabled,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
      modifier = Modifier.width(200.dp),
    )
  }
}

@Composable
private fun Examples(running: ServerState.Running?, settings: ServerSettings, model: String) {
  val base = running?.addresses?.firstOrNull() ?: "http://127.0.0.1:${settings.port}/v1"
  val key = if (settings.network) " \\\n  -H \"Authorization: Bearer YOUR_KEY\"" else ""
  val example =
    "curl $base/chat/completions$key \\\n" +
      "  -H \"Content-Type: application/json\" \\\n" +
      "  -d '{\"model\": \"$model\", \"messages\": [{\"role\": \"user\", \"content\": \"Hello\"}]}'"
  val context = LocalContext.current
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text("Try it", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
      IconButton(onClick = { context.copyText(example) }) {
        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy example")
      }
    }
    Text(
      "In an app that takes an OpenAI address, enter $base and any model name from the Models tab. " +
        "Requests run one at a time, and the first one loads the model.",
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Surface(
      color = MaterialTheme.colorScheme.surfaceContainer,
      shape = MaterialTheme.shapes.medium,
      modifier = Modifier.fillMaxWidth(),
    ) {
      SelectionContainer {
        Text(
          example,
          style = MaterialTheme.typography.bodySmall,
          fontFamily = FontFamily.Monospace,
          softWrap = false,
          modifier = Modifier.horizontalScroll(rememberScrollState()).padding(14.dp),
        )
      }
    }
  }
}

@Composable
private fun CopyRow(text: String) {
  val context = LocalContext.current
  Row(verticalAlignment = Alignment.CenterVertically) {
    SelectionContainer(Modifier.weight(1f)) { Text(text, fontFamily = FontFamily.Monospace) }
    IconButton(onClick = { context.copyText(text) }) {
      Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy $text")
    }
  }
}
