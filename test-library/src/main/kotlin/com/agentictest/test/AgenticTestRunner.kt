package com.agentictest.test

import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import com.agentictest.model.RunStatus
import com.agentictest.test.client.PlanClient
import com.agentictest.test.driver.UiDriver
import com.agentictest.test.exec.Executor
import com.agentictest.test.exec.LocatorResolver
import com.agentictest.test.exec.StepExecutionException
import com.agentictest.test.md.ParsedTest
import org.opentest4j.AssertionFailedError
import org.slf4j.LoggerFactory

/**
 * Drives one Markdown test end-to-end: resolve the plan (cache or generate), execute it against the
 * device, and on failure heal + retry up to the configured bound. Every run is reported for locator
 * health. A heal-then-pass surfaces loudly as HEALED; exhausting heals fails the JUnit test.
 */
class AgenticTestRunner(
    private val config: AgenticConfig,
    private val planClient: PlanClient,
    private val driver: UiDriver,
) {
    fun run(test: ParsedTest) {
        var resolve = planClient.resolve(
            ResolveRequest(
                testKey = test.testKey,
                nlName = test.name,
                nlSteps = test.nlSteps(),
                appName = config.appName,
                appVersionLabel = config.appVersion,
            ),
        )
        driver.resetApp()

        var healAttempts = 0
        while (true) {
            val executor = Executor(driver, LocatorResolver(driver), resolve.resolvedElements)
            try {
                val results = executor.execute(resolve.plan)
                val status = if (healAttempts > 0) RunStatus.HEALED else RunStatus.PASSED
                planClient.reportRun(ReportRunRequest(resolve.planId, status, healAttempts, results))
                if (healAttempts > 0) {
                    logger.warn(
                        "Test '{}' HEALED after {} heal attempt(s) — the repository or locators likely need attention.",
                        test.name, healAttempts,
                    )
                }
                return
            } catch (e: StepExecutionException) {
                planClient.reportRun(ReportRunRequest(resolve.planId, RunStatus.FAILED, healAttempts, e.partialResults))
                if (healAttempts >= config.healAttempts) {
                    throw AssertionFailedError("step ${e.stepId} failed: ${e.message}")
                }
                healAttempts++
                logger.info("Test '{}' failed at step {}; healing (attempt {}).", test.name, e.stepId, healAttempts)
                resolve = planClient.heal(resolve.planId, e.message ?: "step ${e.stepId} failed")
                driver.resetApp()
            }
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(AgenticTestRunner::class.java)
    }
}
