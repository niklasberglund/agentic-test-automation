package com.agentictest.test

import com.agentictest.test.client.PlanClient
import com.agentictest.test.driver.AppiumUiDriver
import com.agentictest.test.md.MarkdownTestParser
import com.agentictest.test.md.ParsedTest
import com.agentictest.test.tools.ToolRegistry
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.streams.asSequence

/**
 * The single entry point authors reference: `class MyTests : AgenticMarkdownTests()`. Discovers
 * every `*.test.md` under the configured tests directory and emits one JUnit [DynamicTest] per file,
 * so CI gets native per-test reporting while authors touch only Markdown.
 *
 * Tests execute here — JUnit 5 + Appium on this machine. The backend's only run-time role is
 * serving the plan. It can *start* this process (`POST /api/launches` spawns the Gradle task, and
 * the launch id arrives as `AGENTIC_LAUNCH_ID`), but nothing about the run happens over there: the
 * Markdown, the tools, the driver and the assertions are all on this classpath, which is the point.
 *
 * Tag selection: JUnit dynamic tests cannot carry native `@Tag`s, so pass a comma-separated include
 * filter via `-Dagentic.tags=smoke` (or `AGENTIC_TAGS`) to run only matching files.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class AgenticMarkdownTests {

    private lateinit var config: AgenticConfig
    private lateinit var planClient: PlanClient
    private lateinit var tools: ToolRegistry
    private var driver: AppiumUiDriver? = null

    @BeforeAll
    fun setUp() {
        config = AgenticConfig.load()
        planClient = PlanClient(config.backendUrl)
        // Discovered once for the whole suite: the manifest is rendered into the planner's
        // cached prompt prefix, so it must be identical for every test in the run.
        tools = ToolRegistry.discover()
        if (!tools.isEmpty()) logger.info("Registered domain tools: {}", tools.refs.sorted().joinToString(", "))
        driver = AppiumUiDriver.connect(config.appiumUrl, config.appCapabilities)
    }

    @AfterAll
    fun tearDown() {
        driver?.let { AppiumUiDriver.quit(it) }
        if (::planClient.isInitialized) planClient.close()
    }

    @TestFactory
    fun agenticTests(): List<DynamicTest> {
        val includeTags = (System.getProperty("agentic.tags") ?: System.getenv("AGENTIC_TAGS"))
            ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

        return discover(config.testsDir)
            .map { MarkdownTestParser.parseFile(it) }
            .filter { includeTags.isEmpty() || it.tags.any { tag -> tag in includeTags } }
            .map { parsed: ParsedTest ->
                DynamicTest.dynamicTest(parsed.name) {
                    AgenticTestRunner(config, planClient, driver!!, tools).run(parsed)
                }
            }
    }

    private fun discover(testsDir: String): List<Path> {
        val root = Path.of(testsDir)
        if (!Files.isDirectory(root)) return emptyList()
        return Files.walk(root).use { stream ->
            stream.asSequence()
                .filter { Files.isRegularFile(it) && it.name.endsWith(".test.md") }
                .sortedBy { it.toString() }
                .toList()
        }
    }

    private companion object {
        private val logger = org.slf4j.LoggerFactory.getLogger(AgenticMarkdownTests::class.java)
    }
}
