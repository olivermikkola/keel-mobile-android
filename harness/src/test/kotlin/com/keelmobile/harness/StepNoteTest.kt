package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StepNoteTest {
    @Test
    fun stripsReasoningTagsHalfWrittenCallsAndMarkdown() {
        val raw = "internal reasoning</thought>\n**Let me check** `calc` first: then fix it.\n<tool_call><function=read_file>"
        assertEquals("Let me check calc first.", StepNote.summary(raw))

        val partial = "<think>thinking</think>Inspecting the repo.<tool_c"
        assertEquals("Inspecting the repo.", StepNote.narration(partial))
        assertEquals("Inspecting the repo.", StepNote.summary(partial))
    }

    @Test
    fun returnsNullForSilentOrHeadingOnlyOutputAndBoundsLongLines() {
        assertNull(StepNote.summary("<tool_call><function=list_files></function></tool_call>"))
        assertNull(StepNote.summary("only reasoning</think>\n# Plan"))

        val longSentence = "Checking " + "a".repeat(140)
        val bounded = StepNote.summary(longSentence)!!
        assertTrue(bounded.length <= StepNote.MAX_SUMMARY_CHARACTERS)
        assertTrue(bounded.endsWith("…"))
    }
}
