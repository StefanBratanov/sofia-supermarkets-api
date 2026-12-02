package com.stefanbratanov.sofiasupermarketsapi.links

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.common.getHtmlDocument
import com.stefanbratanov.sofiasupermarketsapi.interfaces.SublinksScraper
import java.net.URL
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Log
@Component
class LidlSublinksScraper(@Value("\${lidl.base.url}") private val baseUrl: URL) : SublinksScraper {

  private val campaignPath = "/c/.+/a\\d+".toRegex()

  override fun getSublinks(): List<URL> {
    log.info("Scraping {} for sublinks", baseUrl)

    return getHtmlDocument(baseUrl)
      .select("[class*=AHeroStage__Body-Current] a[href]")
      .mapNotNull {
        val href = it.attr("href")
        if (!href.contains(campaignPath) || href.contains("/l/")) {
          null
        } else {
          baseUrl.toURI().resolve(href).toURL()
        }
      }
      .distinct()
  }
}
