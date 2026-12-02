package com.stefanbratanov.sofiasupermarketsapi.common

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import java.time.LocalDate
import java.time.ZoneId
import org.junit.jupiter.api.Test

internal class CommonUtilsTest {

  @Test
  fun `prefers an euro amount and keeps leva-only strings`() {
    assertThat(normalizePrice("0,89 €")).isEqualTo(0.89)
    assertThat(normalizePrice("2.55€*")).isEqualTo(2.55)
    assertThat(normalizePrice("6,64 € 12,99 лв.")).isEqualTo(6.64)
    assertThat(normalizePrice("€ 1,29")).isEqualTo(1.29)
    assertThat(normalizePrice("9.99 ЛВ. (5.11€)")).isEqualTo(5.11)
    assertThat(normalizePrice("1,99 лв")).isEqualTo(1.99)
    assertThat(normalizePrice("7.49ЛВ.*")).isEqualTo(7.49)
    assertThat(normalizePrice("0,99")).isEqualTo(0.99)
    assertThat(normalizePrice(null)).isNull()
  }

  @Test
  fun `today follows the sofia calendar`() {
    assertThat(todayInSofia()).isEqualTo(LocalDate.now(ZoneId.of("Europe/Sofia")))
  }
}
