package com.newbeelearn.gallery.server

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class HttpRequest(
  val method: String,
  val path: String,
  /** Names are lower case. */
  val headers: Map<String, String>,
  val body: ByteArray,
  val remoteAddress: String,
)

private class BadRequest(val status: Int, message: String) : IOException(message)

/** One request and its response. Exactly one of [respond] or [startEventStream] is called. */
class HttpExchange
internal constructor(
  val request: HttpRequest,
  private val socket: Socket,
  private val input: InputStream,
  private val output: OutputStream,
) {
  var status: Int = 0
    private set

  private val extraHeaders = linkedMapOf<String, String>()

  /** When the write in progress began, or 0. See [HttpServer]'s watchdog. */
  @Volatile internal var writingSince = 0L

  private inline fun timedWrite(write: () -> Unit) {
    writingSince = System.nanoTime()
    try {
      write()
    } finally {
      writingSince = 0L
    }
  }

  fun setHeader(name: String, value: String) {
    extraHeaders[name] = value
  }

  fun respond(status: Int, body: String, contentType: String = "application/json; charset=utf-8") {
    val bytes = body.toByteArray()
    timedWrite {
      writeHead(status, contentType, "Content-Length: ${bytes.size}")
      output.write(bytes)
      output.flush()
    }
  }

  /** Starts a server-sent event stream; send with [sendEvent], then call [endStream]. */
  fun startEventStream() {
    extraHeaders["Cache-Control"] = "no-cache"
    writeHead(200, "text/event-stream; charset=utf-8", "Transfer-Encoding: chunked")
    output.flush()
  }

  /** @throws IOException when the client is gone. */
  fun sendEvent(data: String) {
    val bytes = "data: $data\n\n".toByteArray()
    timedWrite {
      output.write("${Integer.toHexString(bytes.size)}\r\n".toByteArray())
      output.write(bytes)
      output.write("\r\n".toByteArray())
      output.flush()
    }
  }

  fun endStream() {
    output.write("0\r\n\r\n".toByteArray())
    output.flush()
  }

  /** Whether the client closed the connection. The request was read in full, so no data is due. */
  fun isClientGone(): Boolean =
    try {
      socket.soTimeout = 1
      input.read() == -1
    } catch (_: SocketTimeoutException) {
      false
    } catch (_: IOException) {
      true
    }

  private fun writeHead(status: Int, contentType: String, lengthHeader: String) {
    check(this.status == 0) { "A response was already started." }
    this.status = status
    val head = StringBuilder("HTTP/1.1 $status ${reason(status)}\r\n")
    head.append("Content-Type: $contentType\r\n$lengthHeader\r\nConnection: close\r\n")
    for ((name, value) in extraHeaders) head.append("$name: $value\r\n")
    output.write(head.append("\r\n").toString().toByteArray(Charsets.ISO_8859_1))
  }

  private fun reason(status: Int) =
    when (status) {
      200 -> "OK"
      204 -> "No Content"
      400 -> "Bad Request"
      401 -> "Unauthorized"
      403 -> "Forbidden"
      404 -> "Not Found"
      405 -> "Method Not Allowed"
      413 -> "Content Too Large"
      503 -> "Service Unavailable"
      else -> if (status < 500) "Error" else "Internal Server Error"
    }
}

