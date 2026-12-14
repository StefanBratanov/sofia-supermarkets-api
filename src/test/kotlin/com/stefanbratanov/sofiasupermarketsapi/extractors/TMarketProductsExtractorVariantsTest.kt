package com.stefanbratanov.sofiasupermarketsapi.extractors

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import java.time.LocalDate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

internal class TMarketProductsExtractorVariantsTest {

  private val server = TestHttpServer()
  private val underTest = TMarketProductsExtractor()

  @AfterEach
  fun tearDown() {
    server.close()
  }

  @Test
  fun `reads each kind of price on a listing page`() {
    server.page(
      "/category/rakia",
      """<html><body><div class="_section-title"><h1>Ракия</h1></div>
        <div class="_products-list">
          <div data-box="product">
            <div class="_product-name">Ракия Бургаско 700 мл</div>
            <div data-end-date="soon"></div>
            <div class="_product-price-old">15,99 лв.</div>
            <span class="_product-price-compare">12,49 €</span>
            <div class="_product-image"><img data-src="https://t.bg/img/600x600.rakia.png"></div>
          </div>
          <div data-box="product">
            <div class="_product-name">Ракия Сливенска перла 1 л</div>
            <div class="_product-price-old">11,99 €</div>
            <span class="price">9,99 €</span>
            <div class="_product-image"><img data-src=" "></div>
          </div>
          <div data-box="product">
            <div class="_product-name">Ракия Нова 700 мл</div>
            <span class="price">Очаквайте скоро</span>
          </div>
          <div data-box="product">
            <div class="_product-name">Ракия Пещерска 700 мл</div>
            <div data-end-date="2026/12/31 23:59:59"></div>
            <div class="_product-price-old"><span class="bgn2eur-primary-currency">14,99 €</span></div>
            <span class="bgn2eur-primary-currency">10,99 €</span>
          </div>
        </div></body></html>""",
    )

    val products = underTest.extract(server.url("/category/rakia"))

    assertThat(products.map { it.name })
      .containsExactly("Ракия Бургаско", "Ракия Сливенска перла", "Ракия Пещерска")
    assertThat(products.map { it.category }).containsExactly("Ракия", "Ракия", "Ракия")

    val compare = products[0]
    assertThat(compare.quantity).isEqualTo("700 мл")
    assertThat(compare.price).isEqualTo(12.49)
    assertThat(compare.oldPrice).isEqualTo(15.99)
    assertThat(compare.validUntil).isNull()
    assertThat(compare.picUrl).isEqualTo("https://t.bg/img/300x300.rakia.png")

    val plain = products[1]
    assertThat(plain.price).isEqualTo(9.99)
    assertThat(plain.oldPrice).isNull()
    assertThat(plain.picUrl).isNull()

    val euro = products[2]
    assertThat(euro.price).isEqualTo(10.99)
    assertThat(euro.oldPrice).isEqualTo(14.99)
    assertThat(euro.validUntil).isEqualTo(LocalDate.of(2026, 12, 31))
  }

  @Test
  fun `reads a product page without open graph tags`() {
    server.page(
      "/product/merlot",
      """<html><head>
        <meta itemprop="price" content="8.49"><meta itemprop="category" content="Вино">
        </head><body><h1>Вино Мерло 750 мл</h1>
        <div class="_product-details-price-old"><span class="bgn2eur-primary-currency">10,99 €</span></div>
        <script>var cc_page_data = {"category": " "};</script>
        </body></html>""",
    )

    val product = underTest.extract(server.url("/product/merlot")).single()

    assertThat(product.name).isEqualTo("Вино Мерло")
    assertThat(product.quantity).isEqualTo("750 мл")
    assertThat(product.price).isEqualTo(8.49)
    assertThat(product.oldPrice).isEqualTo(10.99)
    assertThat(product.category).isEqualTo("Вино")
    assertThat(product.picUrl).isNull()
  }

  @Test
  fun `ignores a hidden old price`() {
    server.page(
      "/product/beer",
      """<html><head><meta property="og:title" content="Бира Загорка 500 мл">
        <meta itemprop="price" content="1.20"><meta property="og:image" content=""></head><body>
        <div class="_product-details-price-old hide"><span class="bgn2eur-primary-currency">1,50 €</span></div>
        </body></html>""",
    )

    val product = underTest.extract(server.url("/product/beer")).single()

    assertThat(product.price).isEqualTo(1.2)
    assertThat(product.oldPrice).isNull()
    assertThat(product.category).isNull()
    assertThat(product.picUrl).isNull()
  }

  @Test
  fun `skips product pages without a title or a price`() {
    server.page("/product/empty", "<html><body><p>Нищо</p></body></html>")
    server.page(
      "/product/soon",
      """<html><head><meta property="og:title" content="Вино Ново"></head><body>
        <div class="_product-details-price-new"><span class="bgn2eur-primary-currency">Очаквайте</span></div>
        </body></html>""",
    )
    server.page(
      "/product/no-price",
      """<html><head><meta property="og:title" content="Вино Ново"></head></html>""",
    )

    assertThat(underTest.extract(server.url("/product/empty"))).isEmpty()
    assertThat(underTest.extract(server.url("/product/soon"))).isEmpty()
    assertThat(underTest.extract(server.url("/product/no-price"))).isEmpty()
  }
}
