package com.stefanbratanov.sofiasupermarketsapi.common

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Paths
import java.util.Objects.isNull
import kotlin.text.RegexOption.IGNORE_CASE
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.springframework.http.HttpStatus

private val euroTokenRegex = "(?:€|евро(?!\\p{L}))".toRegex(IGNORE_CASE)
private val amountRegex = "\\d+(?:[.,]\\d+)?".toRegex()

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

fun getHtmlDocument(url: URL, maxBodySize: Int? = null): Document {
  if (url.protocol == "file") {
    return Jsoup.parse(Paths.get(url.toURI()).toFile(), StandardCharsets.UTF_8.name())
  }
  val connection =
    Jsoup.connect(url.toExternalForm())
      .timeout(6000)
      .userAgent(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
      )
      .header("Accept-Language", "bg-BG,bg;q=0.9,en;q=0.8")
  maxBodySize?.let { connection.maxBodySize(it) }
  return connection.get()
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
