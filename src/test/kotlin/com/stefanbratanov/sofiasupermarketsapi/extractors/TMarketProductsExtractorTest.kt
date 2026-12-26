package com.stefanbratanov.sofiasupermarketsapi.extractors

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import assertk.assertions.isNull
import com.stefanbratanov.sofiasupermarketsapi.getUri
import com.stefanbratanov.sofiasupermarketsapi.readResource
import com.stefanbratanov.sofiasupermarketsapi.testObjectMapper
import java.net.URI
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.skyscreamer.jsonassert.JSONAssert
import org.skyscreamer.jsonassert.JSONCompareMode.STRICT

internal class TMarketProductsExtractorTest {

  private val objectMapper = testObjectMapper()

  private val underTest = TMarketProductsExtractor()

  @Test
  fun `test extracting products`() {
    val testHtmlUrl = getUri("/extractors/tmarket/input.html").toURL()

    val products = underTest.extract(testHtmlUrl)

    val actualJson = objectMapper.writeValueAsString(products)
    val expectedJson = readResource("/extractors/tmarket/expected.json")

    JSONAssert.assertEquals(expectedJson, actualJson, STRICT)
  }

  @Test
  fun `reads euro prices and not the amount saved`() {
    val products = underTest.extract(getUri("/extractors/tmarket/euro-listing.html").toURL())

    assertThat(products.map { listOf(it.name, it.quantity, it.price, it.oldPrice, it.category) })
      .isEqualTo(
        listOf(
          listOf("Бира VAN PUR Lager 5% алк.", "330 мл", 3.24, 4.86, "Бира"),
          listOf("Бира HERMANN MUELLER Lager 3% алк.", "500 мл", 0.4, null, "Бира"),
        )
      )
  }

  @Test
  fun `test extracting a product page`() {
    val testHtmlUrl = getUri("/extractors/tmarket/detail.html").toURL()

    val product = underTest.extract(testHtmlUrl).single()

    assertThat(product.name).isEqualTo("Бира ZAGORKA Специално")
    assertThat(product.quantity).isEqualTo("500 мл")
    assertThat(product.price).isEqualTo(0.95)
    assertThat(product.oldPrice).isNull()
    assertThat(product.category).isEqualTo("Бира")
    assertThat(product.picUrl)
      .isEqualTo("https://tmarketonline.bg/cdn/img/products/39441/zagorka.png")
  }

  @Test
  @Disabled("used for manual testing")
  fun `test fetching from real url`() {
    val tmarketUrl = URI("https://tmarketonline.bg/category/visokoalkoholni-napitki").toURL()
    val products = underTest.extract(tmarketUrl)

    assertThat(products).isNotEmpty()
  }
}
