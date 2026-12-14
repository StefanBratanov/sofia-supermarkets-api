package com.stefanbratanov.sofiasupermarketsapi.links

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isNotEmpty
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import java.net.URI
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test

internal class TMarketPagesRetrieverTest {

  val underTest = TMarketPagesRetriever()

  private val server = TestHttpServer()

  @AfterEach
  fun tearDown() {
    server.close()
  }

  @Test
  fun `follows pages until one has no products`() {
    server.route("/category/alkohol") { exchange ->
      val page = exchange.requestURI.query?.substringAfter("page=")?.toInt() ?: 1
      if (page <= 2) {
        TestHttpServer.Response(
          """<html><body><div class="_products-list">
            <div data-box="product"><span class="price">12,99 €</span></div>
          </div></body></html>"""
        )
      } else {
        TestHttpServer.Response(
          """<html><body><div class="_notification"><p>Няма продукти</p></div></body></html>"""
        )
      }
    }

    val result = underTest.retrieveAllPages(server.url("/category/alkohol"))

    assertThat(result.map { it.toExternalForm() })
      .containsExactly(
        "${server.baseUrl}/category/alkohol",
        "${server.baseUrl}/category/alkohol?page=2",
      )
  }

  @Test
  fun `returns nothing for an error or a cloudflare challenge`() {
    server.page("/blocked", "<html><head><title>Just a moment...</title></head></html>")
    server.page("/missing", "gone", status = 404)

    assertThat(underTest.retrieveAllPages(server.url("/blocked"))).isEmpty()
    assertThat(underTest.retrieveAllPages(server.url("/missing"))).isEmpty()
  }

  @Test
  @Disabled("Accessing the webpage fails in CI")
  fun `retrieves all pages for an url`() {
    val result =
      underTest.retrieveAllPages(
        URI("https://tmarketonline.bg/category/visokoalkoholni-napitki").toURL()
      )

    assertThat(result).isNotEmpty()
  }
}
