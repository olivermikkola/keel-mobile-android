package com.keelmobile.harness

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class ConformanceTest {

    private fun locateFixturesDir(): File {
        val envDir = System.getenv("KEEL_CONFORMANCE_DIR")
        if (!envDir.isNullOrBlank()) {
            val base = File(envDir)
            val sub = File(base, "fixtures")
            val target = if (sub.isDirectory) sub else base
            assertTrue(target.isDirectory, "KEEL_CONFORMANCE_DIR=$envDir does not exist or is not a directory")
            return target
        }

        val candidates = listOf(
            File("../../keel-arena/conformance/fixtures"),
            File("../keel-arena/conformance/fixtures")
        )
        for (candidate in candidates) {
            if (candidate.isDirectory) return candidate
        }
        error(
            "Conformance fixtures not found (checked ${candidates.joinToString { it.canonicalPath }}; " +
                "set KEEL_CONFORMANCE_DIR or clone keel-arena alongside keel-mobile-android)"
        )
    }

    @Test
    fun keelToolCallProtocolConformance() {
        val dir = locateFixturesDir()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedBy { it.name }
            ?: emptyList()
        assertTrue(files.size >= 20, "Expected at least 20 conformance fixtures in ${dir.canonicalPath}, found ${files.size}")

        val failures = mutableListOf<String>()

        for (file in files) {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            val schemaVersion = root["schema_version"]?.jsonPrimitive?.content?.toIntOrNull()
            require(schemaVersion == 1) { "Unsupported schema_version=$schemaVersion in ${file.name}" }

            val id = root["id"]!!.jsonPrimitive.content
            val chunks = root["input"]!!.jsonObject["chunks"]!!.jsonArray.map { it.jsonPrimitive.content }
            val expected = root["expected"]!!.jsonObject
            val expectedKind = expected["kind"]!!.jsonPrimitive.content

            val actual = KeelToolProtocol.parseStream(chunks)

            val mismatch: String? = when (expectedKind) {
                "calls" -> {
                    val expText = expected["text"]?.jsonPrimitive?.content ?: ""
                    val expCalls = expected["calls"]!!.jsonArray.map { c ->
                        val obj = c.jsonObject
                        val name = obj["name"]!!.jsonPrimitive.content
                        val args = obj["arguments"]!!.jsonObject.mapValues { (_, v) -> v.jsonPrimitive.content }
                        KeelToolProtocol.ProtocolCall(name = name, arguments = args)
                    }
                    if (actual is KeelToolProtocol.ProtocolOutcome.Calls &&
                        actual.text == expText &&
                        actual.calls == expCalls
                    ) {
                        null
                    } else {
                        "expected Calls(text=$expText, calls=$expCalls), got $actual"
                    }
                }

                "plain_text" -> {
                    val expText = expected["text"]!!.jsonPrimitive.content
                    if (actual is KeelToolProtocol.ProtocolOutcome.PlainText && actual.text == expText) {
                        null
                    } else {
                        "expected PlainText($expText), got $actual"
                    }
                }

                "parse_error" -> {
                    val expErrKind = expected["error_kind"]!!.jsonPrimitive.content
                    if (actual is KeelToolProtocol.ProtocolOutcome.ParseError &&
                        actual.reason.contains(expErrKind)
                    ) {
                        null
                    } else {
                        "expected ParseError containing '$expErrKind', got $actual"
                    }
                }

                "veto" -> {
                    val expTool = expected["tool_name"]!!.jsonPrimitive.content
                    val expCat = expected["category"]!!.jsonPrimitive.content
                    val expPat = expected["matched_pattern"]?.jsonPrimitive?.content
                    if (actual is KeelToolProtocol.ProtocolOutcome.Veto &&
                        actual.toolName == expTool &&
                        actual.category == expCat &&
                        (expPat == null || actual.matchedPattern.contains(expPat))
                    ) {
                        null
                    } else {
                        "expected Veto(tool=$expTool, cat=$expCat, pat=$expPat), got $actual"
                    }
                }

                else -> "unknown expected.kind=$expectedKind"
            }

            if (mismatch != null) {
                failures.add("  - [${file.name}] $id: $mismatch")
            }
        }

        assertTrue(
            failures.isEmpty(),
            "Conformance failures (${failures.size}/${files.size}):\n${failures.joinToString("\n")}"
        )
    }

    @Test
    fun toolCallTextHandlesPairedThinkWithToolCallThoughtTagsAndTildeFences() {
        val pairedWithCall =
            "<think>Maybe I could call <tool_call><function=read_file><parameter=path>a.txt</parameter></function></tool_call>, actually no.</think>\nAll set."
        assertTrue(ToolCallText.visibleReply(pairedWithCall) == "All set.")
        assertTrue(ToolCallText.cleanReply(pairedWithCall).first == "All set.")

        val thoughtLeak = "Checking options...\n</thought>\nFinal answer."
        assertTrue(ToolCallText.visibleReply(thoughtLeak) == "Final answer.")

        val tildeFenced =
            "Example:\n~~~\n<tool_call><function=read_file><parameter=path>README.md</parameter></function></tool_call>\n~~~"
        val (cleaned, removed) = ToolCallText.cleanReply(tildeFenced)
        assertTrue(!removed)
        assertTrue(cleaned == tildeFenced)
    }
}
