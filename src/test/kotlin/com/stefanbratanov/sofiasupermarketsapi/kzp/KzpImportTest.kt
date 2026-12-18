package com.stefanbratanov.sofiasupermarketsapi.kzp

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import com.stefanbratanov.sofiasupermarketsapi.TestHttpServer
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import org.springframework.web.server.ResponseStatusException

/** Downloads a ZIP from a local server into an in-memory H2 database, as in production. */
internal class KzpImportTest {

  private val server = TestHttpServer()
  private val dataSource =
    JdbcDataSource().apply { setURL("jdbc:h2:mem:kzp-${UUID.randomUUID()};DB_CLOSE_DELAY=-1") }
  private val jdbc = JdbcTemplate(dataSource)
  private val repository = KzpRepository(jdbc, DataSourceTransactionManager(dataSource))
  private val controller = KzpController(repository)
  private var today = LocalDate.of(2026, 12, 18)

  init {
    // schema.sql runs on every start, so running it twice must work.
    repeat(2) { ResourceDatabasePopulator(ClassPathResource("schema.sql")).execute(dataSource) }
  }

  @AfterEach
  fun tearDown() {
    jdbc.execute("SHUTDOWN")
    server.close()
  }

  private fun importer(enabled: Boolean = true) =
    KzpImporter(repository, enabled, "${server.baseUrl}/opendata/", "68134", 90) { today }

  private fun serve(date: LocalDate, zip: ByteArray) {
    server.route("/opendata/$date.zip") {
      TestHttpServer.Response("", contentType = "application/zip", bytes = zip)
    }
  }

  private fun downloads() = server.requests.count { it.path.startsWith("/opendata/") }

  @Test
  fun `imports the newest file and skips days already imported`() {
    serve(LocalDate.of(2026, 12, 17), KzpTestFiles.sample())
    val importer = importer()

    // Today's file is not out yet (404), so yesterday's is imported.
    assertThat(importer.importLatest()).isEqualTo(LocalDate.of(2026, 12, 17))
    assertThat(downloads()).isEqualTo(2)

    // Today's file is checked again, but yesterday's is not downloaded twice.
    assertThat(importer.importLatest()).isNull()
    assertThat(downloads()).isEqualTo(3)

    assertThat(controller.chains().map { it.id })
      .containsExactly("billa", "fantastico", "kaufland", "lidl")
    val billa = controller.chains().first()
    assertThat(billa.priceDate).isEqualTo(LocalDate.of(2026, 12, 17))
    assertThat(billa.storeCount).isEqualTo(3)
    assertThat(billa.productCount).isEqualTo(2)
    assertThat(controller.categories().size).isEqualTo(101)
    assertThat(controller.categories()[26].name).isEqualTo("Колбаси пресни от 300 гр. до 1 кг")
    assertThat(controller.stores(listOf("Fantastico")).map { it.name })
      .containsExactly("Фантастико Дружба", "Фантастико Лозенец")
    assertThat(controller.stores(null).size).isEqualTo(8)

    val kremvirsh = product("РЕТРО КРЕНВИРШ 240Г")
    assertThat(kremvirsh.chain).isEqualTo("billa")
    assertThat(kremvirsh.category).isEqualTo("Колбаси пресни от 300 гр. до 1 кг")
    assertThat(kremvirsh.minPrice).isEqualTo(BigDecimal("3.59"))
    assertThat(kremvirsh.medianPrice).isEqualTo(BigDecimal("3.79"))
    assertThat(kremvirsh.maxPrice).isEqualTo(BigDecimal("3.99"))
    assertThat(kremvirsh.minPromoPrice).isEqualTo(BigDecimal("2.99"))
    assertThat(kremvirsh.bestPrice).isEqualTo(BigDecimal("2.99"))
    assertThat(kremvirsh.bestStore).isEqualTo("Билла 102 СОФИЯ ЛЮЛИН")
    assertThat(controller.product(kremvirsh.id).name).isEqualTo("РЕТРО КРЕНВИРШ 240Г")
    assertThat(controller.history(kremvirsh.id).map { it.minPromoPrice })
      .containsExactly(BigDecimal("2.99"))
  }

