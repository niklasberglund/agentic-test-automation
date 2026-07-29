package com.agentictest.test

import com.agentictest.model.Action
import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorDto
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.PLAN_SCHEMA_VERSION
import com.agentictest.model.Plan
import com.agentictest.model.PlanStep
import com.agentictest.model.ResolveResponse
import com.agentictest.model.ResolvedElement
import com.agentictest.test.client.PlanClient
import com.agentictest.test.md.ParsedTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.opentest4j.AssertionFailedError

/**
 * The runner's reporting contract, driven through a scripted HTTP engine — no backend, no device.
 * What matters here is what gets reported, since after heal removal the report is the only record
 * a failing test leaves behind.
 */
class AgenticTestRunnerTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    private val plan = Plan(
        PLAN_SCHEMA_VERSION, "t", "av",
        listOf(
            PlanStep("s1", "tap login", Action.TAP, targetElementRef = "login.login_button"),
            PlanStep("s2", "tap again", Action.TAP, targetElementRef = "login.login_button"),
        ),
    )

    private val resolved = listOf(
        ResolvedElement(
            ref = "login.login_button",
            kind = ElementKind.BUTTON,
            locators = listOf(LocatorDto("loc-btn", LocatorStrategy.RESOURCE_ID, "btn", 0)),
        ),
    )

    private val test = ParsedTest("t", "a test", listOf("tap login", "tap again"), emptyList(), emptyList(), "t.test.md")

    /** Captures every request body so a test can assert on what was reported. */
    private class Recorder {
        val paths = mutableListOf<String>()
        val bodies = mutableListOf<String>()
    }

    private fun runnerWith(
        recorder: Recorder,
        driver: FakeUiDriver,
        tools: com.agentictest.test.tools.ToolRegistry = com.agentictest.test.tools.ToolRegistry.EMPTY,
    ): AgenticTestRunner {
        val engine = MockEngine { request ->
            recorder.paths += request.url.encodedPath
            recorder.bodies += String((request.body as io.ktor.http.content.OutgoingContent.ByteArrayContent).bytes())
            val body = when (request.url.encodedPath) {
                "/api/plans/resolve" -> json.encodeToString(
                    ResolveResponse.serializer(),
                    ResolveResponse("plan_1", fromCache = true, plan = plan, resolvedElements = resolved),
                )
                "/api/blobs" -> """{"hash":"blob_${recorder.paths.count { it == "/api/blobs" }}"}"""
                else -> "{}"
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = PlanClient("http://backend", HttpClient(engine), json)
        val config = AgenticConfig("http://backend", "app", "1.0", "http://appium", "tests", emptyMap())
        return AgenticTestRunner(config, client, driver, tools)
    }

    private fun reportedBody(recorder: Recorder): String =
        recorder.bodies[recorder.paths.indexOf("/api/execution-runs")]

    @Test
    fun `a passing run reports PASSED and captures nothing`() {
        val recorder = Recorder()
        val driver = FakeUiDriver()
        runnerWith(recorder, driver).run(test)

        val body = reportedBody(recorder)
        assertTrue(body.contains("\"status\":\"PASSED\""), body)
        assertTrue(recorder.paths.none { it == "/api/blobs" }, "a passing run must not upload artifacts")
    }

    /**
     * The whole point of failure capture: the screen as it actually was, attached to the step
     * that failed and to no other. The repository can show what the plan *expected*; only this
     * shows what was really there.
     */
    @Test
    fun `a failing run attaches the captured screen to the failing step only`() {
        val recorder = Recorder()
        val driver = FakeUiDriver()
        driver.missing += "btn" // s1 cannot resolve

        assertThrows<AssertionFailedError> { runnerWith(recorder, driver).run(test) }

        assertEquals(2, recorder.paths.count { it == "/api/blobs" }, "screenshot + page source")
        val body = reportedBody(recorder)
        assertTrue(body.contains("\"status\":\"FAILED\""), body)
        assertTrue(body.contains("failureScreenshotBlob"), body)
        assertTrue(body.contains("failurePageSourceBlob"), body)

        // s1 is the only step that ran, and the only one carrying artifacts.
        val steps = stepResults(body)
        assertEquals(1, steps.size)
        assertNotNull(steps[0].blob("failureScreenshotBlob"))
    }

    /**
     * A device that has stopped answering is the *likeliest* moment for capture to fail, and it
     * must not convert a real test failure into a capture failure.
     */
    @Test
    fun `a device that cannot be read still reports the failure`() {
        val recorder = Recorder()
        val driver = FakeUiDriver()
        driver.missing += "btn"
        driver.screenshotBytes = null
        driver.pageSourceXml = null

        assertThrows<AssertionFailedError> { runnerWith(recorder, driver).run(test) }

        assertTrue(recorder.paths.none { it == "/api/blobs" }, "nothing to upload")
        val body = reportedBody(recorder)
        assertTrue(body.contains("\"status\":\"FAILED\""), body)
        assertNull(stepResults(body)[0].blob("failureScreenshotBlob"))
    }

    /**
     * The manifest rides on the resolve request rather than being registered out of band. That is
     * what makes it impossible for the planner to ground against a tool set that differs from the
     * one about to execute — there is only one manifest, and the executing process produces it.
     */
    @Test
    fun `the resolve request carries the tool manifest`() {
        val recorder = Recorder()
        val registry = com.agentictest.test.tools.ToolRegistry(
            listOf(com.agentictest.test.tools.StubTool("mower.dock", "send it home")),
        )
        runnerWith(recorder, FakeUiDriver(), registry).run(test)

        val resolveBody = recorder.bodies[recorder.paths.indexOf("/api/plans/resolve")]
        assertTrue(resolveBody.contains("\"ref\":\"mower.dock\""), resolveBody)
        assertTrue(resolveBody.contains("send it home"), resolveBody)
    }

    /** A suite with no tools sends the payload it always sent — no empty `tools` array. */
    @Test
    fun `a suite with no tools sends no manifest`() {
        val recorder = Recorder()
        runnerWith(recorder, FakeUiDriver()).run(test)

        val resolveBody = recorder.bodies[recorder.paths.indexOf("/api/plans/resolve")]
        assertTrue(!resolveBody.contains("tools"), resolveBody)
    }

    private fun stepResults(body: String): JsonArray =
        json.parseToJsonElement(body).jsonObject.getValue("stepResults").jsonArray

    /** Null both when the field is absent (encodeDefaults = false omits it) and when it is JSON null. */
    private fun kotlinx.serialization.json.JsonElement.blob(name: String): String? =
        jsonObject[name]?.let { if (it is JsonNull) null else (it as JsonPrimitive).content }
}
