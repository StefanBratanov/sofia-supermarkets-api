package com.stefanbratanov.sofiasupermarketsapi.extractors

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import com.stefanbratanov.sofiasupermarketsapi.getUri
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.readResource
import com.stefanbratanov.sofiasupermarketsapi.testObjectMapper
import io.mockk.every
import io.mockk.mockk
import java.net.URI
import java.time.LocalDate
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.skyscreamer.jsonassert.JSONAssert
import org.skyscreamer.jsonassert.JSONCompareMode

internal class LidlProductsExtractorTest {

  private val objectMapper = testObjectMapper()

  private val lidlProductExtractor: LidlProductExtractor = mockk()

  private val underTest =
    LidlProductsExtractor(URI("https://www.lidl.bg").toURL(), lidlProductExtractor, objectMapper)

  @Test
  fun `test extracting products`() {
    every { lidlProductExtractor.extract(any()) } returns
      Product(
        name = "foo",
        "1 кг",
        8.99,
        10.99,
        category = null,
        picUrl = null,
        validFrom = LocalDate.of(1993, 7, 28),
        validUntil = LocalDate.of(2023, 11, 4),
      )

    val testHtmlUrl = getUri("/extractors/lidl/input.html").toURL()

    val products = underTest.extract(testHtmlUrl)

    val actualJson = objectMapper.writeValueAsString(products)
    val expectedJson = readResource("/extractors/lidl/expected.json")

    // use current year for comparison
    JSONAssert.assertEquals(expectedJson, actualJson, JSONCompareMode.STRICT)
  }

  @Test
  fun `test extracting grid data without visiting product pages`() {
    val products = underTest.extract(getUri("/extractors/lidl/grid.html").toURL())

    assertThat(products.size).isEqualTo(1)
    assertThat(products[0].name).isEqualTo("QUEEN MARGOT Шотландско уиски")
    assertThat(products[0].quantity).isEqualTo("0.7 l")
    assertThat(products[0].price).isEqualTo(7.59)
    assertThat(products[0].oldPrice).isEqualTo(10.22)
    assertThat(products[0].picUrl).isEqualTo("https://www.lidl.bg/assets/whisky.png")
    assertThat(products[0].category).isEqualTo("Drinks")
    assertThat(products[0].validFrom).isEqualTo(LocalDate.of(2026, 11, 20))
    assertThat(products[0].validUntil).isEqualTo(LocalDate.of(2026, 12, 6))
  }

  @Test
  @Disabled("used for manual testing")
  fun `test fetching from real url`() {
    // use real product extractor
    val underTest =
      LidlProductsExtractor(
        URI("https://www.lidl.bg").toURL(),
        LidlProductExtractor(),
        objectMapper,
      )
    val lidlUrl =
      URI(
          "https://www.lidl.bg/c/khrani-i-napitki/s10068374?sort=storeStartDate&category.id=10096268"
        )
        .toURL()
    val products = underTest.extract(lidlUrl)

    products.forEach { println(it) }

    assertThat(products).isNotEmpty()
  }
}
