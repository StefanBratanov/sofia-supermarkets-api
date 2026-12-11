package com.stefanbratanov.sofiasupermarketsapi.extractors

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.normalizePrice
import com.stefanbratanov.sofiasupermarketsapi.common.removeDuplicateSubstrings
import com.stefanbratanov.sofiasupermarketsapi.interfaces.PdfProductsExtractor
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.pdf.PdfPageProductsExtractor
import com.stefanbratanov.sofiasupermarketsapi.pdf.ProductSection
import com.stefanbratanov.sofiasupermarketsapi.pdf.ProductSection.*
import com.stefanbratanov.sofiasupermarketsapi.pdf.TextWithCoordinates
import java.nio.file.Path
import org.apache.commons.lang3.StringUtils
import org.apache.commons.lang3.StringUtils.normalizeSpace
import org.apache.logging.log4j.util.Strings
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.springframework.stereotype.Component

@Log
@Component("Fantastico")
class FantasticoProductsExtractor : PdfProductsExtractor {

  private val myriadProRegex = "myriadpro".toRegex(RegexOption.IGNORE_CASE)
  private val officinaSansRegex = "officinasans".toRegex(RegexOption.IGNORE_CASE)
  private val bebasNeueRegex = "bebasneuecyrillic".toRegex(RegexOption.IGNORE_CASE)

  private val regexesToIgnore =
    listOf(
      "www\\.fantastico\\.bg".toRegex(RegexOption.IGNORE_CASE),
      "ОФЕРТА ЗА ПЕРИОДА".toRegex(RegexOption.IGNORE_CASE),
      "fantastico\\.stores".toRegex(RegexOption.IGNORE_CASE),
      "Продуктите се продават в количества".toRegex(RegexOption.IGNORE_CASE),
      "си запазва правото на промяна".toRegex(RegexOption.IGNORE_CASE),
      "(Промоцията|акцията) е валидна".toRegex(RegexOption.IGNORE_CASE),
      "за магазините.*цени".toRegex(RegexOption.IGNORE_CASE),
      "Купи бира с марка".toRegex(RegexOption.IGNORE_CASE),
      ".*Легенда Цени.*".toRegex(RegexOption.IGNORE_CASE),
      ".*Уважаеми клиенти.*".toRegex(RegexOption.IGNORE_CASE),
      ".*наличността на промоциите.*".toRegex(RegexOption.IGNORE_CASE),
      ".*(ЧЕРВЕНА|СИНЯ|ЗЕЛЕНА) ЦЕНА.*".toRegex(RegexOption.IGNORE_CASE),
      "(.*\\s+)?Ф\\d+\\s+.*".toRegex(RegexOption.IGNORE_CASE),
      ".*Работно време.*".toRegex(RegexOption.IGNORE_CASE),
      ".*Във всички обекти на верига Фантастико.*".toRegex(RegexOption.IGNORE_CASE),
      "Според потребителската класация".toRegex(RegexOption.IGNORE_CASE),
      "ТВ „Фантастико” не носи отговорност.*".toRegex(RegexOption.IGNORE_CASE),
    )

  private val fontsToKeep = listOf(myriadProRegex, officinaSansRegex, bebasNeueRegex)

  private val regexesToRemove =
    listOf(
      "стр\\.\\s*\\d+(-\\d+)?".toRegex(RegexOption.IGNORE_CASE),
      "\\*\\s*с включен".toRegex(RegexOption.IGNORE_CASE),
      "амбалаж 0(,|\\.)\\d+\\s*лв".toRegex(RegexOption.IGNORE_CASE),
      "\\*+".toRegex(RegexOption.IGNORE_CASE),
      ",\\s*\$".toRegex(RegexOption.IGNORE_CASE),
      "➥+".toRegex(RegexOption.IGNORE_CASE),
      "количествата са лимитирани".toRegex(RegexOption.IGNORE_CASE),
      "предложението е валидно(.*цени)?".toRegex(RegexOption.IGNORE_CASE),
      "от.*до.*г\\.".toRegex(RegexOption.IGNORE_CASE),
      "цена за периода.*г\\.".toRegex(RegexOption.IGNORE_CASE),
    )

  private val sharedSections: Map<ProductSection, (TextWithCoordinates) -> Boolean> =
    mapOf(
      DISCOUNT to { twc -> twc.text!!.matches("-?\\d{1,2}%".toRegex()) },
      QUANTITY to
        { twc ->
          twc.text!!.contains("\\d+\\s*(мл|г|л|бр|см)".toRegex(RegexOption.IGNORE_CASE))
        },
      NAME to { twc -> twc.font?.name?.contains(myriadProRegex) == true },
      UNKNOWN to { true },
    )

