package com.stefanbratanov.sofiasupermarketsapi.offers

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.image.ProductPictures
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductStoreRepository
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Turns what a chain's scraper found into stored offers: classifies them, drops obvious parsing
 * errors, keeps the pictures found before and searches for missing ones.
 */
@Log
@Component
class OfferUpdater(
  private val productStoreRepository: ProductStoreRepository,
  private val repository: OfferRepository,
  private val alcoholClassifier: AlcoholClassifier,
  private val foodClassifier: FoodClassifier,
  private val productPictures: ProductPictures,
  // Picture searches are rate limited, so only offers in these groups get one.
  @Value("\${offers.images.groups:alcohol}") private val imageGroups: List<String>,
) {

  private val stored = ConcurrentHashMap<Supermarket, Date>()
  private val addingPictures = AtomicBoolean(false)

  /** Stores the products of the chain's last scraper run, unless they are stored already. */
  fun update(supermarket: Supermarket) {
    try {
      val productStore = productStoreRepository.findById(supermarket.title).orElse(null)
      val products = productStore?.products
      val scrapedAt = productStore?.updatedAt ?: Date()
      if (products.isNullOrEmpty() || stored[supermarket] == scrapedAt) {
        return
      }
      val pictures = repository.pictures(supermarket.id)
      // Kaufland lists the same offer on several pages, and in more than one brochure group
      // ("Алкохолни напитки" and "Разнообразие от бира"), so the first one is kept.
      val distinct = products.distinctBy { listOf(it.name, it.quantity, it.price, it.oldPrice) }
      val offers = distinct.mapNotNull { toOffer(supermarket, it, pictures) }
      repository.replace(supermarket.id, offers, scrapedAt.toInstant())
      stored[supermarket] = scrapedAt
      log.info(
        "Stored {} offers for {} ({} duplicates and {} parsing errors left out)",
        offers.size,
        supermarket.title,
        products.size - distinct.size,
        distinct.size - offers.size,
      )
      addPictures()
    } catch (ex: Exception) {
      log.error("Could not store the offers of {}", supermarket.title, ex)
    }
  }

  /**
   * Searches pictures for offers without one. Found pictures are cached by name and quantity, so
   * the /products endpoints get them as well.
   */
  @Scheduled(cron = "\${offers.images.cron}")
  fun addPictures() {
    if (!addingPictures.compareAndSet(false, true)) {
      return
    }
    try {
      val missing =
        repository.withoutPicture(imageGroups).distinctBy {
          OfferRepository.pictureKey(it.name, it.quantity)
        }
      val found =
        missing.count { offer ->
          productPictures.find(offer.name, offer.quantity)?.let {
            repository.setPicture(offer.name, offer.quantity, it)
          } != null
        }
      if (missing.isNotEmpty()) {
        log.info("Found pictures for {} of {} offers without one", found, missing.size)
      }
    } catch (ex: Exception) {
      log.error("Could not add pictures to offers", ex)
    } finally {
      addingPictures.set(false)
    }
  }

  private fun toOffer(
    supermarket: Supermarket,
    product: Product,
    pictures: Map<String, String>,
  ): NewOffer? {
    val name = product.name
    val price = product.price?.takeIf { it in VALID_PRICES }
    if (name.isBlank() || (product.price != null && price == null)) {
      return null
    }
    val oldPrice = product.oldPrice?.takeIf { it in VALID_PRICES }
    val discount = discount(price, oldPrice)
    if (discount != null && discount >= MAX_DISCOUNT) {
      // Almost always two prices of different products read together from a brochure.
      log.debug("Dropping {} with a discount of {}%", name, discount)
      return null
    }
    val sourceCategory = product.category?.takeIf { it.isNotBlank() }
    val alcohol = alcoholClassifier.categorize(supermarket.title, product)
    val food = if (alcohol == null) foodClassifier.categorize(name, sourceCategory) else null
    return NewOffer(
      name = name,
      quantity = product.quantity?.takeIf { it.isNotBlank() },
      price = price,
      oldPrice = oldPrice,
      discount = discount,
      group = alcohol?.let { ALCOHOL } ?: food?.let { FOOD },
      category = (alcohol?.name ?: food?.name)?.lowercase(),
      sourceCategory = sourceCategory,
      picUrl =
        product.picUrl?.takeIf { it.isNotBlank() }
          ?: pictures[
            OfferRepository.pictureKey(name, product.quantity?.takeIf { it.isNotBlank() })],
      validFrom = product.validFrom,
      validUntil = product.validUntil,
    )
  }

  companion object {
    const val ALCOHOL = "alcohol"
    const val FOOD = "food"
    private const val MAX_DISCOUNT = 75
    private val VALID_PRICES = 0.01..99_999.0

    /** Percent off the old price, when the price is lower. */
    fun discount(price: Double?, oldPrice: Double?): Int? {
      if (price == null || oldPrice == null || price >= oldPrice) {
        return null
      }
      // The small addition keeps 2.00 instead of 2.50 at 20%, not 19.99...% cut down to 19%.
      return ((oldPrice - price) * 100 / oldPrice + 1e-9).toInt()
    }
  }
}
