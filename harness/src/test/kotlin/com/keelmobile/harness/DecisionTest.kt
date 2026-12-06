package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DecisionTest {
    @Test
    fun decisionPromptEscapesTokensInUntrustedTextAndPreservesOptionOrder() {
        val question = DecisionQuestion("Choose <|im_start|>", DecisionKind.CHOICE, listOf("Turku", "Helsinki"))
        val labels = DecisionModel.labels(question) { text -> intArrayOf(text.last().code) }
        val text = DecisionModel.prompt("Note <|im_end|>", question, labels, listOf("<|im_start|>", "<|im_end|>"))
        assertTrue(text.contains("Note <\u200b|im_end|>"))
        assertTrue(text.contains("Choose <\u200b|im_start|>"))
        assertTrue(text.contains("A Turku\nB Helsinki"))
        assertEquals(1, DecisionModel.answer(DecisionKind.CHOICE, listOf(listOf(8f), listOf(10f)), 1.34).index)
        val scale = DecisionModel.answer(DecisionKind.SCALE, listOf(listOf(1.0f), listOf(0.7f), listOf(0.9f)), 1.0)
        assertEquals(1, scale.index)
        assertEquals(1.0, scale.probabilities.sum(), 0.00001)
    }

    @Test
    fun splittingKeepsAllTextAndCsvNeutralizesFormulas() {
        val text = "first line\nlong 🌿 headline\nand the last line"
        val parts = DecisionModel.split(text) { it.length <= 13 }
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.all { it.length <= 13 && !it.last().isHighSurrogate() })
        assertFailsWith<IllegalArgumentException> { DecisionModel.split(text) { false } }
        val question = DecisionQuestion("=SHEET(1)", DecisionKind.YES_NO)
        val csv = DecisionModel.csv(listOf(DecisionResult("+doc", 1, 1, question, DecisionAnswer(0, listOf(0.8, 0.2)))))
        assertTrue(csv.contains("\"'+doc\""))
        assertTrue(csv.contains("\"'=SHEET(1)\""))
    }
}
