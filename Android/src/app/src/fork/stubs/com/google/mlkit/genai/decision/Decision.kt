// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
@file:Suppress("UNUSED_PARAMETER")

package com.google.mlkit.genai.decision

import android.graphics.Bitmap
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.removed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

sealed class Question {
  abstract val id: String
  abstract val question: String
}

data class BooleanQuestion(
  override val id: String,
  override val question: String,
  val trueDescription: String? = null,
  val falseDescription: String? = null,
) : Question()

data class ChoiceQuestion(
  override val id: String,
  override val question: String,
  val options: List<Option>,
) : Question() {
  data class Option(val label: String, val description: String? = null)
}

data class ScoreQuestion(
  override val id: String,
  override val question: String,
  val levels: List<Level>,
) : Question() {
  data class Level(val description: String)
}

data class BooleanResult(val value: Boolean, val probabilityTrue: Float, val confidence: Float)

data class ChoiceResult(
  val selectedLabel: String,
  val probabilities: Map<String, Float>,
  val confidence: Float,
)

data class ScoreResult(
  val score: Float,
  val mostLikelyLevel: Int,
  val probabilities: List<Float>,
  val confidence: Float,
)

class DecisionResponse {
  fun booleanResult(id: String): BooleanResult? = null

  fun choiceResult(id: String): ChoiceResult? = null

  fun scoreResult(id: String): ScoreResult? = null
}

sealed class Part

class TextPart(val text: String) : Part()

class ImagePart(val bitmap: Bitmap) : Part()

class Content(vararg val parts: Part)

class DecisionRequest(val state: Content, val questions: List<Question>)

object ModelReleaseStage {
  const val STABLE = 0
  const val PREVIEW = 1
}

class ModelConfig(val releaseStage: Int = ModelReleaseStage.STABLE)

class DecisionMakerOptions {
  var modelConfig: ModelConfig = ModelConfig()
}

fun decisionMakerOptions(block: DecisionMakerOptions.() -> Unit): DecisionMakerOptions =
  DecisionMakerOptions().apply(block)

/** Always reports that the feature is unavailable. */
class DecisionMaker internal constructor() {
  suspend fun checkStatus(): Int = FeatureStatus.UNAVAILABLE

  fun download(): Flow<DownloadStatus> = emptyFlow()

  suspend fun warmup() {}

  suspend fun decide(request: DecisionRequest): DecisionResponse = removed()

  fun close() {}
}

object DecisionMaking {
  fun getClient(options: DecisionMakerOptions): DecisionMaker = DecisionMaker()
}
