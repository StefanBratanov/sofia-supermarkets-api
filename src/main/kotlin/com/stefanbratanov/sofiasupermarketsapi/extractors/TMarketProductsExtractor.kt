package com.stefanbratanov.sofiasupermarketsapi.extractors

import com.stefanbratanov.sofiasupermarketsapi.common.*
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.interfaces.UrlProductsExtractor
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import java.net.URL
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.text.RegexOption.IGNORE_CASE
import org.apache.commons.lang3.StringUtils.normalizeSpace
import org.apache.logging.log4j.util.Strings
import org.springframework.stereotype.Component

@Log
@Component("TMarket")
class TMarketProductsExtractor : UrlProductsExtractor {

  private val ignoreRegex = "Очаквайте".toRegex(IGNORE_CASE)
  private val pageDataCategory = "\"category\"\\s*:\\s*\"([^\"]+)\"".toRegex()

  private val notCurrentPrice = setOf("_product-price-old", "_product-ribbon", "_product-discount")

  override fun extract(url: URL): List<Product> {
    log.info("Processing TMarket URL: {}", url.toString())

    // A blocked page must not open a second reader request. The catalog fetches hundreds of
    // these, and the extra clients exhaust the VM thread limit.
    val document = getHtmlDocument(url, useReaderFallback = false)

    val cards = document.select("._products-list").select("div[data-box=product]")
    if (cards.isEmpty()) {
      return listOfNotNull(extractDetail(document))
    }

    val category = document.selectFirst("._section-title > h1")?.text()

    return cards.mapNotNull {
      val productName = it.select("._product-name").text()

      val endDate =
        it.selectFirst("div[data-end-date]")?.attr("data-end-date")?.let { date ->
          try {
            LocalDateTime.parse(date, DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))
              .toLocalDate()
          } catch (ex: Exception) {
            log.error("Error while parsing $date", ex)
            null
          }
        }

      val oldPriceElement = it.selectFirst("._product-price-old")
      // An offer's ribbon ("- 1,62 €", the amount saved) comes before the prices on the card.
      val currentEuro =
        it.select(".bgn2eur-primary-currency").firstOrNull { span ->
          span.parents().none { parent ->
            parent.classNames().any { name -> name in notCurrentPrice }
          }
        }
      val oldEuro = oldPriceElement?.selectFirst(".bgn2eur-primary-currency")
      val compare = it.selectFirst("._product-price-compare")
      val price =
        currentEuro
          ?: if (compare?.hasText() == true) {
            compare
          } else {
            it.selectFirst(".price")
          }
      val oldPrice =
        oldEuro
          ?: if (currentEuro == null && compare?.hasText() != true) {
            null
          } else {
            oldPriceElement
          }

      val picUrl =
        it
          .selectFirst("._product-image img")
          ?.attr("data-src")
          ?.takeUnless { purl -> Strings.isBlank(purl) }
          ?.replace("600x600.", "300x300.")

      val nameAndQuantity = separateNameAndQuantity(productName)

      if (price?.text()?.contains(ignoreRegex) == true) {
        null
      } else {
        Product(
          name = normalizeSpace(nameAndQuantity.first),
          quantity = normalizeSpace(nameAndQuantity.second),
          price = normalizePrice(price?.text()),
          oldPrice = normalizePrice(oldPrice?.text()),
          category = category,
          picUrl = picUrl,
          validUntil = endDate,
        )
      }
    }
  }

  private fun catalogCategory(document: org.jsoup.nodes.Document): String? {
    val script = document.selectFirst("script:containsData(cc_page_data)")?.data() ?: return null
    return pageDataCategory.find(script)?.groupValues?.get(1)?.trim()?.ifBlank { null }
  }

  private fun extractDetail(document: org.jsoup.nodes.Document): Product? {
    val title =
      document.selectFirst("meta[property=og:title]")?.attr("content")
        ?: document.selectFirst("h1")?.text()
    if (title.isNullOrBlank()) {
      return null
    }
    val priceText =
      document.selectFirst("._product-details-price-new .bgn2eur-primary-currency")?.text()
        ?: document.selectFirst("meta[itemprop=price]")?.attr("content")
    val oldElement = document.selectFirst("._product-details-price-old")
    val oldText =
      if (oldElement != null && !oldElement.hasClass("hide")) {
        oldElement.selectFirst(".bgn2eur-primary-currency")?.text()?.takeIf { it.isNotBlank() }
      } else {
        null
      }
    if (priceText.isNullOrBlank() || priceText.contains(ignoreRegex)) {
      return null
    }
    val nameAndQuantity = separateNameAndQuantity(title)
    return Product(
      name = normalizeSpace(nameAndQuantity.first),
      quantity = normalizeSpace(nameAndQuantity.second),
      price = normalizePrice(priceText),
      oldPrice = normalizePrice(oldText),
      category =
        catalogCategory(document)
          ?: document.selectFirst("meta[itemprop=category]")?.attr("content")?.ifBlank { null },
      picUrl =
        document.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() },
    )
  }
}
