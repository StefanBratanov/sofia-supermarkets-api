package com.stefanbratanov.sofiasupermarketsapi.links

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.browserUserAgent
import com.stefanbratanov.sofiasupermarketsapi.common.executeHtml
import java.net.URL
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder

@Log
@Component
class TMarketPagesRetriever {

  fun retrieveAllPages(url: URL): List<URL> {
    log.info("Retrieving all pages with offers for {}", url)
    return generateSequence(1) { it + 1 }
      .takeWhile {
        val pageUrl = getPageUrl(url, it)
        pageNumberIsValid(pageUrl)
      }
      .map { getPageUrl(url, it) }
      .toList()
  }

  private fun getPageUrl(baseUrl: URL, pageNumber: Int): URL {
    if (pageNumber == 1) {
      return baseUrl
    }
    return UriComponentsBuilder.fromUri(baseUrl.toURI())
      .queryParam("page", pageNumber)
      .build()
      .toUri()
      .toURL()
  }

  private fun pageNumberIsValid(url: URL): Boolean {
    return try {
      // Category listings are often a Cloudflare challenge. Do not wait on the reader fallback.
      val response =
        executeHtml(url.toExternalForm()) { request ->
          request.userAgent(browserUserAgent).timeout(8000)
        }
      if (response.statusCode() >= 400) {
        return false
      }
      val document = response.parse()
      if (document.title().contains("Just a moment", ignoreCase = true)) {
        return false
      }
      val firstProduct = document.selectFirst("._products-list > div[data-box=product]")
      val hasProducts = !document.select("div._notification > p").text().contains("Няма продукти")
      val hasPrice =
        firstProduct
          ?.select(".bgn2eur-primary-currency, ._product-price-compare, span.price")
          ?.hasText() == true
      hasProducts && hasPrice
    } catch (ex: Exception) {
      false
    }
  }
}
