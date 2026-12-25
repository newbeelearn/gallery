// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
package com.google.firebase

import android.content.Context

object Firebase

class FirebaseApp private constructor() {
  companion object {
    @JvmStatic fun initializeApp(context: Context): FirebaseApp? = null
  }
}
