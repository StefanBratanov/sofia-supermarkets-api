package com.stefanbratanov.sofiasupermarketsapi.image

import com.cloudinary.Cloudinary
import com.cloudinary.EagerTransformation
import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.executeHtml
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import org.springframework.cache.annotation.Cacheable
import org.springframework.stereotype.Component

@Log
@Component
class CloudinaryCdnUploader(private val cloudinary: Cloudinary) : CdnUploader {

  private val maxImageBytes = 10 * 1024 * 1024

  @Cacheable("cdnImages", unless = "#result == null")
  override fun findExisting(key: String): String? {
    return try {
      existingUrl(key)
    } catch (ex: Exception) {
      log.error("Error searching CDN for {}", key, ex)
      null
    }
  }

  @Cacheable("cdnImages")
  @Suppress("UNCHECKED_CAST")
  override fun upload(key: String, url: String): String {
    existingUrl(key)?.let {
      log.info("Found a result for {} in CDN", key)
      return it
    }

    log.info("Uploading image for {} to CDN", key)

    return try {
      uploadToCloudinary(url, key)
    } catch (ex: Exception) {
      // Cloudinary downloads the URL from its own servers, which some image hosts refuse.
      log.warn(
        "CDN could not fetch {} for {} ({}). Uploading the image downloaded here instead",
        url,
        key,
        ex.message,
      )
      val bytes = downloadImage(url) ?: throw ex
      uploadToCloudinary(bytes, key)
    }
  }

  private fun uploadToCloudinary(file: Any, key: String): String {
    return cloudinary
      .uploader()
      .upload(
        file,
        mapOf(
          "metadata" to "image_key=${cdnImageKey(key)}",
          "folder" to "alcohol",
          "transformation" to EagerTransformation().responsiveWidth(true).height(160),
        ),
      )["secure_url"]
      as String
  }

  internal fun downloadImage(url: String): ByteArray? {
    return try {
      val response =
        executeHtml(url) { request ->
          request.maxBodySize(maxImageBytes).header("Accept", "image/*,*/*;q=0.8")
        }
      val contentType = response.contentType().orEmpty()
      if (response.statusCode() != 200 || !contentType.startsWith("image/")) {
        log.warn("Could not download image {}: HTTP {} {}", url, response.statusCode(), contentType)
        return null
      }
      response.bodyAsBytes()
    } catch (ex: Exception) {
      log.warn("Could not download image {}: {}", url, ex.message)
      null
    }
  }

  @Suppress("UNCHECKED_CAST")
  private fun existingUrl(key: String): String? {
    val imageKey = cdnImageKey(key)
    val searchResult =
      cloudinary.search().expression("metadata.image_key=\"${imageKey}\"").execute()["resources"]
        as List<Map<Any, Any>>
    if (searchResult.isEmpty()) {
      return null
    }
    return searchResult.first()["secure_url"] as String
  }

  private fun cdnImageKey(key: String): String {
    return if (key.length >= 100) key.substring(0, 100) else key
  }
}
