package com.keelmobile.harness

/**
 * The words a model writes before a tool call in the same reply ("Let me
 * check your files."). Shown to the user as one short update line, not as
 * the whole plan; the full text stays a tap away.
 */
object StepNote {
    /** The longest update line, in characters. */
    const val MAX_SUMMARY_CHARACTERS = 100

    private val callMarkers = listOf("<tool_call>", "<|tool_call_start|>", "<function=")

    /** Text before the tool call, without reasoning markers or a half-written call. */
    fun narration(output: String): String {
        var text = output
        for (marker in callMarkers) {
            val idx = text.indexOf(marker)
            if (idx != -1) {
                text = text.substring(0, idx)
            }
        }
        // A call still being written: drop an unfinished "<tool_c…" at the end.
        val open = text.lastIndexOf('<')
        if (open != -1 && !text.substring(open).contains('>')) {
            text = text.substring(0, open)
        }
        if (text.contains("</think>") || text.contains("</thought>")) {
            text = ToolCallText.afterThink(text)
        }
        return text
            .replace("<think>", "")
            .replace("<thought>", "")
            .trim()
    }

    /** One line for the update: the first sentence, plain text, bounded. Null when there is nothing to say. */
    fun summary(output: String): String? {
        val plain = narration(output)
            .replace("**", "")
            .replace("`", "")
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { line -> line.isNotEmpty() && !line.startsWith("#") }
            ?: return null
        val endIdx = plain.indexOfFirst { it in ".!?:" }
        var sentence = if (endIdx != -1) plain.substring(0, endIdx + 1) else plain
        if (sentence.endsWith(":")) {
            sentence = sentence.dropLast(1) + "."
        }
        if (sentence.length <= MAX_SUMMARY_CHARACTERS) return sentence
        return sentence.take(MAX_SUMMARY_CHARACTERS - 1).trimEnd() + "…"
    }
}
