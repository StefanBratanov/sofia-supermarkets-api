package com.stefanbratanov.sofiasupermarketsapi.image

import com.cloudinary.Cloudinary
import com.cloudinary.EagerTransformation
import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import org.springframework.cache.annotation.Cacheable
import org.springframework.stereotype.Component

@Log
@Component
class CloudinaryCdnUploader(private val cloudinary: Cloudinary) : CdnUploader {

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

    val imageKey = cdnImageKey(key)
    return cloudinary
      .uploader()
      .upload(
        url,
        mapOf(
          "metadata" to "image_key=$imageKey",
          "folder" to "alcohol",
          "transformation" to EagerTransformation().responsiveWidth(true).height(160),
        ),
      )["secure_url"]
      as String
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
