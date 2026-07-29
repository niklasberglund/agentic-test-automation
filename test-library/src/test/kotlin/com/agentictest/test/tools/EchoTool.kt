package com.agentictest.test.tools

/**
 * Fixture for `ToolRegistryTest.discover reads META-INF services from the classpath`. Registered
 * in `src/test/resources/META-INF/services/com.agentictest.test.tools.AgenticTool` — the same one
 * line a real suite writes, which is the part worth testing for real rather than faking.
 */
class EchoTool : AgenticTool {
    override val ref = "fixture.echo"
    override val description = "echoes its message back"
    override val parameters = listOf(ToolParam("message", "what to echo"))

    override fun invoke(args: Map<String, String>) = ToolResult(args.getValue("message"))
}
