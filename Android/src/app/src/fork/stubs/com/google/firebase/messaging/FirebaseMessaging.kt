// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
package com.google.firebase.messaging

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.IBinder

open class FirebaseMessagingService : Service() {
  open fun onMessageReceived(remoteMessage: RemoteMessage) {}

  open fun onNewToken(token: String) {}

  override fun onBind(intent: Intent?): IBinder? = null
}

class RemoteMessage {
  val from: String? = null
  val data: Map<String, String> = emptyMap()
  val notification: Notification? = null

  class Notification {
    val title: String? = null
    val body: String? = null
    val imageUrl: Uri? = null
  }
}
