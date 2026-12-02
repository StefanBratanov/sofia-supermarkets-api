package com.stefanbratanov.sofiasupermarketsapi.links

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import java.net.URL
import kotlin.text.RegexOption.IGNORE_CASE
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Log
@Component
class TMarketCatalog(@Value("\${tmarket.base.url}") private val baseUrl: URL) {

  private val alcoholSlug =
    "(^|[-/])(bira|vino|vodka|rakia|rakiya|uiski\\w*|whisk\\w*|konyak|cognac|vermut|mastika|tekila|tequila|likyor|dzhin|gin|rom)([-/]|\\d|$)"
      .toRegex(IGNORE_CASE)

  /** Category listings are behind Cloudflare. Product pages and the sitemap are not. */
  fun offerUrls(): List<URL> {
    val host = "${baseUrl.protocol}://${baseUrl.host}"
    val productSitemaps =
      try {
        getHtmlDocument(URL("$host/sitemap.xml")).select("loc").eachText().filter {
          it.contains("/sitemap/product/")
        }
      } catch (ex: Exception) {
        log.warn("T-Market sitemap could not be read", ex)
        emptyList()
      }

    val productUrls =
      productSitemaps.flatMap { sitemap ->
        try {
          getHtmlDocument(URL(sitemap)).select("loc").eachText().filter {
            alcoholSlug.containsMatchIn(it)
          }
        } catch (ex: Exception) {
          log.warn("T-Market product sitemap failed for {}", sitemap, ex)
          emptyList()
        }
      }

    log.info("T-Market sitemap has {} alcohol product pages", productUrls.size)
    return (listOf(baseUrl.toExternalForm()) + productUrls).distinct().map { URL(it) }
  }
}
