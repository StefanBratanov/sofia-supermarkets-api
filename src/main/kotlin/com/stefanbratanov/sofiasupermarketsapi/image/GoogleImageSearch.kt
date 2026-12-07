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
import jakarta.annotation.PreDestroy
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.*
import java.util.Base64
import java.util.Objects.isNull
import java.util.Objects.nonNull
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.text.RegexOption.IGNORE_CASE
import me.xdrop.fuzzywuzzy.FuzzySearch
import org.apache.commons.lang3.StringUtils
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.cache.CacheManager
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
  private val cacheManager: CacheManager? = null,
  private val restTemplate: RestTemplate = RestTemplate(),
  private val urlValidator: UrlValidator = UrlValidator(),
  private val clock: Clock = Clock.systemUTC(),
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
  // Brave answers 429 after about 8 quick searches and lets more through later, so wait an hour.
  private val braveBackoff = Duration.ofHours(1)
  private var braveBlockedUntil: Instant = Instant.MIN
  // Brave searches run one at a time in the background, 30 seconds apart, so the scheduled
  // runs and API requests never wait for them. Guarded by braveLock: product key -> web query.
  private val braveInterval = Duration.ofSeconds(30)
  private val braveQueue = LinkedHashMap<String, String>()
  private val maxBraveQueue = 500
  // Products neither Brave nor Wikimedia found are not searched again for a while.
  private val braveMisses = HashMap<String, Instant>()
  private val braveRetryAfterMiss = Duration.ofHours(6)
  private val customSearchLock = Any()
  private var customSearchBlockedOn: LocalDate? = null

  private val braveWorker: ScheduledExecutorService? =
    if (braveImageSearchUrl.isBlank()) {
      null
    } else {
      Executors.newSingleThreadScheduledExecutor { runnable ->
          Thread(runnable, "brave-image-search").apply { isDaemon = true }
        }
        .also {
          it.scheduleWithFixedDelay(
            { processNextBraveSearch() },
            braveInterval.toSeconds(),
            braveInterval.toSeconds(),
            TimeUnit.SECONDS,
          )
        }
    }

  @PreDestroy
  fun stopBraveWorker() {
    braveWorker?.shutdownNow()
  }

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
        val status = httpEx.statusCode.value()
        val reason = StringUtils.normalizeSpace(httpEx.responseBodyAsString).take(300)
        if (status == 429 || status == 403) {
          // 403 comes back for every query when the key or project is refused, so stop for
          // the day as with a used quota.
          synchronized(customSearchLock) { customSearchBlockedOn = todayInSofia() }
          log.warn(
            "Google Custom Search refused the request with HTTP {}: {}. Skipping it for the rest of the day",
            status,
            reason,
          )
        } else {
          log.error("Error querying google custom search: {} {}", httpEx.statusCode, reason)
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
    if (braveImageSearchUrl.isNotBlank()) {
      // The background search saves what it finds, and a later run reads it from the database.
      queueBraveSearch(cacheKey, webQuery)
      return null
    }
    return saveFallback(cacheKey, webQuery, useDatabase)
  }

  private fun queueBraveSearch(cacheKey: String, webQuery: String) {
    synchronized(braveLock) {
      val lastMiss = braveMisses[cacheKey]
      if (lastMiss != null && clock.instant().isBefore(lastMiss.plus(braveRetryAfterMiss))) {
        return
      }
      if (braveQueue.containsKey(cacheKey) || braveQueue.size >= maxBraveQueue) {
        return
      }
      braveQueue[cacheKey] = webQuery
      log.info("Queued a Brave image search for {} ({} waiting)", cacheKey, braveQueue.size)
    }
  }

  internal fun braveQueueSize(): Int {
    synchronized(braveLock) {
      return braveQueue.size
    }
  }

  // Runs every 30 seconds on the background thread: one Brave search, then Wikimedia if Brave
  // finds nothing. An exception must not escape, or the executor stops scheduling the task.
  internal fun processNextBraveSearch() {
    try {
      val (cacheKey, webQuery) =
        synchronized(braveLock) {
          val now = clock.instant()
          braveMisses.values.removeIf { !now.isBefore(it.plus(braveRetryAfterMiss)) }
          if (braveBlocked() || braveQueue.isEmpty()) {
            return
          }
          val next = braveQueue.entries.first()
          braveQueue.remove(next.key)
          next.key to next.value
        }

      val image =
        braveImage(webQuery)
          ?: if (braveBlocked()) {
            // Rate limited on this search: keep the product for after the backoff.
            synchronized(braveLock) { braveQueue.putIfAbsent(cacheKey, webQuery) }
            return
          } else {
            fallbackImage(webQuery)
          }

      if (image == null) {
        synchronized(braveLock) { braveMisses[cacheKey] = clock.instant() }
        log.info("No image found for {} on Brave or Wikimedia", cacheKey)
        return
      }
      saveImageToDatabase(cacheKey, image)
      // Drop any cached (or broken) URL so the next run reads the new image from the database.
      cacheManager?.getCache("productImages")?.evict(cacheKey)
    } catch (ex: Exception) {
      log.error("Error in the background Brave image search", ex)
    }
  }

  internal fun blockBraveAfterRateLimit() {
    synchronized(braveLock) { braveBlockedUntil = clock.instant().plus(braveBackoff) }
  }

  internal fun braveBlocked(): Boolean {
    synchronized(braveLock) {
      return clock.instant().isBefore(braveBlockedUntil)
    }
  }

  private fun braveImage(query: String): String? {
    if (braveImageSearchUrl.isBlank() || braveBlocked()) {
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

  // Called only from the background thread, which keeps the 30 second gap between searches.
  private fun fetchBraveHtml(searchUrl: String): String? {
    if (braveBlocked()) {
      return null
    }
    val response =
      executeHtml(searchUrl) { request ->
        request
          .timeout(12000)
          .userAgent(browserUserAgent)
          .header("Accept", "text/html,application/xhtml+xml")
          .header("Accept-Language", "bg-BG,bg;q=0.9,en;q=0.8")
      }
    if (response.statusCode() == 429) {
      blockBraveAfterRateLimit()
      log.warn(
        "Brave image search is rate limited. Skipping it for {} minutes",
        braveBackoff.toMinutes(),
      )
      return null
    }
    if (response.statusCode() >= 400) {
      log.warn("Brave image search returned HTTP {}", response.statusCode())
      return null
    }
    return response.body()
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