/** A small HTTP/1.1 server: one request per connection, each handled on its own thread. */
class HttpServer(
  private val address: InetAddress,
  private val port: Int,
  private val maxBodyBytes: Int = 64 * 1024 * 1024,
  private val handler: (HttpExchange) -> Unit,
) {
  @Volatile private var serverSocket: ServerSocket? = null
  private val connections: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
  private val exchanges = ConcurrentHashMap<Socket, HttpExchange>()
  private val workers =
    ThreadPoolExecutor(0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, SynchronousQueue()) { task ->
      Thread(task, "api-worker").apply { isDaemon = true }
    }

  /** Binds the port and returns it. @throws IOException when the port can't be used. */
  fun start(): Int {
    val socket = ServerSocket()
    socket.reuseAddress = true
    try {
      socket.bind(java.net.InetSocketAddress(address, port), 50)
    } catch (e: IOException) {
      socket.close()
      throw e
    }
    serverSocket = socket
    Thread({ acceptLoop(socket) }, "api-accept").apply { isDaemon = true }.start()
    Thread({ watchWrites(socket) }, "api-watchdog").apply { isDaemon = true }.start()
    return socket.localPort
  }

  fun stop() {
    serverSocket?.close()
    serverSocket = null
    for (connection in connections) runCatching { connection.close() }
    workers.shutdownNow()
  }

  /**
   * Drops clients that stopped reading. Java sockets have no write timeout, and a blocked write
   * would keep the model busy for everyone else.
   */
  private fun watchWrites(server: ServerSocket) {
    while (!server.isClosed) {
      Thread.sleep(2000)
      for ((socket, exchange) in exchanges) {
        val since = exchange.writingSince
        if (since != 0L && System.nanoTime() - since > WRITE_TIMEOUT_NANOS) {
          runCatching { socket.close() }
        }
      }
    }
  }

  private fun acceptLoop(server: ServerSocket) {
    while (!server.isClosed) {
      val socket =
        try {
          server.accept()
        } catch (_: SocketException) {
          return
        } catch (_: IOException) {
          continue
        }
      connections.add(socket)
      try {
        workers.execute { serve(socket) }
      } catch (_: RejectedExecutionException) {
        connections.remove(socket)
        runCatching { socket.close() }
      }
    }
  }

  private fun serve(socket: Socket) {
    try {
      socket.use {
        socket.soTimeout = READ_TIMEOUT_MS
        socket.tcpNoDelay = true
        val input = BufferedInputStream(socket.getInputStream())
        val output = socket.getOutputStream().buffered()
        val request =
          try {
            readRequest(input, output, socket)
          } catch (e: BadRequest) {
            HttpExchange(EMPTY_REQUEST, socket, input, output)
              .respond(e.status, ApiErrors.json(e.message ?: "Bad request", "invalid_request_error"))
            return
          } ?: return
        val exchange = HttpExchange(request, socket, input, output)
        exchanges[socket] = exchange
        try {
          handler(exchange)
        } catch (e: IOException) {
          throw e
        } catch (e: Exception) {
          if (exchange.status == 0) {
            exchange.respond(500, ApiErrors.json(e.message ?: "Internal error", "server_error"))
          }
        }
      }
    } catch (_: IOException) {
      // The client went away.
    } finally {
      exchanges.remove(socket)
      connections.remove(socket)
    }
  }

  private fun readRequest(input: InputStream, output: OutputStream, socket: Socket): HttpRequest? {
    val budget = intArrayOf(MAX_HEADER_BYTES)
    val requestLine = readLine(input, budget) ?: return null
    val parts = requestLine.split(' ')
    if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) throw BadRequest(400, "Not HTTP/1.1")
    val headers = mutableMapOf<String, String>()
    while (true) {
      val line = readLine(input, budget) ?: throw BadRequest(400, "Incomplete headers")
      if (line.isEmpty()) break
      val colon = line.indexOf(':')
      if (colon <= 0) throw BadRequest(400, "Malformed header")
      headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
    }
    if (headers["expect"].equals("100-continue", ignoreCase = true)) {
      output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
      output.flush()
    }
    val transferEncoding = headers["transfer-encoding"]
    val body =
      when {
        transferEncoding.equals("chunked", ignoreCase = true) -> readChunked(input)
        transferEncoding != null -> throw BadRequest(400, "Unsupported transfer encoding")
        else -> {
          val length = headers["content-length"] ?: "0"
          val size = length.toLongOrNull()?.takeIf { it >= 0 }
            ?: throw BadRequest(400, "Invalid Content-Length")
          readExactly(input, checkedSize(size))
        }
      }
    return HttpRequest(
      method = parts[0].uppercase(),
      path = parts[1].substringBefore('?'),
      headers = headers,
      body = body,
      remoteAddress = socket.inetAddress?.hostAddress.orEmpty(),
    )
  }

  private fun checkedSize(size: Long): Int {
    if (size > maxBodyBytes) throw BadRequest(413, "The request is too large.")
    return size.toInt()
  }

  private fun readChunked(input: InputStream): ByteArray {
    val body = ByteArrayOutputStream()
    while (true) {
      val line = readLine(input, intArrayOf(1024)) ?: throw BadRequest(400, "Incomplete body")
      val size =
        line.substringBefore(';').trim().toLongOrNull(16)?.takeIf { it >= 0 }
          ?: throw BadRequest(400, "Invalid chunk")
      if (size == 0L) break
      checkedSize(body.size() + size)
      body.write(readExactly(input, size.toInt()))
      readLine(input, intArrayOf(16))
    }
    while (!readLine(input, intArrayOf(MAX_HEADER_BYTES)).isNullOrEmpty()) {
      // Skip trailers.
    }
    return body.toByteArray()
  }

  private fun readExactly(input: InputStream, size: Int): ByteArray {
    val bytes = ByteArray(size)
    var offset = 0
    while (offset < size) {
      val count = input.read(bytes, offset, size - offset)
      if (count < 0) throw BadRequest(400, "Incomplete body")
      offset += count
    }
    return bytes
  }

  /** Reads up to the next line end, or returns null at the end of the stream. */
  private fun readLine(input: InputStream, budget: IntArray): String? {
    val line = ByteArrayOutputStream()
    while (true) {
      val byte = input.read()
      if (byte == -1) return if (line.size() == 0) null else line.toString("ISO-8859-1")
      if (--budget[0] < 0) throw BadRequest(400, "The headers are too large.")
      if (byte == '\n'.code) return line.toString("ISO-8859-1").removeSuffix("\r")
      line.write(byte)
    }
  }

  private companion object {
    const val MAX_CONNECTIONS = 32
    const val MAX_HEADER_BYTES = 32 * 1024
    const val READ_TIMEOUT_MS = 30_000
    const val WRITE_TIMEOUT_NANOS = 30_000_000_000L
    val EMPTY_REQUEST = HttpRequest("", "", emptyMap(), ByteArray(0), "")
  }
}
