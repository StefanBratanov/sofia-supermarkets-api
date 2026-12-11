package com.stefanbratanov.sofiasupermarketsapi.flows

import com.stefanbratanov.sofiasupermarketsapi.brochure.FantasticoBrochureDownloader
import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.extractors.FantasticoSsbExtractor
import com.stefanbratanov.sofiasupermarketsapi.interfaces.PdfProductsExtractor
import com.stefanbratanov.sofiasupermarketsapi.interfaces.SupermarketFlow
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.model.ProductStore
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductStoreRepository
import java.nio.file.Files
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component

@Log
@Component
class FantasticoFlow(
  val fantasticoBrochureDownloader: FantasticoBrochureDownloader,
  @Qualifier("Fantastico") val pdfProductsExtractor: PdfProductsExtractor,
  val fantasticoSsbExtractor: FantasticoSsbExtractor,
  val productStoreRepository: ProductStoreRepository,
) : SupermarketFlow {

  override fun run() {
    val pdfProducts = productsFromPdf()
    val products =
      pdfProducts.ifEmpty {
        log.info("Fantastico PDF had no products, reading the accessible brochure table")
        fantasticoSsbExtractor.extract()
      }

    log.info("Retrieved ${products.size} products")
    log.info("Saving ${getSupermarket().title} products")

    val toSave = ProductStore(supermarket = getSupermarket().title, products = products)
    productStoreRepository.saveIfProductsNotEmpty(toSave)
  }

  private fun productsFromPdf(): List<Product> {
    return try {
      val brochures = fantasticoBrochureDownloader.download()
      try {
        brochures
          .map {
            pdfProductsExtractor.extract(it.path).map { product ->
              product.copy(validFrom = it.validFrom, validUntil = it.validUntil)
            }
          }
          .flatten()
      } finally {
        brochures.forEach { Files.deleteIfExists(it.path) }
      }
    } catch (ex: Exception) {
      log.error("Fantastico PDF brochure failed", ex)
      emptyList()
    }
  }

  override fun getSupermarket(): Supermarket {
    return Supermarket.FANTASTICO
  }
}
