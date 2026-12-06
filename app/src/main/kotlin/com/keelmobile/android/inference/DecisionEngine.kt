package com.keelmobile.android.inference

import com.keelmobile.harness.DecisionDocument
import com.keelmobile.harness.DecisionModel
import com.keelmobile.harness.DecisionQuestion
import com.keelmobile.harness.DecisionResult
import com.keelmobile.harness.InferenceCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface DecisionEngine {
    suspend fun run(
        modelPath: String,
        documents: List<DecisionDocument>,
        questions: List<DecisionQuestion>,
        cancellation: InferenceCancellation,
        onProgress: suspend (String) -> Unit
    ): List<DecisionResult>

    fun cancel()
}

class AndroidDecisionEngine : DecisionEngine {
    private val lock = Any()
    private var activeHandle = 0L

    override fun cancel() {
        synchronized(lock) {
            if (activeHandle != 0L) LlamaNative.nativeCancelDecision(activeHandle)
        }
    }

    override suspend fun run(
        modelPath: String,
        documents: List<DecisionDocument>,
        questions: List<DecisionQuestion>,
        cancellation: InferenceCancellation,
        onProgress: suspend (String) -> Unit
    ): List<DecisionResult> = withContext(Dispatchers.IO) {
        check(LlamaNative.isAvailable) { "This build does not have the on-device model runtime." }
        fun checkCancelled() {
            if (cancellation.isCancelled) throw CancellationException("Decide stopped.")
        }

        checkCancelled()
        val handle = LlamaNative.nativeLoadDecision(modelPath, AndroidLocalInference.preferredCpuThreads())
        check(handle != 0L) { "Could not load the Decide model. Check the installed model and available memory." }
        synchronized(lock) { activeHandle = handle }
        try {
            checkCancelled()
            val special = LlamaNative.nativeDecisionControlTokens(handle).orEmpty().toList()
            fun tokens(value: String, parseSpecial: Boolean): IntArray {
                checkCancelled()
                return requireNotNull(LlamaNative.nativeDecisionTokens(handle, value.toByteArray(), parseSpecial)) {
                    "Could not tokenize a Decide question."
                }
            }

            val prepared = questions.map { question ->
                val labels = DecisionModel.labels(question) { tokens(it, false) }
                val temperature = LlamaNative.nativeDecisionTemperature(handle, question.kind.modelKey, labels.size)
                Triple(question, labels, temperature)
            }

            val results = mutableListOf<DecisionResult>()
            for ((documentIndex, document) in documents.withIndex()) {
                onProgress("Reading document ${documentIndex + 1} of ${documents.size}…")
                val parts = DecisionModel.split(document.text) { text ->
                    prepared.all { (question, labels, _) ->
                        tokens(DecisionModel.prompt(text, question, labels, special), true).size in 1..DecisionModel.CONTEXT
                    }
                }
                for ((partIndex, part) in parts.withIndex()) {
                    for ((question, labels, temperature) in prepared) {
                        checkCancelled()
                        val prompt = tokens(DecisionModel.prompt(part, question, labels, special), true)
                        val flat = labels.flatMap { it.tokens }.toIntArray()
                        val scores = LlamaNative.nativeDecisionLogits(handle, prompt, flat)
                        checkCancelled()
                        check(scores != null && scores.size == flat.size) { "The model could not score this question." }
                        var position = 0
                        val groups = labels.map { label ->
                            scores.slice(position until position + label.tokens.size).also { position += label.tokens.size }
                        }
                        val answer = DecisionModel.answer(question.kind, groups, temperature)
                        results += DecisionResult(document.title, partIndex + 1, parts.size, question, answer)
                    }
                }
            }
            results
        } finally {
            synchronized(lock) { activeHandle = 0L }
            LlamaNative.nativeUnloadDecision(handle)
        }
    }
}
