package com.stefanbratanov.sofiasupermarketsapi.extractors

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import com.stefanbratanov.sofiasupermarketsapi.common.normalizePrice
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.apache.commons.lang3.StringUtils
import org.jsoup.select.Elements
import org.springframework.stereotype.Component

@Log
@Component
class LidlProductExtractor {

  fun extract(url: URL): Product? {
    log.debug("Processing Lidl product URL: {}", url)

    val document = getHtmlDocument(url)

    val title = document.selectFirst("h1.heading__title")?.text()
    val quantity = document.select("div.ods-price__footer").lastOrNull()?.text()
    val price = preferredPriceText(document.select("div.ods-price__value"))
    val oldPrice = preferredPriceText(document.select("div.ods-price__stroke-price"))

    if (title == null) {
      return null
    }
    val brand =
      document.selectFirst("a.heading__brand")?.text()?.let { StringUtils.normalizeSpace(it) }
    val name =
      if (!brand.isNullOrBlank() && !title.contains(brand, ignoreCase = true)) {
        "$brand $title"
      } else {
        title
      }

    val dateRange =
      document.selectFirst("h3.availability")?.text()?.trim()?.let { dateSpan ->
        "\\d+.\\d+.".toRegex().findAll(dateSpan).map { date ->
          val match = date.groupValues[0]
          try {
            LocalDate.parse(
              match.plus(LocalDate.now().year),
              DateTimeFormatter.ofPattern("dd.MM.yyyy"),
            )
          } catch (ex: Exception) {
            log.error("Error while parsing $date", ex)
            null
          }
        }
      }

    return Product(
      name = StringUtils.normalizeSpace(name),
      quantity = StringUtils.normalizeSpace(quantity),
      price = normalizePrice(price),
      oldPrice = normalizePrice(oldPrice),
      category = null,
      picUrl = null,
      validFrom = dateRange?.elementAtOrNull(0),
      validUntil = dateRange?.elementAtOrNull(1),
    )
  }

  private fun preferredPriceText(elements: Elements): String? {
    val texts = elements.map { it.text() }.filter { it.isNotBlank() }
    return texts.firstOrNull { text ->
      text.contains("€") || text.contains("евро", ignoreCase = true)
    } ?: texts.firstOrNull()
  }
}
