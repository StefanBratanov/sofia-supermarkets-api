package com.stefanbratanov.sofiasupermarketsapi.scheduled

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import com.ninjasquad.springmockk.MockkBean
import com.stefanbratanov.sofiasupermarketsapi.flows.BillaFlow
import com.stefanbratanov.sofiasupermarketsapi.flows.FantasticoFlow
import com.stefanbratanov.sofiasupermarketsapi.flows.FlowsConfig
import com.stefanbratanov.sofiasupermarketsapi.flows.KauflandFlow
import com.stefanbratanov.sofiasupermarketsapi.flows.LidlFlow
import com.stefanbratanov.sofiasupermarketsapi.flows.TMarketFlow
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket
import com.stefanbratanov.sofiasupermarketsapi.offers.OfferUpdater
import io.mockk.every
import io.mockk.justRun
import io.mockk.verify
import io.mockk.verifyAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.junit.jupiter.SpringExtension

@ExtendWith(SpringExtension::class)
@ContextConfiguration(classes = [FlowsConfig::class, ScheduledFlowsRunner::class])
internal class ScheduledFlowsRunnerTest {

  @MockkBean lateinit var billaFlow: BillaFlow

  @MockkBean lateinit var kauflandFlow: KauflandFlow

  @MockkBean lateinit var lidlFlow: LidlFlow

  @MockkBean lateinit var fantasticoFlow: FantasticoFlow

  @MockkBean lateinit var tMarketFlow: TMarketFlow

  @MockkBean lateinit var offerUpdater: OfferUpdater

  @Autowired lateinit var underTest: ScheduledFlowsRunner

  @Test
  fun `test running flows`() {
    justRun { billaFlow.runSafely() }
    justRun { kauflandFlow.runSafely() }
    justRun { lidlFlow.runSafely() }
    justRun { fantasticoFlow.runSafely() }
    justRun { tMarketFlow.runSafely() }
    justRun { offerUpdater.update(any()) }

    underTest.runFlows()

    verifyAll {
      billaFlow.runSafely()
      kauflandFlow.runSafely()
      lidlFlow.runSafely()
      fantasticoFlow.runSafely()
      tMarketFlow.runSafely()
      Supermarket.entries.forEach { offerUpdater.update(it) }
    }
    assertThat(underTest.isRunning()).isFalse()
  }

  @Test
  fun `a second run waits for the first and a failing one still ends`() {
    every { billaFlow.runSafely() } answers
      {
        underTest.runFlows()
        throw IllegalStateException("boom")
      }

    assertFailure { underTest.runFlows() }.isInstanceOf(IllegalStateException::class)

    assertThat(underTest.isRunning()).isFalse()
    verify(exactly = 1) { billaFlow.runSafely() }
  }
}
