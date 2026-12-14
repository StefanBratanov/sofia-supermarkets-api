package com.stefanbratanov.sofiasupermarketsapi.common

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import org.junit.jupiter.api.Test

internal class CommonUtilsTest {

  @Test
  fun `prefers an euro amount and keeps leva-only strings`() {
    assertThat(normalizePrice("0,89 €")).isEqualTo(0.89)
    assertThat(normalizePrice("2.55€*")).isEqualTo(2.55)
    assertThat(normalizePrice("6,64 € 12,99 лв.")).isEqualTo(6.64)
    assertThat(normalizePrice("€ 1,29")).isEqualTo(1.29)
    assertThat(normalizePrice("9.99 ЛВ. (5.11€)")).isEqualTo(5.11)
    assertThat(normalizePrice("1,99 лв")).isEqualTo(1.99)
    assertThat(normalizePrice("7.49ЛВ.*")).isEqualTo(7.49)
    assertThat(normalizePrice("0,99")).isEqualTo(0.99)
    assertThat(normalizePrice(null)).isNull()
  }

  @Test
  fun `today follows the sofia calendar`() {
    assertThat(todayInSofia()).isEqualTo(LocalDate.now(ZoneId.of("Europe/Sofia")))
  }

  @Test
  fun `a blocked page is read through the reader`() {
    TestHttpServer().use { server ->
      server.page("/blocked", "<html><head><title>Attention Required</title></head></html>", 403)
      server.page("/challenge", "<html><head><title>Just a moment...</title></head></html>")
      server.page("/verify", "<html><body>Performing security verification</body></html>")
      server.page("/error", "<html><head><title>Server error</title></head></html>", 500)
      server.page("/ok", "<html><head><title>Offers</title></head></html>")
      server.route("/reader/*") { exchange ->
        when (exchange.requestURI.path.substringAfterLast("/")) {
          "blocked" -> TestHttpServer.Response("<html><head><title>Read</title></head></html>")
          "challenge" -> TestHttpServer.Response("<p>challenge-platform</p>")
          "verify" -> TestHttpServer.Response("")
          else -> TestHttpServer.Response("error", 500)
        }
      }
      val reader = "${server.baseUrl}/reader/"

      fun title(path: String, readerUrl: String = reader) =
        getHtmlDocument(server.url(path), readerUrl = readerUrl).title()

      assertThat(title("/blocked")).isEqualTo("Read")
      // When the reader fails too, the page as fetched is returned.
      assertThat(title("/challenge")).isEqualTo("Just a moment...")
      assertThat(getHtmlDocument(server.url("/verify"), readerUrl = reader).text())
        .isEqualTo("Performing security verification")
      assertThat(title("/error")).isEqualTo("Server error")
      assertThat(title("/blocked", readerUrl = "not a url/")).isEqualTo("Attention Required")
      assertThat(title("/ok")).isEqualTo("Offers")
      assertThat(server.requests.count { it.path.startsWith("/reader/") }).isEqualTo(4)

      assertFailure { getHtmlDocument(server.url("/blocked"), useReaderFallback = false) }
        .isInstanceOf(IOException::class)
    }
  }
}
