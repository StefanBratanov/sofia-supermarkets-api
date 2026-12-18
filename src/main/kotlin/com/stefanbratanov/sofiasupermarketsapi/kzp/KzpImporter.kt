package com.stefanbratanov.sofiasupermarketsapi.kzp

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.todayInSofia
import jakarta.annotation.PreDestroy
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Imports the daily price file that large retailers must report to the КЗП (art. 68п of the
 * Consumer Protection Act), published at kolkostruva.bg/opendata. One file per day, about 20 MB.
 * The hourly check downloads nothing once the latest day is imported.
 */
@Log
@Component
class KzpImporter(
  private val repository: KzpRepository,
  @Value("\${kzp.enabled:true}") private val enabled: Boolean,
  @Value("\${kzp.opendata.url:https://kolkostruva.bg/opendata_files/}") private val baseUrl: String,
  @Value("\${kzp.settlement:68134}") private val settlement: String,
  @Value("\${kzp.history.days:90}") private val historyDays: Long,
  private val today: () -> LocalDate = { todayInSofia() },
) {

  private val running = AtomicBoolean(false)
  private val httpClient =
    HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(20))
      .followRedirects(HttpClient.Redirect.NORMAL)
      .build()

  @Scheduled(
    initialDelayString = "\${kzp.initial.delay:PT2M}",
    fixedDelayString = "\${kzp.check.interval:PT1H}",
  )
  fun scheduledImport() {
    if (enabled) {
      importLatest()
    }
  }

  /** Imports the newest file not imported yet. Returns the imported day, or null. */
  fun importLatest(): LocalDate? {
    if (!running.compareAndSet(false, true)) {
      log.info("КЗП import is already running")
      return null
    }
    try {
      val lastImported = repository.lastImportedDate()
      // A day's file appears during that day or the next, so look back a few days.
      for (daysBack in 0L..3L) {
        val date = today().minusDays(daysBack)
        if (lastImported != null && !date.isAfter(lastImported)) {
          return null
        }
        if (importDay(date)) {
          return date
        }
      }
      return null
    } catch (ex: Exception) {
      log.error("КЗП import failed", ex)
      return null
    } finally {
      running.set(false)
    }
  }

  private fun importDay(date: LocalDate): Boolean {
    val url = "$baseUrl$date.zip"
    val request =
      HttpRequest.newBuilder(URI(url))
        .timeout(Duration.ofMinutes(3))
        .header("User-Agent", "SofiaSupermarketsApi/1.0 (https://naoferta.net)")
        .GET()
        .build()
    val response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream())
    response.body().use { body ->
      if (response.statusCode() != 200) {
        log.info("No КЗП file for {} yet (HTTP {})", date, response.statusCode())
        return false
      }
      val started = System.nanoTime()
      val snapshots = KzpFeedParser(settlement).parse(body)
      if (snapshots.isEmpty()) {
        log.warn("КЗП file for {} has no rows for settlement {}", date, settlement)
        return false
      }
      repository.save(date, snapshots.values, historyDays)
      log.info(
        "Imported КЗП prices for {}: {} chains, {} rows, {} products in {} s",
        date,
        snapshots.size,
        snapshots.values.sumOf { it.rows },
        snapshots.values.sumOf { it.products.size },
        Duration.ofNanos(System.nanoTime() - started).toSeconds(),
      )
      return true
    }
  }

  @PreDestroy
  fun close() {
    httpClient.close()
  }
}
