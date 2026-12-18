package com.stefanbratanov.sofiasupermarketsapi.kzp

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isCloseTo
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import java.io.ByteArrayInputStream
import org.junit.jupiter.api.Test

internal class KzpFeedParserTest {

  private val snapshots = KzpFeedParser("68134").parse(ByteArrayInputStream(KzpTestFiles.sample()))

  @Test
  fun `keeps known grocery chains with rows in the settlement`() {
    // Douglas is not a grocery chain, and METRO has no Sofia rows in the sample.
    assertThat(snapshots.keys.toList()).containsExactly("billa", "kaufland", "lidl", "fantastico")
  }

  @Test
  fun `summarises a product across the stores`() {
    val billa = snapshots.getValue("billa")
    assertThat(billa.rows).isEqualTo(4)
    assertThat(billa.stores.size).isEqualTo(3)
    assertThat(billa.products.keys.sorted()).containsExactly("AB1", "AB2")

    val kremvirsh = billa.products.getValue("AB1")
    // Billa's "001 " numbering is dropped
    assertThat(kremvirsh.name).isEqualTo("РЕТРО КРЕНВИРШ 240Г")
    assertThat(kremvirsh.categoryId).isEqualTo(27)
    assertThat(kremvirsh.storeCount).isEqualTo(3)
    assertThat(kremvirsh.minPrice).isEqualTo(3.59)
    assertThat(kremvirsh.medianPrice()).isEqualTo(3.79)
    assertThat(kremvirsh.maxPrice).isEqualTo(3.99)
    assertThat(kremvirsh.minPromoPrice).isEqualTo(2.99)
    assertThat(kremvirsh.promoStoreCount).isEqualTo(1)
    assertThat(kremvirsh.bestPrice).isEqualTo(2.99)
    assertThat(kremvirsh.bestStore).isEqualTo("Билла 102 СОФИЯ ЛЮЛИН")

    val bread = billa.products.getValue("AB2")
    assertThat(bread.categoryId).isNull()
    assertThat(bread.minPrice).isEqualTo(1.2)
  }

  @Test
  fun `reads unquoted rows and ignores a zero or higher promo price`() {
    val salami = snapshots.getValue("kaufland").products.getValue("00010195")

    assertThat(salami.medianPrice()).isCloseTo(5.34, 0.0001)
    assertThat(salami.minPromoPrice).isNull()
    assertThat(salami.promoStoreCount).isEqualTo(0)
    // 999 is not a basket category
    assertThat(salami.categoryId).isEqualTo(27)
    assertThat(snapshots.getValue("kaufland").stores.keys.first())
      .isEqualTo("Кауфланд София-Младост - rp.София,ул. Филип Аврамов 3")
  }

  @Test
  fun `keeps a stray quote inside a quoted name`() {
    assertThat(snapshots.getValue("lidl").products.getValue("7209812").name)
      .isEqualTo("Aptamil;\" Мляко за бебета")
  }

  @Test
  fun `merges the two companies that run fantastico stores`() {
    val beer = snapshots.getValue("fantastico").products.getValue("F1")

    assertThat(beer.storeCount).isEqualTo(2)
    assertThat(beer.minPromoPrice).isEqualTo(2.5)
  }

  @Test
  fun `splits csv lines`() {
    assertThat(parseCsvLine("a,\"b,c\",\"d \"\"e\"\"\",,"))
      .containsExactly("a", "b,c", "d \"e\"", "", "")
    assertThat(parseCsvLine("x\"y,z")).containsExactly("x\"y", "z")
  }
}
