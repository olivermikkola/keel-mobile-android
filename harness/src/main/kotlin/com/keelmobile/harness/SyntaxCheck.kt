package com.keelmobile.harness

import kotlinx.serialization.json.Json
import org.mozilla.javascript.CompilerEnvirons
import org.mozilla.javascript.Context
import org.mozilla.javascript.EvaluatorException
import org.mozilla.javascript.Parser
import java.util.Locale

/** Result of a fast local syntax check on a proposed file edit before user review. */
data class SyntaxCheckResult(
    val isValid: Boolean,
    val message: String
)

/** Runs deterministic, in-process syntax checks on full post-edit text (JSON, CSS, JS, HTML). */
object SyntaxCheck {
    fun inspect(path: String, text: String): SyntaxCheckResult? {
        val fileName = path.substringAfterLast('/').substringAfterLast('\\')
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "json", "geojson", "webmanifest" -> checkJson(text)
            "css" -> checkCssBraces(text)
            "js", "cjs" -> checkJavaScript(text)
            "html", "htm" -> checkHtmlBlocks(text)
            else -> null
        }
    }

    /**
     * Checks inline `<style>` and `<script>` blocks inside HTML files without rejecting valid
     * void tags like `<br>` or `<img>`. Plain HTML without `<style>` or `<script>` returns null.
     */
    private fun checkHtmlBlocks(text: String): SyntaxCheckResult? {
        val lower = text.lowercase(Locale.ROOT)
        if (!lower.contains("<style") && !lower.contains("<script")) return null
        var checkedAny = false

        inspectTagBlocks(text, "style") { _, body ->
            checkedAny = true
            val result = checkCssBraces(body)
            if (result.isValid) null else SyntaxCheckResult(false, "HTML <style> ${result.message}")
        }?.let { return it }

        inspectTagBlocks(text, "script") { openTag, body ->
            val lowerOpen = openTag.lowercase(Locale.ROOT)
            if (lowerOpen.contains("src=")) return@inspectTagBlocks null
            val trimmed = body.trim()
            if (trimmed.isEmpty()) return@inspectTagBlocks null
            if (lowerOpen.contains("application/json") ||
                lowerOpen.contains("application/ld+json") ||
                lowerOpen.contains("importmap")
            ) {
                checkedAny = true
                val result = checkJson(trimmed)
                return@inspectTagBlocks if (result.isValid) null else SyntaxCheckResult(false, "HTML <script> ${result.message}")
            }
            if (lowerOpen.contains("type=") && !lowerOpen.contains("javascript") && !lowerOpen.contains("module")) {
                return@inspectTagBlocks null
            }
            val js = checkJavaScript(trimmed) ?: return@inspectTagBlocks null
            checkedAny = true
            if (js.isValid) null else SyntaxCheckResult(false, "HTML <script> ${js.message}")
        }?.let { return it }

        return if (checkedAny) SyntaxCheckResult(true, "HTML styles and scripts valid") else null
    }

    private fun inspectTagBlocks(
        text: String,
        tag: String,
        validate: (openTag: String, body: String) -> SyntaxCheckResult?
    ): SyntaxCheckResult? {
        val lower = text.lowercase(Locale.ROOT)
        val openPrefix = "<$tag"
        val closeToken = "</$tag>"
        var cursor = 0
        while (cursor < text.length) {
            val start = lower.indexOf(openPrefix, cursor)
            if (start == -1) break
            val afterName = start + openPrefix.length
            if (afterName < text.length) {
                val next = text[afterName]
                if (next != '>' && !next.isWhitespace() && next != '/') {
                    cursor = afterName
                    continue
                }
            }
            val tagEnd = text.indexOf('>', afterName)
            if (tagEnd == -1) {
                return SyntaxCheckResult(false, "HTML syntax error: unclosed <$tag> tag.")
            }
            val openTag = text.substring(start, tagEnd + 1)
            val close = lower.indexOf(closeToken, tagEnd + 1)
            if (close == -1) {
                return SyntaxCheckResult(false, "HTML syntax error: missing closing </$tag> tag.")
            }
            val body = text.substring(tagEnd + 1, close)
            validate(openTag, body)?.let { return it }
            cursor = close + closeToken.length
        }
        return null
    }

    private fun checkJson(text: String): SyntaxCheckResult {
        return try {
            Json.parseToJsonElement(text)
            SyntaxCheckResult(true, "JSON syntax valid")
        } catch (e: Exception) {
            SyntaxCheckResult(false, "JSON syntax error: ${e.message ?: "invalid JSON"}")
        }
    }

    private fun checkCssBraces(text: String): SyntaxCheckResult {
        var depth = 0
        var quote: Char? = null
        var inComment = false
        var escaped = false
        var previous: Char? = null

        for (ch in text) {
            if (inComment) {
                if (previous == '*' && ch == '/') {
                    inComment = false
                    previous = null
                } else {
                    previous = ch
                }
                continue
            }
            if (quote != null) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == quote) {
                    quote = null
                }
                previous = ch
                continue
            }
            if (previous == '/' && ch == '*') {
                inComment = true
                previous = null
                continue
            }
            when (ch) {
                '"', '\'' -> quote = ch
                '{' -> depth += 1
                '}' -> {
                    depth -= 1
                    if (depth < 0) {
                        return SyntaxCheckResult(false, "CSS syntax error: unexpected closing '}'.")
                    }
                }
            }
            previous = ch
        }

        if (inComment) {
            return SyntaxCheckResult(false, "CSS syntax error: unclosed /* ... */ comment.")
        }
        if (quote != null) {
            return SyntaxCheckResult(false, "CSS syntax error: unclosed $quote string.")
        }
        if (depth > 0) {
            return SyntaxCheckResult(false, "CSS syntax error: missing $depth closing '}'.")
        }
        return SyntaxCheckResult(true, "CSS braces and strings balanced")
    }

    private fun checkJavaScript(text: String): SyntaxCheckResult? {
        // Classic script parse only; skip ES modules with top-level import/export.
        val trimmedLines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (trimmedLines.any { it.startsWith("import ") || it.startsWith("export ") }) {
            return null
        }
        return try {
            val env = CompilerEnvirons().apply {
                languageVersion = Context.VERSION_ES6
            }
            Parser(env).parse(text, "check.js", 1)
            SyntaxCheckResult(true, "JavaScript syntax valid")
        } catch (e: EvaluatorException) {
            SyntaxCheckResult(false, "JavaScript syntax error: ${e.message ?: "invalid syntax"}")
        } catch (e: Exception) {
            SyntaxCheckResult(false, "JavaScript syntax error: ${e.message ?: "invalid syntax"}")
        }
    }
}
