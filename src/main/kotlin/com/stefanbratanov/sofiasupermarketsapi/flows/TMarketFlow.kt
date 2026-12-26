package com.stefanbratanov.sofiasupermarketsapi.flows

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.interfaces.SupermarketFlow
import com.stefanbratanov.sofiasupermarketsapi.interfaces.UrlProductsExtractor
import com.stefanbratanov.sofiasupermarketsapi.links.TMarketCatalog
import com.stefanbratanov.sofiasupermarketsapi.links.TMarketSublinksScraper
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.model.ProductStore
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductStoreRepository
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component

@Log
@Component
class TMarketFlow(
  val tmarketSublinksScraper: TMarketSublinksScraper,
  @Qualifier("TMarket") val urlProductsExtractor: UrlProductsExtractor,
  val tMarketCatalog: TMarketCatalog,
  val productStoreRepository: ProductStoreRepository,
) : SupermarketFlow {

  override fun run() {
    val fromCategories =
      try {
        tmarketSublinksScraper.getSublinks().flatMap { url ->
          // One page behind a Cloudflare check must not cost the others: the catalog fallback
          // below reads hundreds of product pages and takes several minutes.
          try {
            urlProductsExtractor.extract(url)
          } catch (ex: Exception) {
            log.warn("T-Market page failed for {}: {}", url, ex.message)
            emptyList()
          }
        }
      } catch (ex: Exception) {
        log.warn("T-Market category pages failed", ex)
        emptyList()
      }
    val products =
      fromCategories.ifEmpty {
        log.info("T-Market category pages had no products, reading the sitemap catalog")
        catalogProducts()
      }

    log.info("Retrieved ${products.size} products")
    log.info("Saving ${getSupermarket().title} products")

    val toSave = ProductStore(supermarket = getSupermarket().title, products = products)
    productStoreRepository.saveIfProductsNotEmpty(toSave)
  }

  private fun catalogProducts(): List<Product> {
    val urls = tMarketCatalog.offerUrls()
    val products = mutableListOf<Product>()
    var consecutiveFailures = 0
    for (url in urls) {
      if (consecutiveFailures >= 5) {
        log.warn("Stopping T-Market catalog after repeated blocked pages")
        break
      }
      try {
        products += urlProductsExtractor.extract(url)
        consecutiveFailures = 0
      } catch (ex: Exception) {
        consecutiveFailures++
        log.warn("T-Market product page failed for {}: {}", url, ex.message)
      }
    }
    return products.distinctBy { "${it.name}|${it.quantity}|${it.price}" }
  }

  override fun getSupermarket(): Supermarket {
    return Supermarket.TMARKET
  }
}
