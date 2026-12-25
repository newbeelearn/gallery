// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
@file:Suppress("UNUSED_PARAMETER")

package com.google.mlkit.genai.common.audio

import android.os.ParcelFileDescriptor

class AudioSource private constructor() {
  companion object {
    fun fromMic(): AudioSource = AudioSource()

    fun fromPfd(pfd: ParcelFileDescriptor): AudioSource = AudioSource()
  }
}
