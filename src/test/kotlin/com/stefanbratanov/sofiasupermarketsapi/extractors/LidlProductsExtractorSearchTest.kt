package com.stefanbratanov.sofiasupermarketsapi.extractors

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import com.stefanbratanov.sofiasupermarketsapi.testObjectMapper
import io.mockk.mockk
import java.time.LocalDate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

internal class LidlProductsExtractorSearchTest {

  private val server = TestHttpServer()
  private val underTest =
    LidlProductsExtractor(server.url("/"), mockk<LidlProductExtractor>(), testObjectMapper())

  @AfterEach
  fun tearDown() {
    server.close()
  }

  @Test
  fun `pages through the search api of a category`() {
    server.page("/c/napitki/s10068374", "<html><head><title>Напитки | Lidl</title></head></html>")
    server.route("/q/api/search") { exchange ->
      val query = exchange.requestURI.query
      val body =
        if (query.contains("offset=0")) {
          """{"numFound":4,"items":[${item(fullWhisky)},${item(textualBeer)}]}"""
        } else {
          // The duplicate whisky is dropped, and the item without a price is skipped.
          """{"numFound":4,"items":[${item(plainDateWine)},${item(fullWhisky)},${item("""{"title":"Без цена"}""")}]}"""
        }
      TestHttpServer.Response(body, contentType = "application/json")
    }

    val products =
      underTest.extract(server.url("/c/napitki/s10068374?sort=storeStartDate&category.id=10"))

    assertThat(products.map { it.name })
      .containsExactly("QUEEN MARGOT Шотландско уиски", "Бира Пилзнер", "Червено вино")

    val whisky = products[0]
    assertThat(whisky.quantity).isEqualTo("0.7 l")
    assertThat(whisky.price).isEqualTo(7.59)
    assertThat(whisky.oldPrice).isEqualTo(10.22)
    assertThat(whisky.category).isEqualTo("Drinks")
    assertThat(whisky.picUrl).isEqualTo("https://www.lidl.bg/assets/whisky.png")
    assertThat(whisky.validFrom).isEqualTo(LocalDate.of(2026, 11, 20))
    assertThat(whisky.validUntil).isEqualTo(LocalDate.of(2026, 12, 6))

    val beer = products[1]
    assertThat(beer.quantity).isEqualTo("1 l = 2.98")
    assertThat(beer.price).isEqualTo(1.49)
    assertThat(beer.oldPrice).isEqualTo(1.99)
    assertThat(beer.category).isEqualTo("Напитки")
    assertThat(beer.picUrl).isNull()
    assertThat(beer.validFrom).isEqualTo(LocalDate.of(2027, 1, 15))
    assertThat(beer.validUntil).isEqualTo(LocalDate.of(2027, 1, 15))

    val wine = products[2]
    assertThat(wine.validFrom).isEqualTo(LocalDate.of(2026, 12, 10))
    assertThat(wine.validUntil).isNull()

    val searches = server.requests.filter { it.path == "/q/api/search" }
    assertThat(searches.size).isEqualTo(2)
    assertThat(searches.all { it.query.contains("category.id=10") }).isTrue()
    assertThat(searches[1].query.contains("offset=2&fetchsize=100")).isTrue()
  }

  @Test
  fun `uses the search path embedded in a campaign page`() {
    server.page(
      "/c/vino/a10012345",
      """<html><head><title>Вино | Lidl</title></head>
        <body><div data-search="/q/api/search?assortment=BG&amp;campaign=wine"></div></body></html>""",
    )
    server.route("/q/api/search") {
      TestHttpServer.Response(
        """{"items":[${item(plainDateWine)}]}""",
        contentType = "application/json",
      )
    }

    val products = underTest.extract(server.url("/c/vino/a10012345"))

    assertThat(products.map { it.name }).containsExactly("Червено вино")
    assertThat(server.requests.last().query)
      .isEqualTo("assortment=BG&campaign=wine&offset=0&fetchsize=100")
  }

  @Test
  fun `falls back to grid data when the search api fails`() {
    server.page(
      "/c/napitki/s10068374",
      """<html><head><title>Напитки | Lidl</title></head><body>
        <div data-search="/q/api/search?embedded=true"></div>
        <div data-grid-data="[object Object]"></div>
        <div data-grid-data="not json"></div>
        <div data-grid-data='[$fullWhisky]'></div>
        </body></html>""",
    )
    server.route("/q/api/search") { exchange ->
      if (exchange.requestURI.query.contains("category.id")) {
        TestHttpServer.Response("", status = 401)
      } else {
        TestHttpServer.Response("<html>blocked</html>")
      }
    }

    val products = underTest.extract(server.url("/c/napitki/s10068374?category.id=10"))

    assertThat(products.map { it.name }).containsExactly("QUEEN MARGOT Шотландско уиски")
    assertThat(server.requests.count { it.path == "/q/api/search" }).isEqualTo(2)
  }

  private fun item(data: String) = """{"gridbox":{"data":$data}}"""

  private val fullWhisky =
    """{"fullTitle":"QUEEN MARGOT  Шотландско уиски","image":"https://www.lidl.bg/assets/whisky.png","category":"Drinks",
      "price":{"price":7.59,"oldPrice":10.22,"packaging":{"text":"0.7 l"}},
      "regionsPrices":{"1":{"currentPrice":{"startDate":"2026-11-19T22:00:00Z","endDate":"2026-12-06T21:59:59Z"}}}}"""

  private val textualBeer =
    """{"title":"Бира Пилзнер","image":"/assets/beer.png",
      "price":{"price":"1,49","discount":{"deletedPrice":1.99},"basePrice":{"text":"1 l =  2.98"}},
      "storeStartDate":1800000000,"storeEndDate":1800000000000}"""

  private val plainDateWine =
    """{"fullTitle":"Червено вино","price":{"price":4.99},
      "regionsPrices":{"1":{"currentPrice":{"startDate":"2026-12-10","endDate":"soon"}}}}"""
}
