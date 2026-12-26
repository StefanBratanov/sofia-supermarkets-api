package com.stefanbratanov.sofiasupermarketsapi.offers

import kotlin.text.RegexOption.IGNORE_CASE
import org.springframework.stereotype.Component

/** Everyday groceries, in the order a shopper thinks of them. */
enum class FoodCategory {
  Cheese,
  Dairy,
  Meat,
  Deli,
  Fish,
  Eggs,
  Fruit,
  Vegetables,
  Grains,
  Pantry,
  Canned,
  Bakery,
}

/**
 * Decides whether a scraped offer is an everyday grocery (cheese, meat, fruit, rice, beans...) and
 * which kind, from its name. Brochure names start with the kind of product after the brand ("Саяна
 * Кашкавал от краве мляко", "Кисело мляко с ягоди"), so the word found first decides. Sweets,
 * drinks, ready meals and non-food are left out.
 */
@Component
class FoodClassifier {

  private val words =
    mapOf(
      FoodCategory.Cheese to
        listOf(
          "сирен",
          "крема сирене",
          "кашкавал",
          "моцарел",
          "пармезан",
          "чедър",
          "гауда",
          "ементал",
          "бри$END",
          "фета$END",
          "проволоне",
          "рикота",
          "маскарпоне",
          "горгонзола",
          "кама[мн]бер",
          "камембер",
          "халуми",
          "едам$END",
          "топено",
        ),
      FoodCategory.Dairy to
        listOf(
          "мляко",
          "кисело мляко",
          "прясно мляко",
          "краве масло",
          "масло краве",
          "сметана",
          "млечна сметана",
          "айрян",
          "йогурт",
          "извара",
          "кефир",
          "скир$END",
        ),
      FoodCategory.Deli to DELI,
      FoodCategory.Meat to
        listOf(
          "пиле$END",
          "пилешк",
          "свинск",
          "свински",
          "телешк",
          "говежд",
          "агнешк",
          "пуешк",
          "патешк",
          "заешк",
          "кайма",
          "мляно месо",
          "месо",
          "пържол",
          "кебапч",
          "кюфт",
          "шишче",
          "плешка",
          "врат$END",
          "ребра$END",
          "бут$END",
          "гърди$END",
          "крилца",
          "шол$END",
          "бон филе",
          "стек$END",
        ),
      FoodCategory.Fish to FISH,
      FoodCategory.Eggs to listOf("яйца", "яйце$END"),
      FoodCategory.Fruit to
        listOf(
          "грозде",
          "ябълк",
          "банан",
          "портокал",
          "мандарин",
          "лимон",
          "круш",
          "киви$END",
          "ягод",
          "праскова",
          "нектарин",
          "слив",
          "череш",
          "вишн",
          "дин[яи]$END",
          "пъпеш",
          "нар$END",
          "ананас",
          "авокадо",
          "грейпфрут",
          "малин",
          "боровинк",
          "хурма",
          "смокин",
          "кайсии",
          "помело",
          "манго",
          "клементин",
          "лайм$END",
          "плодове",
        ),
      FoodCategory.Vegetables to
        listOf(
          "домат",
          "краставиц",
          "картофи$END",
          "лук$END",
          "зелен лук",
          "праз лук",
          "морков",
          "зеле$END",
          "зелев",
          "фасул",
          "чушк",
          "пиперк",
          "чесън",
          "гъби",
          "печурк",
          "тиквичк",
          "тиква",
          "патладжан",
          "марул",
          "айсберг",
          "салата (?:айсберг|литъл|трикольор)",
          "спанак",
          "броколи",
          "карфиол",
          "цвекло",
          "праз$END",
          "магданоз",
          "копър",
          "репички",
          "рукола",
          "зеленчу",
          "аспержи",
          "целина",
          "кейл$END",
        ),
      FoodCategory.Grains to
        listOf(
          "ориз",
          "боб$END",
          "леща",
          "нахут",
          "макарон",
          "спагет",
          "паста(?! за)",
          "фиде",
          "булгур",
          "кус-?кус",
          "овесени",
          "лингуини|пене|фузили|фусили|талиатели|тортелини",
          "елда",
          "ньоки",
          "киноа",
          "юфка",
          "тархана",
          "грис$END",
          "мюсли",
          "корнфлейкс",
        ),
      FoodCategory.Pantry to
        listOf(
          "олио",
          "зехтин",
          "маслинов[оа] масло",
          "масло от",
          "захар",
          "сол$END",
          "брашно",
          "оцет",
          "ябълков оцет",
          "мая$END",
          "черен пипер",
          "червен пипер",
          "подправк",
          "бакпулвер",
          "ванилия",
          "сода бикарбонат",
          "мед$END",
          "горчица",
          "кетчуп",
          "майонеза",
          "сос$END",
        ),
      FoodCategory.Canned to
        listOf(
          "консерв",
          "лютеница",
          "айвар",
          "туршия",
          "маслини",
          "кисели краставички",
          "корнишони",
          "доматен",
          "доматена",
          "пасата",
          "кьопоолу",
          "грах$END",
        ),
      FoodCategory.Bakery to
        listOf(
          "хляб",
          "хлебче",
          "питка",
          "баница",
          "баничк",
          "кори$END",
          "франзела",
          "багета",
          "земел",
          "симит",
          "козунак",
          "погача",
          "тост$END",
          "лаваш",
          "тортил",
          "пърленка",
          "кифл",
          "геврек",
          "закуска с",
          "тутманик",
          "бюрек",
        ),
    )

