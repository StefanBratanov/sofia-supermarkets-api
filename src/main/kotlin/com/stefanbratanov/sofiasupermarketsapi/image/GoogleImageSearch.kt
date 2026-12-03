package com.stefanbratanov.sofiasupermarketsapi.image

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.UrlValidator
import com.stefanbratanov.sofiasupermarketsapi.common.browserUserAgent
import com.stefanbratanov.sofiasupermarketsapi.common.checkIfUrlHasAcceptableHttpResponse
import com.stefanbratanov.sofiasupermarketsapi.common.executeHtml
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import com.stefanbratanov.sofiasupermarketsapi.common.todayInSofia
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import com.stefanbratanov.sofiasupermarketsapi.interfaces.ImageSearch
import com.stefanbratanov.sofiasupermarketsapi.model.ProductImage
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductImageRepository
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.*
import java.util.Base64
import java.util.Objects.isNull
import java.util.Objects.nonNull
import kotlin.text.RegexOption.IGNORE_CASE
import me.xdrop.fuzzywuzzy.FuzzySearch
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.cache.annotation.Cacheable
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestTemplate

@Log
@Component
class GoogleImageSearch(
  @Value("\${google.image.search.url}") private val googleImageSearchUrl: String,
  @Value("\${google.custom.search.url:}") private val googleSearchUrl: String,
  @Value("\${image.fallback.url:}") private val imageFallbackUrl: String,
  @Value("\${brave.image.search.url:}") private val braveImageSearchUrl: String,
  private val productImageRepository: ProductImageRepository,
  private val cdnUploader: ObjectProvider<CdnUploader>,
  private val restTemplate: RestTemplate = RestTemplate(),
  private val urlValidator: UrlValidator = UrlValidator(),
) : ImageSearch {

  private val minWidth: Double = 200.0
  private val minHeight: Double = 200.0

  private val imagesRegex = "\\[\"([^,]*)\",\\s*(\\d+),\\s*(\\d+)]".toRegex()

  private val fallbackImageRegex = """"(?:thumburl|url)"\s*:\s*"(https:[^"]+)"""".toRegex()

  // Brave splits the original URL's base64 across path segments: g:ce/aHR0cHM6Ly8/d3d3...
  private val braveImageRegex = "g:ce/((?:aHR0c)[A-Za-z0-9_/-]{10,})".toRegex()

  private val urlIgnore =
    listOf("https://encrypted", "x-raw-image:").map { it.toRegex(IGNORE_CASE) }

  private val imageFileRegex = "\\.(?:jpe?g|png|webp|gif)(?:$|[?&#])".toRegex(IGNORE_CASE)

  private val queryCutMarkers =
    listOf(
      "произход",
      "температура",
      "цена за",
      "биоразградим",
      "да консумира",
      "в които се поставят",
      "не са включени",
      "годишна възраст",
    )

  private val braveLock = Any()
  private var nextBraveRequestAt = 0L
  private var braveBlockedOn: LocalDate? = null
  private val customSearchLock = Any()
  private var customSearchBlockedOn: LocalDate? = null

  @Cacheable("productImages", unless = "#result == null")
  override fun search(query: String): String? {
    return search(query, true)
  }

  fun search(query: String, useDatabase: Boolean): String? {
    val maybeProductImage =
      if (useDatabase) {
        productImageRepository.findById(query)
      } else {
        Optional.empty()
      }

    val storedUrl = maybeProductImage.orElse(null)?.url
    if (!storedUrl.isNullOrBlank()) {
      log.info("Retrieved image url for {} from database", query)
      return storedUrl
    }

    cdnUploader.ifAvailable?.findExisting(query)?.let { existing ->
      log.info("Retrieved image url for {} from CDN", query)
      if (useDatabase) {
        saveImageToDatabase(query, existing)
      }
      return existing
    }

    // The cache and CDN stay keyed by the original product text. Web searches use a shorter
    // line, because brochure sentences ("Произход", drinking-age notes) miss the product photo.
    val webQuery = imageWebQuery(query)
    val fromGoogle = googleHtmlImage(webQuery) ?: customSearchImage(webQuery)
    if (fromGoogle != null) {
      if (useDatabase) {
        saveImageToDatabase(query, fromGoogle)
      }
      return fromGoogle
    }

    return braveOrFallback(query, webQuery, useDatabase)
  }

  internal fun imageWebQuery(productKey: String): String {
    var text = productKey.replace("\\s+".toRegex(), " ").trim()
    val lower = text.lowercase()
    val cutAt =
      queryCutMarkers.mapNotNull { marker -> lower.indexOf(marker).takeIf { it >= 12 } }.minOrNull()
    if (cutAt != null) {
      text = text.substring(0, cutAt)
    }
    text = text.trim(' ', '.', ',', ';', '-', '–', ':', '|')
    if (text.length > 140) {
      val shortened = text.substring(0, 140)
      val lastSpace = shortened.lastIndexOf(' ')
      text = if (lastSpace > 40) shortened.substring(0, lastSpace) else shortened
    }
    return text.ifBlank { productKey.trim().take(140) }
  }

  private fun googleHtmlImage(webQuery: String): String? {
    // tbm=isch now redirects to udm=2 and returns a JavaScript page with no image URLs.
    if (googleImageSearchUrl.contains("tbm=isch")) {
      return null
    }
    log.info("Querying for an image for {} from Google", webQuery)
    return try {
      val urlWithQuery =
        "$googleImageSearchUrl&q=${URLEncoder.encode(webQuery, StandardCharsets.UTF_8)}"
      val googleResultHtml = getHtmlDocument(URL(urlWithQuery)).html()
      findImage(googleResultHtml)
    } catch (ex: Exception) {
      log.error("Error querying google image search. Will try Brave", ex)
      null
    }
  }

  private fun customSearchBlockedToday(): Boolean {
    synchronized(customSearchLock) {
      return customSearchBlockedOn == todayInSofia()
    }
  }

  private fun customSearchImage(webQuery: String): String? {
    if (googleSearchUrl.isBlank() || !customSearchConfigured() || customSearchBlockedToday()) {
      return null
    }
    log.info("Using custom search to find an image for {} from Google", webQuery)
    val response =
      try {
        restTemplate.exchange(
          "$googleSearchUrl&q={query}",
          HttpMethod.GET,
          null,
          SearchResult::class.java,
          webQuery,
        )
      } catch (httpEx: HttpStatusCodeException) {
        if (httpEx.statusCode.value() == 429) {
          synchronized(customSearchLock) { customSearchBlockedOn = todayInSofia() }
          log.warn(
            "Google image quota is used for today. Later products will use Brave and Wikimedia"
          )
        } else {
          log.error("Error querying google custom search: {}", httpEx.statusCode)
        }
        return null
      }

    if (response.statusCode != HttpStatus.OK || !response.hasBody()) {
      log.error(
        "There was an error querying for an image for $webQuery from Google: ${response.statusCode}"
      )
      return null
    }

    return response.body!!
      .items
      ?.sortedByDescending {
        if (isNull(it.title)) 0 else FuzzySearch.ratio(webQuery.lowercase(), it.title!!.lowercase())
      }
      ?.firstOrNull {
        val sizeIsGood = it.image.width >= minWidth && it.image.height >= minHeight
        sizeIsGood && it.fileFormat?.equals("image/", ignoreCase = true) == false
      }
      ?.link
  }

  private fun customSearchConfigured(): Boolean {
    val key = "[&?]key=([^&]*)".toRegex().find(googleSearchUrl)?.groupValues?.get(1)
    return key == null || key.isNotBlank()
  }

  private fun braveOrFallback(cacheKey: String, webQuery: String, useDatabase: Boolean): String? {
    val brave = braveImage(webQuery)
    if (brave != null) {
      if (useDatabase) {
        saveImageToDatabase(cacheKey, brave)
      }
      return brave
    }
    return saveFallback(cacheKey, webQuery, useDatabase)
  }

  internal fun blockBraveForToday() {
    synchronized(braveLock) { braveBlockedOn = todayInSofia() }
  }

  private fun braveBlockedToday(): Boolean {
    synchronized(braveLock) {
      return braveBlockedOn == todayInSofia()
    }
  }

  private fun braveImage(query: String): String? {
    if (braveImageSearchUrl.isBlank() || braveBlockedToday()) {
      return null
    }
    log.info("Querying Brave image search for {}", query)
    return try {
      val searchUrl = "$braveImageSearchUrl${URLEncoder.encode(query, StandardCharsets.UTF_8)}"
      val html = fetchBraveHtml(searchUrl) ?: return null
      firstBraveImage(html)
    } catch (ex: Exception) {
      log.error("Error querying Brave image search for {}", query, ex)
      null
    }
  }

  private fun fetchBraveHtml(searchUrl: String): String? {
    synchronized(braveLock) {
      if (braveBlockedOn == todayInSofia()) {
        return null
      }
      val wait = nextBraveRequestAt - System.currentTimeMillis()
      if (wait > 0) {
        Thread.sleep(wait)
      }
      val response =
        executeHtml(searchUrl) { request ->
          request
            .timeout(12000)
            .userAgent(browserUserAgent)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", "bg-BG,bg;q=0.9,en;q=0.8")
        }
      nextBraveRequestAt = System.currentTimeMillis() + 1500
      if (response.statusCode() == 429) {
        braveBlockedOn = todayInSofia()
        log.warn("Brave image search is rate limited for today. Later products will use Wikimedia")
        return null
      }
      if (response.statusCode() >= 400) {
        log.warn("Brave image search returned HTTP {}", response.statusCode())
        return null
      }
      return response.body()
    }
  }

  internal fun firstBraveImage(html: String): String? {
    return braveImageRegex
      .findAll(html)
      .mapNotNull { decodeBraveImagePath(it.groupValues[1]) }
      .firstOrNull { acceptableImageUrl(it) }
  }

  internal fun acceptableImageUrl(candidate: String): Boolean {
    if (!candidate.startsWith("https://") || candidate.contains(".svg", ignoreCase = true)) {
      return false
    }
    if (!urlValidator.isValid(candidate)) {
      return false
    }
    // Image hosts often answer HEAD with 403 or 405. A real image extension is enough.
    if (imageFileRegex.containsMatchIn(candidate)) {
      return true
    }
    return checkIfUrlHasAcceptableHttpResponse(candidate)
  }

  internal fun decodeBraveImagePath(value: String): String? {
    return try {
      val compact = value.replace("/", "")
      val normalized = compact.replace('-', '+').replace('_', '/')
      val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
      String(Base64.getDecoder().decode(padded), StandardCharsets.UTF_8).takeIf {
        it.startsWith("https://")
      }
    } catch (_: Exception) {
      null
    }
  }

  private fun saveFallback(cacheKey: String, webQuery: String, useDatabase: Boolean): String? {
    val fallback = fallbackImage(webQuery)
    if (useDatabase && nonNull(fallback)) {
      saveImageToDatabase(cacheKey, fallback)
    }
    return fallback
  }

  private fun fallbackImage(query: String): String? {
    if (imageFallbackUrl.isBlank()) {
      return null
    }
    return try {
      val requestUrl = imageFallbackUrl + URLEncoder.encode(query, StandardCharsets.UTF_8)
      val headers =
        HttpHeaders().apply {
          set(HttpHeaders.USER_AGENT, "SofiaSupermarketsApi/1.0 (https://naoferta.net)")
          set(HttpHeaders.ACCEPT, "application/json")
        }
      val body =
        restTemplate
          .exchange(URI(requestUrl), HttpMethod.GET, HttpEntity<Void>(headers), String::class.java)
          .body
          .orEmpty()
      fallbackImageRegex.find(body)?.groupValues?.get(1)?.replace("\\/", "/")?.takeUnless {
        it.contains(".pdf", ignoreCase = true)
      }
    } catch (ex: Exception) {
      log.error("Error querying image fallback for {}", query, ex)
      null
    }
  }

  fun findImage(html: String): String? {
    return imagesRegex
      .findAll(html)
      .filter {
        urlIgnore.any { regex ->
          val imageUrl = it.groups[1]?.value
          imageUrl?.contains(regex) == false
        }
      }
      .filter {
        val width = it.groups[2]?.value?.toDouble()
        val height = it.groups[3]?.value?.toDouble()
        compareValues(width, minWidth) >= 0 && compareValues(height, minHeight) >= 0
      }
      .map { it.groups[1]?.value }
      .firstOrNull {
        urlValidator.isValid(it) &&
          it?.let { url -> checkIfUrlHasAcceptableHttpResponse(url) } == true
      }
  }

  fun saveImageToDatabase(query: String, imageLink: String?) {
    val toSave = ProductImage(query, imageLink)
    log.info("Saving image for {} to database", query)
    productImageRepository.save(toSave)
  }

  data class SearchResult(val items: List<ResultItem>?)

  data class ResultItem(
    val title: String?,
    val link: String?,
    val fileFormat: String?,
    val image: Image,
  )

  data class Image(val height: Double, val width: Double)
}