  @Test
  fun `filters, sorts and pages products`() {
    serve(today, KzpTestFiles.sample())
    importer().importLatest()

    fun names(page: KzpProductPage) = page.items.map { it.name }

    val all = query()
    assertThat(all.total).isEqualTo(5)
    assertThat(names(all))
      .containsExactly(
        "Aptamil;\" Мляко за бебета",
        "Бира Загорка 2 л",
        "Народен Салам 750 гр",
        "РЕТРО КРЕНВИРШ 240Г",
        "ХЛЯБ ДОБРУДЖА",
      )
    assertThat(names(query(sort = "price")).first()).isEqualTo("ХЛЯБ ДОБРУДЖА")
    assertThat(names(query(chain = listOf("KAUFLAND", "lidl"))))
      .containsExactly("Aptamil;\" Мляко за бебета", "Народен Салам 750 гр")
    assertThat(names(query(category = 74))).containsExactly("Бира Загорка 2 л")
    assertThat(names(query(q = "  салам "))).containsExactly("Народен Салам 750 гр")
    // LIKE wildcards in the text are matched literally
    assertThat(query(q = "%").total).isEqualTo(0)
    assertThat(names(query(promo = true)))
      .containsExactly("Бира Загорка 2 л", "РЕТРО КРЕНВИРШ 240Г")

    val second = query(page = 1, size = 2)
    assertThat(second.total).isEqualTo(5)
    assertThat(names(second)).containsExactly("Народен Салам 750 гр", "РЕТРО КРЕНВИРШ 240Г")
    // Out-of-range paging is clamped
    assertThat(query(page = -1, size = 1000).size).isEqualTo(KzpController.MAX_PAGE_SIZE)

    assertFailure { query(sort = "random") }.isInstanceOf(ResponseStatusException::class)
    assertFailure { controller.product(-1) }.isInstanceOf(ResponseStatusException::class)
    assertFailure { controller.history(-1) }.isInstanceOf(ResponseStatusException::class)
  }

  @Test
  fun `records history only when prices change and drops what chains stopped reporting`() {
    serve(LocalDate.of(2026, 12, 17), KzpTestFiles.sample())
    today = LocalDate.of(2026, 12, 17)
    importer().importLatest()

    // Next day: only the Billa promo changed.
    today = LocalDate.of(2026, 12, 18)
    serve(today, KzpTestFiles.sample(billaPromo = "2.49"))
    assertThat(importer().importLatest()).isEqualTo(today)

    val kremvirsh = product("РЕТРО КРЕНВИРШ 240Г")
    assertThat(controller.history(kremvirsh.id).map { it.date to it.minPromoPrice })
      .containsExactly(
        LocalDate.of(2026, 12, 17) to BigDecimal("2.99"),
        LocalDate.of(2026, 12, 18) to BigDecimal("2.49"),
      )
    assertThat(controller.history(product("ХЛЯБ ДОБРУДЖА").id).size).isEqualTo(1)

    // Six weeks later only Lidl reports: the others are gone, history beyond 90 days too.
    today = LocalDate.of(2027, 1, 29)
    serve(today, KzpTestFiles.zip(mapOf(KzpTestFiles.LIDL to KzpTestFiles.lidl)))
    importer().importLatest()

    assertThat(query().items.map { it.chain }).containsExactly("lidl")
    assertThat(controller.stores(listOf("billa"))).isEmpty()
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM kzp_product", Int::class.java))
      .isEqualTo(1)
  }

  @Test
  fun `ignores files without rows for the city and a disabled schedule`() {
    serve(today, KzpTestFiles.zip(mapOf(KzpTestFiles.METRO to KzpTestFiles.metroOutsideSofia)))
    serve(today.minusDays(1), "not a zip".toByteArray())

    importer(enabled = false).scheduledImport()
    assertThat(downloads()).isEqualTo(0)

    importer().scheduledImport()
    assertThat(repository.lastImportedDate()).isNull()
    assertThat(controller.chains()).isEmpty()
  }

  @Test
  fun `a failed download is logged and retried on the next check`() {
    val importer =
      KzpImporter(repository, true, "http://127.0.0.1:1/opendata/", "68134", 90) { today }

    assertThat(importer.importLatest()).isNull()
    importer.close()
    assertThat(repository.lastImportedDate()).isNull()
  }

  private fun product(name: String): KzpProductInfo =
    query(q = name).items.single().also { assertThat(it.priceDate).isNotNull() }

  private fun query(
    chain: List<String>? = null,
    category: Int? = null,
    q: String? = null,
    promo: Boolean = false,
    sort: String = "name",
    page: Int = 0,
    size: Int = 50,
  ) = controller.products(chain, category, q, promo, sort, page, size)
}
