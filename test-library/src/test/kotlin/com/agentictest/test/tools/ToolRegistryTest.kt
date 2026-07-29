package com.agentictest.test.tools

import com.agentictest.model.ToolParamDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** A minimal tool; [body] lets a test decide whether invoking it works. */
class StubTool(
    override val ref: String,
    override val description: String = "does a thing",
    override val parameters: List<ToolParam> = emptyList(),
    private val body: (Map<String, String>) -> String = { "ok" },
) : AgenticTool {
    var calls = 0
        private set

    override fun invoke(args: Map<String, String>): ToolResult {
        calls++
        return ToolResult(body(args))
    }
}

class ToolRegistryTest {

    @Test
    fun `the manifest carries ref, description and parameters, sorted by ref`() {
        val registry = ToolRegistry(
            listOf(
                StubTool("mower.start", "start mowing", listOf(ToolParam("zone", "which zone", example = "front"))),
                StubTool("mower.dock", "send it home"),
            ),
        )

        val manifest = registry.manifest()
        // Sorted, because this is rendered into the planner's cached prompt prefix and
        // ServiceLoader order is a function of classpath order, which nobody controls.
        assertEquals(listOf("mower.dock", "mower.start"), manifest.map { it.ref })
        assertEquals("send it home", manifest[0].description)
        assertEquals(
            listOf(ToolParamDto("zone", "which zone", required = true, example = "front")),
            manifest[1].parameters,
        )
    }

    @Test
    fun `find returns the very instance the manifest described`() {
        val dock = StubTool("mower.dock")
        val registry = ToolRegistry(listOf(dock))
        assertSame(dock, registry.find("mower.dock"))
        assertNull(registry.find("mower.fly"))
    }

    /**
     * Two tools claiming one ref would make the plan's meaning depend on classpath order —
     * nondeterminism arriving through the back door, which is the one thing this whole design
     * exists to prevent. It fails at construction, before any plan can be grounded on it.
     */
    @Test
    fun `a duplicate ref fails at construction`() {
        val error = assertThrows<IllegalArgumentException> {
            ToolRegistry(listOf(StubTool("mower.dock"), StubTool("mower.dock", "something else")))
        }
        assertTrue(error.message!!.contains("both claim the ref 'mower.dock'"), error.message)
    }

    @Test
    fun `a malformed ref fails at construction`() {
        listOf("dock", "Mower.Dock", "mower.dock.now", "mower dock").forEach { bad ->
            val error = assertThrows<IllegalArgumentException>("'$bad' should be rejected") {
                ToolRegistry(listOf(StubTool(bad)))
            }
            assertTrue(error.message!!.contains("not a valid ref"), error.message)
        }
    }

    @Test
    fun `a tool with no description fails at construction`() {
        val error = assertThrows<IllegalArgumentException> {
            ToolRegistry(listOf(StubTool("mower.dock", description = "  ")))
        }
        assertTrue(error.message!!.contains("nothing to ground on"), error.message)
    }

    @Test
    fun `a repeated parameter name fails at construction`() {
        val error = assertThrows<IllegalArgumentException> {
            ToolRegistry(
                listOf(
                    StubTool(
                        "mower.start",
                        parameters = listOf(ToolParam("zone", "a"), ToolParam("zone", "b")),
                    ),
                ),
            )
        }
        assertTrue(error.message!!.contains("same parameter name twice"), error.message)
    }

    /** Discovery over a real service file, so the wiring authors depend on is actually exercised. */
    @Test
    fun `discover reads META-INF services from the classpath`() {
        val registry = ToolRegistry.discover(javaClass.classLoader)
        assertEquals(setOf("fixture.echo"), registry.refs)
        assertEquals("echoes its message back", registry.manifest().single().description)
    }

    @Test
    fun `an empty registry is empty`() {
        assertTrue(ToolRegistry.EMPTY.isEmpty())
        assertEquals(emptyList<Any>(), ToolRegistry.EMPTY.manifest())
    }
}
