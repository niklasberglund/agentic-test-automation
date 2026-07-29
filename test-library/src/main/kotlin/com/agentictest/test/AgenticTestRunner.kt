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
) {
    fun run(test: ParsedTest) {
        val resolve = planClient.resolve(
            ResolveRequest(
                testKey = test.testKey,
                nlName = test.name,
                nlSteps = test.nlSteps(),
                appName = config.appName,
                appVersionLabel = config.appVersion,
            ),
        )
        if (!resolve.fromCache) {
            logger.info(
                "Test '{}' had no stored plan — generated plan {}. Review it before trusting the result.",
                test.name, resolve.planId,
            )
        }
        driver.resetApp()

        val executor = Executor(driver, LocatorResolver(driver), resolve.resolvedElements)
        try {
            val results = executor.execute(resolve.plan)
            planClient.reportRun(ReportRunRequest(resolve.planId, RunStatus.PASSED, results))
        } catch (e: StepExecutionException) {
            planClient.reportRun(ReportRunRequest(resolve.planId, RunStatus.FAILED, e.partialResults))
            throw AssertionFailedError(
                "step ${e.stepId} failed: ${e.message}\n" +
                    "plan ${resolve.planId} — if the mapping is wrong, fix the Markdown or the " +
                    "repository, then DELETE /api/plans/${resolve.planId} to re-plan.",
            )
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(AgenticTestRunner::class.java)
    }
}
