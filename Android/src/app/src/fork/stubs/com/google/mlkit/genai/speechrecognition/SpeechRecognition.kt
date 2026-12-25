// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
@file:Suppress("UNUSED_PARAMETER")

package com.google.mlkit.genai.speechrecognition

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.audio.AudioSource
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

class SpeechRecognizerOptions {
  var locale: Locale = Locale.US
  var preferredMode: Int = Mode.MODE_BASIC

  object Mode {
    const val MODE_BASIC = 0
    const val MODE_ADVANCED = 1
  }
}

class SpeechRecognizerRequest {
  var audioSource: AudioSource? = null
}

fun speechRecognizerOptions(block: SpeechRecognizerOptions.() -> Unit): SpeechRecognizerOptions =
  SpeechRecognizerOptions().apply(block)

fun speechRecognizerRequest(block: SpeechRecognizerRequest.() -> Unit): SpeechRecognizerRequest =
  SpeechRecognizerRequest().apply(block)

sealed class SpeechRecognizerResponse {
  data class PartialTextResponse(val text: String) : SpeechRecognizerResponse()

  data class FinalTextResponse(val text: String) : SpeechRecognizerResponse()

  data class AudioLevelResponse(val audioLevel: Int) : SpeechRecognizerResponse()

  data class ErrorResponse(val e: GenAiException) : SpeechRecognizerResponse()

  class CompletedResponse : SpeechRecognizerResponse()
}

/** Always reports that the feature is unavailable. */
interface SpeechRecognizer {
  suspend fun checkStatus(): Int

  fun download(): Flow<DownloadStatus>

  suspend fun warmup()

  fun startRecognition(request: SpeechRecognizerRequest): Flow<SpeechRecognizerResponse>

  suspend fun stopRecognition()

  fun close()
}

private object RemovedSpeechRecognizer : SpeechRecognizer {
  override suspend fun checkStatus(): Int = FeatureStatus.UNAVAILABLE

  override fun download(): Flow<DownloadStatus> = emptyFlow()

  override suspend fun warmup() {}

  override fun startRecognition(request: SpeechRecognizerRequest): Flow<SpeechRecognizerResponse> =
    emptyFlow()

  override suspend fun stopRecognition() {}

  override fun close() {}
}

object SpeechRecognition {
  fun getClient(options: SpeechRecognizerOptions): SpeechRecognizer = RemovedSpeechRecognizer
}
