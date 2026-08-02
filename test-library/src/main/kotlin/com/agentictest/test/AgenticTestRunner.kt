package com.agentictest.test

import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import com.agentictest.model.RunStatus
import com.agentictest.model.StepResultReport
import com.agentictest.test.client.PlanClient
import com.agentictest.test.driver.UiDriver
import com.agentictest.test.exec.Executor
import com.agentictest.test.exec.LocatorResolver
import com.agentictest.test.exec.StepExecutionException
import com.agentictest.test.md.ParsedTest
import com.agentictest.test.tools.ToolRegistry
import org.opentest4j.AssertionFailedError
import org.slf4j.LoggerFactory

/**
 * Drives one Markdown test end-to-end: resolve the plan, execute it against the device, report the
 * run for locator health. Exactly one attempt.
 *
 * There is deliberately no retry and no re-plan. A plan is a reviewed mapping from English to
 * repository elements; if it fails, either the app regressed or the mapping is wrong, and both are
 * for a human to resolve. Re-planning mid-test used to hide the second case behind a pass, and
 * because a re-plan also re-ran the whole test from a reset app, it hid flakes behind one too.
 */
class AgenticTestRunner(
    private val config: AgenticConfig,
    private val planClient: PlanClient,
    private val driver: UiDriver,
    private val tools: ToolRegistry = ToolRegistry.EMPTY,
) {
    fun run(test: ParsedTest) {
        val resolve = planClient.resolve(
            ResolveRequest(
                testKey = test.testKey,
                nlName = test.name,
                nlSteps = test.nlSteps(),
                appName = config.appName,
                appVersionLabel = config.appVersion,
                // Sent every time rather than registered once: the manifest describes code on
                // this classpath, so the process about to execute the plan is the only thing that
                // can state it without drifting from what will actually run.
                tools = tools.manifest(),
            ),
        )
        if (!resolve.fromCache) {
            logger.info(
                "Test '{}' had no stored plan — generated plan {}. Review it before trusting the result.",
                test.name, resolve.planId,
            )
        }
        driver.resetApp()

        val executor = Executor(driver, LocatorResolver(driver), resolve.resolvedElements, tools)
        try {
            val results = executor.execute(resolve.plan)
            planClient.reportRun(
                ReportRunRequest(resolve.planId, RunStatus.PASSED, results, config.launchId),
            )
        } catch (e: StepExecutionException) {
            planClient.reportRun(
                ReportRunRequest(
                    resolve.planId,
                    RunStatus.FAILED,
                    withFailureCapture(e.partialResults, e.stepId),
                    config.launchId,
                ),
            )
            throw AssertionFailedError(
                "step ${e.stepId} failed: ${e.message}\n" +
                    "plan ${resolve.planId} — if the mapping is wrong rather than the app, fix the " +
                    "Markdown or the repository; DELETE /api/plans/${resolve.planId} forces a re-plan " +
                    "without changing either.",
            )
        }
    }

    /**
     * Attach the screen as it actually was to the step that failed.
     *
     * Captured here rather than in `Executor` because this is the last moment the app is still
     * sitting on the failing screen — `resetApp` between tests would wipe it. Every part of this
     * is best-effort: a driver that cannot be read, or a backend that will not take the blob,
     * leaves the hashes null and the run reports exactly as it would have before. The real
     * failure is the thing being reported; the diagnostic must never displace it.
     */
    private fun withFailureCapture(results: List<StepResultReport>, failedStepId: String): List<StepResultReport> {
        val screenshot = driver.screenshot()?.let { planClient.uploadBlob(it) }
        val pageSource = driver.pageSource()?.let { planClient.uploadBlob(it.toByteArray()) }
        if (screenshot == null && pageSource == null) {
            logger.warn("Could not capture a failure screenshot or page source for step {}.", failedStepId)
            return results
        }
        return results.map {
            if (it.stepId == failedStepId) {
                it.copy(failureScreenshotBlob = screenshot, failurePageSourceBlob = pageSource)
            } else {
                it
            }
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(AgenticTestRunner::class.java)
    }
}