  // Found before the kind of product, these make it something else: "Шоколад с лешници и
  // стафиди", "Сок от портокал", "Чипс със сирене".
  private val notFood =
    listOf(
      "шоколад",
      "бонбон",
      "вафл",
      "бисквит",
      "сладолед",
      "торт",
      "кекс",
      "десерт",
      "чипс",
      "сок$END",
      "нектар",
      "чай$END",
      "кафе",
      "крем",
      "сладк[оа]$END",
      "конфитюр",
      "мармалад",
      "желе",
      "крекер",
      "солети",
      "соленки",
      "пуканки",
      "снакс",
      "бар$END",
      "барче",
      "бира",
      "вино",
      "ракия",
      "уиски",
      "водка",
      "ликьор",
      "пица",
      "лазаня",
      "сандвич",
      "бургер",
      "бульон",
      "кроасан",
      "мъфин",
      "панетоне",
      "понички",
      "пудинг",
      "каша$END",
      "пюре",
      "яхния",
      "сарм",
      "пълнени",
      "песто",
      "кокосови макарони",
      "баклава",
      "рогче",
      "донът",
      "щолен",
      "сушени плодове",
      "суров микс",
      "плодове, обвити",
      "замразени плодове с",
      "къщичка",
      "меденк",
      "гризини",
      "за паста",
      "лакомств",
      "коледн",
      "фъстъц",
      "ядки",
      "кашу",
      "салата (?:снежанка|руска)",
      "руска салата",
    )

  // Found anywhere, these leave the offer out: pet food, cleaning, cosmetics, ready meals.
  private val neverFood =
    listOf(
        "за (?:кучета|котки)",
        "котк",
        "куче",
        "whiskas",
        "храна за",
        "шампоан",
        "препарат",
        "таблетки",
        "съдомиял",
        "спал(?:ен|но)",
        "yves rocher",
        "\\p{L}*изтисквачка",
        "мелница",
        "буркан",
        "четка за зъби",
        "паста за зъби",
        "colgate",
        "лале",
        "луковици",
        "салфетки",
        "ресни",
        "свещ",
        "ароматизатор",
        "silvercrest",
        "сапун",
        "топлата витрина",
        "kinder",
        "mirinda",
        "напитка",
        "супа",
        "комплект за",
      )
      .let { Regex("$START(?:${it.joinToString("|")})", IGNORE_CASE) }

  // Brochure groups of Kaufland and Lidl that hold no food.
  private val nonFoodSourceCategory =
    Regex(
      "играчк|дрогерия|домашни потреби|текстил|ел\\. уреди|нехранителни|parkside|livarno|" +
        "crivit|кухня и домакинство|max & mila|цветна симфония|silvercrest|esmara|lupilu",
      IGNORE_CASE,
    )

  private val patterns: List<Pair<FoodCategory?, Regex>> =
    words.flatMap { (category, list) -> list.map { category to it.toWordRegex() } } +
      notFood.map { null to it.toWordRegex() }

  private val deli = DELI.map { it.toWordRegex() }
  private val fish = FISH.map { it.toWordRegex() }

  /** The kind of grocery, or null when the offer is not one. */
  fun categorize(name: String, sourceCategory: String? = null): FoodCategory? {
    if (sourceCategory?.contains(nonFoodSourceCategory) == true || name.contains(neverFood)) {
      return null
    }
    // The match that starts first wins; of two starting at the same place, the longer one
    // ("ябълков оцет" over "ябълк").
    val first =
      patterns
        .mapNotNull { (category, regex) -> regex.find(name)?.let { Triple(category, it, regex) } }
        .minWithOrNull(
          compareBy<Triple<FoodCategory?, MatchResult, Regex>> { it.second.range.first }
            .thenByDescending { it.second.value.length }
        ) ?: return null
    val category = first.first
    // "Стек от риба тон" is fish, "Свински салам" is deli.
    return when {
      category != FoodCategory.Meat -> category
      fish.any { name.contains(it) } -> FoodCategory.Fish
      deli.any { name.contains(it) } -> FoodCategory.Deli
      else -> category
    }
  }

  private companion object {
    private const val LETTER = "\\p{L}"
    private const val START = "(?<!$LETTER)"
    private const val END = "(?!$LETTER)"

    val DELI =
      listOf(
        "колбас",
        "салам(?!ур)",
        "шунка",
        "кренвирш",
        "наденица",
        "наденич",
        "луканка",
        "луканков",
        "суджук",
        "бекон",
        "пастърма",
        "шпек",
        "филе елена",
        "сушеница",
        "хамон",
        "прошуто",
        "бабек",
        "пастет",
        "кайзер",
        "карначе",
        "мортадела",
        "гюбек",
        "сланина",
        "кабанос",
      )

    val FISH =
      listOf(
        "риба",
        "рибн",
        "скумрия",
        "сьомга",
        "сьомгов",
        "пъстърва",
        "ципура",
        "лаврак",
        "херинга",
        "скарид",
        "хек$END",
        "тон$END",
        "миди",
        "калмар",
        "сафрид",
        "цаца",
        "треска",
        "пангасиус",
        "октопод",
        "аншоа",
        "сардин",
        "морски дарове",
        "хайвер",
      )

    fun String.toWordRegex() = Regex("$START(?:$this)", IGNORE_CASE)
  }
}
