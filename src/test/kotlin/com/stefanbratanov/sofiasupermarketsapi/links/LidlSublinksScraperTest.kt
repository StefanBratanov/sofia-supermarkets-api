package com.stefanbratanov.sofiasupermarketsapi.links

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isNotEmpty
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import java.net.URI
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test

internal class LidlSublinksScraperTest {

  @Test
  fun `collects campaigns and food categories`() {
    TestHttpServer().use { server ->
      server.page(
        "/",
        """<html><body>
          <div class="AHeroStage__Body-Current">
            <a href="/c/vino-promo/a10012345">Вино</a>
            <a href="/c/drehi/s10099999">Not a campaign</a>
            <a href="/l/bg/broshura/c/x/a1">Brochure</a>
            <a href="/za-nas">About</a>
          </div>
          <a href="/c/khrani-i-napitki/s10068374">Храни</a>
          <a href="/c/khrani-plodove/s200?tab=1">Плодове</a>
          <a href="/c/drehi/s300">Дрехи</a>
        </body></html>""",
      )
      server.page(
        "/c/khrani-i-napitki/s10068374",
        """<html><body>
          <a href="?category.id=10068374">all</a>
          <a href="?sort=x&amp;category.id=11">beer</a>
          <script>var next = "?sort=x&category.id=12";</script>
        </body></html>""",
      )
      server.page("/c/khrani-plodove/s200", "<html><body>no categories</body></html>")

      val result = LidlSublinksScraper(server.url("/")).getSublinks()

      val base = server.baseUrl
      assertThat(result.map { it.toExternalForm() })
        .containsExactly(
          "$base/c/vino-promo/a10012345",
          "$base/c/khrani-i-napitki/s10068374?sort=storeStartDate&category.id=11",
          "$base/c/khrani-i-napitki/s10068374?sort=storeStartDate&category.id=12",
          "$base/c/khrani-plodove/s200?sort=storeStartDate&category.id=200",
        )
    }
  }

  @Test
  @Disabled("need to fix")
  fun `scrapes real lidl website`() {
    val underTest = LidlSublinksScraper(URI("https://www.lidl.bg").toURL())
    val result = underTest.getSublinks()

    result.forEach { println(it) }

    assertThat(result).isNotEmpty()
  }
}
