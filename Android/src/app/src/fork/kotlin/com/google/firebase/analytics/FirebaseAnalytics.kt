// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
@file:Suppress("UNUSED_PARAMETER")

package com.google.firebase.analytics

import android.os.Bundle
import com.google.firebase.Firebase

class FirebaseAnalytics internal constructor() {
  fun logEvent(name: String, params: Bundle?) {}

  fun setAnalyticsCollectionEnabled(enabled: Boolean) {}

  object Event {
    const val APP_OPEN = "app_open"
  }
}

/** Throws, which upstream treats as "analytics is not available" and then never logs. */
val Firebase.analytics: FirebaseAnalytics
  get() = throw IllegalStateException("Analytics is removed from this app.")
