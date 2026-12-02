package com.stefanbratanov.sofiasupermarketsapi.extractors

import assertk.assertThat
import assertk.assertions.isEqualTo
import java.net.URI
import java.time.LocalDate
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
}
