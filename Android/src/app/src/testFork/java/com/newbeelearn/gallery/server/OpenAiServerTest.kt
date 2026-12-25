package com.newbeelearn.gallery.server

import com.google.gson.JsonObject
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeBackend(var reply: List<Delta> = listOf(Delta.Text("Hel"), Delta.Text("lo"))) :
  ModelBackend {
  val requests = CopyOnWriteArrayList<ChatRequest>()
  var error: ApiException? = null
  var failAfter: ApiException? = null
  var served = listOf(ServedModel("gemma", vision = true))
  var delivered = 0
  val finished = CountDownLatch(1)

  override fun models() = served

  override fun generate(request: ChatRequest, onDelta: (Delta) -> Boolean): Completion {
    requests += request
    error?.let { throw it }
    delivered = 0
    for (delta in reply) {
      delivered++
      if (!onDelta(delta)) break
    }
    finished.countDown()
    failAfter?.let { throw it }
    return Completion("gemma", promptTokens = 3, completionTokens = 2)
  }
}

class OpenAiServerTest {
  private class Reply(val status: Int, val head: String, val body: String) {
    val json: JsonObject
      get() = Json.parseObject(body)!!

    val events: List<String>
      get() = body.split("\n\n").filter { it.startsWith("data: ") }.map { it.removePrefix("data: ") }
  }

  private val backend = FakeBackend()
  private var server: OpenAiServer? = null
  private var port = 0

  private fun start(key: String? = null) {
    val created = OpenAiServer(InetAddress.getByName("127.0.0.1"), 0, key, backend)
    port = created.start()
    server = created
  }

  @After fun tearDown() = server?.stop() ?: Unit

  private fun raw(text: String): Reply =
    Socket("127.0.0.1", port).use { socket ->
      socket.soTimeout = 10_000
      socket.getOutputStream().apply {
        write(text.toByteArray())
        flush()
      }
      val all = String(socket.getInputStream().readBytes(), Charsets.UTF_8)
      val head = all.substringBefore("\r\n\r\n")
      var body = all.substringAfter("\r\n\r\n")
      if ("Transfer-Encoding: chunked" in head) {
        val out = StringBuilder()
        var rest = body
        while (true) {
          val size = rest.substringBefore("\r\n").toInt(16)
          if (size == 0) break
          val bytes = rest.substringAfter("\r\n").toByteArray()
          out.append(String(bytes, 0, size))
          rest = String(bytes, size + 2, bytes.size - size - 2)
        }
        body = out.toString()
      }
      Reply(head.substringAfter(' ').substringBefore(' ').toInt(), head, body)
    }

  private fun get(path: String, vararg headers: String) =
    raw("GET $path HTTP/1.1\r\n" + (listOf("Host: localhost:1") + headers).joinToString("") { "$it\r\n" } + "\r\n")

  private fun post(body: String, vararg headers: String) =
    raw(
      "POST /v1/chat/completions HTTP/1.1\r\nHost: 127.0.0.1\r\n" +
        headers.joinToString("") { "$it\r\n" } +
        "Content-Length: ${body.toByteArray().size}\r\n\r\n$body"
    )

  private fun user(extra: String = "") =
    """{"model":"gemma","messages":[{"role":"user","content":"Hi"}]$extra}"""

  @Test
  fun listsModels() {
    start()
    val data = get("/v1/models").json.getAsJsonArray("data")
    assertEquals("gemma", data[0].asJsonObject.get("id").asString)
    assertEquals(200, get("/v1/models/gemma").status)
    assertEquals(404, get("/v1/models/other").status)
  }

  @Test
  fun answersWhole() {
    start()
    val json = post(user()).json
    val choice = json.getAsJsonArray("choices")[0].asJsonObject
    assertEquals("Hello", choice.getAsJsonObject("message").get("content").asString)
    assertEquals("stop", choice.get("finish_reason").asString)
    assertEquals(5, json.getAsJsonObject("usage").get("total_tokens").asInt)
  }

