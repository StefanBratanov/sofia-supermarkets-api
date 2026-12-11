package com.stefanbratanov.sofiasupermarketsapi.brochure

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.copyURLToFile
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import com.stefanbratanov.sofiasupermarketsapi.common.todayInSofia
import com.stefanbratanov.sofiasupermarketsapi.interfaces.BrochureDownloader
import com.stefanbratanov.sofiasupermarketsapi.interfaces.BrochureDownloader.Brochure
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.format.DateTimeFormatter.ofPattern
import kotlin.text.RegexOption.DOT_MATCHES_ALL
import kotlin.text.RegexOption.IGNORE_CASE
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

internal fun brochureIsCurrent(
  start: LocalDate?,
  end: LocalDate?,
  today: LocalDate = todayInSofia(),
): Boolean {
  if (start == null || end == null) {
    return true
  }
  return !today.isBefore(start) && !today.isAfter(end)
}

private val initialPoliciesRegex =
  "var\\s+initialPolicies\\s*=\\s*(\\[.*?]);".toRegex(DOT_MATCHES_ALL)

private val jsonMapper = JsonMapper.builder().build()

/**
 * A FlippingBook page carries signed CloudFront policies for the book's files. The PDF sits under
 * the "-private/" prefix at common/downloads/publication.pdf, so its link can be built from the
 * page without running the page's JavaScript in a browser.
 */
internal fun flippingBookPdfUrl(pageHtml: String): URL? {
  val policiesJson = initialPoliciesRegex.find(pageHtml)?.groupValues?.get(1) ?: return null
  val policy =
    jsonMapper.readTree(policiesJson).firstOrNull {
      it.path("PathPrefix").asString().endsWith("-private/")
    } ?: return null
  // PathPrefix has no scheme: "://d17lvj5xn8sco6.cloudfront.net/.../0071D4BF-private/".
  // CloudFront's policy and signature are already URL-safe, so they go in as they are.
  val prefix = policy.path("PathPrefix").asString()
  val query =
    listOf("Key-Pair-Id" to "KeyId", "Policy" to "Policy", "Signature" to "Signature").joinToString(
      "&"
    ) { (param, field) ->
      "$param=${policy.path(field).asString()}"
    }
  return URI("https${prefix}common/downloads/publication.pdf?$query").toURL()
}

@Log
@Component
class FantasticoBrochureDownloader(@Value("\${fantastico.url}") private val url: URL) :
  BrochureDownloader {

  private val yearPattern = ofPattern("d.MM.yyyy")

  private val brochureNamesToIgnore =
    listOf("Само за (?!София)".toRegex(IGNORE_CASE), "Легенда цени".toRegex(IGNORE_CASE))

  override fun download(): List<Brochure> {
    val htmlDoc = getHtmlDocument(url)
    val brochures =
      htmlDoc.select("div.brochure-container.first div.hold-options").filter { card ->
        val brochureTitle = card.selectFirst("p.brochure-title")?.text()
        val ignored = brochureNamesToIgnore.any { rgx -> brochureTitle?.contains(rgx) == true }
        if (ignored) {
          log.info("Ignoring {} because it is not applicable", brochureTitle)
          return@filter false
        }
        val range = extractDateRange(card.selectFirst("div.brochure-description")?.text())
        val current = brochureIsCurrent(range?.first, range?.second)
        if (!current) {
          log.info(
            "Ignoring {} because it runs {} to {}",
            brochureTitle,
            range?.first,
            range?.second,
          )
        }
        current
      }
    if (brochures.isEmpty()) {
      log.info("No current Fantastico brochures found at {}", url)
      return emptyList()
    }

    return brochures.mapNotNull {
      val brochureDescription = it.selectFirst("div.brochure-description")?.text()
      val dateRange = extractDateRange(brochureDescription)
      log.info("Fantastico brochure is valid from ${dateRange?.first} until ${dateRange?.second}")

      val flippingBookUrl = it.attr("data-url")
      try {
        downloadFlippingBook(flippingBookUrl)?.let { path ->
          Brochure(path, dateRange?.first, dateRange?.second)
        }
      } catch (ex: Exception) {
        // One brochure failing should not lose the others.
        log.error("Could not download the Fantastico brochure at {}", flippingBookUrl, ex)
        null
      }
    }
  }

  private fun downloadFlippingBook(flippingBookUrl: String): Path? {
    log.info("Reading flipping book page {}", flippingBookUrl)
    val pageScripts =
      getHtmlDocument(URI(flippingBookUrl).toURL()).select("script").joinToString("\n") {
        it.data()
      }
    val downloadUrl = flippingBookPdfUrl(pageScripts)
    if (downloadUrl == null) {
      log.warn("No PDF download link on flipping book page {}", flippingBookUrl)
      return null
    }

    log.info("Downloading brochure from {}", downloadUrl)
    val downloadPath = Files.createTempFile("fantastico-brochure-", ".pdf")
    val downloadedBytes =
      try {
        copyURLToFile(downloadUrl, downloadPath)
      } catch (ex: Exception) {
        Files.deleteIfExists(downloadPath)
        throw ex
      }
    log.info("Downloaded brochure to {} ({} bytes)", downloadPath, downloadedBytes)
    return downloadPath
  }

  private fun extractDateRange(description: String?): Pair<LocalDate?, LocalDate?>? {
    return description
      ?.trim()
      ?.let { "(\\d+.\\d+\\.?(\\.\\d+)?)\\s*-\\s*(\\d+.\\d+\\.\\d+)".toRegex().find(it) }
      ?.let {
        try {
          val start = addYearIfApplicable(it.groupValues[1])
          val end = addYearIfApplicable(it.groupValues[3])
          val startDate = LocalDate.parse(start, yearPattern)
          val endDate = LocalDate.parse(end, yearPattern)
          Pair(startDate, endDate)
        } catch (ex: Exception) {
          log.error("Error while parsing dates from: ${it.groupValues[0]}", ex)
          Pair(null, null)
        }
      }
  }

  private fun addYearIfApplicable(input: String): String {
    return input.replace("(\\.|(?<=\\.\\d{2}))\$".toRegex(), ".${todayInSofia().year}")
  }
}
