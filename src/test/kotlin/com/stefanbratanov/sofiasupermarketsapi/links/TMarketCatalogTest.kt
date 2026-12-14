package com.stefanbratanov.sofiasupermarketsapi.links

import assertk.assertThat
import assertk.assertions.containsExactly
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

internal class TMarketCatalogTest {

  private val server = TestHttpServer()
  private val underTest = TMarketCatalog(server.url("/category/alkohol"))

  @AfterEach
  fun tearDown() {
    server.close()
  }

  @Test
  fun `lists alcohol product pages from the sitemaps`() {
    val base = server.baseUrl
    server.page(
      "/sitemap.xml",
      """<?xml version="1.0" encoding="UTF-8"?>
        <sitemapindex>
          <sitemap><loc>$base/sitemap/product/1.xml</loc></sitemap>
          <sitemap><loc>$base/sitemap/category/1.xml</loc></sitemap>
          <sitemap><loc>$base/sitemap/product/2.xml</loc></sitemap>
        </sitemapindex>""",
      contentType = "application/xml",
    )
    server.page(
      "/sitemap/product/1.xml",
      """<?xml version="1.0" encoding="UTF-8"?>
        <urlset>
          <url><loc>$base/product/bira-zagorka-500ml</loc></url>
          <url><loc>$base/product/hlyab-dobrudzha</loc></url>
          <url><loc>$base/product/vino-merlot-750</loc></url>
          <url><loc>$base/product/romantika-bonboni</loc></url>
          <url><loc>$base/product/bira-zagorka-500ml</loc></url>
        </urlset>""",
      contentType = "application/xml",
    )
    // The second product sitemap is missing, which is logged and skipped.

    val result = underTest.offerUrls()

    assertThat(result.map { it.toExternalForm() })
      .containsExactly(
        "$base/category/alkohol",
        "$base/product/bira-zagorka-500ml",
        "$base/product/vino-merlot-750",
      )
  }

  @Test
  fun `keeps the category page when the sitemap is unavailable`() {
    server.page("/sitemap.xml", "<html><title>Just a moment...</title></html>", status = 403)

    val result = underTest.offerUrls()

    assertThat(result.map { it.toExternalForm() })
      .containsExactly("${server.baseUrl}/category/alkohol")
  }
}
