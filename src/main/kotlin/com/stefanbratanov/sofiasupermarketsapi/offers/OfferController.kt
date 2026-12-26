package com.stefanbratanov.sofiasupermarketsapi.offers

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@Tag(
  name = "Offers",
  description =
    "Products and offers from the chains' websites and brochures, updated every hour. Chain ids " +
      "are the same as in /v2/chains.",
)
@RestController
@RequestMapping("/v2")
class OfferController(private val repository: OfferRepository) {

  @Operation(summary = "Products and offers from the chains' websites and brochures")
  @GetMapping("/offers")
  fun offers(
    @Parameter(description = "Chain ids, such as billa or lidl")
    @RequestParam(required = false)
    chain: List<String>?,
    @Parameter(description = "Product groups: alcohol or food")
    @RequestParam(required = false)
    group: List<String>?,
    @Parameter(
      description =
        "Categories in a group. alcohol: beer, wine, rakia, vodka, whiskey or other. " +
          "food: cheese, dairy, meat, deli, fish, eggs, fruit, vegetables, grains, pantry, " +
          "canned or bakery"
    )
    @RequestParam(required = false)
    category: List<String>?,
    @Parameter(description = "Text in the product name") @RequestParam(required = false) q: String?,
    @Parameter(description = "Only products with a price lower than their old price")
    @RequestParam(defaultValue = "false")
    discounted: Boolean,
    @Parameter(description = "name, price (lowest first) or discount (highest first)")
    @RequestParam(defaultValue = "name")
    sort: String,
    @RequestParam(defaultValue = "0") page: Int,
    @Parameter(description = "Page size, at most $MAX_PAGE_SIZE")
    @RequestParam(defaultValue = "100")
    size: Int,
  ): OfferPage {
    val offerSort =
      OfferSort.entries.firstOrNull { it.name.equals(sort, ignoreCase = true) }
        ?: throw ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "sort must be name, price or discount",
        )
    return repository.offers(
      OfferQuery(
        chains = chain.orEmpty(),
        groups = group.orEmpty(),
        categories = category.orEmpty(),
        text = q,
        discountedOnly = discounted,
        sort = offerSort,
        page = page.coerceAtLeast(0),
        size = size.coerceIn(1, MAX_PAGE_SIZE),
      )
    )
  }

  companion object {
    // Large enough for a client to get every offer of a group in one request.
    const val MAX_PAGE_SIZE = 1000
  }
}