  @Test
  fun streams() {
    start()
    val reply = post(user(""","stream":true,"stream_options":{"include_usage":true}"""))
    assertTrue("text/event-stream" in reply.head)
    assertEquals("[DONE]", reply.events.last())
    val chunks = reply.events.dropLast(1).map { Json.parseObject(it)!! }
    assertEquals(5, chunks.last().getAsJsonObject("usage").get("total_tokens").asInt)
    val choices = chunks.dropLast(1).map { it.getAsJsonArray("choices")[0].asJsonObject }
    assertEquals("Hello", choices.joinToString("") { it.getAsJsonObject("delta").get("content")?.asString.orEmpty() })
    assertEquals("stop", choices.last().get("finish_reason").asString)
    assertTrue(choices.dropLast(1).all { it.get("finish_reason").isJsonNull })
  }

  @Test
  fun streamsNonAsciiText() {
    start()
    backend.reply = listOf(Delta.Text("नमस्ते "), Delta.Text("🌍"))
    assertTrue("नमस्ते" in post(user(""","stream":true""")).body)
  }

  @Test
  fun returnsToolCallsAndReadsResults() {
    start()
    backend.reply = listOf(Delta.ToolCalls(listOf(ApiToolCall("weather", Json.parseObject("""{"city":"Pune"}""")!!))))
    val tools = ""","tools":[{"type":"function","function":{"name":"weather","parameters":{"type":"object"}}}]"""
    val choice = post(user(tools)).json.getAsJsonArray("choices")[0].asJsonObject
    assertEquals("tool_calls", choice.get("finish_reason").asString)
    val message = choice.getAsJsonObject("message")
    assertTrue(message.get("content").isJsonNull)
    val call = message.getAsJsonArray("tool_calls")[0].asJsonObject
    assertEquals("""{"city":"Pune"}""", call.getAsJsonObject("function").get("arguments").asString)
    assertEquals("weather", backend.requests.last().tools.single().name)

    val streamed = post(user("$tools,\"stream\":true")).events
    val delta = Json.parseObject(streamed[1])!!.getAsJsonArray("choices")[0].asJsonObject.getAsJsonObject("delta")
    assertEquals(0, delta.getAsJsonArray("tool_calls")[0].asJsonObject.get("index").asInt)

    val id = call.get("id").asString
    post(
      """{"messages":[{"role":"user","content":"Hi"},$message,
        {"role":"tool","tool_call_id":"$id","content":"31C"}]}"""
    )
    val sent = backend.requests.last().messages
    assertEquals("weather", sent.last().toolName)
    assertEquals("Pune", sent[1].toolCalls.single().arguments.get("city").asString)
  }

  @Test
  fun cutsAtStopSequence() {
    start()
    backend.reply = listOf(Delta.Text("one E"), Delta.Text("N"), Delta.Text("D two"), Delta.Text("x"))
    val choice = post(user(""","stop":["END"]""")).json.getAsJsonArray("choices")[0].asJsonObject
    assertEquals("one ", choice.getAsJsonObject("message").get("content").asString)
    assertEquals(3, backend.delivered)
  }

  @Test
  fun stopFilterReleasesFalseStarts() {
    val filter = StopFilter(listOf("END", "\n\n"))
    val out = listOf("a E", "Nd\n", "b E").joinToString("") { filter.add(it) } + filter.finish()
    assertEquals("a ENd\nb E", out)
    assertFalse(filter.stopped)
  }

  @Test
  fun readsImagesAndOptions() {
    start()
    post(
      """{"messages":[{"role":"system","content":"Be brief"},{"role":"user","content":[
        {"type":"text","text":"What?"},
        {"type":"image_url","image_url":{"url":"data:image/png;base64,AQID"}}]}],
        "temperature":0.5,"max_tokens":9,"reasoning_effort":"low",
        "response_format":{"type":"json_schema","json_schema":{"schema":{"type":"object"}}}}"""
    )
    val request = backend.requests.last()
    assertNull(request.model)
    assertEquals(3, (request.messages[1].parts[1] as Part.Image).bytes.size)
    assertEquals(9, request.maxTokens)
    assertTrue(request.thinking)
    assertEquals("""{"type":"object"}""", request.jsonSchema)
  }

