package com.stefanbratanov.sofiasupermarketsapi.api

import com.ninjasquad.springmockk.MockkBean
import com.stefanbratanov.sofiasupermarketsapi.CachingConfig
import com.stefanbratanov.sofiasupermarketsapi.image.ProductPictures
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import com.stefanbratanov.sofiasupermarketsapi.interfaces.ImageSearch
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.model.ProductStore
import com.stefanbratanov.sofiasupermarketsapi.offers.AlcoholClassifier
import com.stefanbratanov.sofiasupermarketsapi.readResource
import io.mockk.every
import org.hamcrest.Matchers
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.FilterType
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue

@WebMvcTest(
  controllers = [AlcoholController::class],
  excludeFilters =
    [
      ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = [ApiConfig::class]),
      ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = [CachingConfig::class]),
    ],
)
@Import(AlcoholClassifier::class, ProductPictures::class)
internal class AlcoholControllerTest(@Autowired val mockMvc: MockMvc) {

  private val objectMapper = jacksonObjectMapper()

  @MockkBean private lateinit var productStoreController: ProductStoreController

  @MockkBean private lateinit var imageSearch: ImageSearch

  @MockkBean private lateinit var cdnUploader: CdnUploader

  @Test
  fun `test getting alcohol products`() {
    val inputJson = readResource("/api/alcohol/input.json")
    val expectedJson = readResource("/api/alcohol/expected.json")

    every { imageSearch.search(any()) } returns "http://www.foo69.bar"
    every { cdnUploader.upload(any(), "http://www.foo69.bar") } returns "http://www.foo.bar"
    every {
      cdnUploader.upload("Вино DOMAINE BOYAR Тракийска Низина 750 мл", "http://www.foo69.bar")
    } throws IllegalStateException("oopsy")

    every { productStoreController.products(any()) } returns objectMapper.readValue(inputJson)

    mockMvc
      .perform(MockMvcRequestBuilders.get("/products/alcohol").accept(MediaType.APPLICATION_JSON))
      .andExpect(MockMvcResultMatchers.status().isOk)
      .andExpect(MockMvcResultMatchers.content().contentType(MediaType.APPLICATION_JSON))
      .andExpect(MockMvcResultMatchers.content().json(expectedJson))

    val expectedCdnJson = readResource("/api/alcohol/expected-cdn.json")

    mockMvc
      .perform(
        MockMvcRequestBuilders.get("/products/alcohol?useCdn=false")
          .accept(MediaType.APPLICATION_JSON)
      )
      .andExpect(MockMvcResultMatchers.status().isOk)
      .andExpect(MockMvcResultMatchers.content().contentType(MediaType.APPLICATION_JSON))
      .andExpect(MockMvcResultMatchers.content().json(expectedCdnJson))

    val onlyBeer = readResource("/api/alcohol/only-beer.json")

    mockMvc
      .perform(
        MockMvcRequestBuilders.get("/products/alcohol?category=beer")
          .accept(MediaType.APPLICATION_JSON)
      )
      .andExpect(MockMvcResultMatchers.status().isOk)
      .andExpect(MockMvcResultMatchers.content().contentType(MediaType.APPLICATION_JSON))
      .andExpect(MockMvcResultMatchers.content().json(onlyBeer))

    val beerAndWhiskey = readResource("/api/alcohol/beer-and-whiskey.json")

    mockMvc
      .perform(
        MockMvcRequestBuilders.get("/products/alcohol?category=beer,whiskey")
          .accept(MediaType.APPLICATION_JSON)
      )
      .andExpect(MockMvcResultMatchers.status().isOk)
      .andExpect(MockMvcResultMatchers.content().contentType(MediaType.APPLICATION_JSON))
      .andExpect(MockMvcResultMatchers.content().json(beerAndWhiskey))
  }

  @Test
  fun `kaufland beer group keeps beers and drops soft drinks`() {
    val beerGroup = "Бира  30.11.2026 - 06.12.2026"
    val beers =
      listOf(
        "Paulaner Бира Hefeweiss 5,5% vol",
        "Kozel Бира",
        "Каменица Бира",
        "La Trappe Бира различни видове",
        // No beer word in the name: the "Бира" group still makes it a beer
        "Heineken 5+1 х 0,5 л кен",
      )
    val softDrinks =
      listOf(
        "COCA-COLA/ FANTA",
        "COCA-COLA различни видове",
        "Red Bull Енергийна напитка промопакет",
        "K-Classic Плодова напитка различни видове",
        "K-Classic Сок мултивитамин 20%",
        "ВЕЛИНГРАД Mинерална вода промопакет",
        "PEPSI/MIRINDA 6 x 0,33 л кен",
        "Devin Вода различни видове",
      )
    val products =
      (beers + softDrinks).map {
        Product(name = it, price = 1.39, oldPrice = 1.78, category = beerGroup, picUrl = "pic")
      }

    every { productStoreController.products(any()) } returns
      listOf(ProductStore(supermarket = "Kaufland", products = products))

    mockMvc
      .perform(MockMvcRequestBuilders.get("/products/alcohol").accept(MediaType.APPLICATION_JSON))
      .andExpect(MockMvcResultMatchers.status().isOk)
      .andExpect(
        MockMvcResultMatchers.jsonPath(
          "$[0].products[*].name",
          Matchers.containsInAnyOrder(*beers.toTypedArray()),
        )
      )
      .andExpect(
        MockMvcResultMatchers.jsonPath(
          "$[0].products[*].category",
          Matchers.everyItem(Matchers.`is`("Beer")),
        )
      )
  }

  @Test
  fun `wine tools and bedding are not alcohol but gift packs are`() {
    val alcohol =
      listOf(
        "Комплект пенливо вино FREIXENET Cordon Negro чаша",
        "Комплект шотландско уиски JOHNNIE WALKER Black Label",
      )
    val notAlcohol =
      listOf(
        "Комплект за вино INNOVINE 4 части: вертикален лостов тирбушон; нож за фолио",
        "Комплект за червено вино INNOVINE 4 части тирбушон; регулируем аератор",
        "Спален комплект двоен ПЕРКАЛ Мента; Праскова; Светло Сиво",
        "Спален комплект единичен ПЕРКАЛ Мента; Праскова; Сиво",
      )
    val products =
      (alcohol + notAlcohol).map {
        Product(name = it, price = 9.99, oldPrice = 12.99, picUrl = "pic")
      }

    every { productStoreController.products(any()) } returns
      listOf(ProductStore(supermarket = "Fantastico", products = products))

    mockMvc
      .perform(MockMvcRequestBuilders.get("/products/alcohol").accept(MediaType.APPLICATION_JSON))
      .andExpect(MockMvcResultMatchers.status().isOk)
      .andExpect(
        MockMvcResultMatchers.jsonPath(
          "$[0].products[*].name",
          Matchers.containsInAnyOrder(*alcohol.toTypedArray()),
        )
      )
  }
}
