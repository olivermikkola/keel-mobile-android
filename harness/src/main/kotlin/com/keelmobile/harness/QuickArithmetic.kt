package com.keelmobile.harness

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * Answers a whole, single-operation arithmetic request immediately in pure Kotlin
 * without asking the language model (parity with iOS `QuickArithmetic`).
 */
object QuickArithmetic {
    const val MAX_INPUT_BYTES = 180
    private const val DIVISION_SCALE = 10

    private val EXPRESSION = Regex(
        """^\s*(?:(?:what is|what['’]s|how much is|calculate|compute)\s+)?([+-]?[0-9]{1,9}(?:\.[0-9]{1,6})?)\s*(\+|-|−|\*|×|x|/|÷|plus|minus|times|multiplied by|divided by)\s*([+-]?[0-9]{1,9}(?:\.[0-9]{1,6})?)\s*[?!.=]?(?:\s+reply with (?:just |only )?the number[.!]?)?\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun answer(text: String): String? {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_INPUT_BYTES) return null
        val match = EXPRESSION.matchEntire(text) ?: return null
        val left = runCatching { BigDecimal(match.groupValues[1]) }.getOrNull() ?: return null
        val op = match.groupValues[2].lowercase(Locale.ROOT)
        val right = runCatching { BigDecimal(match.groupValues[3]) }.getOrNull() ?: return null

        return when (op) {
            "+", "plus" -> canonical(left.add(right))
            "-", "−", "minus" -> canonical(left.subtract(right))
            "*", "×", "x", "times", "multiplied by" -> canonical(left.multiply(right))
            "/", "÷", "divided by" -> {
                if (right.compareTo(BigDecimal.ZERO) == 0) return "Cannot divide by zero."
                val rounded = left.divide(right, DIVISION_SCALE, RoundingMode.HALF_UP)
                val exact = rounded.multiply(right).compareTo(left) == 0
                if (exact) canonical(rounded) else "≈ ${canonical(rounded)}"
            }
            else -> null
        }
    }

    private fun canonical(value: BigDecimal): String {
        val stripped = value.stripTrailingZeros()
        return if (stripped.compareTo(BigDecimal.ZERO) == 0) "0" else stripped.toPlainString()
    }
}
