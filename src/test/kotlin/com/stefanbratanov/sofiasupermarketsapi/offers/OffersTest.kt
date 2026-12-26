package com.stefanbratanov.sofiasupermarketsapi.offers

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import com.stefanbratanov.sofiasupermarketsapi.image.ProductPictures
import com.stefanbratanov.sofiasupermarketsapi.interfaces.CdnUploader
import com.stefanbratanov.sofiasupermarketsapi.interfaces.ImageSearch
import com.stefanbratanov.sofiasupermarketsapi.model.Product
import com.stefanbratanov.sofiasupermarketsapi.model.ProductStore
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductStoreRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Date
import java.util.Optional
import java.util.UUID
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import org.springframework.web.server.ResponseStatusException

/** Stores scraped products as offers in an in-memory H2 database and reads them back. */
internal class OffersTest {

  private val dataSource =
    JdbcDataSource().apply { setURL("jdbc:h2:mem:offers-${UUID.randomUUID()};DB_CLOSE_DELAY=-1") }
  private val jdbc = JdbcTemplate(dataSource)
  private val repository = OfferRepository(jdbc, DataSourceTransactionManager(dataSource))
  private val controller = OfferController(repository)

  private val stores = HashMap<String, ProductStore>()
  private val productStoreRepository =
    mockk<ProductStoreRepository> {
      every { findById(any()) } answers { Optional.ofNullable(stores[firstArg()]) }
    }
  private val imageSearch = mockk<ImageSearch>()
  private val cdnUploader = mockk<CdnUploader>()
  private val updater =
    OfferUpdater(
      productStoreRepository,
      repository,
      AlcoholClassifier(),
      FoodClassifier(),
      ProductPictures(imageSearch, cdnUploader),
      listOf("alcohol"),
    )

  init {
    // schema.sql runs on every start, so running it twice must work.
    repeat(2) { ResourceDatabasePopulator(ClassPathResource("schema.sql")).execute(dataSource) }
    every { imageSearch.search(any()) } answers { "https://images/${firstArg<String>()}" }
    every { cdnUploader.upload(any(), any()) } answers { "https://cdn/${firstArg<String>()}" }
  }

  @AfterEach
  fun tearDown() {
    jdbc.execute("SHUTDOWN")
  }

  private fun scrape(supermarket: Supermarket, vararg products: Product, at: Long = 1000) {
    stores[supermarket.title] =
      ProductStore(supermarket.title, updatedAt = Date(at), products = products.toList())
  }

  private fun query(
    chain: List<String>? = null,
    group: List<String>? = null,
    category: List<String>? = null,
    q: String? = null,
    discounted: Boolean = false,
    sort: String = "name",
    page: Int = 0,
    size: Int = 100,
  ) = controller.offers(chain, group, category, q, discounted, sort, page, size)

  private val beer =
    Product(
      name = "Каменица Бира",
      quantity = "500 мл",
      price = 1.19,
      oldPrice = 1.59,
      category = "Напитки",
      validFrom = LocalDate.of(2026, 12, 18),
      validUntil = LocalDate.of(2026, 12, 24),
    )
  private val wine = Product(name = "Вино Мерло", quantity = " ", price = 9.99, oldPrice = 12.49)
  private val cheese =
    Product(
      name = "Сирене",
      quantity = "400 г",
      price = 4.5,
      oldPrice = 4.0,
      picUrl = "https://pic",
    )
  private val bread = Product(name = "Хляб", price = 1.2, oldPrice = null, category = " ")

