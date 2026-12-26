package com.stefanbratanov.sofiasupermarketsapi.kzp

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream
import org.apache.commons.lang3.StringUtils.normalizeSpace

/** Prices of one product of a chain across the stores of the city. */
class ProductSummary(val code: String, var name: String, var categoryId: Int?) {
  private var prices = DoubleArray(4)
  var storeCount = 0
    private set

  var minPrice = Double.MAX_VALUE
    private set

  var maxPrice = 0.0
    private set

  var minPromoPrice: Double? = null
    private set

  var promoStoreCount = 0
    private set

  /** The lowest price a shopper pays, promo or not, and the store that has it. */
  var bestPrice = Double.MAX_VALUE
    private set

  var bestStore: String? = null
    private set

  internal fun add(store: String, price: Double, promoPrice: Double?) {
    if (storeCount == prices.size) {
      prices = prices.copyOf(storeCount * 2)
    }
    prices[storeCount++] = price
    minPrice = minOf(minPrice, price)
    maxPrice = maxOf(maxPrice, price)
    if (promoPrice != null) {
      promoStoreCount++
      minPromoPrice = minOf(minPromoPrice ?: promoPrice, promoPrice)
    }
    val paid = promoPrice ?: price
    if (paid < bestPrice) {
      bestPrice = paid
      bestStore = store
    }
  }

  fun medianPrice(): Double {
    val sorted = prices.copyOf(storeCount).also { it.sort() }
    val middle = storeCount / 2
    return if (storeCount % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
  }
}

/** Everything one chain reported for the city on one day. */
class ChainSnapshot(val chain: KzpChain) {
  /** Store name to settlement code. Store names are the only store key in the data. */
  val stores = LinkedHashMap<String, String>()
  val products = HashMap<String, ProductSummary>()
  private val storeNames = HashMap<String, String>()
  var rows = 0
    private set

  internal fun add(row: List<String>) {
    val storeName = normalizeSpace(row[STORE]).take(500)
    val code = row[CODE].trim()
    val price = parsePrice(row[PRICE])
    if (storeName.isEmpty() || code.isEmpty() || price == null) {
      return
    }
    // Reuse one instance per store name, as best stores refer to it from many products.
    val store = storeNames.getOrPut(storeName) { storeName }
    stores.putIfAbsent(store, row[SETTLEMENT].trim())
    val name =
      normalizeSpace(row[NAME]).let { raw -> chain.namePrefix?.let { raw.replace(it, "") } ?: raw }
    val category = row[CATEGORY].trim().toIntOrNull()?.takeIf { KzpCategories.isKnown(it) }
    val promoPrice = row.getOrNull(PROMO_PRICE)?.let { parsePrice(it) }?.takeIf { it < price }
    val summary =
      products
        .getOrPut(code) { ProductSummary(code, name.take(500), category) }
        .also {
          if (it.categoryId == null) {
            it.categoryId = category
          }
        }
    summary.add(store, price, promoPrice)
    rows++
  }

  private fun parsePrice(value: String): Double? =
    value.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }

  companion object {
    private const val SETTLEMENT = 0
    private const val STORE = 1
    private const val NAME = 2
    private const val CODE = 3
    private const val CATEGORY = 4
    private const val PRICE = 5
    private const val PROMO_PRICE = 6
  }
}

/**
 * Reads a daily КЗП open-data ZIP as a stream: one CSV per legal entity, about 1M rows and 180 MB
 * unzipped. Only rows of one settlement are kept, as per-product summaries, so memory stays at a
 * few MB.
 */
@Log
class KzpFeedParser(private val settlementCode: String) {

  private val rowPrefixes = listOf("$settlementCode,", "\"$settlementCode\",")

  fun parse(zip: InputStream): Map<String, ChainSnapshot> {
    val snapshots = LinkedHashMap<String, ChainSnapshot>()
    // Entry names are UTF-8 flagged. A one-byte charset keeps an unflagged name readable enough
    // for the EIK digits, where UTF-8 would throw on invalid bytes.
    ZipInputStream(zip, Charset.forName("IBM437")).use { entries ->
      while (true) {
        val entry = entries.nextEntry ?: break
        val chain = KzpChains.forFile(entry.name)
        if (entry.isDirectory || chain == null) {
          log.debug("Skipping {}", entry.name)
          continue
        }
        val snapshot = snapshots.getOrPut(chain.id) { ChainSnapshot(chain) }
        readEntry(entries, snapshot)
      }
    }
    snapshots.values.removeIf { it.rows == 0 }
    return snapshots
  }

  /** Reads one chain's CSV in the same row format, such as ProMarket's daily price file. */
  fun parseCsv(chain: KzpChain, csv: InputStream): ChainSnapshot =
    ChainSnapshot(chain).also { readEntry(csv, it) }

  private fun readEntry(entry: InputStream, snapshot: ChainSnapshot) {
    // Do not close the reader: that would close the whole ZIP stream.
    val reader = BufferedReader(InputStreamReader(entry, StandardCharsets.UTF_8), 64 * 1024)
    while (true) {
      val line = reader.readLine()?.removePrefix("\uFEFF") ?: break
      if (rowPrefixes.none { line.startsWith(it) }) {
        continue
      }
      val row = parseCsvLine(line)
      if (row.size >= 6) {
        snapshot.add(row)
      }
    }
  }
}
