package com.stefanbratanov.sofiasupermarketsapi

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.URL

/** A local HTTP server for tests of code that fetches pages, so they run without the internet. */
class TestHttpServer : AutoCloseable {

  class Response(
    val body: String,
    val status: Int = 200,
    val contentType: String = "text/html; charset=utf-8",
    val bytes: ByteArray = body.toByteArray(),
  )

  private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
  private val routes = mutableMapOf<String, (HttpExchange) -> Response>()
  val requests: MutableList<URI> = mutableListOf()

  init {
    server.createContext("/") { exchange ->
      requests.add(exchange.requestURI)
      val path = exchange.requestURI.path
      val handler =
        routes[path]
          ?: routes.entries
            .firstOrNull { it.key.endsWith("*") && path.startsWith(it.key.dropLast(1)) }
            ?.value
      val response = handler?.invoke(exchange) ?: Response("not found", 404, "text/plain")
      val bytes = response.bytes
      exchange.responseHeaders.add("Content-Type", response.contentType)
      if (exchange.requestMethod == "HEAD" || bytes.isEmpty()) {
        exchange.sendResponseHeaders(response.status, -1)
        exchange.close()
      } else {
        exchange.sendResponseHeaders(response.status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
      }
    }
    server.start()
  }

  val baseUrl: String = "http://127.0.0.1:${server.address.port}"

  fun url(path: String): URL = URI("$baseUrl$path").toURL()

  /** Serves [body] at [path], whatever the query. A path ending in * matches as a prefix. */
  fun page(path: String, body: String, status: Int = 200, contentType: String = "text/html") {
    routes[path] = { Response(body, status, "$contentType; charset=utf-8") }
  }

  /** Serves a response that depends on the request, for example on its query. */
  fun route(path: String, handler: (HttpExchange) -> Response) {
    routes[path] = handler
  }

  override fun close() {
    server.stop(0)
  }
}
