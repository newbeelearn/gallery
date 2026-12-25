package com.newbeelearn.gallery.server

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/** What the server needs from whatever runs the models. */
interface ModelBackend {
  fun models(): List<ServedModel>

  /**
   * Runs one request and blocks until it is done, calling [onDelta] for each piece of the reply.
   * Generation stops early when [onDelta] returns false.
   *
   * @throws ApiException for errors to report to the client.
   */
  fun generate(request: ChatRequest, onDelta: (Delta) -> Boolean): Completion
}

data class ServedModel(val id: String, val vision: Boolean = false, val audio: Boolean = false)

sealed interface Part {
  data class Text(val text: String) : Part

  /** An encoded image file, such as a PNG or JPEG. */
  class Image(val bytes: ByteArray) : Part

  /** An encoded audio file, such as a WAV. */
  class Audio(val bytes: ByteArray) : Part
}

data class ApiToolCall(val name: String, val arguments: JsonObject)

data class ApiTool(val name: String, val schema: JsonObject)

enum class ApiRole {
  SYSTEM,
  USER,
  ASSISTANT,
  TOOL,
}

data class ApiMessage(
  val role: ApiRole,
  val parts: List<Part>,
  val toolCalls: List<ApiToolCall> = emptyList(),
  /** For [ApiRole.TOOL]: the function whose result this is. */
  val toolName: String = "",
) {
  val text: String
    get() = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
}

sealed interface ToolChoiceMode {
  data object Auto : ToolChoiceMode

  data object Required : ToolChoiceMode

  data class Function(val name: String) : ToolChoiceMode
}

data class ChatRequest(
  /** Null or empty means the loaded model. */
  val model: String?,
  val messages: List<ApiMessage>,
  val tools: List<ApiTool> = emptyList(),
  val toolChoice: ToolChoiceMode = ToolChoiceMode.Auto,
  val temperature: Double? = null,
  val topP: Double? = null,
  val topK: Int? = null,
  val seed: Int? = null,
  val maxTokens: Int? = null,
  /** A JSON schema that the reply must match. */
  val jsonSchema: String? = null,
  val thinking: Boolean = false,
  val stop: List<String> = emptyList(),
  val stream: Boolean = false,
  val includeUsage: Boolean = false,
)

sealed interface Delta {
  data class Text(val text: String) : Delta

  data class Thinking(val text: String) : Delta

  data class ToolCalls(val calls: List<ApiToolCall>) : Delta
}

/** @property hitLimit whether the reply was cut off by a token limit. */
data class Completion(
  val model: String,
  val hitLimit: Boolean = false,
  val promptTokens: Int = 0,
  val completionTokens: Int = 0,
)

class ApiException(
  val status: Int,
  message: String,
  val type: String = "invalid_request_error",
  val code: String? = null,
) : Exception(message)

object ApiErrors {
  fun json(message: String, type: String, code: String? = null): String =
    JsonObject()
      .apply {
        add(
          "error",
          JsonObject().apply {
            addProperty("message", message)
            addProperty("type", type)
            add("param", JsonNull.INSTANCE)
            addProperty("code", code)
          },
        )
      }
      .toString()
}

/** Reads the body of `POST /v1/chat/completions`. */
object ChatRequestParser {
  fun parse(root: JsonObject): ChatRequest {
    val messages = root.array("messages") ?: bad("`messages` is required and must be an array.")
    if (messages.isEmpty) bad("`messages` must not be empty.")
    if ((root.int("n") ?: 1) != 1) bad("Only `n: 1` is supported.")
    val parsed = parseMessages(messages)
    if (parsed.last().role != ApiRole.USER && parsed.last().role != ApiRole.TOOL) {
      bad("The last message must have the role `user` or `tool`.")
    }

    val choice = root.present("tool_choice")
    val choiceName = choice?.takeIf { it.isJsonPrimitive }?.asString
    val tools = if (choiceName == "none") emptyList() else parseTools(root.array("tools"))
    val toolChoice =
      when {
        choice == null || choiceName == "auto" || choiceName == "none" -> ToolChoiceMode.Auto
        choiceName == "required" -> ToolChoiceMode.Required
        choice.isJsonObject -> {
          val name = choice.asJsonObject.obj("function")?.string("name")
          if (tools.none { it.name == name }) bad("`tool_choice` names a function not in `tools`.")
          ToolChoiceMode.Function(name!!)
        }
        else -> bad("Unsupported `tool_choice`.")
      }
    if (toolChoice != ToolChoiceMode.Auto && tools.isEmpty()) {
      bad("`tool_choice` needs `tools`.")
    }

    val effort = root.string("reasoning_effort")
    return ChatRequest(
      model = root.string("model"),
      messages = parsed,
      tools = tools,
      toolChoice = toolChoice,
      temperature = root.double("temperature")?.also { inRange("temperature", it, 0.0, 2.0) },
      topP = root.double("top_p")?.also { inRange("top_p", it, 0.0, 1.0) },
      topK = root.int("top_k")?.also { inRange("top_k", it.toDouble(), 1.0, 1000.0) },
      seed = root.int("seed"),
      maxTokens =
        (root.int("max_completion_tokens") ?: root.int("max_tokens"))?.also {
          if (it < 1) bad("`max_tokens` must be at least 1.")
        },
      jsonSchema = parseResponseFormat(root.obj("response_format")),
      thinking = root.bool("enable_thinking") ?: (effort != null && effort != "none"),
      stop = parseStop(root.present("stop")),
      stream = root.bool("stream") ?: false,
      includeUsage = root.obj("stream_options")?.bool("include_usage") ?: false,
    )
  }

