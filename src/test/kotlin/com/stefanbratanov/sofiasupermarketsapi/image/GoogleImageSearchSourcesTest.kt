package com.stefanbratanov.sofiasupermarketsapi.image

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import com.stefanbratanov.sofiasupermarketsapi.image.GoogleImageSearch.Image
import com.stefanbratanov.sofiasupermarketsapi.image.GoogleImageSearch.ResultItem
import com.stefanbratanov.sofiasupermarketsapi.image.GoogleImageSearch.SearchResult
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import com.stefanbratanov.sofiasupermarketsapi.model.ProductImage
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductImageRepository
import io.mockk.MockKMatcherScope
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.RestTemplate

/** Each image source, served by a local server or a mocked client. */
internal class GoogleImageSearchSourcesTest {

  private val server = TestHttpServer()
  private val repository = mockk<ProductImageRepository>()
  private val saved = mutableListOf<ProductImage>()
  private val cdn = mockk<CdnUploader>()
  private val rest = mockk<RestTemplate>()
  private val start = Instant.parse("2026-12-14T10:00:00Z")
  private val clock = mockk<Clock>()
  private val searches = mutableListOf<GoogleImageSearch>()

  init {
    every { repository.findById(any()) } returns Optional.empty()
    every { repository.save(any()) } answers { firstArg<ProductImage>().also { saved.add(it) } }
    every { cdn.findExisting(any()) } returns null
    every { clock.instant() } returns start
  }

  @AfterEach
  fun tearDown() {
    searches.forEach { it.stopBraveWorker() }
    server.close()
  }

  private fun search(
    googleImageSearchUrl: String = "https://www.google.bg/search?source=lnms&tbm=isch",
    googleSearchUrl: String = "",
    imageFallbackUrl: String = "",
    braveImageSearchUrl: String = "",
  ): GoogleImageSearch =
    GoogleImageSearch(
        googleImageSearchUrl = googleImageSearchUrl,
        googleSearchUrl = googleSearchUrl,
        imageFallbackUrl = imageFallbackUrl,
        braveImageSearchUrl = braveImageSearchUrl,
        productImageRepository = repository,
        cdnUploader =
          mockk<ObjectProvider<CdnUploader>>().also { every { it.getIfAvailable() } returns cdn },
        restTemplate = RestTemplate(),
        clock = clock,
      )
      .also { searches.add(it) }

  @Test
  fun `an image already on the cdn is used and saved`() {
    every { cdn.findExisting("Mezzek") } returns "https://res.cloudinary.com/mezzek.jpg"
    val underTest = search()

    assertThat(underTest.search("Mezzek", false)).isEqualTo("https://res.cloudinary.com/mezzek.jpg")
    assertThat(saved).isEmpty()
    assertThat(underTest.search("Mezzek", true)).isEqualTo("https://res.cloudinary.com/mezzek.jpg")
    assertThat(saved)
      .containsExactly(ProductImage("Mezzek", "https://res.cloudinary.com/mezzek.jpg"))
  }

  @Test
  fun `reads the first large image from the google results page`() {
    val base = server.baseUrl
    server.page(
      "/search",
      """<script>var data = [["$base/img/tiny.jpg", 50, 50],["$base/img/beer.jpg", 600, 800]];</script>""",
    )
    server.page("/img/beer.jpg", "jpeg", contentType = "image/jpeg")
    val underTest = search(googleImageSearchUrl = "$base/search?udm=2")

    assertThat(underTest.search("Бира Загорка", true)).isEqualTo("$base/img/beer.jpg")
    assertThat(saved).containsExactly(ProductImage("Бира Загорка", "$base/img/beer.jpg"))
    assertThat(server.requests.first().query).isEqualTo("udm=2&q=Бира+Загорка")
  }

  @Test
  fun `uses custom search when the google results page fails`() {
    val customSearch =
      GoogleImageSearch(
          // Not a URL, so reading the results page fails.
          googleImageSearchUrl = "not a url?udm=2",
          googleSearchUrl = "https://www.googleapis.com/customsearch/v1?key=test&cx=1",
          imageFallbackUrl = "",
          braveImageSearchUrl = "",
          productImageRepository = repository,
          cdnUploader =
            mockk<ObjectProvider<CdnUploader>>().also {
              every { it.getIfAvailable() } returns null
            },
          restTemplate = rest,
        )
        .also { searches.add(it) }
    val items =
      listOf(
        ResultItem(
          "Mezzek red wine",
          "https://example.com/small.jpg",
          "image/jpeg",
          Image(90.0, 90.0),
        ),
        ResultItem(null, "https://example.com/untitled.jpg", "image/jpeg", Image(800.0, 800.0)),
        ResultItem(
          "Mezzek red wine",
          "https://example.com/wine.jpg",
          "image/jpeg",
          Image(800.0, 600.0),
        ),
      )
    every { customSearchCall("Mezzek") } returns ResponseEntity.ok(SearchResult(items))
    every { customSearchCall("Empty") } returns ResponseEntity.noContent().build()
    every { customSearchCall("Broken") } throws
      HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR)

