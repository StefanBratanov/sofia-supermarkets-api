package com.stefanbratanov.sofiasupermarketsapi

import com.stefanbratanov.sofiasupermarketsapi.common.Log
import com.stefanbratanov.sofiasupermarketsapi.common.Log.Companion.log
import com.stefanbratanov.sofiasupermarketsapi.scheduled.ScheduledFlowsRunner
import java.time.Instant
import org.springframework.boot.CommandLineRunner
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.cache.annotation.EnableCaching
import org.springframework.context.annotation.Configuration
import org.springframework.data.map.repository.config.EnableMapRepositories
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.stereotype.Component

@SpringBootApplication
@EnableMapRepositories
@EnableScheduling
class SofiaSupermarketsApiApplication

@Configuration @EnableCaching class CachingConfig

fun main(args: Array<String>) {
  runApplication<SofiaSupermarketsApiApplication>(*args)
}

@Log
@Component
class Main(val scheduledFlowsRunner: ScheduledFlowsRunner, val taskScheduler: TaskScheduler) :
  CommandLineRunner {

  override fun run(vararg args: String) {
    // The offers from before a restart are in the database, so the app is ready right away and
    // the first run of the flows happens in the background, on the scheduler's thread.
    log.info("Scheduling the first run of the flows")
    taskScheduler.schedule({ scheduledFlowsRunner.runFlows() }, Instant.now())
  }
}
