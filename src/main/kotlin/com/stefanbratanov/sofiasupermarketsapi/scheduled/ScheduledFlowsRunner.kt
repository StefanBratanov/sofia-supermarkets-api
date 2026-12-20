package com.stefanbratanov.sofiasupermarketsapi.scheduled

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.interfaces.SupermarketFlow
import com.stefanbratanov.sofiasupermarketsapi.model.Supermarket
import com.stefanbratanov.sofiasupermarketsapi.offers.OfferUpdater
import java.util.concurrent.atomic.AtomicBoolean
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Log
@Component
class ScheduledFlowsRunner(
  val flows: Map<Supermarket, SupermarketFlow>,
  val offerUpdater: OfferUpdater,
) {

  private val isRunning = AtomicBoolean(false)

  @Scheduled(cron = "\${flows.runner.cron}")
  fun runFlows() {
    if (!isRunning.compareAndSet(false, true)) {
      log.warn("Already running. Skipping this execution.")
      return
    }
    try {
      log.info("Scheduled to run flows for {}", flows.keys)
      flows.forEach { (supermarket, flow) ->
        flow.runSafely()
        offerUpdater.update(supermarket)
      }
    } finally {
      isRunning.set(false)
    }
  }

  fun isRunning(): Boolean {
    return isRunning.get()
  }
}
