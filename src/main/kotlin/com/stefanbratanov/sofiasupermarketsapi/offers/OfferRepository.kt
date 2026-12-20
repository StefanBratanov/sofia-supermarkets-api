package com.stefanbratanov.sofiasupermarketsapi.offers

import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Date
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/** A scraped product, ready to be stored. */
data class NewOffer(
  val name: String,
  val quantity: String? = null,
  val price: Double?,
  val oldPrice: Double?,
  val discount: Int? = null,
  val group: String? = null,
  val category: String? = null,
  val sourceCategory: String? = null,
  val picUrl: String? = null,
  val validFrom: LocalDate? = null,
  val validUntil: LocalDate? = null,
)

data class OfferInfo(
  val chain: String,
  val chainName: String,
  val name: String,
  val quantity: String?,
  val price: BigDecimal?,
  val oldPrice: BigDecimal?,
  val discount: Int?,
  val group: String?,
  val category: String?,
  val sourceCategory: String?,
  val picUrl: String?,
  val validFrom: LocalDate?,
  val validUntil: LocalDate?,
  val updatedAt: Instant,
)

enum class OfferSort {
  NAME,
  PRICE,
  DISCOUNT,
}

data class OfferQuery(
  val chains: List<String> = emptyList(),
  val groups: List<String> = emptyList(),
  val categories: List<String> = emptyList(),
  val text: String? = null,
  val discountedOnly: Boolean = false,
  val sort: OfferSort = OfferSort.NAME,
  val page: Int = 0,
  val size: Int = 100,
)

data class OfferPage(val items: List<OfferInfo>, val total: Int, val page: Int, val size: Int)

/** An offer that has no picture yet. */
data class OfferWithoutPicture(val id: Int, val name: String, val quantity: String?)

@Repository
class OfferRepository(
  private val jdbc: JdbcTemplate,
  transactionManager: PlatformTransactionManager,
) {

  private val transaction = TransactionTemplate(transactionManager)

  /** Replaces a chain's offers in one transaction, so readers see the old or the new ones. */
  fun replace(chainId: String, offers: List<NewOffer>, updatedAt: Instant) {
    val updated = Timestamp.from(updatedAt)
    val rows =
      offers.map {
        arrayOf<Any?>(
          chainId,
          it.name.take(1000),
          it.quantity?.take(255),
          it.price?.let(::money),
          it.oldPrice?.let(::money),
          it.discount,
          it.group,
          it.category,
          it.sourceCategory?.take(500),
          it.picUrl?.takeIf { url -> url.length <= 2000 },
          it.validFrom?.let(Date::valueOf),
          it.validUntil?.let(Date::valueOf),
          updated,
        )
      }
    transaction.executeWithoutResult {
      jdbc.update("DELETE FROM scraped_offer WHERE chain_id = ?", chainId)
      rows.chunked(BATCH_SIZE).forEach { chunk ->
        @Suppress("UNCHECKED_CAST")
        jdbc.batchUpdate(
          "INSERT INTO scraped_offer (chain_id, name, quantity, price, old_price, discount, " +
            "offer_group, category, source_category, pic_url, valid_from, valid_until, " +
            "updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
          chunk as List<Array<Any>>,
        )
      }
    }
  }

  /** Pictures a chain's stored offers have, by [pictureKey], to keep them across scraper runs. */
  fun pictures(chainId: String): Map<String, String> {
    val pictures = HashMap<String, String>()
    jdbc.query(
      "SELECT name, quantity, pic_url FROM scraped_offer WHERE chain_id = ? AND pic_url IS NOT NULL",
      { rs: ResultSet -> pictures[pictureKey(rs.getString(1), rs.getString(2))] = rs.getString(3) },
      chainId,
    )
    return pictures
  }

  fun withoutPicture(groups: Collection<String>): List<OfferWithoutPicture> {
    if (groups.isEmpty()) {
      return emptyList()
    }
    return jdbc.query(
      "SELECT id, name, quantity FROM scraped_offer WHERE pic_url IS NULL " +
        "AND offer_group IN (${groups.joinToString(",") { "?" }}) ORDER BY id",
      { rs, _ -> OfferWithoutPicture(rs.getInt(1), rs.getString(2), rs.getString(3)) },
      *groups.toTypedArray(),
    )
  }

  /** Sets the picture of every offer with this name and quantity, in every chain. */
  fun setPicture(name: String, quantity: String?, picUrl: String): Int {
    if (picUrl.length > 2000) {
      return 0
    }
    return if (quantity == null) {
      jdbc.update(
        "UPDATE scraped_offer SET pic_url = ? WHERE pic_url IS NULL AND name = ? " +
          "AND quantity IS NULL",
        picUrl,
        name,
      )
    } else {
      jdbc.update(
        "UPDATE scraped_offer SET pic_url = ? WHERE pic_url IS NULL AND name = ? AND quantity = ?",
        picUrl,
        name,
        quantity,
      )
    }
  }

  fun offers(query: OfferQuery): OfferPage {
    val conditions = mutableListOf("1 = 1")
    val args = mutableListOf<Any>()
    fun inCondition(column: String, values: List<String>) {
      if (values.isNotEmpty()) {
        conditions.add("$column IN (${values.joinToString(",") { "?" }})")
        args.addAll(values.map { it.lowercase() })
      }
    }
    inCondition("chain_id", query.chains)
    inCondition("offer_group", query.groups)
    inCondition("category", query.categories)
    query.text
      ?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?.let {
        conditions.add("LOWER(name) LIKE ? ESCAPE '!'")
        args.add(
          "%" + it.lowercase().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
        )
      }
    if (query.discountedOnly) {
      conditions.add("discount IS NOT NULL")
    }
    val where = "FROM scraped_offer WHERE " + conditions.joinToString(" AND ")
    val total =
      jdbc.queryForObject("SELECT COUNT(*) $where", Int::class.java, *args.toTypedArray()) ?: 0
    val order =
      when (query.sort) {
        OfferSort.NAME -> "name, chain_id, id"
        OfferSort.PRICE -> "price NULLS LAST, name, id"
        OfferSort.DISCOUNT -> "discount DESC NULLS LAST, name, id"
      }
    val items =
      jdbc.query(
        "SELECT * $where ORDER BY $order LIMIT ? OFFSET ?",
        { rs, _ -> offer(rs) },
        *(args + query.size + query.page.toLong() * query.size).toTypedArray(),
      )
    return OfferPage(items, total, query.page, query.size)
  }

  private fun offer(rs: ResultSet): OfferInfo {
    val chainId = rs.getString("chain_id")
    return OfferInfo(
      chain = chainId,
      chainName = Supermarket.fromId(chainId)?.title ?: chainId,
      name = rs.getString("name"),
      quantity = rs.getString("quantity"),
      price = rs.getBigDecimal("price"),
      oldPrice = rs.getBigDecimal("old_price"),
      discount = rs.getObject("discount") as Int?,
      group = rs.getString("offer_group"),
      category = rs.getString("category"),
      sourceCategory = rs.getString("source_category"),
      picUrl = rs.getString("pic_url"),
      validFrom = rs.getDate("valid_from")?.toLocalDate(),
      validUntil = rs.getDate("valid_until")?.toLocalDate(),
      updatedAt = rs.getTimestamp("updated_at").toInstant(),
    )
  }

  private fun money(value: Double): BigDecimal =
    BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP)

  companion object {
    private const val BATCH_SIZE = 500

    fun pictureKey(name: String, quantity: String?) = "$name\n${quantity.orEmpty()}"
  }
}
