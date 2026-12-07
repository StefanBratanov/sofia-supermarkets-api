package com.stefanbratanov.sofiasupermarketsapi.image

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.cloudinary.Cloudinary
import com.cloudinary.Search
import com.cloudinary.Uploader
import com.cloudinary.api.ApiResponse
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.net.InetSocketAddress
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

internal class CloudinaryCdnUploaderTest {

  private val imageBytes = byteArrayOf(-1, -40, -1, -32, 1, 2, 3)

  private val uploader = mockk<Uploader>()
  private val cloudinary = mockk<Cloudinary>()
  private val underTest = CloudinaryCdnUploader(cloudinary)

  private lateinit var server: HttpServer
  private lateinit var baseUrl: String

  @BeforeEach
  fun setUp() {
    server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/image.jpg") { exchange ->
      exchange.responseHeaders.add("Content-Type", "image/jpeg")
      exchange.sendResponseHeaders(200, imageBytes.size.toLong())
      exchange.responseBody.use { it.write(imageBytes) }
    }
    server.createContext("/page.html") { exchange ->
      val body = "<html></html>".toByteArray()
      exchange.responseHeaders.add("Content-Type", "text/html")
      exchange.sendResponseHeaders(200, body.size.toLong())
      exchange.responseBody.use { it.write(body) }
    }
    server.start()
    baseUrl = "http://127.0.0.1:${server.address.port}"

    val search = mockk<Search>()
    val noResults = mockk<ApiResponse>()
    every { noResults["resources"] } returns emptyList<Map<Any, Any>>()
    every { search.expression(any()) } returns search
    every { search.execute() } returns noResults
    every { cloudinary.search() } returns search
    every { cloudinary.uploader() } returns uploader
  }

  @AfterEach
  fun tearDown() {
    server.stop(0)
  }

  @Test
  fun `uploads the url when Cloudinary can fetch it`() {
    val url = "$baseUrl/image.jpg"
    every { uploader.upload(url, any()) } returns mapOf("secure_url" to "https://cdn/ok.jpg")

    assertThat(underTest.upload("Бира", url)).isEqualTo("https://cdn/ok.jpg")
    verify(exactly = 0) { uploader.upload(match<Any> { it is ByteArray }, any()) }
  }

  @Test
  fun `uploads the downloaded bytes when Cloudinary cannot fetch the url`() {
    val url = "$baseUrl/image.jpg"
    every { uploader.upload(url, any()) } throws RuntimeException("Resource not found - $url")
    every { uploader.upload(imageBytes, any()) } returns
      mapOf("secure_url" to "https://cdn/bytes.jpg")

    assertThat(underTest.upload("Бира", url)).isEqualTo("https://cdn/bytes.jpg")
  }

  @Test
  fun `keeps the Cloudinary error when the url is not an image`() {
    val url = "$baseUrl/page.html"
    every { uploader.upload(url, any()) } throws RuntimeException("Resource not found - $url")

    val error = assertThrows<RuntimeException> { underTest.upload("Бира", url) }
    assertThat(error.message).isEqualTo("Resource not found - $url")
    assertThat(underTest.downloadImage(url)).isNull()
  }
}