  private fun parseMessages(array: JsonArray): List<ApiMessage> {
    val toolNamesById = mutableMapOf<String, String>()
    return array.map { element ->
      val message =
        element.takeIf { it.isJsonObject }?.asJsonObject ?: bad("Each message must be an object.")
      val role =
        when (val name = message.string("role")) {
          "system",
          "developer" -> ApiRole.SYSTEM
          "user" -> ApiRole.USER
          "assistant" -> ApiRole.ASSISTANT
          "tool" -> ApiRole.TOOL
          else -> bad("Unsupported message role `$name`.")
        }
      val calls =
        message.array("tool_calls")?.map { call ->
          val function =
            (call as? JsonObject)?.obj("function") ?: bad("A tool call needs a `function`.")
          val name = function.string("name") ?: bad("A tool call needs a function name.")
          call.string("id")?.let { toolNamesById[it] = name }
          ApiToolCall(name, parseArguments(function.present("arguments")))
        }
      val toolName =
        if (role != ApiRole.TOOL) {
          ""
        } else {
          val id = message.string("tool_call_id")
          toolNamesById[id]
            ?: message.string("name")
            ?: bad("No earlier tool call has the id `$id`.")
        }
      ApiMessage(role, parseContent(message.present("content")), calls.orEmpty(), toolName)
    }
  }

  private fun parseArguments(arguments: JsonElement?): JsonObject {
    if (arguments == null) return JsonObject()
    if (arguments.isJsonObject) return arguments.asJsonObject
    val text = arguments.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    if (text.isBlank()) return JsonObject()
    return Json.parseObject(text) ?: bad("Tool call `arguments` must be a JSON object.")
  }

  private fun parseContent(content: JsonElement?): List<Part> =
    when {
      content == null -> emptyList()
      content.isJsonPrimitive -> listOf(Part.Text(content.asString))
      content.isJsonArray ->
        content.asJsonArray.map { element ->
          val part = element as? JsonObject ?: bad("Each content part must be an object.")
          when (val type = part.string("type")) {
            "text" -> Part.Text(part.string("text").orEmpty())
            "image_url" ->
              Part.Image(
                decodeDataUrl(
                  part.obj("image_url")?.string("url") ?: part.string("image_url").orEmpty()
                )
              )
            "input_audio" ->
              Part.Audio(decodeBase64(part.obj("input_audio")?.string("data").orEmpty()))
            else -> bad("Unsupported content part `$type`.")
          }
        }
      else -> bad("`content` must be a string or an array.")
    }

  /** The phone never fetches addresses that a client names, so images have to be inline. */
  private fun decodeDataUrl(url: String): ByteArray {
    val comma = url.indexOf(',')
    if (!url.startsWith("data:") || comma < 0 || !url.substring(0, comma).endsWith(";base64")) {
      bad("Images must be sent as a base64 `data:` URL. This server doesn't download images.")
    }
    return decodeBase64(url.substring(comma + 1))
  }

  private fun decodeBase64(data: String): ByteArray =
    try {
      java.util.Base64.getMimeDecoder().decode(data).also { if (it.isEmpty()) bad("Empty data.") }
    } catch (_: IllegalArgumentException) {
      bad("Invalid base64 data.")
    }

  private fun parseTools(array: JsonArray?): List<ApiTool> =
    array.orEmptyList().map { element ->
      val function =
        (element as? JsonObject)?.takeIf { it.string("type") ?: "function" == "function" }
          ?.obj("function") ?: bad("Only tools of the type `function` are supported.")
      val name = function.string("name") ?: bad("A tool needs a name.")
      val schema =
        JsonObject().apply {
          addProperty("name", name)
          addProperty("description", function.string("description").orEmpty())
          add(
            "parameters",
            function.obj("parameters")
              ?: JsonObject().apply {
                addProperty("type", "object")
                add("properties", JsonObject())
              },
          )
        }
      ApiTool(name, schema)
    }

  private fun parseResponseFormat(format: JsonObject?): String? =
    when (val type = format?.string("type")) {
      null,
      "text" -> null
      "json_object" -> """{"type":"object"}"""
      "json_schema" ->
        format.obj("json_schema")?.obj("schema")?.toString()
          ?: bad("`response_format.json_schema.schema` is required.")
      else -> bad("Unsupported `response_format` type `$type`.")
    }

