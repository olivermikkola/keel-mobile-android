package com.keelmobile.harness

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.exp

@Serializable
enum class DecisionKind(val title: String, val modelKey: String) {
    YES_NO("Yes / no", "noul"),
    CHOICE("Pick one", "choice"),
    SCALE("Scale", "score")
}

@Serializable
data class DecisionQuestion(
    val prompt: String,
    val kind: DecisionKind,
    val options: List<String> = emptyList(),
    val id: String = UUID.randomUUID().toString()
) {
    fun names(): List<String> = if (kind == DecisionKind.YES_NO) listOf("Yes", "No") else options

    fun validate() {
        require(prompt.isNotBlank() && prompt.length <= 600) { "Write a question up to 600 characters." }
        if (kind == DecisionKind.YES_NO) return
        val limit = if (kind == DecisionKind.CHOICE) 26 else 10
        require(options.size in 2..limit && options.all { it.isNotBlank() && it.length <= 200 }) {
            "Enter 2 to $limit options of up to 200 characters each."
        }
        require(options.distinct().size == options.size) { "Each option must be different." }
    }
}

data class DecisionLabel(val code: String, val tokens: List<Int>)

@Serializable
data class DecisionAnswer(val index: Int, val probabilities: List<Double>) {
    val confidence: Double get() = probabilities[index]
}

@Serializable
data class DecisionDocument(val title: String, val text: String, val id: String = UUID.randomUUID().toString())

@Serializable
data class DecisionResult(val document: String, val part: Int, val parts: Int, val question: DecisionQuestion, val answer: DecisionAnswer) {
    val label: String get() = question.names()[answer.index]
}

object DecisionModel {
    const val CONTEXT = 4096
    const val MAX_DOCUMENTS = 20
    const val MAX_QUESTIONS = 10
    const val MAX_DOCUMENT_CHARS = 32_000

    fun labels(question: DecisionQuestion, tokenize: (String) -> IntArray): List<DecisionLabel> {
        question.validate()
        fun singles(forms: List<String>) = forms.mapNotNull { tokenize(it).singleOrNull() }.distinct()
        val labels = when (question.kind) {
            DecisionKind.YES_NO -> listOf(
                DecisionLabel("true", singles(listOf("yes", "Yes", "YES"))),
                DecisionLabel("false", singles(listOf("no", "No", "NO")))
            )
            DecisionKind.SCALE -> question.options.indices.map { index ->
                val code = index.toString()
                DecisionLabel(code, singles(listOf(code)))
            }
            DecisionKind.CHOICE -> {
                val alphabet = ('A'..'Z').map(Char::toString)
                val preferred = question.options.takeIf { options ->
                    options.all { text -> text.length == 1 && text[0].uppercaseChar() in 'A'..'Z' }
                } ?: alphabet.take(question.options.size)
                val used = mutableSetOf<Int>()
                val usedCodes = mutableSetOf<String>()
                preferred.map { desired ->
                    (listOf(desired) + alphabet).asSequence()
                        .filterNot { it in usedCodes }
                        .map { code -> DecisionLabel(code, singles(listOf(code, " $code")).filterNot { it in used }) }
                        .firstOrNull { it.tokens.isNotEmpty() }
                        ?.also { used.addAll(it.tokens); usedCodes.add(it.code) }
                        ?: error("The model could not encode the option labels.")
                }
            }
        }
        require(labels.all { it.tokens.isNotEmpty() }) { "The model could not encode an answer label." }
        return labels
    }

    fun prompt(document: String, question: DecisionQuestion, labels: List<DecisionLabel>, controlTokens: List<String>): String {
        val spellings = controlTokens.filter { it.length >= 2 }.sortedByDescending(String::length)
        fun clean(value: String): String {
            var text = value
            for (spelling in spellings) {
                val leadingChars = Character.charCount(spelling.codePointAt(0))
                text = text.replace(spelling, spelling.substring(0, leadingChars) + "\u200b" + spelling.substring(leadingChars))
            }
            return text
        }
        return buildString {
            append("<|startoftext|><|im_start|>user\n")
            append(clean(document)).append("\n\n\nQUESTION:\n").append(clean(question.prompt))
            when (question.kind) {
                DecisionKind.YES_NO -> append("\n\nReply with yes or no only.")
                DecisionKind.CHOICE -> {
                    append("\n\nOptions:\n")
                    question.options.forEachIndexed { index, text ->
                        if (index > 0) append('\n')
                        append(labels[index].code).append(' ').append(clean(text).replace('_', ' '))
                    }
                    append("\n\nReply with the option code only.")
                }
                DecisionKind.SCALE -> {
                    append("\n\n")
                    question.options.forEachIndexed { index, text -> append(index).append(' ').append(clean(text)).append('\n') }
                    append("\nReply with a single digit 0-${question.options.lastIndex} only.")
                }
            }
            append("<|im_end|>\n<|im_start|>assistant\n<think></think>")
        }
    }

    fun split(document: String, fits: (String) -> Boolean): List<String> {
        require(document.isNotBlank() && document.length <= MAX_DOCUMENT_CHARS) { "Choose a text document up to $MAX_DOCUMENT_CHARS characters." }
        val parts = mutableListOf<String>()
        var remaining = document
        while (remaining.isNotEmpty()) {
            require(parts.size < 20) { "This document needs too many parts. Try a shorter document." }
            if (fits(remaining)) {
                parts += remaining
                break
            }
            var low = 0
            var high = remaining.length
            while (low + 1 < high) {
                val mid = (low + high) / 2
                if (fits(remaining.take(mid))) low = mid else high = mid
            }
            require(low > 0) { "The question and options exceed the model's context limit." }
            var end = remaining.lastIndexOf('\n', low - 1).takeIf { it >= low * 3 / 4 }?.plus(1) ?: low
            if (end < remaining.length && remaining[end - 1].isHighSurrogate() && remaining[end].isLowSurrogate()) end--
            require(end > 0) { "The question leaves too little room for document text." }
            parts += remaining.substring(0, end)
            remaining = remaining.substring(end)
        }
        return parts
    }

    fun answer(kind: DecisionKind, groups: List<List<Float>>, temperature: Double): DecisionAnswer {
        require(groups.size >= 2 && temperature.isFinite() && temperature > 0)
        val logits = groups.map { logits -> logits.maxOrNull()?.toDouble()?.takeIf(Double::isFinite) ?: error("Invalid decision score.") }
        val peak = logits.max()
        val weights = logits.map { exp((it - peak) / temperature) }
        val sum = weights.sum()
        val probabilities = weights.map { it / sum }
        val index = if (kind == DecisionKind.SCALE) {
            var mass = 0.0
            probabilities.indexOfFirst { mass += it; mass >= 0.5 }.takeIf { it >= 0 } ?: probabilities.lastIndex
        } else probabilities.indices.maxBy { probabilities[it] }
        return DecisionAnswer(index, probabilities)
    }

    fun csv(results: List<DecisionResult>): String = buildString {
        appendLine("Document,Part,Question,Answer,Confidence")
        for (result in results) {
            appendLine(listOf(
                result.document, "${result.part}/${result.parts}", result.question.prompt, result.label, result.answer.confidence.toString()
            ).joinToString(",") { value ->
                val safe = if (value.trimStart().firstOrNull() in setOf('=', '+', '-', '@')) "'$value" else value
                "\"${safe.replace("\"", "\"\"")}\""
            })
        }
    }
}
