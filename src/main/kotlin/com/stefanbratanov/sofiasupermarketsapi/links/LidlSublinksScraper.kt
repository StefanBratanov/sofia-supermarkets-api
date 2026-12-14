package com.stefanbratanov.sofiasupermarketsapi.links

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import com.stefanbratanov.sofiasupermarketsapi.interfaces.SublinksScraper
import java.net.URI
import java.net.URL
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Log
@Component
class LidlSublinksScraper(@Value("\${lidl.base.url}") private val baseUrl: URL) : SublinksScraper {

  private val campaignPath = "/c/.+/[as]\\d+".toRegex()
  private val categoryIdRegex = "category\\.id=(\\d+)".toRegex()
  private val hubIdRegex = "/s(\\d+)".toRegex()

  override fun getSublinks(): List<URL> {
    log.info("Scraping {} for sublinks", baseUrl)

    val home = getHtmlDocument(baseUrl)
    val heroLinks =
      home.select("[class*=AHeroStage__Body-Current] a[href]").mapNotNull { link ->
        resolveCampaign(link.attr("href"))
      }

    val foodHubs =
      home.select("a[href]").mapNotNull { link ->
        val href = link.attr("href")
        if (href.contains("khrani") && href.contains(hubIdRegex)) {
          resolveCampaign(href)
        } else {
          null
        }
      }

    val hubs =
      (foodHubs + listOf(baseUrl.toURI().resolve("/c/khrani-i-napitki/s10068374").toURL()))
        .distinct()
    val categoryLinks = hubs.flatMap { expandFoodCategories(it) }
    val campaignLinks = heroLinks.filter { it.path.contains("/a") }

    return (campaignLinks + categoryLinks).distinct()
  }

  private fun resolveCampaign(href: String): URL? {
    val path = href.substringBefore("?")
    if (!path.contains(campaignPath) || href.contains("/l/")) {
      return null
    }
    return baseUrl.toURI().resolve(href).toURL()
  }

  private fun expandFoodCategories(hub: URL): List<URL> {
    return try {
      val html =
        getHtmlDocument(hub)
          .html()
          .replace("\\u0026", "&")
          .replace("\\u003D", "=")
          .replace("&amp;", "&")
      val hubId = hubIdRegex.find(hub.path)?.groupValues?.get(1)
      val foundIds =
        categoryIdRegex
          .findAll(html)
          .map { it.groupValues[1] }
          .distinct()
          .toList()
          .filter { it != hubId }
      val categoryIds = foundIds.ifEmpty { listOfNotNull(hubId) }
      categoryIds.map { categoryId ->
        URI(
            "${hub.protocol}://${hub.authority}${hub.path}?sort=storeStartDate&category.id=$categoryId"
          )
          .toURL()
      }
    } catch (ex: Exception) {
      log.warn("Could not expand Lidl categories from {}", hub, ex)
      listOf(hub)
    }
  }
}
