package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuickArithmeticTest {
    @Test
    fun answersSingleOperationExpressionsExactly() {
        assertEquals("42", QuickArithmetic.answer("19 + 23"))
        assertEquals("42", QuickArithmetic.answer("What's 19 plus 23?"))
        assertEquals("12.5", QuickArithmetic.answer("calculate 25 / 2"))
        assertEquals("144", QuickArithmetic.answer("How much is 12 × 12? Reply with just the number."))
        assertEquals("-3", QuickArithmetic.answer("5 − 8"))
        assertEquals("0", QuickArithmetic.answer("4.50 - 4.5"))
        assertEquals("≈ 0.3333333333", QuickArithmetic.answer("1 divided by 3"))
        assertEquals("Cannot divide by zero.", QuickArithmetic.answer("10 / 0"))
    }

    @Test
    fun returnsNullForNonArithmeticOrOversizedPrompts() {
        assertNull(QuickArithmetic.answer("Explain 1 + 1 in Peano arithmetic"))
        assertNull(QuickArithmetic.answer("1 + 2 + 3"))
        assertNull(QuickArithmetic.answer(" ".repeat(200) + "1 + 1"))
    }
}
