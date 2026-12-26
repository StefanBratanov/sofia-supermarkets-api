package com.stefanbratanov.sofiasupermarketsapi.flows

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.stefanbratanov.sofiasupermarketsapi.getProduct
import com.stefanbratanov.sofiasupermarketsapi.interfaces.UrlProductsExtractor
import com.stefanbratanov.sofiasupermarketsapi.links.TMarketCatalog
import com.stefanbratanov.sofiasupermarketsapi.links.TMarketSublinksScraper
import com.stefanbratanov.sofiasupermarketsapi.model.ProductStore
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket
import com.stefanbratanov.sofiasupermarketsapi.repository.ProductStoreRepository
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.verify
import io.mockk.verifyAll
import java.io.IOException
import java.net.URI
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
internal class TMarketFlowTest {

  @MockK lateinit var tmarketSublinksScraper: TMarketSublinksScraper

  @MockK lateinit var urlProductsExtractor: UrlProductsExtractor

  @MockK lateinit var tMarketCatalog: TMarketCatalog

  @MockK lateinit var productStoreRepository: ProductStoreRepository

  @InjectMockKs lateinit var underTest: TMarketFlow

  @Test
  fun `runs flow for TMarket`() {
    val url1 = URI("http://stefan.com").toURL()
    val url2 = URI("http://aivaras.com").toURL()
    val url3 = URI("http://bogdan.com").toURL()

    every { tmarketSublinksScraper.getSublinks() } returns listOf(url1, url2, url3)

    val hello = getProduct("hello")
    val world = getProduct("world")
    val foo = getProduct("foo")
    val bar = getProduct("bar")

    every { urlProductsExtractor.extract(url1) } returns listOf(hello)
    every { urlProductsExtractor.extract(url2) } returns listOf(world)
    every { urlProductsExtractor.extract(url3) } returns listOf(foo, bar)

    every { productStoreRepository.saveIfProductsNotEmpty(any()) } returnsArgument 0

    underTest.runSafely()

    verifyAll {
      urlProductsExtractor.extract(url1)
      urlProductsExtractor.extract(url2)
      urlProductsExtractor.extract(url3)
    }

    val expectedToSave =
      ProductStore(supermarket = "T-Market", products = listOf(hello, world, foo, bar))
    verify {
      productStoreRepository.saveIfProductsNotEmpty(
        match {
          it.supermarket == expectedToSave.supermarket && it.products == expectedToSave.products
        }
      )
    }
  }

  @Test
  fun `keeps the other category pages when one is blocked`() {
    val ok = URI("https://tmarketonline.bg/category/bira").toURL()
    val blocked = URI("https://tmarketonline.bg/category/vino").toURL()
    every { tmarketSublinksScraper.getSublinks() } returns listOf(blocked, ok)
    every { urlProductsExtractor.extract(blocked) } throws IOException("cloudflare")
    every { urlProductsExtractor.extract(ok) } returns listOf(getProduct("beer"))
    every { productStoreRepository.saveIfProductsNotEmpty(any()) } returnsArgument 0

    underTest.runSafely()

    verify(exactly = 0) { tMarketCatalog.offerUrls() }
    verify {
      productStoreRepository.saveIfProductsNotEmpty(
        match { it.products.orEmpty().map { product -> product.name } == listOf("beer") }
      )
    }
  }

  @Test
  fun `stops the catalog when pages stay blocked`() {
    every { tmarketSublinksScraper.getSublinks() } throws RuntimeException("cloudflare")
    val urls = (1..8).map { URI("https://tmarketonline.bg/product/$it").toURL() }
    every { tMarketCatalog.offerUrls() } returns urls
    every { urlProductsExtractor.extract(any()) } throws IOException("blocked")
    every { productStoreRepository.saveIfProductsNotEmpty(any()) } returnsArgument 0

    underTest.runSafely()

    verify(exactly = 5) { urlProductsExtractor.extract(any()) }
    verify {
      productStoreRepository.saveIfProductsNotEmpty(
        match { it.supermarket == "T-Market" && it.products.isNullOrEmpty() }
      )
    }
  }

  @Test
  fun `gets correct supermarket name`() {
    assertThat(underTest.getSupermarket()).isEqualTo(Supermarket.TMARKET)
  }
}
