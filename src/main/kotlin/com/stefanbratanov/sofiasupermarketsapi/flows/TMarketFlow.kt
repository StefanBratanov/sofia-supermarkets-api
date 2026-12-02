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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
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
        tmarketSublinksScraper.getSublinks().flatMap { urlProductsExtractor.extract(it) }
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
    return runBlocking {
      urls
        .chunked(6)
        .flatMap { chunk ->
          chunk
            .map { url ->
              async(Dispatchers.IO) {
                try {
                  urlProductsExtractor.extract(url)
                } catch (ex: Exception) {
                  log.warn("T-Market product page failed for {}", url, ex)
                  emptyList()
                }
              }
            }
            .awaitAll()
            .flatten()
        }
        .distinctBy { "${it.name}|${it.quantity}|${it.price}" }
    }
  }

  override fun getSupermarket(): Supermarket {
    return Supermarket.TMARKET
  }
}
