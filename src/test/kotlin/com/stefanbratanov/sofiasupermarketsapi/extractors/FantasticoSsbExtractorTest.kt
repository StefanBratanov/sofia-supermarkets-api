package com.stefanbratanov.sofiasupermarketsapi.extractors

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import com.stefanbratanov.sofiasupermarketsapi.common.todayInSofia
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.junit.jupiter.api.Test

internal class FantasticoSsbExtractorTest {

  private val underTest =
    FantasticoSsbExtractor(URI("https://www.fantastico.bg/special-offers").toURL())

  @Test
  fun `parses euro prices from the accessible brochure text`() {
    val text =
      """
      26.11.2026 - 02.12.2026 г.
      Продукт: ПАСТЕТ COMPASS АПЕТИТ 300 ГР КОНСЕРВА
      Детайли за продукт: ПАСТЕТ COMPASS АПЕТИТ 300 ГР КОНСЕРВА
      бр Червен Предишна цена 2.04 евро нова цена 1.29 евро брой
      Продукт: БИРА ЗАГОРКА 500 МЛ КЕН
      Предишна цена 1,20 евро нова цена 0,95 евро
      """
        .trimIndent()

    val products = underTest.parse(text, LocalDate.of(2026, 11, 26), LocalDate.of(2026, 12, 2))

    assertThat(products.size).isEqualTo(2)
    assertThat(products[0].name).isEqualTo("ПАСТЕТ COMPASS АПЕТИТ 300 ГР КОНСЕРВА")
    assertThat(products[0].price).isEqualTo(1.29)
    assertThat(products[0].oldPrice).isEqualTo(2.04)
    assertThat(products[1].name).isEqualTo("БИРА ЗАГОРКА 500 МЛ КЕН")
    assertThat(products[1].price).isEqualTo(0.95)
    assertThat(products[1].oldPrice).isEqualTo(1.2)
    assertThat(products[1].validFrom).isEqualTo(LocalDate.of(2026, 11, 26))
    assertThat(products[1].validUntil).isEqualTo(LocalDate.of(2026, 12, 2))
  }

  @Test
  fun `reads current brochures linked from the offers page`() {
    TestHttpServer().use { server ->
      val format = DateTimeFormatter.ofPattern("dd.MM.yyyy")
      val today = todayInSofia()
      server.page(
        "/special-offers",
        """<html><body>
          <a href="/special-offers/ssb/current">Текуща</a>
          <a href="/special-offers/ssb/current">Текуща</a>
          <a href="/special-offers/ssb/old">Стара</a>
          <a href="/special-offers/ssb/bad-dates">Без дати</a>
          <a href=" ">Празна</a>
        </body></html>""",
      )
      server.page(
        "/special-offers/ssb/current",
        brochure(
          "${today.minusDays(1).format(format)} - ${today.plusDays(5).format(format)} г.",
          "БИРА ЗАГОРКА 500 МЛ КЕН",
        ),
      )
      server.page("/special-offers/ssb/old", brochure("01.01.2020 - 07.01.2020 г.", "СТАР ПРОДУКТ"))
      server.page(
        "/special-offers/ssb/bad-dates",
        brochure("45.13.2026 - 46.13.2026 г.", "ВИНО КАБЕРНЕ 750 МЛ"),
      )

      val products = FantasticoSsbExtractor(server.url("/special-offers")).extract()

      assertThat(products.map { it.name })
        .containsExactly("БИРА ЗАГОРКА 500 МЛ КЕН", "ВИНО КАБЕРНЕ 750 МЛ")
      assertThat(products[0].validFrom).isEqualTo(today.minusDays(1))
      assertThat(products[0].validUntil).isEqualTo(today.plusDays(5))
      assertThat(products[1].validFrom).isNull()
    }
  }

  private fun brochure(dates: String, product: String) =
    """<html><body><p>$dates</p>
      <p>Продукт: $product Предишна цена 1.20 евро нова цена 0.95 евро</p></body></html>"""
}
