package com.newbeelearn.gallery.server

import android.content.Context
import androidx.core.content.edit
import com.newbeelearn.gallery.bridge.EngineHost
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class ServerSettings(
  val port: Int = 8080,
  /** Whether other devices on the network can connect. They always need the key. */
  val network: Boolean = false,
  val apiKey: String = "",
)

sealed interface ServerState {
  data object Stopped : ServerState

  /** @property addresses base URLs, the best one to use first. */
  data class Running(val addresses: List<String>, val needsKey: Boolean) : ServerState

  data class Failed(val message: String) : ServerState
}

/** Starts and stops the API server and keeps its settings. [ServerService] keeps it alive. */
@Singleton
class ServerController
@Inject
constructor(@ApplicationContext context: Context, private val engine: EngineHost) {
  private val prefs = context.getSharedPreferences("fork_server", Context.MODE_PRIVATE)

  private val _settings =
    MutableStateFlow(
      ServerSettings(
        port = prefs.getInt("port", 8080),
        network = prefs.getBoolean("network", false),
        apiKey = prefs.getString("key", null) ?: newKey().also { key -> prefs.edit { putString("key", key) } },
      )
    )
  val settings: StateFlow<ServerSettings> = _settings.asStateFlow()

  private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
  val state: StateFlow<ServerState> = _state.asStateFlow()

  private val _log = MutableStateFlow<List<RequestLog>>(emptyList())
  /** The latest requests, newest first. */
  val log: StateFlow<List<RequestLog>> = _log.asStateFlow()

  private var server: OpenAiServer? = null

  fun update(change: (ServerSettings) -> ServerSettings) {
    _settings.update(change)
    val now = _settings.value
    prefs.edit {
      putInt("port", now.port)
      putBoolean("network", now.network)
      putString("key", now.apiKey)
    }
  }

  fun replaceKey() = update { it.copy(apiKey = newKey()) }

  /** Returns whether the server is running afterwards. Must not be called on the main thread. */
  @Synchronized
  fun start(): Boolean {
    if (server != null) return true
    val now = _settings.value
    val address = InetAddress.getByName(if (now.network) "0.0.0.0" else "127.0.0.1")
    val created =
      OpenAiServer(
        address = address,
        port = now.port,
        apiKey = now.apiKey.takeIf { now.network },
        backend = engine,
        onRequest = { entry -> _log.update { (listOf(entry) + it).take(50) } },
      )
    try {
      created.start()
    } catch (e: IOException) {
      _state.value = ServerState.Failed("Port ${now.port} can't be used: ${e.message}")
      return false
    }
    server = created
    val local = "http://127.0.0.1:${now.port}/v1"
    val network = if (now.network) networkAddresses().map { "http://$it:${now.port}/v1" } else emptyList()
    _state.value = ServerState.Running(network + local, needsKey = now.network)
    return true
  }

  @Synchronized
  fun stop() {
    server?.stop()
    server = null
    if (_state.value is ServerState.Running) _state.value = ServerState.Stopped
  }

  private fun networkAddresses(): List<String> =
    try {
      NetworkInterface.getNetworkInterfaces()
        .toList()
        .filter { it.isUp && !it.isLoopback }
        // Wi-Fi and hotspot before anything else.
        .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("ap") }
        .flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
    } catch (_: java.net.SocketException) {
      emptyList()
    }

  private companion object {
    fun newKey(): String {
      val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
      return "sk-" + bytes.joinToString("") { "%02x".format(it) }
    }
  }
}
