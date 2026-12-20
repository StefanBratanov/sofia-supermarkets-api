package com.stefanbratanov.sofiasupermarketsapi.model

/** A scraped chain. [id] is the chain id used by the /v2 endpoints, as in /v2/chains. */
enum class Supermarket(val title: String, val id: String) {
  BILLA("Billa", "billa"),
  FANTASTICO("Fantastico", "fantastico"),
  KAUFLAND("Kaufland", "kaufland"),
  LIDL("Lidl", "lidl"),
  TMARKET("T-Market", "tmarket");

  companion object {
    fun fromId(id: String): Supermarket? = entries.firstOrNull { it.id == id }
  }
}
