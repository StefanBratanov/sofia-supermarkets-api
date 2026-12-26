package com.stefanbratanov.sofiasupermarketsapi.kzp

/**
 * A grocery chain in the КЗП open data. [namePrefix] strips chain-specific noise from product
 * names, such as Billa's "001 " numbering.
 */
data class KzpChain(val id: String, val name: String, val namePrefix: Regex? = null)

object KzpChains {

  private val billa = KzpChain("billa", "Billa", "^\\d{3}\\s+".toRegex())
  private val fantastico = KzpChain("fantastico", "Fantastico")

  // Files are named "Chain (legal entity)_EIK.csv". The EIK (company number) is stable, the
  // name is not. Pharmacies, perfumeries, DIY and travel retail are left out on purpose.
  private val byEik =
    mapOf(
      "130007884" to billa,
      "206255903" to fantastico,
      // ДАР Г.Н. runs a few Fantastico stores
      "831556063" to fantastico,
      "131129282" to KzpChain("kaufland", "Kaufland"),
      "131071587" to KzpChain("lidl", "Lidl"),
      "131324923" to KzpChain("tmarket", "T-Market"),
      "207064349" to KzpChain("minimart", "Minimart"),
      "121127450" to KzpChain("dar", "DAR"),
      "030466961" to KzpChain("kome", "KOME (CBA)"),
      "202420609" to KzpChain("cba", "CBA"),
      "105568755" to KzpChain("avanti", "Avanti"),
      "131016929" to KzpChain("hitmax", "Hit Max"),
      "121644736" to KzpChain("metro", "METRO"),
      "202923636" to KzpChain("kam", "KAM"),
      "204786976" to KzpChain("ebag", "eBag"),
      "200150888" to KzpChain("dm", "dm"),
      "201035329" to KzpChain("lilly", "Lilly"),
    )

  /**
   * Not in the КЗП open data (below the turnover threshold), but publishes the same rows every day
   * under the euro law. See ProMarketImporter.
   */
  val promarket = KzpChain("promarket", "ProMarket")

  private val eikRegex = "_(\\d{9,13})\\.csv$".toRegex(RegexOption.IGNORE_CASE)

  fun forFile(fileName: String): KzpChain? =
    eikRegex.find(fileName)?.groupValues?.get(1)?.let { byEik[it] }
}

/** The 101 product groups of the consumer basket (list under art. 68п of the ЗЗП). */
object KzpCategories {

