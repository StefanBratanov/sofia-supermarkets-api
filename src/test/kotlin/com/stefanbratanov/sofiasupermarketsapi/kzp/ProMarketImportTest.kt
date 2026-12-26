package com.stefanbratanov.sofiasupermarketsapi.kzp

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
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

/** Reads ProMarket's daily prices page and CSV from a local server into H2. */
internal class ProMarketImportTest {

  private val server = TestHttpServer()
  private val dataSource =
    JdbcDataSource().apply { setURL("jdbc:h2:mem:pm-${UUID.randomUUID()};DB_CLOSE_DELAY=-1") }
  private val jdbc = JdbcTemplate(dataSource)
  private val repository = KzpRepository(jdbc, DataSourceTransactionManager(dataSource))
  private val controller = KzpController(repository)

  init {
    ResourceDatabasePopulator(ClassPathResource("schema.sql")).execute(dataSource)
  }

  @AfterEach
  fun tearDown() {
    jdbc.execute("SHUTDOWN")
    server.close()
  }

  private fun importer(enabled: Boolean = true) =
    ProMarketImporter(repository, enabled, server.url(PRICES_PAGE).toString(), "68134")

  private fun page(fileName: String?) {
    val link =
      fileName?.let { """<a href="/wp-content/uploads/2026/12/$it">Свалете цените в CSV</a>""" }
    // The server compares the decoded path
    server.page(
      "/дневни-цени/",
      """<html><body><h2>Дневни цени</h2><a href="/brochure/">брошура</a>${link.orEmpty()}</body></html>""",
    )
  }

  private fun file(fileName: String, csv: String, status: Int = 200) {
    server.page("/wp-content/uploads/2026/12/$fileName", csv, status, "text/csv")
  }

  private fun downloads() = server.requests.count { it.path.endsWith(".csv") }

  private val header =
    """"Населено място","Търговски обект ","Наименование на продукта","Код на продукта","Категория","Цена в €","Цена в промоция в €","Срок на промоцията","Отстъпка %""""

  private val csv =
    listOf(
        header,
        """68134,"Промаркет ООД-ВОЛОВ","Прясно мляко Верея 3% 1л.",1469,6,"1,75","1,45","06.1.2027","-17%"""",
        """68134,"Промаркет ООД-МЛАДОСТ 2","Прясно мляко Верея 3% 1л.",1469,6,"1,79","","",""""",
        """68134,"Промаркет ООД-ВОЛОВ","Хляб Добруджа 650гр",2118,2,"1,27","","",""""",
        """68134,"Промаркет ООД-РАКОВСКА","Хляб Добруджа 650гр",2118,2,"1,27","","",""""",
        // Another town is left out
        """10135,"Промаркет ООД-ВАРНА","Хляб Добруджа 650гр",2118,2,"0,99","","",""""",
      )
      .joinToString("\r\n")

  @Test
  fun `imports the linked file once and keeps the КЗП import log`() {
    page("ceni-2026-12-25.csv")
    file("ceni-2026-12-25.csv", csv)

    assertThat(importer().importLatest()).isEqualTo(LocalDate.of(2026, 12, 25))
    assertThat(importer().importLatest()).isNull()
    assertThat(downloads()).isEqualTo(1)

    val promarket = controller.chains().single()
    assertThat(promarket.id to promarket.name).isEqualTo("promarket" to "ProMarket")
    assertThat(promarket.priceDate).isEqualTo(LocalDate.of(2026, 12, 25))
    assertThat(promarket.storeCount).isEqualTo(3)
    assertThat(promarket.productCount).isEqualTo(2)
    // The next КЗП file is still looked for
    assertThat(repository.lastImportedDate()).isNull()

    val milk = controller.products(listOf("promarket"), null, "мляко", true, "name", 0, 50)
    assertThat(milk.items.map { it.name }).containsExactly("Прясно мляко Верея 3% 1л.")
    val item = milk.items.single()
    assertThat(item.minPromoPrice).isEqualTo(BigDecimal("1.45"))
    assertThat(item.bestStore).isEqualTo("Промаркет ООД-ВОЛОВ")
    assertThat(item.category).isEqualTo(controller.categories()[5].name)
    assertThat(controller.stores(listOf("promarket")).size).isEqualTo(3)

    // The next day's file replaces the prices
    page("ceni-2026-12-26.csv")
    file("ceni-2026-12-26.csv", csv.replace("\"1,27\"", "\"1,19\""))
    assertThat(importer().importLatest()).isEqualTo(LocalDate.of(2026, 12, 26))
    val bread = controller.products(listOf("promarket"), 2, null, false, "price", 0, 50)
    assertThat(bread.items.single().minPrice).isEqualTo(BigDecimal("1.19"))
  }

  @Test
  fun `skips pages and files it cannot use`() {
    page(null)
    assertThat(importer().importLatest()).isNull()

    page("ceni-2026-12-25.csv")
    file("ceni-2026-12-25.csv", "Not found", status = 404)
    assertThat(importer().importLatest()).isNull()

    file(
      "ceni-2026-12-25.csv",
      header + "\r\n" + """10135,"Промаркет ООД-ВАРНА","Хляб",2118,2,"0,99","","",""""",
    )
    assertThat(importer().importLatest()).isNull()
    assertThat(controller.chains()).isEqualTo(emptyList())

    // A disabled import does nothing, and an unreachable page is logged
    importer(enabled = false).scheduledImport()
    assertThat(downloads()).isEqualTo(2)
    assertThat(
        ProMarketImporter(repository, true, "http://127.0.0.1:1/prices/", "68134").importLatest()
      )
      .isNull()
  }

  @Test
  fun `a second import waits for the first`() {
    val importer = importer()
    page("ceni-2026-12-25.csv")
    server.route("/wp-content/uploads/2026/12/ceni-2026-12-25.csv") {
      assertThat(importer.importLatest()).isNull()
      TestHttpServer.Response(csv, contentType = "text/csv")
    }

    importer.scheduledImport()

    assertThat(repository.chainPriceDate("promarket")).isEqualTo(LocalDate.of(2026, 12, 25))
  }

  companion object {
    // "/дневни-цени/", as configured
    private const val PRICES_PAGE =
      "/%D0%B4%D0%BD%D0%B5%D0%B2%D0%BD%D0%B8-%D1%86%D0%B5%D0%BD%D0%B8/"
  }
}
