package com.stefanbratanov.sofiasupermarketsapi.image

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.ninjasquad.springmockk.MockkBean
import com.stefanbratanov.sofiasupermarketsapi.model.ProductImage
import com.stefanbratanov.sofiasupermarketsapi.readResource
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductImageRepository
import io.mockk.every
import io.mockk.verify
import java.util.*
import org.junit.jupiter.api.Test
import org.mockserver.client.MockServerClient
import org.mockserver.model.HttpRequest.request
import org.mockserver.model.HttpResponse.response
import org.mockserver.model.MediaType
import org.mockserver.model.Parameter
import org.mockserver.springtest.MockServerTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.TestPropertySource

@SpringBootTest(classes = [GoogleImageSearch::class])
@TestPropertySource(
  properties =
    ["google.image.search.url=http://foo.bar", "image.fallback.url=", "brave.image.search.url="]
)
@MockServerTest("google.custom.search.url=http://localhost:\${mockServerPort}/search?test=test")
internal class GoogleImageSearchTest {

  @MockkBean private lateinit var productImageRepository: ProductImageRepository

  @Autowired private lateinit var underTest: GoogleImageSearch

  private lateinit var mockServerClient: MockServerClient

  @Test
  fun `calls google search api`() {
    val searchResponseJson = readResource("/image/google-search-response.json")

    mockServerClient
      .`when`(
        request()
          .withPath("/search")
          .withQueryStringParameter(Parameter.param("q", "JAMESON Ирландско уиски 0,7 л"))
      )
      .respond(
        response()
          .withStatusCode(200)
          .withContentType(MediaType.APPLICATION_JSON_UTF_8)
          .withBody(searchResponseJson)
      )

    mockServerClient
      .`when`(request().withPath("/search").withQueryStringParameter(Parameter.param("q", "fail")))
      .respond(response().withStatusCode(400))

    every { productImageRepository.findById(any()) } returns Optional.empty()
    every { productImageRepository.findById("foo") } returns
      Optional.of(ProductImage("foo", "bar.com"))
    every { productImageRepository.findById("blank") } returns
      Optional.of(ProductImage("blank", null))

    // return does not matter since not used
    every { productImageRepository.save(any()) } returns ProductImage("foo", "bar")

    val expectedImage =
      ProductImage(
        "JAMESON Ирландско уиски 0,7 л",
        "https://cdncloudcart.com/16474/products/images/2518/jameson-black-barrel-s-dve-casi-700ml-image_5fbd72066e05c_800x800.jpeg?1606251032",
      )

    assertThat(
        underTest.decodeBraveImagePath(
          "aHR0cHM6Ly91cGxv/YWQud2lraW1lZGlh/Lm9yZy93aWtpcGVk/aWEvY29tbW9ucy9k/L2Q4L1phZ29ya2Ff/U3BlY2lhbF9iZWVy/LkpQRw"
        )
      )
      .isEqualTo("https://upload.wikimedia.org/wikipedia/commons/d/d8/Zagorka_Special_beer.JPG")

    val result = underTest.search(expectedImage.product)
    assertThat(result).isEqualTo(expectedImage.url)

    val result1 = underTest.search("foo")
    assertThat(result1).isEqualTo("bar.com")

    val failedResult = underTest.search("fail")
    assertThat(failedResult).isNull()

    val blankResult = underTest.search("blank")
    assertThat(blankResult).isNull()

    verify(exactly = 1) { productImageRepository.save(expectedImage) }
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
