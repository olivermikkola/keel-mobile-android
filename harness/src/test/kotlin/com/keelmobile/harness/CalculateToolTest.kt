package com.keelmobile.harness

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CalculateToolTest {
    @Test
    fun arithmeticPrecedenceFunctionsAndNaturalPercentages() {
        assertEquals(14.0, CalculateTool.evaluate("2 + 3 * 4"), 1e-12)
        assertEquals(20.0, CalculateTool.evaluate("(2 + 3) * 4"), 1e-12)
        assertEquals(512.0, CalculateTool.evaluate("2 ^ 3 ^ 2"), 1e-12)
        assertEquals(7.0, CalculateTool.evaluate("-5 + 12"), 1e-12)
        assertEquals(36.0, CalculateTool.evaluate("15% of 240"), 1e-12)
        assertEquals(125.5, CalculateTool.evaluate("100 + 25.5%"), 1e-12)
        assertEquals(64.0, CalculateTool.evaluate("80 - 20%"), 1e-12)
        assertEquals(165.536, CalculateTool.evaluate("147.80 + 12%"), 1e-12)
        assertEquals(2000.0, CalculateTool.evaluate("1,250 + 750"), 1e-12)
        assertEquals(20.0, CalculateTool.evaluate("sqrt(144) + abs(-8)"), 1e-12)
        assertEquals(14.0, CalculateTool.evaluate("2(3 + 4)"), 1e-12)
        assertEquals(0.3, CalculateTool.evaluate("0.1 + 0.2"), 1e-12)
        assertEquals("0.1 + 0.2 = 0.3", CalculateTool.execute(mapOf("expression" to "0.1 + 0.2")))
    }

    @Test
    fun unitConversionsAcrossDimensions() {
        assertEquals("20 °C = 68 °F", CalculateTool.execute(mapOf("value" to "20", "from" to "C", "to" to "F")))
        assertEquals("32 °F = 0 °C", CalculateTool.execute(mapOf("value" to "32", "from" to "fahrenheit", "to" to "celsius")))
        assertEquals("0 °C = 273.15 K", CalculateTool.execute(mapOf("value" to "0", "from" to "C", "to" to "K")))
        assertEquals("5 km = 5000 m", CalculateTool.execute(mapOf("value" to "5", "from" to "km", "to" to "m")))
        assertEquals("10 kg = 10000 g", CalculateTool.execute(mapOf("value" to "10", "from" to "kg", "to" to "g")))
        assertEquals("2 h = 120 min", CalculateTool.execute(mapOf("value" to "2", "from" to "h", "to" to "min")))
        assertEquals("1 GiB = 1024 MiB", CalculateTool.execute(mapOf("value" to "1", "from" to "GiB", "to" to "MiB")))
        assertEquals("150 cm = 1.5 m", CalculateTool.execute(mapOf("expression" to "100 + 50", "from" to "cm", "to" to "m")))
    }

    @Test
    fun rejectsInvalidExpressionsDivisionByZeroAndIncompatibleUnits() {
        assertFailsWith<CalculateTool.Problem.DivisionByZero> { CalculateTool.evaluate("1 / 0") }
        assertFailsWith<CalculateTool.Problem.MathDomain> { CalculateTool.evaluate("sqrt(-1)") }
        assertFailsWith<CalculateTool.Problem.Syntax> {
            CalculateTool.evaluate("(".repeat(40) + "1" + ")".repeat(40))
        }
        val incompat = assertFailsWith<CalculateTool.Problem.IncompatibleUnits> {
            CalculateTool.execute(mapOf("value" to "10", "from" to "km", "to" to "kg"))
        }
        assertEquals("km", incompat.from)
        assertEquals("kg", incompat.to)
        val unknown = assertFailsWith<CalculateTool.Problem.UnknownUnit> {
            CalculateTool.execute(mapOf("value" to "10", "from" to "furlongs", "to" to "m"))
        }
        assertEquals("furlongs", unknown.unit)
        assertFailsWith<CalculateTool.Problem.BadArguments> {
            CalculateTool.execute(mapOf("foo" to "bar"))
        }
    }

    @Test
    fun schemaChatModeMentionAndToolParsing() {
        val obj = Json.parseToJsonElement(CalculateTool.tool).jsonObject
        val fn = obj["function"]!!.jsonObject
        assertEquals(CalculateTool.NAME, fn["name"]!!.jsonPrimitive.content)
        assertTrue(ChatMode.CHAT.offers(CalculateTool.NAME))
        assertTrue(ChatMode.WORK.offers(CalculateTool.NAME))
        assertTrue(CalculateTool.isMentioned("Convert 25 celsius to fahrenheit"))
        assertTrue(CalculateTool.isMentioned("What is 18 * 24?"))
        assertFalse(CalculateTool.isMentioned("Rewrite this email to be friendlier."))
        assertTrue(AgentPrompt.local(mode = ChatMode.CHAT).contains("\"name\":\"calculate\""))

        val parsed = assertNotNull(
            DirectorCall.parse(
                """<tool_call><function=calculate><parameter=expression>100 + 25.5%</parameter></function></tool_call>"""
            )
        )
        assertEquals("calculate", parsed.name)
        assertEquals("100 + 25.5%", parsed.arguments["expression"])
    }

    @Test
    fun agentLoopRunsCalculateInChatModeWithoutApproval() = runBlocking {
        TaskWorkspace(JdbcSqliteDb.openInMemory()).use { ws ->
            SqlSandbox(JdbcSqliteDb.openInMemory()).use { sql ->
                val scripted = ArrayDeque(
                    listOf(
                        """<tool_call><function=calculate><parameter=expression>100 + 25.5%</parameter></function></tool_call>""",
                        "With 25.5% added, the total is 125.5."
                    )
                )
                var capturedToolResponse: String? = null
                val fakeEngine = object : LocalInferenceEngine {
                    override suspend fun generate(
                        request: LocalGenerationRequest,
                        cancellation: InferenceCancellation,
                        onToken: (String) -> Unit
                    ): InferenceTelemetry {
                        if (scripted.size == 1) {
                            capturedToolResponse = request.prompt
                        }
                        val reply = scripted.removeFirst()
                        onToken(reply)
                        return InferenceTelemetry(80, 0, 16, 5, 10, "fake-test")
                    }
                }
                val loop = AgentLoop(fakeEngine, ws, sql)
                val history = mutableListOf(HarnessMessage(HarnessMessage.Role.USER, "What is 100 + 25.5%?"))
                val result = loop.runTurn(
                    model = ModelCatalog.byId("4B")!!,
                    modelPath = "/fake/model.gguf",
                    systemPrompt = AgentPrompt.local(mode = ChatMode.CHAT),
                    history = history,
                    mode = ChatMode.CHAT,
                    thinking = false,
                    allowedUrls = mutableSetOf(),
                    cancellation = InferenceCancellation()
                )
                assertEquals(1, result.steps.size)
                assertEquals("calculate", result.steps[0].toolName)
                assertFalse(result.steps[0].isError)
                assertTrue(capturedToolResponse?.contains("100 + 25.5% = 125.5") == true)
                assertTrue(result.proposedEdits.isEmpty())
                assertTrue(result.finalReply.contains("125.5"))
            }
        }
    }
}
