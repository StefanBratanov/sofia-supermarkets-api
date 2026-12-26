package com.stefanbratanov.sofiasupermarketsapi.kzp

import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Date
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

data class KzpChainInfo(
  val id: String,
  val name: String,
  val priceDate: LocalDate,
  val storeCount: Int,
  val productCount: Int,
)

data class KzpCategoryInfo(val id: Int, val name: String)

data class KzpStoreInfo(val id: Int, val chain: String, val name: String, val lastSeen: LocalDate)

data class KzpProductInfo(
  val id: Int,
  val chain: String,
  val code: String,
  val name: String,
  val categoryId: Int?,
  val category: String?,
  val priceDate: LocalDate?,
  val storeCount: Int?,
  val minPrice: BigDecimal?,
  val medianPrice: BigDecimal?,
  val maxPrice: BigDecimal?,
  val promoStoreCount: Int?,
  val minPromoPrice: BigDecimal?,
  val bestPrice: BigDecimal?,
  val bestStore: String?,
)

data class KzpPriceChange(
  val date: LocalDate,
  val minPrice: BigDecimal?,
  val medianPrice: BigDecimal?,
  val maxPrice: BigDecimal?,
  val minPromoPrice: BigDecimal?,
)

data class KzpProductQuery(
  val chains: List<String> = emptyList(),
  val categoryId: Int? = null,
  val text: String? = null,
  val promoOnly: Boolean = false,
  val sortByPrice: Boolean = false,
  val page: Int = 0,
  val size: Int = 50,
)

data class KzpProductPage(
  val items: List<KzpProductInfo>,
  val total: Int,
  val page: Int,
  val size: Int,
)

