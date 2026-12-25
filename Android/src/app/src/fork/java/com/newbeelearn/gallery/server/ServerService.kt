package com.newbeelearn.gallery.server

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.ai.edge.gallery.R
import com.newbeelearn.gallery.ForkActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the app and the phone's processor awake while the API server runs. */
@AndroidEntryPoint
class ServerService : Service() {
  @Inject lateinit var controller: ServerController

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var wakeLock: PowerManager.WakeLock? = null
  private var wifiLock: WifiManager.WifiLock? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      stopSelf()
      return START_NOT_STICKY
    }
    showNotification("Starting…")
    scope.launch {
      if (controller.start()) {
        val address = (controller.state.value as? ServerState.Running)?.addresses?.firstOrNull()
        showNotification(address ?: "Running")
        holdLocks()
      } else {
        stopSelf()
      }
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    scope.cancel()
    wakeLock?.let { if (it.isHeld) it.release() }
    wifiLock?.let { if (it.isHeld) it.release() }
    // Closing sockets is network work, which Android doesn't allow on the main thread.
    Thread { controller.stop() }.start()
    super.onDestroy()
  }

  @Synchronized
  private fun holdLocks() {
    if (wakeLock == null) {
      wakeLock =
        (getSystemService(Context.POWER_SERVICE) as PowerManager)
          .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gallery:api-server")
          .also { it.acquire() }
    }
    if (wifiLock == null && controller.settings.value.network) {
      val mode =
        if (Build.VERSION.SDK_INT >= 34) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
      wifiLock =
        (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
          .createWifiLock(mode, "gallery:api-server")
          .also { it.acquire() }
    }
  }

  private fun showNotification(text: String) {
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, "API server", NotificationManager.IMPORTANCE_LOW)
    )
    val open =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, ForkActivity::class.java).putExtra(ForkActivity.EXTRA_TAB, "server"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    val stop =
      PendingIntent.getService(
        this,
        1,
        Intent(this, ServerService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE,
      )
    val notification =
      NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.fork_ic_notification)
        .setContentTitle("API server is on")
        .setContentText(text)
        .setContentIntent(open)
        .setOngoing(true)
        .addAction(0, "Stop", stop)
        .build()
    ServiceCompat.startForeground(
      this,
      NOTIFICATION_ID,
      notification,
      if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
    )
  }

  companion object {
    private const val CHANNEL = "fork_api_server"
    private const val NOTIFICATION_ID = 7301
    private const val ACTION_STOP = "com.newbeelearn.gallery.STOP_SERVER"

    fun start(context: Context) =
      ContextCompat.startForegroundService(context, Intent(context, ServerService::class.java))

    fun stop(context: Context) {
      context.stopService(Intent(context, ServerService::class.java))
    }
  }
}