    assertThat(customSearch.search("Mezzek", false)).isEqualTo("https://example.com/wine.jpg")
    assertThat(customSearch.search("Empty", false)).isNull()
    // A server error does not block custom search for the day.
    assertThat(customSearch.search("Broken", false)).isNull()
    assertThat(customSearch.search("Mezzek", false)).isEqualTo("https://example.com/wine.jpg")
  }

  private fun MockKMatcherScope.customSearchCall(query: String) =
    rest.exchange(any<String>(), HttpMethod.GET, null, SearchResult::class.java, query)

  @Test
  fun `when brave fails the background search saves a wikimedia image`() {
    server.page("/brave", "unavailable", status = 503)
    server.page(
      "/wiki",
      """{"query":{"pages":{"1":{"imageinfo":[{"thumburl":"https:\/\/upload.wikimedia.org\/beer.jpg"}]}}}}""",
      contentType = "application/json",
    )
    val underTest =
      search(
        imageFallbackUrl = "${server.baseUrl}/wiki?search=",
        braveImageSearchUrl = "${server.baseUrl}/brave?q=",
      )

    assertThat(underTest.search("Бира Загорка", false)).isNull()
    underTest.processNextBraveSearch()

    assertThat(saved)
      .containsExactly(ProductImage("Бира Загорка", "https://upload.wikimedia.org/beer.jpg"))
    assertThat(underTest.braveQueueSize()).isEqualTo(0)
  }

  @Test
  fun `a product found nowhere is not searched again for six hours`() {
    server.page("/brave", "<html>no images</html>")
    server.page(
      "/wiki",
      """{"url":"https:\/\/upload.wikimedia.org\/brochure.pdf"}""",
      contentType = "application/json",
    )
    val underTest =
      search(
        imageFallbackUrl = "${server.baseUrl}/wiki?search=",
        braveImageSearchUrl = "${server.baseUrl}/brave?q=",
      )

    underTest.search("Непознат продукт", false)
    underTest.processNextBraveSearch()
    assertThat(saved).isEmpty()

    underTest.search("Непознат продукт", false)
    assertThat(underTest.braveQueueSize()).isEqualTo(0)

    every { clock.instant() } returns start.plus(Duration.ofHours(6))
    underTest.search("Непознат продукт", false)
    assertThat(underTest.braveQueueSize()).isEqualTo(1)
  }

  @Test
  fun `an error while saving does not stop the background search`() {
    server.page("/brave", "unavailable", status = 503)
    server.page(
      "/wiki",
      """{"thumburl":"https:\/\/upload.wikimedia.org\/beer.jpg"}""",
      contentType = "application/json",
    )
    every { repository.save(any()) } throws IllegalStateException("database is down")
    val underTest =
      search(
        imageFallbackUrl = "${server.baseUrl}/wiki?search=",
        braveImageSearchUrl = "${server.baseUrl}/brave?q=",
      )

    underTest.search("Бира", false)
    underTest.processNextBraveSearch()

    assertThat(underTest.braveQueueSize()).isEqualTo(0)
  }

  @Test
  fun `without brave the wikimedia image is returned directly`() {
    server.page(
      "/wiki",
      """{"thumburl":"https:\/\/upload.wikimedia.org\/beer.jpg"}""",
      contentType = "application/json",
    )
    server.page("/broken-wiki", "error", status = 500)

    val underTest = search(imageFallbackUrl = "${server.baseUrl}/wiki?search=")
    assertThat(underTest.search("Бира", true)).isEqualTo("https://upload.wikimedia.org/beer.jpg")
    assertThat(saved).containsExactly(ProductImage("Бира", "https://upload.wikimedia.org/beer.jpg"))

    val broken = search(imageFallbackUrl = "${server.baseUrl}/broken-wiki?search=")
    assertThat(broken.search("Бира", true)).isNull()
  }

  @Test
  fun `a long web query is cut at a word boundary`() {
    val words = "Червено вино Каберне Совиньон от Тракийската низина отлежало в дъбови бъчви "
    val query = search().imageWebQuery(words.repeat(3))

    assertThat(query.length <= 140).isTrue()
    assertThat(words.repeat(3).startsWith(query)).isTrue()
    assertThat(query.endsWith(" ")).isEqualTo(false)
  }
}
