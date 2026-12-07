package com.stefanbratanov.sofiasupermarketsapi.image

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import com.ninjasquad.springmockk.MockkBean
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import com.stefanbratanov.sofiasupermarketsapi.model.ProductImage
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductImageRepository
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.net.InetSocketAddress
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.test.context.TestPropertySource
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestTemplate

@SpringBootTest(classes = [GoogleImageSearch::class])
@TestPropertySource(
  properties =
    [
      "google.image.search.url=https://www.google.bg/search?source=lnms&tbm=isch",
      "google.custom.search.url=",
      "image.fallback.url=",
      "brave.image.search.url=",
    ]
)
internal class GoogleImageSearchTest {

  @MockkBean private lateinit var productImageRepository: ProductImageRepository

  @Autowired private lateinit var underTest: GoogleImageSearch

  @Test
  fun `uses a saved image and skips the google api`() {
    every { productImageRepository.findById(any()) } returns Optional.empty()
    every { productImageRepository.findById("foo") } returns
      Optional.of(ProductImage("foo", "bar.com"))
    every { productImageRepository.findById("blank") } returns
      Optional.of(ProductImage("blank", null))

    // return does not matter since not used
    every { productImageRepository.save(any()) } returns ProductImage("foo", "bar")

    assertThat(
        underTest.decodeBraveImagePath(
          "aHR0cHM6Ly91cGxv/YWQud2lraW1lZGlh/Lm9yZy93aWtpcGVk/aWEvY29tbW9ucy9k/L2Q4L1phZ29ya2Ff/U3BlY2lhbF9iZWVy/LkpQRw"
        )
      )
      .isEqualTo("https://upload.wikimedia.org/wikipedia/commons/d/d8/Zagorka_Special_beer.JPG")

    val result = underTest.search("JAMESON Ирландско уиски 0,7 л")
    assertThat(result).isNull()

    val result1 = underTest.search("foo")
    assertThat(result1).isEqualTo("bar.com")

    val failedResult = underTest.search("fail")
    assertThat(failedResult).isNull()

    val blankResult = underTest.search("blank")
    assertThat(blankResult).isNull()

    verify(exactly = 0) { productImageRepository.save(any()) }
  }

  @Test
  fun `brochure sentences are shortened only for the web query`() {
    assertThat(underTest.imageWebQuery("JAMESON Ирландско уиски 0,7 л"))
      .isEqualTo("JAMESON Ирландско уиски 0,7 л")
    assertThat(
        underTest.imageWebQuery(
          "Nelson Cliffs Вино Сорт - Совиньон блан. Произход - Нова Зеландия. Температура на консумация 0,75 л"
        )
      )
      .isEqualTo("Nelson Cliffs Вино Сорт - Совиньон блан")
    assertThat(
        underTest.imageWebQuery(
          "Вино Совиньон Блан QUANTUM bag-in-box 3 л биоразградимите опаковки, в които се поставят"
        )
      )
      .isEqualTo("Вино Совиньон Блан QUANTUM bag-in-box 3 л")
  }

  @Test
  fun `a brave image path is accepted without a head request`() {
    val html =
      """<img src="https://imgs.search.brave.com/abc/g:ce/aHR0cHM6Ly91cGxv/YWQud2lraW1lZGlh/Lm9yZy93aWtpcGVk/aWEvY29tbW9ucy9k/L2Q4L1phZ29ya2Ff/U3BlY2lhbF9iZWVy/LkpQRw">"""
    assertThat(underTest.firstBraveImage(html))
      .isEqualTo("https://upload.wikimedia.org/wikipedia/commons/d/d8/Zagorka_Special_beer.JPG")
    assertThat(underTest.acceptableImageUrl("https://example.com/photo.svg")).isEqualTo(false)
  }
}

internal class GoogleCustomSearchQuotaTest {

  @ParameterizedTest
  @EnumSource(value = HttpStatus::class, names = ["TOO_MANY_REQUESTS", "FORBIDDEN"])
  fun `a refused request skips custom search for the rest of the day`(status: HttpStatus) {
    val rest = mockk<RestTemplate>()
    val repository = mockk<ProductImageRepository>()
    every { repository.findById(any()) } returns Optional.empty()
    val search =
      GoogleImageSearch(
        googleImageSearchUrl = "https://www.google.bg/search?source=lnms&tbm=isch",
        googleSearchUrl =
          "https://www.googleapis.com/customsearch/v1?key=test&cx=1&searchType=image",
        imageFallbackUrl = "",
        braveImageSearchUrl = "",
        productImageRepository = repository,
        cdnUploader =
          mockk<ObjectProvider<CdnUploader>>().also { every { it.getIfAvailable() } returns null },
        restTemplate = rest,
      )
    every {
      rest.exchange(
        any<String>(),
        any<HttpMethod>(),
        any(),
        any<Class<GoogleImageSearch.SearchResult>>(),
        any<String>(),
      )
    } throws
      HttpClientErrorException.create(
        status,
        status.reasonPhrase,
        HttpHeaders(),
        """{"error": {"code": ${status.value()}, "message": "refused"}}""".toByteArray(),
        null,
      )

    assertThat(search.search("Minkov Brothers")).isNull()
    assertThat(search.search("Mezzek")).isNull()

    verify(exactly = 1) {
      rest.exchange(
        any<String>(),
        any<HttpMethod>(),
        any(),
        any<Class<GoogleImageSearch.SearchResult>>(),
        any<String>(),
      )
    }
  }

