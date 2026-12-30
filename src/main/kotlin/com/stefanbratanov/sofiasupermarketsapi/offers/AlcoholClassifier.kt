package com.stefanbratanov.sofiasupermarketsapi.offers

import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket.KAUFLAND
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket.TMARKET
import kotlin.text.RegexOption.IGNORE_CASE
import org.springframework.stereotype.Component

enum class AlcoholCategory {
  Beer,
  Wine,
  Rakia,
  Vodka,
  Whiskey,
  Other,
}

/**
 * Decides whether a scraped product is a drink with alcohol, and which kind. Part of it is
 * knowledge of the scrapers (Kaufland's "Бира" group, T-Market's categories), so it lives here and
 * not in a client.
 */
@Component
class AlcoholClassifier {

  private val bira = "Бира"
  private val vino = "Вино"
  private val cider = "Сайдер"

  private val tMarketCategoryRegexes =
    listOf(
        bira,
        vino,
        "(?<!без)алкохолни",
        cider,
        "уиски",
        "бърбън",
        "водка",
        "ракия",
        "коняк",
        "ликьор",
        "джин",
        "текила",
        "вермут",
        "мастика",
        "бренди",
        "(?<!\\p{L})ром(?!\\p{L})",
      )
      .map { it.toRegex(IGNORE_CASE) }

  private val tMarketCategoryResolver =
    mapOf(
        AlcoholCategory.Beer to bira,
        AlcoholCategory.Wine to vino,
        AlcoholCategory.Other to cider,
      )
      .mapValues { it.value.toRegex(IGNORE_CASE) }

  private val kauflandDrinksCategoryRegex = "Алкохол|Бира".toRegex(IGNORE_CASE)

  private val kauflandBeerGroupRegex = "Бира".toRegex(IGNORE_CASE)

  // Kaufland's "Бира" offer group also holds multipack soft drinks. These do not default to beer.
  private val kauflandSoftDrinkRegexes =
    listOf(
        "(?<!\\p{L})сок(?!\\p{L})",
        "нектар",
        "плодова\\s+напитка",
        "енергийна\\s+напитка",
        "(?<!\\p{L})вода(?!\\p{L})",
        "(?<!\\p{L})(?:cola|кола)(?!\\p{L})",
        "fanta",
        "pepsi",
        "mirinda",
        "red\\s*bull",
      )
      .map { it.toRegex(IGNORE_CASE) }

  private val alcoholCategoryResolvers =
    mapOf(
        AlcoholCategory.Beer to listOf("бира", "beer", "^пиво\\s+", "\\s+пиво\\s+", "\\s+пиво\$"),
        AlcoholCategory.Wine to
          listOf(
            "вино",
            "^пино\\s+",
            "\\s+пино\\s+",
            "\\s+пино\$",
            "каберне",
            "мерло",
            "шардоне",
            "^бордо\\s+",
            "\\s+бордо\\s+",
            "\\s+бордо\$",
            "^розе\\s+",
            "\\s+розе\\s+",
            "\\s+розе\$",
            "винена\\s+основа",
          ),
        AlcoholCategory.Rakia to listOf("(?<!т)ракия", "спиртна"),
        AlcoholCategory.Vodka to listOf("водка", "vodka"),
        AlcoholCategory.Whiskey to
          listOf("уиски", "whiskey", "jack\\s+daniels", "bushmills", "бърбън"),
        AlcoholCategory.Other to
          listOf(
            "(?<!\\sс\\s)узо",
            "\\s+мента",
            "мента\\s+",
            "ликьор",
            "^ром\\s+",
            "\\s+ром\\s+",
            "\\s+ром\$",
            "текила",
            "бренди",
            "коняк",
            "абсент",
            // A whole word: not "върджин" (olive oil) or "джинджифил" / "джиндифил" (ginger)
            "(?<!\\p{L})джин(?!\\p{L})",
            "Пастис",
            "анасон.*напитк",
            "мастика",
            "сайдер",
            "somersby",
            "вермут",
            "martini",
            "мартини",
          ),
      )
      .mapValues { it.value.map { regex -> regex.toRegex(IGNORE_CASE) } }

  private val ignoreContains =
    listOf(
        "бонбони",
        "шоколад",
        "чаш(а|и) (.+)?за\\s+",
        "халба",
        "дезинфектант",
        "чай\\s+",
        "\\s+чай",
        "\\p{IsCyrillic}+бира",
        "бира\\p{IsCyrillic}+",
        "подправка",
        "cappy",
        "препарат",
        "диспенсър",
        "асортимента",
        // Wine tools ("Комплект за червено вино ... тирбушон"), not wine gift packs
        "комплект\\s+за\\s+(\\p{L}+\\s+)?вино",
        // Bedding in the colour "Мента"
        "спал(ен|но)\\s+комплект",
      )
      .map { it.toRegex(IGNORE_CASE) }

  /** The kind of alcohol, or null when the product is not a drink with alcohol. */
  fun categorize(supermarket: String, product: Product): AlcoholCategory? {
    val category =
      when (supermarket) {
        TMARKET.title -> tMarketCategory(product)
        KAUFLAND.title -> kauflandCategory(product)
        else -> categoryFromName(product.name)
      }
    return category?.takeUnless { ignoreContains.any { regex -> product.name.contains(regex) } }
  }

  private fun tMarketCategory(product: Product): AlcoholCategory? {
    // Products from the home page have no category. The name decides, as for other chains.
    if (product.category.isNullOrBlank()) {
      return categoryFromName(product.name)
    }
    if (tMarketCategoryRegexes.none { regex -> product.category.contains(regex) }) {
      return null
    }
    return tMarketCategoryResolver.entries.firstOrNull { product.name.contains(it.value) }?.key
      ?: categoryFromName(product.name)
      ?: AlcoholCategory.Other
  }

  private fun kauflandCategory(product: Product): AlcoholCategory? {
    val category = product.category ?: return null
    // Products in additional pages have a blank category.
    if (!category.contains(kauflandDrinksCategoryRegex) && category.isNotBlank()) {
      return null
    }
    val beerGroup = category.contains(kauflandBeerGroupRegex)
    val softDrink = kauflandSoftDrinkRegexes.any { product.name.contains(it) }
    return categoryFromName(product.name)
      ?: if (beerGroup && !softDrink) AlcoholCategory.Beer else null
  }

  private fun categoryFromName(name: String): AlcoholCategory? =
    alcoholCategoryResolvers.entries
      .firstOrNull { resolver -> resolver.value.any { regex -> name.contains(regex) } }
      ?.key
}
