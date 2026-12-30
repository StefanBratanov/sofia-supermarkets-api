package com.stefanbratanov.sofiasupermarketsapi.offers

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.model.ProductStore
import com.stefanbratanov.sofiasupermarketsapi.readResource
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue

internal class AlcoholClassifierTest {

  private val classifier = AlcoholClassifier()

  @Test
  fun `classifies the products of every chain`() {
    val objectMapper = jacksonObjectMapper()
    val input: List<ProductStore> =
      objectMapper.readValue(readResource("/offers-alcohol-input.json"))
    val expected: List<ProductStore> =
      objectMapper.readValue(readResource("/offers-alcohol-expected.json"))

    input.zip(expected).forEach { (store, expectedStore) ->
      val alcohol =
        store.products.orEmpty().mapNotNull { product ->
          classifier.categorize(store.supermarket, product)?.let {
            Triple(product.name, product.quantity, it.name)
          }
        }
      assertThat(alcohol.distinct())
        .containsExactly(
          *expectedStore.products
            .orEmpty()
            .map { Triple(it.name, it.quantity, it.category) }
            .distinct()
            .toTypedArray()
        )
    }
  }

  @Test
  fun `kaufland beer group keeps beers and drops soft drinks`() {
    val beerGroup = "Бира  30.11.2026 - 06.12.2026"
    val beers =
      listOf(
        "Paulaner Бира Hefeweiss 5,5% vol",
        "Kozel Бира",
        "Каменица Бира",
        "La Trappe Бира различни видове",
        // No beer word in the name: the "Бира" group still makes it a beer
        "Heineken 5+1 х 0,5 л кен",
      )
    val softDrinks =
      listOf(
        "COCA-COLA/ FANTA",
        "COCA-COLA различни видове",
        "Red Bull Енергийна напитка промопакет",
        "K-Classic Плодова напитка различни видове",
        "K-Classic Сок мултивитамин 20%",
        "ВЕЛИНГРАД Mинерална вода промопакет",
        "PEPSI/MIRINDA 6 x 0,33 л кен",
        "Devin Вода различни видове",
      )

    beers.forEach { assertThat(kaufland(it, beerGroup)).isEqualTo(AlcoholCategory.Beer) }
    softDrinks.forEach { assertThat(kaufland(it, beerGroup)).isNull() }
    // Products on Kaufland's extra pages have a blank group, and other groups are not drinks
    assertThat(kaufland("Каменица Бира", " ")).isEqualTo(AlcoholCategory.Beer)
    assertThat(kaufland("Каменица Бира", "Месо")).isNull()
    assertThat(kaufland("Каменица Бира", null)).isNull()
  }

  @Test
  fun `t-market products without a category are classified by name`() {
    fun tMarket(name: String, category: String?) =
      classifier.categorize(
        "T-Market",
        Product(name = name, price = 3.24, oldPrice = 4.86, category = category),
      )

    // From the home page, which has no category
    assertThat(tMarket("Бира VAN PUR Lager 5% алк.", null)).isEqualTo(AlcoholCategory.Beer)
    assertThat(tMarket("Бира VAN PUR Lager 5% алк.", " ")).isEqualTo(AlcoholCategory.Beer)
    assertThat(tMarket("Авокадо, бр.", null)).isNull()
    assertThat(tMarket("Бонбони LINDOR с ликьор", null)).isNull()
    // A category that is not drinks still wins over the name
    assertThat(tMarket("Храна за котки с вкус на бира", "Котки")).isNull()
  }

  @Test
  fun `wine tools and bedding are not alcohol but gift packs are`() {
    listOf(
        "Комплект пенливо вино FREIXENET Cordon Negro чаша" to AlcoholCategory.Wine,
        "Комплект шотландско уиски JOHNNIE WALKER Black Label" to AlcoholCategory.Whiskey,
      )
      .forEach { (name, category) -> assertThat(fantastico(name)).isEqualTo(category) }
    listOf(
        "Комплект за вино INNOVINE 4 части: вертикален лостов тирбушон; нож за фолио",
        "Комплект за червено вино INNOVINE 4 части тирбушон; регулируем аератор",
        "Спален комплект двоен ПЕРКАЛ Мента; Праскова; Светло Сиво",
        "Спален комплект единичен ПЕРКАЛ Мента; Праскова; Сиво",
      )
      .forEach { assertThat(fantastico(it)).isNull() }
  }

  private fun kaufland(name: String, group: String?) =
    classifier.categorize(
      "Kaufland",
      Product(name = name, price = 1.0, oldPrice = 2.0, category = group),
    )

  private fun fantastico(name: String) =
    classifier.categorize("Fantastico", Product(name = name, price = 1.0, oldPrice = 2.0))

  @Test
  fun `gin is a whole word`() {
    val gin = { name: String ->
      classifier.categorize("Fantastico", Product(name = name, price = 1.0, oldPrice = null))
    }
    assertThat(gin("Джин GORDONS 37.5% 700 мл")).isEqualTo(AlcoholCategory.Other)
    assertThat(gin("Тоник с джин-аромат")).isEqualTo(AlcoholCategory.Other)
    assertThat(
        gin("с мед и джиндифил; с мед и черен чесън произход: Испания от деликатесна витрина")
      )
      .isNull()
    assertThat(gin("Чай с мед и джинджифил")).isNull()
    assertThat(gin("Маслиново масло екстра върджин")).isNull()
  }
}