  // Leva brochures: offer is integer cents, previous price is a decimal.
  private val levaSectionResolver: Map<ProductSection, (TextWithCoordinates) -> Boolean> =
    mapOf<ProductSection, (TextWithCoordinates) -> Boolean>(
      OLD_PRICE to { twc -> twc.text!!.matches("\\d{1,2}\\.\\d{2}".toRegex()) },
      NEW_PRICE_LEGACY to { twc -> twc.text!!.matches("\\d{3,4}(\\*?)".toRegex()) },
      NEW_PRICE to
        { twc ->
          twc.text!!.matches("\\d{1,2}(\\*?)".toRegex()) &&
            twc.font?.name?.contains(bebasNeueRegex) == true
        },
      CURRENCY to { twc -> twc.text!!.contains("лв|") },
    ) + sharedSections

  // Euro brochures print both amounts as decimals in Bebas, next to "€|бр.".
  private val euroSectionResolver: Map<ProductSection, (TextWithCoordinates) -> Boolean> =
    mapOf<ProductSection, (TextWithCoordinates) -> Boolean>(
      OLD_PRICE to { _ -> false },
      NEW_PRICE_LEGACY to { _ -> false },
      NEW_PRICE to
        { twc ->
          twc.text!!.matches("\\d{1,3}[.,]\\d{2}".toRegex()) &&
            twc.font?.name?.contains(bebasNeueRegex) == true
        },
      CURRENCY to { twc -> twc.text!!.contains("€|") },
    ) + sharedSections

  override fun extract(pdf: Path): List<Product> {
    log.info("Processing Fantastico PDF: {}", pdf.fileName)

    // use {} closes the PDF even when extraction fails
    return getPDocument(pdf).use { pdfDoc -> extract(pdfDoc) }
  }

  private fun extract(pdfDoc: PDDocument): List<Product> {
    val euroBrochure = usesEuroPrices(pdfDoc)
    val initialCenterPredicate: (TextWithCoordinates) -> Boolean = {
      if (euroBrochure) it.text?.contains("€|") == true else it.text?.contains("лв|") == true
    }
    val pageProductsExtractor =
      PdfPageProductsExtractor(
        pdfDoc,
        regexesToIgnore,
        fontsToKeep,
        initialCenterPredicate,
        if (euroBrochure) euroSectionResolver else levaSectionResolver,
      )

    val products =
      generateSequence(1) { it + 1 }
        .take(pdfDoc.numberOfPages)
        .flatMap { pageNumber ->
          log.info("Processing page {}/{}", pageNumber, pdfDoc.numberOfPages)
          pageProductsExtractor.getProductTextsWithSections(pageNumber).mapNotNull {
            val name = getName(it)
            val oldPrice =
              it.firstOrNull { sectionAndText -> sectionAndText.first == OLD_PRICE }?.second?.text
            val newPrice =
              it
                .firstOrNull { sectionAndText ->
                  sectionAndText.first == NEW_PRICE_LEGACY || sectionAndText.first == NEW_PRICE
                }
                ?.second
                ?.text
                ?.replace("^0(?=\\d+)".toRegex(), "")
            val quantity =
              it
                .filter { sectionAndText -> sectionAndText.first == QUANTITY }
                .joinToString(separator = " ") { sectionAndText ->
                  sectionAndText.second.text.toString()
                }
                .takeUnless { text -> Strings.isBlank(text) }
                .let { text ->
                  regexesToRemove.fold(text) { q, toRemove -> q?.replace(toRemove, "") }
                }
                .let { text -> removeDuplicateSubstrings(text) }

            Product(
                name = normalizeSpace(name),
                price = priceInEuro(newPrice),
                oldPrice = normalizePrice(oldPrice),
                quantity = normalizeSpace(quantity),
              )
              .takeIf { StringUtils.isNotBlank(name) }
          }
        }
        .toList()

    return products
  }

  private fun usesEuroPrices(pdfDoc: PDDocument): Boolean {
    val stripper = PDFTextStripper()
    return stripper.getText(pdfDoc).contains("€|")
  }

  private fun priceInEuro(rawPrice: String?): Double? {
    val normalized = normalizePrice(rawPrice) ?: return null
    // Legacy brochures store the offer as integer cents ("1499" -> 14.99).
    // Euro brochures already print a decimal amount ("1.29").
    val alreadyDecimal = rawPrice?.contains('.') == true || rawPrice?.contains(',') == true
    return if (alreadyDecimal) normalized else normalized.div(100)
  }

  private fun getName(cluster: List<Pair<ProductSection, TextWithCoordinates>>): String {
    return cluster
      .filter { it.first == NAME }
      .filter { it.second.font?.name?.contains(myriadProRegex) == true }
      .joinToString(" ") { it.second.text.toString() }
      .let { regexesToRemove.fold(it) { name, toRemove -> name.replace(toRemove, "") } }
  }
}