  val names: List<String> =
    listOf(
      "Бял хляб от 500 гр. до 1 кг",
      "Хляб Добруджа от 500 гр. до 1 кг",
      "Ръжен хляб от 400 гр. до 600 гр.",
      "Типов хляб от 400 гр. до 600 гр.",
      "Точени кори от 400 гр. до 500 гр.",
      "Прясно мляко от 2 % до 3.6 % 1 л",
      "Кисело мляко от 2 % до 3.6 % в кофички от 370 гр. до 500 гр.",
      "Сирене от краве мляко насипно 1 кг",
      "Сирене от краве мляко пакетирано от 200 гр. до 1 кг",
      "Кашкавал от краве мляко насипно 1 кг",
      "Кашкавал от краве мляко пакетирано от 200 гр. до 1 кг",
      "Краве масло от 125 гр. до 250 гр.",
      "Извара насипна 1 кг",
      "Извара пакетирана от 200 гр. до 1 кг",
      "Прясно охладено пиле 1 кг (цяло)",
      "Пилешко филе, охладено, 1 кг",
      "Пилешки бут, цял, охладен 1 кг",
      "Прясно свинско месо плешка 1 кг",
      "Прясно свинско месо бут 1 кг",
      "Прясно свинско месо шол 1 кг",
      "Прясно свинско месо врат 1 кг",
      "Свинско месо за готвене 1 кг",
      "Телешко месо шол 1 кг",
      "Телешко месо за готвене 1 кг",
      "Мляно месо смес 60/40, насипно за 1 кг",
      "Кренвирши, насипни за 1 кг",
      "Колбаси пресни от 300 гр. до 1 кг",
      "Колбаси сухи (Шпек, Бургас, Деликатесен) от 250 гр. до 1 кг",
      "Риба замразена (скумрия, пъстърва, лаврак, ципура) 1 кг",
      "Риба охладена (скумрия, пъстърва, лаврак, ципура) 1 кг",
      "Яйца размер М от 6 бр. до 10 бр. Подово отглеждане",
      "Яйца размер L 6 бр. до 10 бр. Подово отглеждане",
      "Боб, пакетиран 1 кг",
      "Леща, пакетиран 1 кг",
      "Бисерен ориз 1 кг",
      "Макарони от 400 гр. до 500 гр.",
      "Спагети (№ 3, № 5 и № 10) 500 гр.",
      "Бяла захар 1 кг",
      "Готварска сол 1 кг",
      "Брашно тип 500 1 кг",
      "Брашно екстра 1 кг",
      "Олио слънчогледово 1 л",
      "Зехтин 1л",
      "Винен оцет 700 мл.",
      "Ябълков оцет 700 мл.",
      "Консерви боб, от 400 гр. до 800 гр.",
      "Консерви грах, от 400 гр. до 800 гр.",
      "Консервирани домати, от 400 гр. до 800 гр.",
      "Лютеница, от 400 гр. до 800 гр.",
      "Лимони, насипни 1кг",
      "Портокали, насипни 1кг",
      "Банани 1кг",
      "Ябълки, насипни 1кг",
      "Домати, червени, насипни 1кг",
      "Кромид лук, насипен 1кг",
      "Моркови, насипни 1кг",
      "Бяло зеле 1кг",
      "Краставици, насипни 1кг",
      "Зрял чесън 1кг",
      "Пресни гъби, насипни 1кг",
      "Картофи, насипни 1кг",
      "Маслини, насипни 1 кг",
      "Каша (млечна, плодова) от 190 гр. до 250 гр.",
      "Детско пюре от 190 гр. до 250 гр.",
      "Адаптирани млека от 400 гр. до 800 гр.",
      "Обикновени бисквити",
      "Кроасани от 50 гр. до 110 гр.",
      "Баница от 100 гр. до 500 гр.",
      "Шоколад, млечен, от 80 гр. до 100 гр.",
      "Кафе мляно от 200 гр. до 250 гр.",
      "Кафе на зърна 1 кг",
      "Чай (билков на пакетчета)",
      "Минерална вода, 6 бр. в опаковка по 1,5 л.",
      "Светла бира 2 л.",
      "Бяло вино бутилирано, произход България 750 мл.",
      "Червено вино бутилирано, произход България 750 мл.",
      "Ракия, произход България 700 мл.",
      "Тютюневи изделия, произход България, кутия, пакет",
      "Течен препарат за миене на съдове от 400 мл.",
      "Четка за зъби – средна твърдост",
      "Паста за зъби, туба от 50 мл. до 125 мл.",
      "Шампоан за нормална коса – от 250 мл. до 500 мл.",
      "Сапун, твърд",
      "Класически мокри кърпи пакет",
      "Тоалетна хартия 8 ролки",
      "(A02) Лекарства за разстройства, свързани с киселинността",
      "(A03) Лекарства за функционални гастроинтестинални разстройства",
      "(A06) Очистителни средства (лаксативи)",
      "(A07) Антидиарични, чревни противовъзпалителни/антиинфекциозни средства",
      "(D01) Противогъбични средства за дерматологична употреба",
      "(D04) Противосърбежни препарати, вкл. антихистамини и анестетици",
      "(D08) Антисептици и дезинфектанти",
      "(J07) Ваксини",
      "(M01) Противовъзпалителни и противоревматични продукти (НСПВС)",
      "(M02) Локални продукти за ставна и мускулна болка",
      "(N02) Аналгетици",
      "(R01) Назални препарати",
      "(R02) Препарати за лечение на гърло",
      "(R05) Препарати за лечение на кашлица и простудни заболявания",
      "(R06) Антихистамини за системно приложение",
      "(S02) Отологични средства",
    )

  fun isKnown(id: Int): Boolean = id in 1..names.size
}

/**
 * Splits one CSV line. Fields may or may not be quoted (Kaufland quotes only the store). A quote
 * inside a quoted field that is not followed by a comma is kept as text, because some files contain
 * unescaped quotes, such as `"Aptamil;" Мляко"`.
 */
internal fun parseCsvLine(line: String): List<String> {
  val fields = ArrayList<String>(7)
  val current = StringBuilder()
  var quoted = false
  var i = 0
  while (i < line.length) {
    val c = line[i]
    if (quoted) {
      if (c != '"') {
        current.append(c)
      } else if (i + 1 < line.length && line[i + 1] == '"') {
        current.append('"')
        i++
      } else if (i + 1 == line.length || line[i + 1] == ',') {
        quoted = false
      } else {
        current.append('"')
      }
    } else if (c == '"' && current.isEmpty()) {
      quoted = true
    } else if (c == ',') {
      fields.add(current.toString())
      current.setLength(0)
    } else {
      current.append(c)
    }
    i++
  }
  fields.add(current.toString())
  return fields
}
