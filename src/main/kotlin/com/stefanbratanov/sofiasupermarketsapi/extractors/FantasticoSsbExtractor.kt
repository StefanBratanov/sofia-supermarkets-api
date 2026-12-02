package com.stefanbratanov.sofiasupermarketsapi.extractors

import com.stefanbratanov.sofiasupermarketsapi.brochure.brochureIsCurrent
import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import com.stefanbratanov.sofiasupermarketsapi.common.normalizePrice
import com.stefanbratanov.sofiasupermarketsapi.common.todayInSofia
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.text.RegexOption.IGNORE_CASE
import org.apache.commons.lang3.StringUtils.normalizeSpace
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Log
@Component
class FantasticoSsbExtractor(@Value("\${fantastico.url}") private val offersUrl: URL) {

  private val dateFormatter = DateTimeFormatter.ofPattern("d.MM.yyyy")
  private val dateRangeRegex =
    "(\\d{1,2}\\.\\d{1,2}\\.\\d{4})\\s*-\\s*(\\d{1,2}\\.\\d{1,2}\\.\\d{4})".toRegex()
  private val offerRegex =
    """Продукт:\s+(.+?)\s+Предишна цена\s+([\d.,]+)\s+евро\s+нова цена\s+([\d.,]+)\s+евро"""
      .toRegex(setOf(IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

  fun extract(): List<Product> {
    log.info("Reading Fantastico accessible brochures from {}", offersUrl)
    val index = getHtmlDocument(offersUrl)
    val brochureUrls =
      index
        .select("a[href*=/special-offers/ssb/]")
        .map { it.attr("href").trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .map { href -> offersUrl.toURI().resolve(href).toURL() }

    return brochureUrls.flatMap { brochureUrl ->
      val text = getHtmlDocument(brochureUrl).body()?.text().orEmpty()
      val range = dateRange(text)
      val current = brochureIsCurrent(range?.first, range?.second, todayInSofia())
      if (!current) {
        log.info(
          "Skipping Fantastico brochure {} valid {} to {}",
          brochureUrl,
          range?.first,
          range?.second,
        )
        emptyList()
      } else {
        val products = parse(text, range?.first, range?.second)
        log.info("Parsed {} products from {}", products.size, brochureUrl)
        products
      }
    }
  }

  internal fun parse(text: String, validFrom: LocalDate?, validUntil: LocalDate?): List<Product> {
    return offerRegex
      .findAll(text)
      .mapNotNull { match ->
        val rawName =
          match.groupValues[1]
            .substringBefore("Детайли")
            .substringBefore(" МЕ")
            .replace("\\s+".toRegex(), " ")
            .trim()
        val name = normalizeSpace(rawName)
        if (name.isNullOrBlank()) {
          null
        } else {
          Product(
            name = name,
            price = normalizePrice(match.groupValues[3]),
            oldPrice = normalizePrice(match.groupValues[2]),
            validFrom = validFrom,
            validUntil = validUntil,
          )
        }
      }
      .distinctBy { "${it.name}|${it.quantity}|${it.price}" }
      .toList()
  }

  private fun dateRange(text: String): Pair<LocalDate, LocalDate>? {
    val match = dateRangeRegex.find(text) ?: return null
    return try {
      Pair(
        LocalDate.parse(match.groupValues[1], dateFormatter),
        LocalDate.parse(match.groupValues[2], dateFormatter),
      )
    } catch (ex: Exception) {
      log.warn("Could not parse Fantastico brochure dates from {}", match.value)
      null
    }
  }
}
