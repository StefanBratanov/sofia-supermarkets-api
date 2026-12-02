package com.stefanbratanov.sofiasupermarketsapi.image

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.UrlValidator
import com.stefanbratanov.sofiasupermarketsapi.common.checkIfUrlHasAcceptableHttpResponse
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import com.stefanbratanov.sofiasupermarketsapi.interfaces.ImageSearch
import com.stefanbratanov.sofiasupermarketsapi.model.ProductImage
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductImageRepository
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.*
import java.util.Objects.isNull
import java.util.Objects.nonNull
import me.xdrop.fuzzywuzzy.FuzzySearch
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.cache.annotation.Cacheable
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestTemplate

@Log
@Component
class GoogleImageSearch(
  @Value("\${google.image.search.url}") private val googleImageSearchUrl: String,
  @Value("\${google.custom.search.url}") private val googleSearchUrl: String,
  @Value("\${image.fallback.url:}") private val imageFallbackUrl: String,
  private val productImageRepository: ProductImageRepository,
  private val cdnUploader: ObjectProvider<CdnUploader>,
  private val restTemplate: RestTemplate = RestTemplate(),
  private val urlValidator: UrlValidator = UrlValidator(),
) : ImageSearch {

  private val minWidth: Double = 200.0
  private val minHeight: Double = 200.0

  private val imagesRegex = "\\[\"([^,]*)\",\\s*(\\d+),\\s*(\\d+)]".toRegex()

  private val fallbackImageRegex = """"(?:thumburl|url)"\s*:\s*"(https:[^"]+)"""".toRegex()

  private val urlIgnore =
    listOf("https://encrypted", "x-raw-image:").map { it.toRegex(RegexOption.IGNORE_CASE) }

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

    log.info("Querying for an image for {} from Google", query)

    try {
      val urlWithQuery =
        "$googleImageSearchUrl&q=${URLEncoder.encode(query, StandardCharsets.UTF_8)}"
      val googleResultHtml = getHtmlDocument(URL(urlWithQuery)).html()
      val imageLink = findImage(googleResultHtml)
      if (nonNull(imageLink)) {
        if (useDatabase) {
          saveImageToDatabase(query, imageLink)
        }
        return imageLink
      }
    } catch (ex: Exception) {
      log.error("Error querying google image search. Will fallback to custom search", ex)
    }

    log.info("Using custom search to find an image for {} from Google", query)

    val response =
      try {
        restTemplate.exchange(
          "$googleSearchUrl&q={query}",
          HttpMethod.GET,
          null,
          SearchResult::class.java,
          query,
        )
      } catch (httpEx: HttpStatusCodeException) {
        log.error("Error querying google custom search", httpEx)
        ResponseEntity.status(httpEx.statusCode).body(null)
      }

    if (response.statusCode != HttpStatus.OK || !response.hasBody()) {
      log.error(
        "There was an error querying for an image for $query from Google: ${response.statusCode}"
      )
      return saveFallback(query, useDatabase)
    }

    val imageLink =
      response.body!!
        .items
        ?.sortedByDescending {
          if (isNull(it.title)) 0 else FuzzySearch.ratio(query.lowercase(), it.title!!.lowercase())
        }
        ?.firstOrNull {
          val sizeIsGood = it.image.width >= minWidth && it.image.height >= minHeight
          sizeIsGood && it.fileFormat?.equals("image/", ignoreCase = true) == false
        }
        ?.link ?: return saveFallback(query, useDatabase)

    if (useDatabase) {
      saveImageToDatabase(query, imageLink)
    }

    return imageLink
  }

  private fun saveFallback(query: String, useDatabase: Boolean): String? {
    val fallback = fallbackImage(query)
    if (useDatabase && nonNull(fallback)) {
      saveImageToDatabase(query, fallback)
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
