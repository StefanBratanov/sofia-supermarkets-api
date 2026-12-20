package com.stefanbratanov.sofiasupermarketsapi

import com.stefanbratanov.sofiasupermarketsapi.scheduled.ScheduledFlowsRunner
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant
import org.junit.jupiter.api.Test
import org.springframework.scheduling.TaskScheduler

internal class MainTest {

  @Test
  fun `runs the flows in the background after startup`() {
    val flowsRunner = mockk<ScheduledFlowsRunner>()
    val taskScheduler = mockk<TaskScheduler>()
    val task = slot<Runnable>()
    every { taskScheduler.schedule(capture(task), any<Instant>()) } returns mockk()
    justRun { flowsRunner.runFlows() }

    Main(flowsRunner, taskScheduler).run()

    verify(exactly = 0) { flowsRunner.runFlows() }
    task.captured.run()
    verify(exactly = 1) { flowsRunner.runFlows() }
  }
}