  private fun parseStop(stop: JsonElement?): List<String> {
    val all =
      when {
        stop == null -> emptyList()
        stop.isJsonPrimitive -> listOf(stop.asString)
        stop.isJsonArray && stop.asJsonArray.all { it.isJsonPrimitive } ->
          stop.asJsonArray.map { it.asString }
        else -> bad("`stop` must be a string or an array of strings.")
      }
    return all.filter { it.isNotEmpty() }
  }

  private fun inRange(name: String, value: Double, min: Double, max: Double) {
    if (value < min || value > max) bad("`$name` must be between $min and $max.")
  }

  private fun bad(message: String): Nothing = throw ApiException(400, message)

  private fun JsonArray?.orEmptyList(): List<JsonElement> = this?.toList() ?: emptyList()

  private fun JsonObject.present(key: String): JsonElement? = get(key)?.takeUnless { it.isJsonNull }

  private fun JsonObject.string(key: String): String? =
    present(key)?.let {
      if (!it.isJsonPrimitive) bad("`$key` must be a string.")
      it.asString
    }

  private fun JsonObject.obj(key: String): JsonObject? = present(key) as? JsonObject

  private fun JsonObject.array(key: String): JsonArray? =
    present(key)?.let { it as? JsonArray ?: bad("`$key` must be an array.") }

  private fun number(key: String, element: JsonElement): JsonPrimitive =
    (element as? JsonPrimitive)?.takeIf { it.isNumber } ?: bad("`$key` must be a number.")

  private fun JsonObject.double(key: String): Double? =
    present(key)?.let { number(key, it).asDouble }

  private fun JsonObject.int(key: String): Int? =
    present(key)?.let {
      val value = number(key, it).asDouble
      if (value != Math.rint(value)) bad("`$key` must be a whole number.")
      value.toInt()
    }

  private fun JsonObject.bool(key: String): Boolean? =
    present(key)?.let {
      if (!it.isJsonPrimitive || !it.asJsonPrimitive.isBoolean) bad("`$key` must be true or false.")
      it.asBoolean
    }
}

object Json {
  fun parseObject(text: String): JsonObject? =
    try {
      com.google.gson.JsonParser.parseString(text) as? JsonObject
    } catch (_: com.google.gson.JsonParseException) {
      null
    }

  /** Converts JSON to plain Kotlin values, keeping whole numbers whole. */
  fun toValue(element: JsonElement?): Any? =
    when {
      element == null || element.isJsonNull -> null
      element.isJsonObject -> element.asJsonObject.entrySet().associate { it.key to toValue(it.value) }
      element.isJsonArray -> element.asJsonArray.map { toValue(it) }
      element.asJsonPrimitive.isBoolean -> element.asBoolean
      element.asJsonPrimitive.isNumber -> wholeOrDouble(element.asDouble)
      else -> element.asString
    }

  fun fromValue(value: Any?): JsonElement =
    when (value) {
      null -> JsonNull.INSTANCE
      is JsonElement -> value
      is Map<*, *> ->
        JsonObject().apply { for ((key, item) in value) add(key.toString(), fromValue(item)) }
      is Iterable<*> -> JsonArray().apply { for (item in value) add(fromValue(item)) }
      is Boolean -> JsonPrimitive(value)
      is Double,
      is Float ->
        JsonPrimitive(wholeOrDouble((value as Number).toDouble()))
      is Number -> JsonPrimitive(value)
      else -> JsonPrimitive(value.toString())
    }

  private fun wholeOrDouble(number: Double): Number =
    if (number == Math.rint(number) && Math.abs(number) < 9e15) number.toLong() else number
}

/**
 * Cuts a streamed reply at the first of [stops]. Text that could be the start of a stop sequence
 * is held back until that is known.
 */
class StopFilter(private val stops: List<String>) {
  private val held = StringBuilder()
  var stopped = false
    private set

  /** Returns the text that is safe to send now. */
  fun add(text: String): String {
    if (stopped) return ""
    if (stops.isEmpty()) return text
    held.append(text)
    val cut = stops.map { held.indexOf(it) }.filter { it >= 0 }.minOrNull()
    if (cut != null) {
      stopped = true
      return held.substring(0, cut)
    }
    var keep = 0
    for (stop in stops) {
      for (length in minOf(stop.length - 1, held.length) downTo keep + 1) {
        if (held.endsWith(stop.substring(0, length))) {
          keep = length
          break
        }
      }
    }
    val ready = held.substring(0, held.length - keep)
    held.delete(0, held.length - keep)
    return ready
  }

  /** Returns what is still held back once the reply is complete. */
  fun finish(): String = if (stopped) "" else held.toString().also { held.clear() }
}