  @Test
  fun `stores classified offers and drops parsing errors`() {
    scrape(
      Supermarket.LIDL,
      beer,
      // The same offer with another validity or brochure group is a duplicate
      beer.copy(validUntil = LocalDate.of(2026, 12, 31), category = "Бира"),
      wine,
      cheese,
      bread,
      // A brochure mix-up, a blank name and impossible prices
      Product(name = "Уиски Jameson", price = 2.0, oldPrice = 40.0),
      Product(name = " ", price = 1.0, oldPrice = 2.0),
      Product(name = "Водка Absolut", price = 0.0, oldPrice = 2.0),
      Product(name = "Ракия Бургас", price = 1_000_000.0, oldPrice = null),
      Product(name = "Мента", price = null, oldPrice = 3_000_000.0),
    )

    updater.update(Supermarket.LIDL)

    val page = query()
    assertThat(page.total).isEqualTo(5)
    assertThat(page.items.map { it.name })
      .containsExactly("Вино Мерло", "Каменица Бира", "Мента", "Сирене", "Хляб")
    val (wineOffer, beerOffer, mint, cheeseOffer, breadOffer) = page.items
    assertThat(beerOffer)
      .isEqualTo(
        OfferInfo(
          chain = "lidl",
          chainName = "Lidl",
          name = "Каменица Бира",
          quantity = "500 мл",
          price = BigDecimal("1.19"),
          oldPrice = BigDecimal("1.59"),
          discount = 25,
          group = "alcohol",
          category = "beer",
          sourceCategory = "Напитки",
          picUrl = "https://cdn/Каменица Бира 500 мл",
          validFrom = LocalDate.of(2026, 12, 18),
          validUntil = LocalDate.of(2026, 12, 24),
          updatedAt = Date(1000).toInstant(),
        )
      )
    assertThat(wineOffer.quantity).isNull()
    assertThat(wineOffer.category).isEqualTo("wine")
    assertThat(wineOffer.picUrl).isEqualTo("https://cdn/Вино Мерло")
    assertThat(mint.price).isNull()
    assertThat(mint.oldPrice).isNull()
    assertThat(mint.group).isNull()
    // A higher price than before is not a discount
    assertThat(cheeseOffer.discount).isNull()
    assertThat(cheeseOffer.oldPrice).isEqualTo(BigDecimal("4.00"))
    assertThat(cheeseOffer.picUrl).isEqualTo("https://pic")
    // Groceries are classified as food
    assertThat(cheeseOffer.group to cheeseOffer.category).isEqualTo("food" to "cheese")
    assertThat(breadOffer.group to breadOffer.category).isEqualTo("food" to "bakery")
    // Only alcohol gets a searched picture
    assertThat(breadOffer.picUrl).isNull()
    assertThat(breadOffer.sourceCategory).isNull()
    verify(exactly = 2) { imageSearch.search(any()) }
  }

  @Test
  fun `filters sorts and pages offers`() {
    scrape(Supermarket.LIDL, beer, wine, cheese, bread)
    scrape(
      Supermarket.BILLA,
      Product(name = "Бира Загорка", price = 0.99, oldPrice = 1.99),
      Product(name = "Мляко 100%_пълномаслено", price = 2.0, oldPrice = 2.5),
    )
    updater.update(Supermarket.LIDL)
    updater.update(Supermarket.BILLA)

    assertThat(query(chain = listOf("BILLA")).items.map { it.chainName })
      .containsExactly("Billa", "Billa")
    assertThat(query(group = listOf("alcohol")).total).isEqualTo(3)
    assertThat(query(group = listOf("food"), category = listOf("dairy")).items.map { it.name })
      .containsExactly("Мляко 100%_пълномаслено")
    assertThat(query(category = listOf("beer", "WINE")).items.map { it.name })
      .containsExactly("Бира Загорка", "Вино Мерло", "Каменица Бира")
    assertThat(query(q = " бира ").items.map { it.name })
      .containsExactly("Бира Загорка", "Каменица Бира")
    // % and _ are text, not wildcards
    assertThat(query(q = "100%_").items.map { it.name }).containsExactly("Мляко 100%_пълномаслено")
    assertThat(query(q = "0%_").items.map { it.name }).containsExactly("Мляко 100%_пълномаслено")
    assertThat(query(q = "%").total).isEqualTo(1)
    assertThat(query(q = "  ").total).isEqualTo(6)
    assertThat(query(discounted = true).items.map { it.name })
      .containsExactly("Бира Загорка", "Вино Мерло", "Каменица Бира", "Мляко 100%_пълномаслено")
    assertThat(query(discounted = true, sort = "discount").items.map { it.discount })
      .containsExactly(50, 25, 20, 20)
    assertThat(query(sort = "PRICE").items.map { it.price?.toDouble() })
      .containsExactly(0.99, 1.19, 1.2, 2.0, 4.5, 9.99)

    val second = query(page = 1, size = 4)
    assertThat(second.items.map { it.name }).containsExactly("Сирене", "Хляб")
    assertThat(second.total).isEqualTo(6)
    assertThat(query(page = -3, size = 0).let { it.page to it.size }).isEqualTo(0 to 1)
    assertThat(query(size = 5000).size).isEqualTo(OfferController.MAX_PAGE_SIZE)
    assertFailure { query(sort = "cheapest") }.isInstanceOf(ResponseStatusException::class)
  }

