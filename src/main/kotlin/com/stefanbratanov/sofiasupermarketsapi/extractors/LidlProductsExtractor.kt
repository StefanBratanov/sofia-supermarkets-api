package com.stefanbratanov.sofiasupermarketsapi.extractors

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import com.stefanbratanov.sofiasupermarketsapi.interfaces.UrlProductsExtractor
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import java.net.URI
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.*
import kotlinx.coroutines.*
import org.apache.commons.lang3.StringUtils
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

@Log
@Component("Lidl")
class LidlProductsExtractor(
  @Value("\${lidl.base.url}") private val baseUrl: URL,
  val lidlProductExtractor: LidlProductExtractor,
  val objectMapper: ObjectMapper,
) : UrlProductsExtractor {

  private val sofia = ZoneId.of("Europe/Sofia")
  private val categoryIdRegex = "category\\.id=(\\d+)".toRegex()
  private val searchPathRegex = "/q/api/search\\?[^\"'\\s<]+".toRegex()
  private val userAgent =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

  @OptIn(DelicateCoroutinesApi::class)
  override fun extract(url: URL): List<Product> {
    log.info("Processing Lidl URL: {}", url)

    val document: Document
    val cookies: Map<String, String>
    if (url.protocol == "file") {
      document = getHtmlDocument(url)
      cookies = emptyMap()
    } else {
      val response =
        Jsoup.connect(url.toExternalForm())
          .userAgent(userAgent)
          .header("Accept-Language", "bg-BG,bg;q=0.9,en;q=0.8")
          .timeout(15000)
          .maxBodySize(8 * 1024 * 1024)
          .execute()
      document = response.parse()
      cookies = response.cookies()
    }

    val category = document.title().substringBefore("|").trim().ifBlank { null }
    val cards = extractCards(document, category)
    if (cards.isNotEmpty()) {
      return cards
    }

    if (url.protocol != "file") {
      val categoryId = categoryIdRegex.find(url.query.orEmpty())?.groupValues?.get(1)
      if (categoryId != null) {
        val fromApi = searchCategory(categoryId, url, cookies, category)
        if (fromApi.isNotEmpty()) {
          return fromApi
        }
      }
      val fromEmbedded = searchEmbedded(document, url, cookies, category)
      if (fromEmbedded.isNotEmpty()) {
        return fromEmbedded
      }
    }

    return extractGrid(document, category)
  }

  @OptIn(DelicateCoroutinesApi::class)
  private fun extractCards(document: Document, category: String?): List<Product> {
    val deferredProducts =
      document.select("div[data-selector=PRODUCT]").mapNotNull { card ->
        val picUrl = card.attr("image").takeIf { it.isNotEmpty() }
        card
          .attr("canonicalurl")
          .takeIf { it.isNotEmpty() }
          ?.let { canonicalUrl -> baseUrl.toURI().resolve(canonicalUrl).toURL() }
          ?.let { productUrl ->
            GlobalScope.async {
              lidlProductExtractor.extract(productUrl)?.copy(category = category, picUrl = picUrl)
            }
          }
      }
    return runBlocking { deferredProducts.awaitAll().filterNotNull() }
  }

  private fun searchCategory(
    categoryId: String,
    referer: URL,
    cookies: Map<String, String>,
    category: String?,
  ): List<Product> {
    val first =
      URI(
          "${baseUrl.protocol}://${baseUrl.host}/q/api/search?assortment=BG&locale=bg_BG&version=v2.0.0&sort=storeStartDate&category.id=$categoryId&offset=0&fetchsize=100"
        )
        .toURL()
    return paginate(first, referer, cookies, category)
  }

  private fun searchEmbedded(
    document: Document,
    referer: URL,
    cookies: Map<String, String>,
    category: String?,
  ): List<Product> {
    val html = document.html().replace("&amp;", "&").replace("\\u0026", "&").replace("\\u003D", "=")
    val path = searchPathRegex.find(html)?.value ?: return emptyList()
    val first = baseUrl.toURI().resolve(path).toURL()
    return paginate(first, referer, cookies, category)
  }

  private fun paginate(
    firstUrl: URL,
    referer: URL,
    cookies: Map<String, String>,
    category: String?,
  ): List<Product> {
    val products = mutableListOf<Product>()
    var offset = 0
    var page = 0
    while (page < 30) {
      val pageUrl = withQuery(firstUrl, offset)
      val body = fetchJson(pageUrl, referer, cookies) ?: break
      val tree =
        try {
          objectMapper.readTree(body)
        } catch (ex: Exception) {
          log.warn("Lidl search response was not JSON for {}", pageUrl)
          break
        }
      val items = tree.path("items")
      if (!items.isArray || items.size() == 0) {
        break
      }
      items.forEach { item ->
        productFromGrid(item.path("gridbox").path("data"), category)?.let { products.add(it) }
      }
      val numFoundNode = tree.path("numFound")
      val numFound = if (numFoundNode.isNumber) numFoundNode.asInt() else products.size
      offset += items.size()
      page++
      if (offset >= numFound) {
        break
      }
    }
    return products.distinctBy { "${it.name}|${it.quantity}|${it.price}" }
  }

  private fun withQuery(url: URL, offset: Int): URL {
    val query =
      (url.query ?: "")
        .split("&")
        .filter { it.isNotBlank() && !it.startsWith("offset=") && !it.startsWith("fetchsize=") }
        .plus(listOf("offset=$offset", "fetchsize=100"))
        .joinToString("&")
    return URI("${url.protocol}://${url.host}${url.path}?$query").toURL()
  }

  private fun fetchJson(url: URL, referer: URL, cookies: Map<String, String>): String? {
    return try {
      val response =
        Jsoup.connect(url.toExternalForm())
          .ignoreContentType(true)
          .ignoreHttpErrors(true)
          .timeout(20000)
          .userAgent(userAgent)
          .referrer(referer.toExternalForm())
          // Accept: application/json alone is rejected with HTTP 401.
          .header("Accept", "application/json, text/plain, */*")
          .header("X-Requested-With", "XMLHttpRequest")
          .header("Accept-Language", "bg-BG,bg;q=0.9")
          .cookies(cookies)
          .execute()
      if (response.statusCode() != 200 || response.body().isBlank()) {
        log.warn("Lidl search {} returned HTTP {}", url, response.statusCode())
        null
      } else {
        response.body()
      }
    } catch (ex: Exception) {
      log.error("Lidl search failed for {}", url, ex)
      null
    }
  }

  private fun extractGrid(document: Document, category: String?): List<Product> {
    return document.select("[data-grid-data]").flatMap { element ->
      val raw = element.attr("data-grid-data")
      if (raw.isBlank() || raw == "[object Object]") {
        emptyList()
      } else {
        try {
          val node = objectMapper.readTree(raw)
          val nodes = if (node.isArray) node.iterator().asSequence().toList() else listOf(node)
          nodes.mapNotNull { productFromGrid(it, category) }
        } catch (ex: Exception) {
          log.debug("Skipping Lidl grid data that is not JSON")
          emptyList()
        }
      }
    }
  }

  internal fun productFromGrid(data: JsonNode, fallbackCategory: String?): Product? {
    if (data.isMissingNode || data.isNull) {
      return null
    }
    val name = data.path("fullTitle").textOrNull() ?: data.path("title").textOrNull() ?: return null
    val priceNode = data.path("price")
    val price = priceNode.path("price").doubleOrNull() ?: return null
    val oldPrice =
      listOfNotNull(
          priceNode.path("oldPrice").doubleOrNull(),
          priceNode.path("discount").path("deletedPrice").doubleOrNull(),
        )
        .firstOrNull { it > price }
    val quantity =
      priceNode.path("packaging").path("text").textOrNull()
        ?: priceNode.path("basePrice").path("text").textOrNull()
    val regionPrice = data.path("regionsPrices").path("1").path("currentPrice")
    return Product(
      name = StringUtils.normalizeSpace(name),
      quantity = quantity?.let { StringUtils.normalizeSpace(it) },
      price = price,
      oldPrice = oldPrice,
      category = data.path("category").textOrNull() ?: fallbackCategory,
      picUrl = data.path("image").textOrNull()?.takeIf { it.startsWith("http") },
      validFrom = isoDate(regionPrice.path("startDate")) ?: unixDate(data.path("storeStartDate")),
      validUntil = isoDate(regionPrice.path("endDate")) ?: unixDate(data.path("storeEndDate")),
    )
  }

  private fun isoDate(node: JsonNode): LocalDate? {
    val text = node.textOrNull() ?: return null
    return try {
      Instant.parse(text).atZone(sofia).toLocalDate()
    } catch (_: Exception) {
      try {
        LocalDate.parse(text.take(10))
      } catch (_: Exception) {
        null
      }
    }
  }

  private fun unixDate(node: JsonNode): LocalDate? {
    if (!node.isNumber) {
      return null
    }
    val raw = node.asLong()
    val instant =
      if (raw > 10_000_000_000L) Instant.ofEpochMilli(raw) else Instant.ofEpochSecond(raw)
    return instant.atZone(sofia).toLocalDate()
  }

  private fun JsonNode.textOrNull(): String? {
    if (!isTextual) {
      return null
    }
    return asString().trim().ifBlank { null }
  }

  private fun JsonNode.doubleOrNull(): Double? {
    if (isNumber) {
      return asDouble()
    }
    if (isTextual) {
      return asString().replace(',', '.').toDoubleOrNull()
    }
    return null
  }
}
