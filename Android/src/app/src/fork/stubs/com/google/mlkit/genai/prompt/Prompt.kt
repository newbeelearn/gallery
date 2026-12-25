// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
@file:Suppress("UNUSED_PARAMETER")

package com.google.mlkit.genai.prompt

import android.graphics.Bitmap
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.removed
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

object ModelReleaseStage {
  const val STABLE = 0
  const val PREVIEW = 1
}

object ModelPreference {
  const val FAST = 0
  const val FULL = 1
}

class ModelConfig {
  var releaseStage: Int = ModelReleaseStage.STABLE
  var preference: Int = ModelPreference.FAST
}

class GenerationConfig {
  var modelConfig: ModelConfig = ModelConfig()
}

fun modelConfig(block: ModelConfig.() -> Unit): ModelConfig = ModelConfig().apply(block)

fun generationConfig(block: GenerationConfig.() -> Unit): GenerationConfig =
  GenerationConfig().apply(block)

class SystemInstruction(val text: String)

class Content {
  class Builder {
    fun text(text: String) {}

    fun image(image: Bitmap) {}
  }
}

fun content(block: Content.Builder.() -> Unit): Content {
  Content.Builder().block()
  return Content()
}

class GenerateContentRequest {
  class Builder {
    var systemInstruction: SystemInstruction? = null
    var temperature: Float? = null
    var topK: Int? = null
    var maxOutputTokens: Int? = null

    fun build(): GenerateContentRequest = GenerateContentRequest()
  }

  companion object {
    fun builder(content: Content): Builder = Builder()
  }
}

class GenerateTypedContentRequest<T : Any>

fun <T : Any> generateTypedContentRequest(
  request: GenerateContentRequest,
  type: KClass<T>,
): GenerateTypedContentRequest<T> = GenerateTypedContentRequest()

class Candidate(val text: String, val finishReason: Int?)

class GenerateContentResponse(val candidates: List<Candidate>)

class TypedCandidate<T : Any>(val response: T?)

class GenerateTypedContentResponse<T : Any>(val candidates: List<TypedCandidate<T>>)

class CountTokensResponse(val totalTokens: Int)

/** Always reports that the feature is unavailable. */
class GenerativeModel internal constructor() {
  suspend fun checkStatus(): Int = FeatureStatus.UNAVAILABLE

  fun download(): Flow<DownloadStatus> = emptyFlow()

  suspend fun warmup() {}

  suspend fun countTokens(request: GenerateContentRequest): CountTokensResponse = removed()

  suspend fun getTokenLimit(): Int = removed()

  fun generateContentStream(request: GenerateContentRequest): Flow<GenerateContentResponse> =
    emptyFlow()

  suspend fun <T : Any> generateContent(
    request: GenerateTypedContentRequest<T>
  ): GenerateTypedContentResponse<T> = removed()

  fun close() {}
}

object Generation {
  fun getClient(config: GenerationConfig): GenerativeModel = GenerativeModel()
}