@Repository
class KzpRepository(
  private val jdbc: JdbcTemplate,
  transactionManager: PlatformTransactionManager,
) {

  private val transaction = TransactionTemplate(transactionManager)

  /** The day of a chain's latest prices, or null when the chain has none. */
  fun chainPriceDate(chainId: String): LocalDate? =
    jdbc
      .query(
        "SELECT price_date FROM kzp_chain WHERE id = ?",
        { rs, _ -> rs.getDate(1).toLocalDate() },
        chainId,
      )
      .firstOrNull()

  /**
   * Saves a chain that comes from its own file and not from the КЗП ZIP. It leaves the import log
   * alone, so the next КЗП day is still looked for; that import also cleans up for every chain.
   */
  fun saveSeparateChain(date: LocalDate, snapshot: ChainSnapshot) {
    ensureCategories()
    transaction.executeWithoutResult { saveChain(date, snapshot) }
  }

  fun lastImportedDate(): LocalDate? =
    jdbc.queryForObject("SELECT MAX(price_date) FROM kzp_import", Date::class.java)?.toLocalDate()

  /**
   * Saves one day of prices. Each chain is written in its own short transaction, so a failure in
   * one chain keeps the others and the database never holds a large uncommitted batch.
   */
  fun save(date: LocalDate, snapshots: Collection<ChainSnapshot>, historyDays: Long) {
    ensureCategories()
    snapshots.forEach { snapshot -> transaction.executeWithoutResult { saveChain(date, snapshot) } }
    transaction.executeWithoutResult {
      val cutoff = Date.valueOf(date.minusDays(historyDays))
      jdbc.update("DELETE FROM kzp_price_history WHERE price_date < ?", cutoff)
      // Products and stores that stopped appearing a month ago are gone from the chain.
      val stale = Date.valueOf(date.minusDays(STALE_DAYS))
      jdbc.update(
        "DELETE FROM kzp_price_history WHERE product_id IN " +
          "(SELECT id FROM kzp_product WHERE price_date < ?)",
        stale,
      )
      jdbc.update("DELETE FROM kzp_product WHERE price_date < ?", stale)
      jdbc.update("DELETE FROM kzp_store WHERE last_seen < ?", stale)
      jdbc.update("DELETE FROM kzp_chain WHERE price_date < ?", stale)
      jdbc.update("DELETE FROM kzp_import WHERE price_date = ?", Date.valueOf(date))
      jdbc.update(
        "INSERT INTO kzp_import (price_date, imported_at, chain_count, row_count) VALUES (?, ?, ?, ?)",
        Date.valueOf(date),
        Timestamp.from(Instant.now()),
        snapshots.size,
        snapshots.sumOf { it.rows },
      )
    }
  }

  private fun ensureCategories() {
    val count = jdbc.queryForObject("SELECT COUNT(*) FROM kzp_category", Int::class.java) ?: 0
    if (count == KzpCategories.names.size) {
      return
    }
    jdbc.update("DELETE FROM kzp_category")
    batch(
      "INSERT INTO kzp_category (id, name) VALUES (?, ?)",
      KzpCategories.names.mapIndexed { index, name -> arrayOf<Any?>(index + 1, name) },
    )
  }

  private fun saveChain(date: LocalDate, snapshot: ChainSnapshot) {
    val chainId = snapshot.chain.id
    val sqlDate = Date.valueOf(date)

    jdbc.update("DELETE FROM kzp_chain WHERE id = ?", chainId)
    jdbc.update(
      "INSERT INTO kzp_chain (id, name, price_date, store_count, product_count) VALUES (?, ?, ?, ?, ?)",
      chainId,
      snapshot.chain.name,
      sqlDate,
      snapshot.stores.size,
      snapshot.products.size,
    )

    val storeIds = idsByKey("SELECT id, name FROM kzp_store WHERE chain_id = ?", chainId)
    batch(
      "INSERT INTO kzp_store (chain_id, name, settlement, last_seen) VALUES (?, ?, ?, ?)",
      snapshot.stores
        .filterKeys { it !in storeIds }
        .map { (name, settlement) -> arrayOf<Any?>(chainId, name, settlement, sqlDate) },
    )
    jdbc.update(
      "UPDATE kzp_store SET last_seen = ? WHERE chain_id = ? AND last_seen < ?",
      sqlDate,
      chainId,
      sqlDate,
    )
    storeIds.putAll(idsByKey("SELECT id, name FROM kzp_store WHERE chain_id = ?", chainId))

    val previous = previousPrices(chainId)
    batch(
      "INSERT INTO kzp_product (chain_id, code, name) VALUES (?, ?, ?)",
      snapshot.products.values
        .filter { it.code !in previous }
        .map { arrayOf<Any?>(chainId, it.code, it.name) },
    )
    val productIds = idsByKey("SELECT id, code FROM kzp_product WHERE chain_id = ?", chainId)

    val updates = ArrayList<Array<Any?>>(snapshot.products.size)
    val history = ArrayList<Array<Any?>>()
    snapshot.products.values.forEach { product ->
      val id = productIds.getValue(product.code)
      val prices =
        listOf(
          money(product.minPrice),
          money(product.medianPrice()),
          money(product.maxPrice),
          product.minPromoPrice?.let { money(it) },
        )
      updates.add(
        arrayOf(
          product.name,
          product.categoryId,
          sqlDate,
          product.storeCount,
          prices[0],
          prices[1],
          prices[2],
          product.promoStoreCount,
          prices[3],
          money(product.bestPrice),
          product.bestStore?.let { storeIds[it] },
          id,
        )
      )
      if (previous[product.code] != prices) {
        history.add(arrayOf(id, sqlDate, prices[0], prices[1], prices[2], prices[3]))
      }
    }
    batch(
      "UPDATE kzp_product SET name = ?, category_id = ?, price_date = ?, store_count = ?, " +
        "min_price = ?, median_price = ?, max_price = ?, promo_store_count = ?, " +
        "min_promo_price = ?, best_price = ?, best_store_id = ? WHERE id = ?",
      updates,
    )
    // A re-import of the same day replaces that day's history rows.
    batch(
      "DELETE FROM kzp_price_history WHERE product_id = ? AND price_date = ?",
      history.map { arrayOf<Any?>(it[0], it[1]) },
    )
    batch(
      "INSERT INTO kzp_price_history " +
        "(product_id, price_date, min_price, median_price, max_price, min_promo_price) " +
        "VALUES (?, ?, ?, ?, ?, ?)",
      history,
    )
  }

  /** Runs a JDBC batch, skipping empty ones. Rows are Object[] at runtime either way. */
  @Suppress("UNCHECKED_CAST")
  private fun batch(sql: String, rows: List<Array<Any?>>) {
    if (rows.isNotEmpty()) {
      jdbc.batchUpdate(sql, rows as List<Array<Any>>)
    }
  }

  private fun idsByKey(sql: String, chainId: String): HashMap<String, Int> {
    val ids = HashMap<String, Int>()
    jdbc.query(sql, RowCallbackHandler { rs -> ids[rs.getString(2)] = rs.getInt(1) }, chainId)
    return ids
  }

  /** Code to the last stored [min, median, max, promo] prices of each product of a chain. */
  private fun previousPrices(chainId: String): HashMap<String, List<BigDecimal?>> {
    val prices = HashMap<String, List<BigDecimal?>>()
    jdbc.query(
      "SELECT code, min_price, median_price, max_price, min_promo_price FROM kzp_product " +
        "WHERE chain_id = ?",
      RowCallbackHandler { rs ->
        prices[rs.getString(1)] =
          listOf(rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5))
            .map { it?.setScale(2) }
      },
      chainId,
    )
    return prices
  }

  private fun money(value: Double): BigDecimal =
    BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP)

  fun chains(): List<KzpChainInfo> =
    jdbc.query(
      "SELECT id, name, price_date, store_count, product_count FROM kzp_chain ORDER BY name"
    ) { rs, _ ->
      KzpChainInfo(
        rs.getString(1),
        rs.getString(2),
        rs.getDate(3).toLocalDate(),
        rs.getInt(4),
        rs.getInt(5),
      )
    }

  fun categories(): List<KzpCategoryInfo> =
    jdbc.query("SELECT id, name FROM kzp_category ORDER BY id") { rs, _ ->
      KzpCategoryInfo(rs.getInt(1), rs.getString(2))
    }

  fun stores(chains: List<String>): List<KzpStoreInfo> {
    val filter = inFilter("chain_id", chains)
    return jdbc.query(
      "SELECT id, chain_id, name, last_seen FROM kzp_store ${filter.where} ORDER BY chain_id, name",
      { rs, _ ->
        KzpStoreInfo(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getDate(4).toLocalDate())
      },
      *filter.args.toTypedArray(),
    )
  }

  fun products(query: KzpProductQuery): KzpProductPage {
    // Only the latest day of each chain, so products a chain stopped reporting drop out.
    val conditions = mutableListOf("p.price_date = c.price_date")
    val args = mutableListOf<Any>()
    if (query.chains.isNotEmpty()) {
      conditions.add("p.chain_id IN (${query.chains.joinToString(",") { "?" }})")
      args.addAll(query.chains.map { it.lowercase() })
    }
    query.categoryId?.let {
      conditions.add("p.category_id = ?")
      args.add(it)
    }
    query.text
      ?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?.let {
        conditions.add("LOWER(p.name) LIKE ? ESCAPE '!'")
        args.add(
          "%" + it.lowercase().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
        )
      }
    if (query.promoOnly) {
      conditions.add("p.min_promo_price IS NOT NULL")
    }
    val where =
      "FROM kzp_product p JOIN kzp_chain c ON c.id = p.chain_id " +
        "WHERE " +
        conditions.joinToString(" AND ")
    val total =
      jdbc.queryForObject("SELECT COUNT(*) $where", Int::class.java, *args.toTypedArray()) ?: 0
    val order = if (query.sortByPrice) "p.best_price, p.name, p.id" else "p.name, p.id"
    val items =
      jdbc.query(
        "$PRODUCT_COLUMNS $where ORDER BY $order LIMIT ? OFFSET ?",
        { rs, _ -> product(rs) },
        *(args + query.size + query.page.toLong() * query.size).toTypedArray(),
      )
    return KzpProductPage(items, total, query.page, query.size)
  }

  fun product(id: Int): KzpProductInfo? =
    jdbc
      .query("$PRODUCT_COLUMNS FROM kzp_product p WHERE p.id = ?", { rs, _ -> product(rs) }, id)
      .firstOrNull()

  fun history(productId: Int): List<KzpPriceChange> =
    jdbc.query(
      "SELECT price_date, min_price, median_price, max_price, min_promo_price " +
        "FROM kzp_price_history WHERE product_id = ? ORDER BY price_date",
      { rs, _ ->
        KzpPriceChange(
          rs.getDate(1).toLocalDate(),
          rs.getBigDecimal(2),
          rs.getBigDecimal(3),
          rs.getBigDecimal(4),
          rs.getBigDecimal(5),
        )
      },
      productId,
    )

  private fun product(rs: ResultSet) =
    KzpProductInfo(
      id = rs.getInt("id"),
      chain = rs.getString("chain_id"),
      code = rs.getString("code"),
      name = rs.getString("name"),
      categoryId = rs.getObject("category_id") as Int?,
      category = rs.getString("category"),
      priceDate = rs.getDate("price_date")?.toLocalDate(),
      storeCount = rs.getObject("store_count") as Int?,
      minPrice = rs.getBigDecimal("min_price"),
      medianPrice = rs.getBigDecimal("median_price"),
      maxPrice = rs.getBigDecimal("max_price"),
      promoStoreCount = rs.getObject("promo_store_count") as Int?,
      minPromoPrice = rs.getBigDecimal("min_promo_price"),
      bestPrice = rs.getBigDecimal("best_price"),
      bestStore = rs.getString("best_store"),
    )

  private data class Filter(val where: String, val args: List<Any>)

  private fun inFilter(column: String, values: List<String>): Filter =
    if (values.isEmpty()) {
      Filter("", emptyList())
    } else {
      Filter(
        "WHERE $column IN (${values.joinToString(",") { "?" }})",
        values.map { it.lowercase() },
      )
    }

  companion object {
    private const val STALE_DAYS = 30L

    private const val PRODUCT_COLUMNS =
      "SELECT p.id, p.chain_id, p.code, p.name, p.category_id, " +
        "(SELECT k.name FROM kzp_category k WHERE k.id = p.category_id) AS category, " +
        "p.price_date, p.store_count, p.min_price, p.median_price, p.max_price, " +
        "p.promo_store_count, p.min_promo_price, p.best_price, " +
        "(SELECT s.name FROM kzp_store s WHERE s.id = p.best_store_id) AS best_store"
  }
}