  @Test
  fun `a brave rate limit skips brave for an hour`() {
    val repository = mockk<ProductImageRepository>()
    every { repository.findById(any()) } returns Optional.empty()
    val start = Instant.parse("2026-12-06T22:00:00Z")
    val clock = mockk<Clock>()
    every { clock.instant() } returns start
    val search =
      GoogleImageSearch(
        googleImageSearchUrl = "https://www.google.bg/search?source=lnms&tbm=isch",
        googleSearchUrl = "",
        imageFallbackUrl = "",
        braveImageSearchUrl = "https://search.brave.com/images?q=",
        productImageRepository = repository,
        cdnUploader =
          mockk<ObjectProvider<CdnUploader>>().also { every { it.getIfAvailable() } returns null },
        clock = clock,
      )
    assertThat(search.braveBlocked()).isFalse()

    search.blockBraveAfterRateLimit()

    assertThat(search.braveBlocked()).isTrue()
    // Blocked, so the background search leaves the queued product alone
    assertThat(search.search("Mezzek")).isNull()
    search.processNextBraveSearch()
    assertThat(search.braveQueueSize()).isEqualTo(1)

    every { clock.instant() } returns start.plus(Duration.ofMinutes(59))
    assertThat(search.braveBlocked()).isTrue()

    every { clock.instant() } returns start.plus(Duration.ofMinutes(60))
    assertThat(search.braveBlocked()).isFalse()
    search.stopBraveWorker()
  }
}

internal class BraveBackgroundSearchTest {

  private val zagorka =
    "https://upload.wikimedia.org/wikipedia/commons/d/d8/Zagorka_Special_beer.JPG"
  private val braveHtml =
    """<img src="https://imgs.search.brave.com/abc/g:ce/aHR0cHM6Ly91cGxv/YWQud2lraW1lZGlh/Lm9yZy93aWtpcGVk/aWEvY29tbW9ucy9k/L2Q4L1phZ29ya2Ff/U3BlY2lhbF9iZWVy/LkpQRw">"""

  private var braveStatus = 200
  private val braveRequests = AtomicInteger()
  private lateinit var server: HttpServer
  private lateinit var search: GoogleImageSearch

  private val repository = mockk<ProductImageRepository>()
  private val saved = mutableListOf<ProductImage>()
  private val cacheManager = ConcurrentMapCacheManager("productImages")

  @BeforeEach
  fun setUp() {
    server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/images") { exchange ->
      braveRequests.incrementAndGet()
      val body = braveHtml.toByteArray()
      exchange.responseHeaders.add("Content-Type", "text/html")
      exchange.sendResponseHeaders(braveStatus, body.size.toLong())
      exchange.responseBody.use { it.write(body) }
    }
    server.start()

    every { repository.findById(any()) } returns Optional.empty()
    every { repository.save(any()) } answers { firstArg<ProductImage>().also { saved.add(it) } }

    search =
      GoogleImageSearch(
        googleImageSearchUrl = "https://www.google.bg/search?source=lnms&tbm=isch",
        googleSearchUrl = "",
        imageFallbackUrl = "",
        braveImageSearchUrl = "http://127.0.0.1:${server.address.port}/images?q=",
        productImageRepository = repository,
        cdnUploader =
          mockk<ObjectProvider<CdnUploader>>().also { every { it.getIfAvailable() } returns null },
        cacheManager = cacheManager,
      )
  }

  @AfterEach
  fun tearDown() {
    search.stopBraveWorker()
    server.stop(0)
  }

  @Test
  fun `a search queues brave once and the background search saves the image`() {
    cacheManager.getCache("productImages")!!.put("Mezzek", "https://broken.example/old.jpg")

    // The search returns at once and does not call Brave itself
    assertThat(search.search("Mezzek", false)).isNull()
    assertThat(search.search("Mezzek", false)).isNull()
    assertThat(search.braveQueueSize()).isEqualTo(1)
    assertThat(braveRequests.get()).isEqualTo(0)

    search.processNextBraveSearch()

    assertThat(braveRequests.get()).isEqualTo(1)
    assertThat(search.braveQueueSize()).isEqualTo(0)
    assertThat(saved).containsExactly(ProductImage("Mezzek", zagorka))
    // The old cached URL is dropped, so the next run reads the new image from the database
    assertThat(cacheManager.getCache("productImages")!!.get("Mezzek")).isNull()
  }

  @Test
  fun `a brave rate limit keeps the product queued for after the backoff`() {
    braveStatus = 429

    assertThat(search.search("Mezzek", false)).isNull()
    search.processNextBraveSearch()

    assertThat(search.braveBlocked()).isTrue()
    assertThat(search.braveQueueSize()).isEqualTo(1)
    assertThat(saved).isEmpty()

    // Still blocked: the next turn does not call Brave
    search.processNextBraveSearch()
    assertThat(braveRequests.get()).isEqualTo(1)
  }
}
