package com.stefanbratanov.sofiasupermarketsapi.common

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Paths
import java.time.LocalDate
import java.time.ZoneId
import java.util.Objects.isNull
import kotlin.text.RegexOption.IGNORE_CASE
import org.jsoup.Connection
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus

private val log = LoggerFactory.getLogger("com.stefanbratanov.sofiasupermarketsapi.common")

private val euroTokenRegex = "(?:€|евро(?!\\p{L}))".toRegex(IGNORE_CASE)
private val amountRegex = "\\d+(?:[.,]\\d+)?".toRegex()
internal val sofiaZone: ZoneId = ZoneId.of("Europe/Sofia")

fun todayInSofia(): LocalDate = LocalDate.now(sofiaZone)

internal val browserUserAgent =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

// One client for the process. Each Jsoup.connect() builds a new HttpClient and a native
// thread, and the 1GB VM runs out of threads (EAGAIN) once those pile up.
private val htmlSessionLock = Any()
private val htmlSession =
  Jsoup.newSession()
    .userAgent(browserUserAgent)
    .header("Accept-Language", "bg-BG,bg;q=0.9,en;q=0.8")
    .timeout(12000)
    .ignoreHttpErrors(true)
    .ignoreContentType(true)

internal fun executeHtml(url: String, configure: (Connection) -> Unit = {}): Connection.Response {
  synchronized(htmlSessionLock) {
    val request = htmlSession.newRequest().url(url)
    configure(request)
    return request.execute()
  }
}

fun normalizePrice(price: String?): Double? {
  if (price.isNullOrBlank()) {
    return null
  }
  // Live offers print euro first ("0,89 €", "2.55€*", "6,64 € 12,99 лв.").
  // Older strings that only say "лв", or a bare number, stay as they are.
  val euroMatch = euroTokenRegex.find(price)
  if (euroMatch != null) {
    val beforeEuro = price.substring(0, euroMatch.range.first)
    val amount =
      amountRegex.findAll(beforeEuro).lastOrNull()?.value
        ?: amountRegex.find(price.substring(euroMatch.range.last + 1))?.value
    return amount?.replace(',', '.')?.toDoubleOrNull()
  }
  return price
    .replace("(лв|\\*).*".toRegex(IGNORE_CASE), "")
    .replace(',', '.')
    .trim()
    .toDoubleOrNull()
}

fun getHtmlDocument(
  url: URL,
  maxBodySize: Int? = null,
  useReaderFallback: Boolean = true,
  readerUrl: String = "https://r.jina.ai/",
): Document {
  if (url.protocol == "file") {
    return Jsoup.parse(Paths.get(url.toURI()).toFile(), StandardCharsets.UTF_8.name())
  }
  val response =
    executeHtml(url.toExternalForm()) { request -> maxBodySize?.let { request.maxBodySize(it) } }
  val document = response.parse()
  if (response.statusCode() < 400 && !isBotChallenge(document.title(), document.body()?.text())) {
    return document
  }
  if (!useReaderFallback) {
    throw IOException("Direct fetch of $url was blocked (HTTP ${response.statusCode()})")
  }
  log.info(
    "Direct fetch of {} was blocked (HTTP {}). Trying a reader fallback",
    url,
    response.statusCode(),
  )
  return readHtmlViaReader(url, readerUrl) ?: document
}

private fun isBotChallenge(title: String?, body: String?): Boolean {
  val titleText = title.orEmpty()
  val bodyText = body.orEmpty()
  return titleText.contains("Just a moment", ignoreCase = true) ||
    titleText.contains("Attention Required", ignoreCase = true) ||
    bodyText.contains("Performing security verification", ignoreCase = true) ||
    bodyText.contains("challenge-platform", ignoreCase = true)
}

private fun readHtmlViaReader(url: URL, readerUrl: String): Document? {
  return try {
    val response =
      executeHtml("$readerUrl${url.toExternalForm()}") { request ->
        request
          .timeout(25000)
          .maxBodySize(8 * 1024 * 1024)
          .userAgent("SofiaSupermarketsApi/1.0 (https://naoferta.net)")
          .header("Accept", "text/html")
          .header("X-Return-Format", "html")
      }
    if (response.statusCode() != 200) {
      return null
    }
    val html = response.body()
    if (html.isBlank() || isBotChallenge(null, html)) {
      return null
    }
    Jsoup.parse(html, url.toExternalForm())
  } catch (ex: Exception) {
    log.warn("Reader fallback failed for {}", url, ex)
    null
  }
}

private val quantityRegexes =
  listOf(
    "(\\d+\\s*\\+\\s*)?\\d+\\s*(бр(.)?)?\\s*[хx]\\s*[\\d,]+\\s*(кг|бр|л|мл|г|м|ml|g|kg|l)"
      .toRegex(IGNORE_CASE),
    "(\\d+(,|\\.|))?\\d+\\s*(кг|бр|л|мл|г|м|ml|g|kg|l)\\.?(?!оди)".toRegex(IGNORE_CASE),
  )

fun separateNameAndQuantity(name: String): Pair<String?, String?> {
  val matchResult = quantityRegexes.firstNotNullOfOrNull { it.find(name) }

  if (isNull(matchResult)) {
    return Pair(name, null)
  }
  val quantity = matchResult?.value
  val modifiedName = quantity?.let { name.replace(it, "") }
  return Pair(modifiedName?.replace("(за|-)\\s*\$".toRegex(IGNORE_CASE), ""), quantity)
}

fun checkIfUrlHasAcceptableHttpResponse(url: String?): Boolean {
  return try {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    connection.requestMethod = "HEAD"
    connection.instanceFollowRedirects = false
    val responseCode = connection.responseCode
    if (responseCode != HttpURLConnection.HTTP_MOVED_TEMP) {
      val httpStatus = HttpStatus.valueOf(responseCode)
      return !httpStatus.isError
    }
    return connection.getHeaderField("Location")?.let {
      !it.endsWith("suspendedpage.cgi") && checkIfUrlHasAcceptableHttpResponse(it)
    } == true
  } catch (e: Exception) {
    false
  }
}

fun removeDuplicateSubstrings(input: String?): String? {
  return input?.split("\\s+".toRegex())?.distinct()?.joinToString(" ")
}

fun <T> concatenate(vararg lists: List<T>): List<T> {
  return listOf(*lists).flatten()
}
