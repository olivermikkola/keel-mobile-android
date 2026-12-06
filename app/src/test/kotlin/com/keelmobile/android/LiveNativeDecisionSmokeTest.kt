package com.keelmobile.android

import com.keelmobile.android.inference.AndroidDecisionEngine
import com.keelmobile.android.inference.LlamaNative
import com.keelmobile.harness.DecisionDocument
import com.keelmobile.harness.DecisionKind
import com.keelmobile.harness.DecisionQuestion
import com.keelmobile.harness.InferenceCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveNativeDecisionSmokeTest {
    @Test
    fun pinnedDecisionModelScoresTwoDocumentsAcrossTheThreeQuestionKinds() = runBlocking {
        val modelPath = System.getenv("KEEL_D1_GGUF").orEmpty()
        assumeTrue(modelPath.isNotEmpty())
        assertTrue(File(modelPath).isFile && LlamaNative.isAvailable, "Expected the pinned model and host JNI")
        val documents = listOf(
            DecisionDocument("Turku", "The Turku café contract requires a monthly payment. Priority: immediate."),
            DecisionDocument("Helsinki", "The Helsinki café owes no money and has no recurring charges. Priority: can wait.")
        )
        val questions = listOf(
            DecisionQuestion("Does this document require a monthly payment?", DecisionKind.YES_NO),
            DecisionQuestion("Which city has the café in this document?", DecisionKind.CHOICE, listOf("Turku", "Helsinki")),
            DecisionQuestion("What is the priority explicitly described?", DecisionKind.SCALE, listOf("Can wait", "Immediate"))
        )
        val results = AndroidDecisionEngine().run(modelPath, documents, questions, InferenceCancellation()) {}
        val answers = results.map { it.label }
        println("d1 native scores: " + results.joinToString { "${it.document} ${it.question.kind}=${it.label} ${it.answer.probabilities}" })
        assertEquals(listOf("Yes", "Turku", "Immediate", "No", "Helsinki", "Can wait"), answers)
        assertTrue(results.all { it.answer.probabilities.sum() in 0.99999..1.00001 })
    }
}
