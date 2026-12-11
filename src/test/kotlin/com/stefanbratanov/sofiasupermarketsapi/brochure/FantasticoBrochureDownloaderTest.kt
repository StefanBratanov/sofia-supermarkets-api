package com.stefanbratanov.sofiasupermarketsapi.brochure

import assertk.assertThat
import assertk.assertions.endsWith
import assertk.assertions.exists
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import assertk.assertions.isNull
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
  fun `the pdf link is built from the flipping book page policies`() {
    val pageScript =
      """
      var initialPolicies = [{"KeyId":"APKAJHHI2UARJWNSOBCQ","PathPrefix":"://d17lvj5xn8sco6.cloudfront.net/3E/FC/0071D4BF/","Policy":"publicPolicy_","Signature":"publicSig~"},
      {"KeyId":"APKAJHHI2UARJWNSOBCQ","PathPrefix":"://d17lvj5xn8sco6.cloudfront.net/3E/FC/0071D4BF-private/","Policy":"eyJTdGF0ZW1lbnQiOlt7_","Signature":"Dh-W13s~EkgJ"}];
      var other = 1;
      """
        .trimIndent()

    assertThat(flippingBookPdfUrl(pageScript).toString())
      .isEqualTo(
        "https://d17lvj5xn8sco6.cloudfront.net/3E/FC/0071D4BF-private/common/downloads/publication.pdf" +
          "?Key-Pair-Id=APKAJHHI2UARJWNSOBCQ&Policy=eyJTdGF0ZW1lbnQiOlt7_&Signature=Dh-W13s~EkgJ"
      )
    assertThat(flippingBookPdfUrl("var nothing = [];")).isNull()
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
