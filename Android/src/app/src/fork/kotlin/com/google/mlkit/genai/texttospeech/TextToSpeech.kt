// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
@file:Suppress("UNUSED_PARAMETER")

package com.google.mlkit.genai.texttospeech

import android.media.AudioAttributes
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

data class VoiceInfo(val name: String, val locale: Locale, val gender: Gender) {
  enum class Gender {
    UNSPECIFIED,
    MALE,
    FEMALE,
  }
}

class SpeechSynthesizerOptions private constructor() {
  class Builder(locale: Locale) {
    fun setVoiceFallbackEnabled(enabled: Boolean): Builder = this

    fun build(): SpeechSynthesizerOptions = SpeechSynthesizerOptions()
  }
}

class SpeechSynthesizerRequest(
  val input: Input,
  val audioAttributes: AudioAttributes? = null,
  val queueMode: Int = QueueMode.QUEUE_FLUSH,
) {
  sealed class Input {
    data class Text(val text: String, val voice: VoiceInfo) : Input()
  }

  object QueueMode {
    const val QUEUE_FLUSH = 0
    const val QUEUE_ADD = 1
  }
}

sealed class SpeechSynthesizerResponse {
  data class StatusUpdate(val status: Int) : SpeechSynthesizerResponse()

  data class Error(val errorCode: Int) : SpeechSynthesizerResponse()

  class AudioAvailable(val audio: ByteArray) : SpeechSynthesizerResponse()

  object Status {
    const val START = 0
    const val DONE = 1
    const val STOP = 2
  }
}

/** Offers no voices, so upstream treats the device as unsupported. */
class SpeechSynthesizer internal constructor() {
  suspend fun getSupportedVoices(): List<VoiceInfo> = emptyList()

  suspend fun getSupportedVoices(locale: Locale): List<VoiceInfo> = emptyList()

  suspend fun checkStatus(voice: VoiceInfo): Int = FeatureStatus.UNAVAILABLE

  fun download(voice: VoiceInfo): Flow<DownloadStatus> = emptyFlow()

  fun synthesize(request: SpeechSynthesizerRequest): Flow<SpeechSynthesizerResponse> = emptyFlow()

  fun stop() {}

  fun close() {}
}

object SpeechSynthesis {
  fun getClient(options: SpeechSynthesizerOptions): SpeechSynthesizer = SpeechSynthesizer()
}
