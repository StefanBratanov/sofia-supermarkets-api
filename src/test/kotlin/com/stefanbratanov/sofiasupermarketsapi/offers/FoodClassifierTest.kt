package com.stefanbratanov.sofiasupermarketsapi.offers

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test

internal class FoodClassifierTest {

  private val classifier = FoodClassifier()

  @Test
  fun `classifies brochure groceries by the first kind of product in the name`() {
    val expected =
      mapOf(
        "Саяна Кашкавал от краве мляко От деликатесната витрина" to FoodCategory.Cheese,
        "PILOS Саламурено сирене" to FoodCategory.Cheese,
        "Castello Крема сирене ринг" to FoodCategory.Cheese,
        "Paysan Breton Камембер брик" to FoodCategory.Cheese,
        "Billa Бри" to FoodCategory.Cheese,
        "Кисело мляко БОЖЕНЦИ масленост 2.2%" to FoodCategory.Dairy,
        "PILOS Йогурт с плодове" to FoodCategory.Dairy,
        "Краве масло PRESIDENT" to FoodCategory.Dairy,
        "Пилешко филе от гърди от свежата витрина" to FoodCategory.Meat,
        "Свински врат без кост" to FoodCategory.Meat,
        "Кайма смес ТАНДЕМ" to FoodCategory.Meat,
        "Пилешки кренвирши ГРАДУС" to FoodCategory.Deli,
        "Свински пастет Апетит KARO" to FoodCategory.Deli,
        "Луканка Карловска" to FoodCategory.Deli,
        "NIXE Стек от риба тон" to FoodCategory.Fish,
        "Скумрия замразена" to FoodCategory.Fish,
        "ЗОРА Яйца размер М" to FoodCategory.Eggs,
        "Грозде бяло без семки" to FoodCategory.Fruit,
        "Ябълки Голдън Делишъс - произход Италия" to FoodCategory.Fruit,
        "Нар Клас: I" to FoodCategory.Fruit,
        "Кромид лук" to FoodCategory.Vegetables,
        "Картофи мити" to FoodCategory.Vegetables,
        "Lidl Салата Айсберг" to FoodCategory.Vegetables,
        "Krina Ориз балдо" to FoodCategory.Grains,
        "Clever Пълнозърнести овесени ядки" to FoodCategory.Grains,
        "Боб Добруджа OBERON" to FoodCategory.Grains,
        "Campese Бял боб, Червен боб, Нахут или Леща" to FoodCategory.Grains,
        "BARILLA Спагети или пене ригате" to FoodCategory.Grains,
        "КЛАС ОЛИО Слънчогледово масло" to FoodCategory.Pantry,
        "Винпром Велико Търново Ябълков оцет" to FoodCategory.Pantry,
        "Брашно ЖИТКО тип 500, 1 кг" to FoodCategory.Pantry,
        "COSTA D'ORO Масло от гроздови семки" to FoodCategory.Pantry,
        "Billa Двоен доматен концентрат" to FoodCategory.Canned,
        "Олинеза Лютеница избрани видове" to FoodCategory.Canned,
        "Бял хляб" to FoodCategory.Bakery,
        "Баница със сирене и извара" to FoodCategory.Bakery,
        "Фамилия Точени кори Maxi" to FoodCategory.Bakery,
      )
    expected.forEach { (name, category) ->
      assertThat(name to classifier.categorize(name)).isEqualTo(name to category)
    }
  }

  @Test
  fun `leaves out sweets, drinks, ready meals and non-food`() {
    listOf(
        "Шоколад с лешници и стафиди",
        "SOLEVITA Сок от ябълка",
        "Чипс DORITOS сирене; лют",
        "MILKA Млечна напитка карамел",
        "Френски кроасан с масло",
        "Руска салата ДЕНИТО",
        "Боб яхния От топлата витрина За Billa Ready",
        "MAX'S WORLD Пастет за кучета",
        "Пастет за котки WHISKAS с пиле и сирене",
        "Таблетки за съдомиялна FINISH лимон",
        "Спален комплект двоен ПЕРКАЛ Мента; Праскова",
        "Празнични салфетки, 33х33 см",
        "Contello Prosecco Frizzante DOC Магнум бутилка",
        "Colgate Паста за зъби",
        "Лимоноизтисквачка,",
        "Douceur коледни сладки с ванилия или шоколад",
        "Nice Bites Печени фъстъци паприка или мед",
        "Таблетки",
        "ADIDAS Раница",
      )
      .forEach { assertThat(it to classifier.categorize(it)).isEqualTo(it to null) }
    // Not fruit, though "Народен" starts with "нар"
    assertThat(classifier.categorize("Народен Колбас Телешки")).isEqualTo(FoodCategory.Deli)
  }

  @Test
  fun `non-food brochure groups are left out`() {
    assertThat(classifier.categorize("Ябълка", "Игри и играчки  30.11.2026 - 27.12.2026")).isNull()
    assertThat(classifier.categorize("Ябълки", "Плодове и зеленчуци")).isEqualTo(FoodCategory.Fruit)
  }
}
