package com.stefanbratanov.sofiasupermarketsapi.kzp

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds КЗП-style open-data ZIPs that copy the quirks of the real files. */
object KzpTestFiles {

  const val HEADER =
    "\"Населено място\",\"Търговски обект\",\"Наименование на продукта\",\"Код на продукта\"," +
      "\"Категория\",\"Цена на дребно\",\"Цена в промоция\""

  const val BILLA = "Билла (Билла България ЕООД)_130007884.csv"
  const val KAUFLAND = "Кауфланд България_131129282.csv"
  const val LIDL = "Лидл България_131071587.csv"
  const val FANTASTICO = "ФАНТАСТИКО (ФАНТАСТИКО ГРУП ООД)_206255903.csv"
  const val FANTASTICO_DAR = "ФАНТАСТИКО (ДАР Г.Н.)_831556063.csv"
  const val DOUGLAS = "DOUGLAS (ПАРФЮМЕРИ ДЪГЛАС БЪЛГАРИЯ ЕООД)_131507508.csv"
  const val METRO = "Метро България_121644736.csv"

  fun billa(kremvirshPromo: String = "2.99") =
    listOf(
      "\uFEFF$HEADER",
      "\"68134\",\"Билла 101 СОФИЯ БУЛ.БЪЛГАРИЯ 55\",\"001 РЕТРО КРЕНВИРШ 240Г\",\"AB1\",\"27\",\"3.79\",\"\"",
      "\"68134\",\"Билла 102 СОФИЯ ЛЮЛИН\",\"001 РЕТРО КРЕНВИРШ 240Г\",\"AB1\",\"27\",\"3.99\",\"$kremvirshPromo\"",
      "\"68134\",\"Билла 103 СОФИЯ МЛАДОСТ\",\"001 РЕТРО КРЕНВИРШ 240Г\",\"AB1\",\"27\",\"3.59\",\"\"",
      "\"68134\",\"Билла 103 СОФИЯ МЛАДОСТ\",\"002 ХЛЯБ ДОБРУДЖА\",\"AB2\",\"--\",\"1,20\",\"\"",
      "\"56784\",\"Билла 200 ПЛОВДИВ\",\"001 РЕТРО КРЕНВИРШ 240Г\",\"AB1\",\"27\",\"2.00\",\"\"",
      "\"68134\",\"Билла 101 СОФИЯ БУЛ.БЪЛГАРИЯ 55\",\"003 БЕЗ ЦЕНА\",\"AB3\",\"1\",\"\",\"\"",
    )

  val kaufland =
    listOf(
      HEADER.replace("\"", ""),
      "68134,\"Кауфланд София-Младост -  rp.София,ул. Филип Аврамов 3\",Народен Салам 750 гр,00010195,27,5.19,0",
      "68134,\"Кауфланд София-Люлин\",Народен Салам 750 гр,00010195,999,5.49,5.60",
    )

  val lidl =
    listOf(
      HEADER,
      "\"68134\",\"198 - София/ул. Алабин 35\",\"Aptamil;\" Мляко за бебета\",\"7209812\",\"65\",\"25.50\",\"\"",
    )

  fun fantastico(store: String) =
    listOf(HEADER, "\"68134\",\"$store\",\"Бира Загорка 2 л\",\"F1\",\"74\",\"3.10\",\"2.50\"")

  val douglas = listOf(HEADER, "\"68134\",\"Douglas Mall\",\"Парфюм\",\"D1\",\"1\",\"99.00\",\"\"")

  val metroOutsideSofia =
    listOf(HEADER, "\"56784\",\"Метро Пловдив\",\"Ориз\",\"M1\",\"35\",\"2.00\",\"\"")

  fun zip(files: Map<String, List<String>>): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
      zip.putNextEntry(ZipEntry("folder/"))
      zip.closeEntry()
      files.forEach { (name, lines) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(lines.joinToString("\r\n", postfix = "\r\n").toByteArray())
        zip.closeEntry()
      }
    }
    return bytes.toByteArray()
  }

  fun sample(billaPromo: String = "2.99") =
    zip(
      linkedMapOf(
        BILLA to billa(billaPromo),
        KAUFLAND to kaufland,
        LIDL to lidl,
        FANTASTICO to fantastico("Фантастико Лозенец"),
        FANTASTICO_DAR to fantastico("Фантастико Дружба"),
        DOUGLAS to douglas,
        METRO to metroOutsideSofia,
      )
    )
}