  @Test
  fun rejectsBadRequests() {
    start()
    assertEquals(400, post("nope").status)
    assertEquals(400, post("""{"messages":[]}""").status)
    assertEquals(400, post("""{"messages":"hi"}""").status)
    assertEquals(400, post("""{"messages":[{"role":"assistant","content":"x"}]}""").status)
    assertEquals(400, post(user(""","temperature":"hot"""")).status)
    assertEquals(
      400,
      post("""{"messages":[{"role":"user","content":[{"type":"image_url","image_url":{"url":"http://10.0.0.1/a.png"}}]}]}""").status,
    )
    assertEquals(404, post(user().replace("gemma", "gpt-4")).status)
    assertEquals(404, get("/v2").status)
    assertEquals(405, get("/v1/chat/completions").status)
    assertEquals(400, raw("garbage\r\n\r\n").status)
    assertEquals(413, raw("POST / HTTP/1.1\r\nContent-Length: 99999999999\r\n\r\n").status)
    assertTrue(backend.requests.isEmpty())
  }

  @Test
  fun checksKey() {
    start(key = "secret")
    assertEquals(401, get("/v1/models").status)
    assertEquals(401, get("/v1/models", "Authorization: Bearer wrong").status)
    assertEquals(200, get("/v1/models", "Authorization: Bearer secret").status)
    assertEquals(200, get("/health").status)
    assertEquals(200, raw("OPTIONS /v1/models HTTP/1.1\r\nHost: x\r\n\r\n").status)
  }

  @Test
  fun keepsWebPagesOutWithoutKey() {
    start()
    assertEquals(403, get("/v1/models", "Origin: https://evil.example").status)
    assertEquals(403, get("/v1/models", "Origin: null").status)
    assertEquals(200, get("/v1/models", "Origin: http://localhost:3000").status)
    assertEquals(403, raw("GET /v1/models HTTP/1.1\r\nHost: evil.example\r\n\r\n").status)
    assertEquals(200, raw("GET /v1/models HTTP/1.1\r\nHost: [::1]:8080\r\n\r\n").status)
  }

  @Test(expected = IllegalArgumentException::class)
  fun networkAccessNeedsKey() {
    OpenAiServer(InetAddress.getByName("0.0.0.0"), 0, null, backend)
  }

  @Test
  fun reportsBackendErrors() {
    start()
    backend.error = ApiException(503, "busy", "server_error")
    assertEquals(503, post(user()).status)
    assertEquals(503, post(user(""","stream":true""")).status)
    backend.error = null
    backend.failAfter = ApiException(500, "engine broke", "server_error")
    val events = post(user(""","stream":true""")).events
    assertTrue("engine broke" in events.last())
  }

  @Test
  fun readsChunkedBodies() {
    start()
    val body = user()
    val split = 10
    val chunks =
      listOf(body.take(split), body.drop(split)).joinToString("") { "${it.length.toString(16)}\r\n$it\r\n" }
    val reply =
      raw("POST /v1/chat/completions HTTP/1.1\r\nHost: localhost\r\nTransfer-Encoding: chunked\r\n\r\n${chunks}0\r\n\r\n")
    assertEquals(200, reply.status)
  }

  @Test
  fun stopsWhenClientLeaves() {
    start()
    backend.reply = List(5000) { Delta.Text("word ") }
    val body = user(""","stream":true""")
    Socket("127.0.0.1", port).use {
      it.setSoLinger(true, 0)
      it.getOutputStream().write(
        "POST /v1/chat/completions HTTP/1.1\r\nHost: localhost\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray()
      )
      it.getInputStream().read()
    }
    assertTrue(backend.finished.await(10, TimeUnit.SECONDS))
    assertTrue(backend.delivered < 5000)
  }
}
