package com.newbeelearn.gallery.server

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import java.util.UUID

data class RequestLog(
  val timeMs: Long,
  val client: String,
  val line: String,
  val status: Int,
  val durationMs: Long,
)

/**
 * The OpenAI-compatible API: `/v1/models` and `/v1/chat/completions`.
 *
 * @param apiKey the key every request must carry, or null to accept requests from this phone
 *   without one. Then web pages are kept out by checking the `Host` and `Origin` headers, as any
 *   page open in the phone's browser could reach the server otherwise.
 */
class OpenAiServer(
  address: InetAddress,
  port: Int,
  private val apiKey: String?,
  private val backend: ModelBackend,
  private val onRequest: (RequestLog) -> Unit = {},
) {
  init {
    require(apiKey != null || address.isLoopbackAddress) { "Network access needs an API key." }
    require(apiKey == null || apiKey.isNotBlank()) { "The API key must not be blank." }
  }

  private val http = HttpServer(address, port, handler = ::handle)

  fun start(): Int = http.start()

  fun stop() = http.stop()

  private fun handle(exchange: HttpExchange) {
    val start = System.currentTimeMillis()
    val request = exchange.request
    try {
      try {
        route(exchange)
      } catch (e: ApiException) {
        if (exchange.status == 0) {
          exchange.respond(e.status, ApiErrors.json(e.message.orEmpty(), e.type, e.code))
        }
      }
    } finally {
      onRequest(
        RequestLog(
          timeMs = start,
          client = request.remoteAddress,
          line = "${request.method} ${request.path}",
          status = exchange.status,
          durationMs = System.currentTimeMillis() - start,
        )
      )
    }
  }

  private fun route(exchange: HttpExchange) {
    val request = exchange.request
    if (apiKey != null) {
      // The key protects the server, so web apps may call it with the key.
      exchange.setHeader("Access-Control-Allow-Origin", "*")
      if (request.method == "OPTIONS") {
        exchange.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        exchange.setHeader("Access-Control-Allow-Headers", "*, Authorization, Content-Type")
        exchange.respond(200, "")
        return
      }
    } else {
      checkLocalCaller(request)
    }

    val path = request.path.trimEnd('/')
    if (path == "" || path == "/health") {
      expectMethod(request, "GET")
      exchange.respond(200, """{"status":"ok"}""")
      return
    }
    checkKey(request)
    when {
      path == "/v1/models" -> {
        expectMethod(request, "GET")
        val list = JsonArray().apply { for (model in backend.models()) add(modelJson(model)) }
        exchange.respond(
          200,
          JsonObject().apply {
            addProperty("object", "list")
            add("data", list)
          }.toString(),
        )
      }
      path.startsWith("/v1/models/") -> {
        expectMethod(request, "GET")
        val id = java.net.URLDecoder.decode(path.removePrefix("/v1/models/"), "UTF-8")
        val model = backend.models().firstOrNull { it.id == id } ?: throw modelNotFound(id)
        exchange.respond(200, modelJson(model).toString())
      }
      path == "/v1/chat/completions" -> {
        expectMethod(request, "POST")
        val body =
          Json.parseObject(String(request.body, Charsets.UTF_8))
            ?: throw ApiException(400, "The body must be a JSON object.")
        complete(exchange, ChatRequestParser.parse(body))
      }
      else ->
        throw ApiException(404, "Unknown address ${request.method} ${request.path}", code = "not_found")
    }
  }

  private fun checkLocalCaller(request: HttpRequest) {
    val host = request.headers["host"].orEmpty()
    val origin = request.headers["origin"]
    if (!isLocalHost(host) || (origin != null && !isLocalOrigin(origin))) {
      throw ApiException(403, "Only apps on this phone may use the server without an API key.")
    }
  }

  private fun isLocalHost(hostAndPort: String): Boolean {
    val host = if (hostAndPort.startsWith("[")) hostAndPort.substringBefore(']') + "]"
      else hostAndPort.substringBefore(':')
    return host.lowercase() in LOCAL_HOSTS
  }

  private fun isLocalOrigin(origin: String): Boolean =
    try {
      URI(origin).host?.lowercase() in LOCAL_HOSTS
    } catch (_: java.net.URISyntaxException) {
      false
    }

  private fun checkKey(request: HttpRequest) {
    val expected = apiKey ?: return
    val header = request.headers["authorization"].orEmpty()
    val given = if (header.startsWith("Bearer ", ignoreCase = true)) header.substring(7).trim() else ""
    if (!MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())) {
      throw ApiException(401, "Missing or wrong API key.", code = "invalid_api_key")
    }
  }

  private fun expectMethod(request: HttpRequest, method: String) {
    if (request.method != method) throw ApiException(405, "Use $method for ${request.path}.")
  }

  private fun modelJson(model: ServedModel) =
    JsonObject().apply {
      addProperty("id", model.id)
      addProperty("object", "model")
      addProperty("created", 0)
      addProperty("owned_by", "on-device")
      add(
        "capabilities",
        JsonObject().apply {
          addProperty("vision", model.vision)
          addProperty("audio", model.audio)
        },
      )
    }

  private fun complete(exchange: HttpExchange, request: ChatRequest) {
    val wanted = request.model
    val models = backend.models()
    if (models.isEmpty()) {
      throw ApiException(503, "No model is downloaded yet.", "server_error", "no_model")
    }
    // Clients that insist on a model name can use "default".
    val known = wanted.isNullOrEmpty() || wanted == "default" || models.any { it.id == wanted }
    if (!known) throw modelNotFound(wanted!!)
    val resolved = if (wanted == "default") request.copy(model = null) else request
    if (request.stream) stream(exchange, resolved) else respondWhole(exchange, resolved)
  }

  private fun respondWhole(exchange: HttpExchange, request: ChatRequest) {
    val stopFilter = StopFilter(request.stop)
    val text = StringBuilder()
    val thinking = StringBuilder()
    val calls = mutableListOf<ApiToolCall>()
    var lastCheck = System.currentTimeMillis()
    var gone = false
    val completion =
      backend.generate(request) { delta ->
        when (delta) {
          is Delta.Text -> text.append(stopFilter.add(delta.text))
          is Delta.Thinking -> thinking.append(delta.text)
          is Delta.ToolCalls -> calls += delta.calls
        }
        val now = System.currentTimeMillis()
        if (now - lastCheck > 1000) {
          lastCheck = now
          gone = exchange.isClientGone()
        }
        !gone && !stopFilter.stopped
      }
    if (gone) throw IOException("The client is gone.")
    text.append(stopFilter.finish())

    val message =
      JsonObject().apply {
        addProperty("role", "assistant")
        if (text.isEmpty() && calls.isNotEmpty()) add("content", JsonNull.INSTANCE)
        else addProperty("content", text.toString())
        if (thinking.isNotEmpty()) addProperty("reasoning_content", thinking.toString())
        if (calls.isNotEmpty()) add("tool_calls", toolCallsJson(calls, 0, withIndex = false))
      }
    val body =
      envelope(newId(), "chat.completion", completion.model).apply {
        add(
          "choices",
          JsonArray().apply {
            add(
              JsonObject().apply {
                addProperty("index", 0)
                add("message", message)
                add("logprobs", JsonNull.INSTANCE)
                addProperty("finish_reason", finishReason(completion, calls.isNotEmpty(), stopFilter))
              }
            )
          },
        )
        add("usage", usageJson(completion))
      }
    exchange.respond(200, body.toString())
  }

  private fun stream(exchange: HttpExchange, request: ChatRequest) {
    val id = newId()
    // Best guess for the first chunks; the completion says which model really answered.
    val model = request.model ?: backend.models().first().id
    val stopFilter = StopFilter(request.stop)
    var callCount = 0

    fun chunk(delta: JsonObject, finish: String? = null): String =
      envelope(id, "chat.completion.chunk", model)
        .apply {
          add(
            "choices",
            JsonArray().apply {
              add(
                JsonObject().apply {
                  addProperty("index", 0)
                  add("delta", delta)
                  add("logprobs", JsonNull.INSTANCE)
                  addProperty("finish_reason", finish)
                }
              )
            },
          )
        }
        .toString()

    // The stream starts with the first piece, so that errors before it get a proper status code.
    fun send(delta: JsonObject) {
      if (exchange.status == 0) {
        exchange.startEventStream()
        exchange.sendEvent(
          chunk(
            JsonObject().apply {
              addProperty("role", "assistant")
              addProperty("content", "")
            }
          )
        )
      }
      exchange.sendEvent(chunk(delta))
    }

    fun sendText(text: String) {
      if (text.isNotEmpty()) send(JsonObject().apply { addProperty("content", text) })
    }

    var clientError: IOException? = null
    val completion =
      try {
        backend.generate(request) { delta ->
          try {
            when (delta) {
              is Delta.Text -> sendText(stopFilter.add(delta.text))
              is Delta.Thinking ->
                send(JsonObject().apply { addProperty("reasoning_content", delta.text) })
              is Delta.ToolCalls -> {
                send(
                  JsonObject().apply {
                    add("tool_calls", toolCallsJson(delta.calls, callCount, withIndex = true))
                  }
                )
                callCount += delta.calls.size
              }
            }
            !stopFilter.stopped
          } catch (e: IOException) {
            clientError = e
            false
          }
        }
      } catch (e: ApiException) {
        if (exchange.status == 0) throw e
        // The status is already sent, so the error travels in the stream.
        exchange.sendEvent(ApiErrors.json(e.message.orEmpty(), e.type, e.code))
        exchange.endStream()
        return
      }
    clientError?.let { throw it }

    sendText(stopFilter.finish())
    if (exchange.status == 0) send(JsonObject())
    exchange.sendEvent(chunk(JsonObject(), finishReason(completion, callCount > 0, stopFilter)))
    if (request.includeUsage) {
      exchange.sendEvent(
        envelope(id, "chat.completion.chunk", model)
          .apply {
            add("choices", JsonArray())
            add("usage", usageJson(completion))
          }
          .toString()
      )
    }
    exchange.sendEvent("[DONE]")
    exchange.endStream()
  }

  private fun finishReason(completion: Completion, hasCalls: Boolean, stop: StopFilter) =
    when {
      hasCalls -> "tool_calls"
      stop.stopped -> "stop"
      completion.hitLimit -> "length"
      else -> "stop"
    }

  private fun toolCallsJson(calls: List<ApiToolCall>, firstIndex: Int, withIndex: Boolean) =
    JsonArray().apply {
      calls.forEachIndexed { offset, call ->
        add(
          JsonObject().apply {
            if (withIndex) addProperty("index", firstIndex + offset)
            addProperty("id", "call_" + UUID.randomUUID().toString().replace("-", "").take(24))
            addProperty("type", "function")
            add(
              "function",
              JsonObject().apply {
                addProperty("name", call.name)
                addProperty("arguments", call.arguments.toString())
              },
            )
          }
        )
      }
    }

  private fun envelope(id: String, kind: String, model: String) =
    JsonObject().apply {
      addProperty("id", id)
      addProperty("object", kind)
      addProperty("created", System.currentTimeMillis() / 1000)
      addProperty("model", model)
    }

  private fun usageJson(completion: Completion) =
    JsonObject().apply {
      addProperty("prompt_tokens", completion.promptTokens)
      addProperty("completion_tokens", completion.completionTokens)
      addProperty("total_tokens", completion.promptTokens + completion.completionTokens)
    }

  private fun modelNotFound(id: String) =
    ApiException(404, "The model `$id` is not on this phone.", code = "model_not_found")

  private fun newId() = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "")

  private companion object {
    val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "[::1]")
  }
}