  @Test
  fun `replaces a chain's offers only after a new scraper run and keeps their pictures`() {
    scrape(Supermarket.LIDL, beer, wine)
    scrape(Supermarket.BILLA, bread)
    updater.update(Supermarket.LIDL)
    updater.update(Supermarket.BILLA)
    verify(exactly = 2) { imageSearch.search(any()) }

    // The same run again changes nothing
    scrape(Supermarket.LIDL, beer)
    updater.update(Supermarket.LIDL)
    assertThat(query(chain = listOf("lidl")).total).isEqualTo(2)

    // A new run replaces Lidl's offers, and the beer keeps its picture without a new search
    scrape(Supermarket.LIDL, beer.copy(price = 1.09), at = 2000)
    updater.update(Supermarket.LIDL)
    val lidl = query(chain = listOf("lidl")).items
    assertThat(lidl.map { it.price }).containsExactly(BigDecimal("1.09"))
    assertThat(lidl.single().picUrl).isEqualTo("https://cdn/Каменица Бира 500 мл")
    assertThat(lidl.single().updatedAt).isEqualTo(Date(2000).toInstant())
    verify(exactly = 2) { imageSearch.search(any()) }
    assertThat(query(chain = listOf("billa")).total).isEqualTo(1)

    // A chain without a run, or whose run found nothing, keeps what it had
    updater.update(Supermarket.KAUFLAND)
    scrape(Supermarket.BILLA, at = 3000)
    updater.update(Supermarket.BILLA)
    assertThat(query(chain = listOf("billa")).total).isEqualTo(1)
    assertThat(query(chain = listOf("kaufland")).total).isEqualTo(0)
  }

  @Test
  fun `searches missing pictures again later and survives failures`() {
    every { imageSearch.search(any()) } returns null
    scrape(Supermarket.LIDL, beer, wine, beer.copy(validFrom = null))
    scrape(Supermarket.BILLA, wine.copy(price = 9.49))
    updater.update(Supermarket.LIDL)
    updater.update(Supermarket.BILLA)
    assertThat(query(group = listOf("alcohol")).items.mapNotNull { it.picUrl }).isEmpty()

    // The picture was found later, for the same wine in both chains. The CDN fails.
    every { imageSearch.search("Вино Мерло") } returns "https://images/wine"
    every { cdnUploader.upload(any(), any()) } throws IllegalStateException("cdn down")
    updater.addPictures()
    assertThat(query(category = listOf("wine")).items.map { it.picUrl })
      .containsExactly("https://images/wine", "https://images/wine")
    assertThat(query(category = listOf("beer")).items.single().picUrl).isNull()

    // A failing search is logged, and a pass that is already running is not started twice
    every { imageSearch.search(any()) } answers
      {
        updater.addPictures()
        throw IllegalStateException("search down")
      }
    updater.addPictures()
    // Searched after each chain's update, in the pass before, and once in the failing pass
    verify(exactly = 4) { imageSearch.search("Каменица Бира 500 мл") }

    // A failing store is logged too
    every { productStoreRepository.findById(any()) } throws IllegalStateException("map down")
    updater.update(Supermarket.LIDL)
    assertThat(query().total).isEqualTo(3)
  }

  @Test
  fun `picture updates match name and quantity and skip what does not fit`() {
    val longUrl = "https://pic/" + "x".repeat(2000)
    repository.replace(
      "lidl",
      listOf(
        NewOffer(name = "Вино", price = 5.0, oldPrice = null, group = "alcohol", picUrl = longUrl),
        NewOffer(name = "Вино", quantity = "1 л", price = 7.0, oldPrice = null, group = "alcohol"),
      ),
      Date(1000).toInstant(),
    )

    assertThat(repository.withoutPicture(emptyList())).isEmpty()
    assertThat(repository.withoutPicture(listOf("alcohol")).map { it.quantity })
      .containsExactlyInAnyOrder(null, "1 л")
    assertThat(repository.setPicture("Вино", null, longUrl)).isEqualTo(0)
    assertThat(repository.setPicture("Вино", null, "https://pic/1")).isEqualTo(1)
    assertThat(repository.setPicture("Вино", "1 л", "https://pic/2")).isEqualTo(1)
    assertThat(repository.setPicture("Вино", "1 л", "https://pic/3")).isEqualTo(0)
    assertThat(repository.pictures("lidl"))
      .isEqualTo(mapOf("Вино\n" to "https://pic/1", "Вино\n1 л" to "https://pic/2"))
  }

  @Test
  fun `discount is the percent off the old price`() {
    assertThat(OfferUpdater.discount(1.0, 2.0)).isEqualTo(50)
    assertThat(OfferUpdater.discount(2.0, 2.5)).isEqualTo(20)
    assertThat(OfferUpdater.discount(1.19, 1.59)).isEqualTo(25)
    assertThat(OfferUpdater.discount(2.0, 2.0)).isNull()
    assertThat(OfferUpdater.discount(null, 2.0)).isNull()
    assertThat(OfferUpdater.discount(1.0, null)).isNull()
  }
}
