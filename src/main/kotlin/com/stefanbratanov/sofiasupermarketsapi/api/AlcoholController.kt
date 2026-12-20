package com.stefanbratanov.sofiasupermarketsapi.api

import com.stefanbratanov.sofiasupermarketsapi.image.ProductPictures
import com.stefanbratanov.sofiasupermarketsapi.model.ProductStore
import com.stefanbratanov.sofiasupermarketsapi.offers.AlcoholClassifier
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "Product", description = "All operations for supermarket products")
@RestController
class AlcoholController(
  val productStoreController: ProductStoreController,
  val alcoholClassifier: AlcoholClassifier,
  val productPictures: ProductPictures,
) {

  @Operation(summary = "Get all alcohol products from supermarkets")
  @GetMapping("/products/alcohol")
  fun alcohol(
    productCriteria: ProductCriteria,
    @Parameter(description = "Get only certain category/ies")
    @RequestParam(required = false)
    category: List<String>?,
    @Parameter(description = "Getting the cdn url of the custom searched images")
    @RequestParam(required = false, defaultValue = "true")
    useCdn: Boolean,
  ): List<ProductStore> {
    return productStoreController.products(productCriteria).map { productStore ->
      val alcohol =
        productStore.products
          ?.mapNotNull { product ->
            alcoholClassifier.categorize(productStore.supermarket, product)?.let {
              product.copy(category = it.name)
            }
          }
          // filtered by category query parameter
          ?.filter { product ->
            category.isNullOrEmpty() ||
              category.any { c -> c.equals(product.category, ignoreCase = true) }
          }
          // remove same products
          ?.distinctBy { pr -> pr.copy(validFrom = null, validUntil = null, picUrl = null) }
          ?.map { product ->
            if (product.picUrl.isNullOrBlank()) {
              product.copy(picUrl = productPictures.find(product.name, product.quantity, useCdn))
            } else {
              product
            }
          }
      productStore.copy(products = alcohol)
    }
  }
}
