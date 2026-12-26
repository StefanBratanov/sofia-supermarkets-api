package com.stefanbratanov.sofiasupermarketsapi.kzp

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.executeHtml
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import java.net.URI
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Imports ProMarket's daily prices. ProMarket is too small for the КЗП open data, but under art.
 * 55б of the euro law it publishes the same rows (settlement, store, product, code, basket group,
 * price, promo price) as a CSV linked from its "Дневни цени" page, for its stores in Sofia. The
 * file appears the evening before its day, and its folder is the upload month, so the link is read
 * from the page instead of guessed.
 */
@Log
@Component
class ProMarketImporter(
  private val repository: KzpRepository,
  @Value("\${promarket.enabled:true}") private val enabled: Boolean,
  @Value("\${promarket.prices.url}") private val pricesUrl: String,
  @Value("\${kzp.settlement:68134}") private val settlement: String,
) {

  private val running = AtomicBoolean(false)
  private val priceFile = "ceni-(\\d{4}-\\d{2}-\\d{2})\\.csv$".toRegex()

  @Scheduled(
    initialDelayString = "\${promarket.initial.delay:PT3M}",
    fixedDelayString = "\${promarket.check.interval:PT1H}",
  )
  fun scheduledImport() {
    if (enabled) {
      importLatest()
    }
  }

  /** Imports the file the page links to, unless its day is imported already. */
  fun importLatest(): LocalDate? {
    if (!running.compareAndSet(false, true)) {
      log.info("ProMarket import is already running")
      return null
    }
    try {
      val page = getHtmlDocument(URI(pricesUrl).toURL(), MAX_SIZE, useReaderFallback = false)
      val (fileUrl, date) =
        page.select("a[href]").firstNotNullOfOrNull { link ->
          val href = link.absUrl("href")
          priceFile.find(href)?.let { href to LocalDate.parse(it.groupValues[1]) }
        }
          ?: run {
            log.warn("No ProMarket price file is linked from {}", pricesUrl)
            return null
          }
      val lastImported = repository.chainPriceDate(KzpChains.promarket.id)
      if (lastImported != null && !date.isAfter(lastImported)) {
        return null
      }
      val response = executeHtml(fileUrl) { it.maxBodySize(MAX_SIZE) }
      if (response.statusCode() != 200) {
        log.warn("ProMarket price file {} answered HTTP {}", fileUrl, response.statusCode())
        return null
      }
      val snapshot =
        response.bodyStream().use { KzpFeedParser(settlement).parseCsv(KzpChains.promarket, it) }
      if (snapshot.rows == 0) {
        log.warn("ProMarket price file {} has no rows for settlement {}", fileUrl, settlement)
        return null
      }
      repository.saveSeparateChain(date, snapshot)
      log.info(
        "Imported ProMarket prices for {}: {} stores, {} products",
        date,
        snapshot.stores.size,
        snapshot.products.size,
      )
      return date
    } catch (ex: Exception) {
      log.error("ProMarket import failed", ex)
      return null
    } finally {
      running.set(false)
    }
  }

  companion object {
    // The page is about 0.5 MB and the file about 0.3 MB.
    private const val MAX_SIZE = 8 * 1024 * 1024
  }
}
