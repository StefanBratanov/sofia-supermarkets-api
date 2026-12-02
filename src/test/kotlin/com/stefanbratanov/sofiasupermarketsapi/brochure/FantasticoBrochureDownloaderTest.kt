package com.stefanbratanov.sofiasupermarketsapi.brochure

import assertk.assertThat
import assertk.assertions.endsWith
import assertk.assertions.exists
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import java.net.URI
import java.nio.file.Files
import java.time.LocalDate
import org.junit.jupiter.api.Test

internal class FantasticoBrochureDownloaderTest {

  private lateinit var underTest: FantasticoBrochureDownloader

  @Test
  fun `a brochure is current on the sofia date even when utc is still the day before`() {
    val start = LocalDate.of(2026, 12, 3)
    val end = LocalDate.of(2026, 12, 9)
    assertThat(brochureIsCurrent(start, end, LocalDate.of(2026, 12, 2))).isEqualTo(false)
    assertThat(brochureIsCurrent(start, end, LocalDate.of(2026, 12, 3))).isEqualTo(true)
    assertThat(brochureIsCurrent(start, end, LocalDate.of(2026, 12, 9))).isEqualTo(true)
    assertThat(brochureIsCurrent(start, end, LocalDate.of(2026, 12, 10))).isEqualTo(false)
  }

  @Test
  fun `downloads real brochure`() {
    underTest =
      FantasticoBrochureDownloader(URI("https://www.fantastico.bg/special-offers").toURL())
    val result = underTest.download()

    assertThat(result).isNotEmpty()

    result.forEach {
      assertThat(it.path).exists()
      assertThat(it.path).isNotEmpty()
      assertThat(it.path.fileName.toString()).endsWith(".pdf")
      Files.delete(it.path)
    }
  }
}
