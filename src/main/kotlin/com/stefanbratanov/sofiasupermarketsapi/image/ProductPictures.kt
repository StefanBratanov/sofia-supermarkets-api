package com.stefanbratanov.sofiasupermarketsapi.image

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import com.stefanbratanov.sofiasupermarketsapi.interfaces.ImageSearch
import org.springframework.stereotype.Component

/** Finds a picture for a product that the scraper found none for. */
@Log
@Component
class ProductPictures(private val imageSearch: ImageSearch, private val cdnUploader: CdnUploader) {

  /**
   * Searches by name and quantity, the key the image cache, the database and the CDN use. With
   * [useCdn] the picture is copied to the CDN, and the search result is used if that fails.
   */
  fun find(name: String, quantity: String?, useCdn: Boolean = true): String? {
    val productKey = "$name ${quantity.orEmpty()}".trim()
    val picUrl = imageSearch.search(productKey) ?: return null
    if (!useCdn) {
      return picUrl
    }
    return try {
      cdnUploader.upload(productKey, picUrl)
    } catch (ex: Exception) {
      log.error("Error while uploading to CDN. Will fallback to Google search result", ex)
      picUrl
    }
  }
}
