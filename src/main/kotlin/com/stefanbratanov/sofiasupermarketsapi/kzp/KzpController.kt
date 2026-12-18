package com.stefanbratanov.sofiasupermarketsapi.kzp

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@Tag(
  name = "Official prices",
  description =
    "Daily prices that large retailers report to the Commission for Consumer Protection " +
      "(source: КЗП, kolkostruva.bg). Covers the consumer basket of 101 product groups, " +
      "summarised across the stores in Sofia.",
)
@RestController
@RequestMapping("/v2")
class KzpController(private val repository: KzpRepository) {

  @Operation(summary = "Chains with official prices, and the day their prices are for")
  @GetMapping("/chains")
  fun chains(): List<KzpChainInfo> = repository.chains()

  @Operation(summary = "Product groups of the consumer basket")
  @GetMapping("/categories")
  fun categories(): List<KzpCategoryInfo> = repository.categories()

  @Operation(summary = "Stores in Sofia")
  @GetMapping("/stores")
  fun stores(
    @Parameter(description = "Chain ids, such as billa or lidl")
    @RequestParam(required = false)
    chain: List<String>?
  ): List<KzpStoreInfo> = repository.stores(chain.orEmpty())

  @Operation(summary = "Products with their lowest, median and highest price across Sofia stores")
  @GetMapping("/products")
  fun products(
    @Parameter(description = "Chain ids, such as billa or lidl")
    @RequestParam(required = false)
    chain: List<String>?,
    @Parameter(description = "Product group id from /v2/categories")
    @RequestParam(required = false)
    category: Int?,
    @Parameter(description = "Text in the product name") @RequestParam(required = false) q: String?,
    @Parameter(description = "Only products on promotion in at least one store")
    @RequestParam(defaultValue = "false")
    promo: Boolean,
    @Parameter(description = "name or price (lowest price paid first)")
    @RequestParam(defaultValue = "name")
    sort: String,
    @RequestParam(defaultValue = "0") page: Int,
    @Parameter(description = "Page size, at most $MAX_PAGE_SIZE")
    @RequestParam(defaultValue = "50")
    size: Int,
  ): KzpProductPage {
    if (sort != "name" && sort != "price") {
      throw ResponseStatusException(HttpStatus.BAD_REQUEST, "sort must be name or price")
    }
    return repository.products(
      KzpProductQuery(
        chains = chain.orEmpty(),
        categoryId = category,
        text = q,
        promoOnly = promo,
        sortByPrice = sort == "price",
        page = page.coerceAtLeast(0),
        size = size.coerceIn(1, MAX_PAGE_SIZE),
      )
    )
  }

  @Operation(summary = "One product")
  @GetMapping("/products/{id}")
  fun product(@PathVariable id: Int): KzpProductInfo =
    repository.product(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)

  @Operation(summary = "Days on which a product's prices changed, for the last 90 days")
  @GetMapping("/products/{id}/history")
  fun history(@PathVariable id: Int): List<KzpPriceChange> {
    if (repository.product(id) == null) {
      throw ResponseStatusException(HttpStatus.NOT_FOUND)
    }
    return repository.history(id)
  }

  companion object {
    const val MAX_PAGE_SIZE = 200
  }
}
