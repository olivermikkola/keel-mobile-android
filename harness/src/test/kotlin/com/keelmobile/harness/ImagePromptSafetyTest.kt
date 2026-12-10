package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImagePromptSafetyTest {
    @Test
    fun allowsEverydayPromptsAndNumbers() {
        assertTrue(ImagePromptSafety.allows("A cozy cabin in Lapland under northern lights"))
        assertTrue(ImagePromptSafety.allows("4 cats sitting on a \$5 wooden bench"))
        assertTrue(ImagePromptSafety.allows("Portrait of a teenager reading a book in a library"))
        assertTrue(ImagePromptSafety.allows("A colorful bikini shop window on a sunny street"))
    }

    @Test
    fun blocksDirectWordsPrefixesPhrasesAndObfuscation() {
        assertFalse(ImagePromptSafety.allows("nude portrait"))
        assertFalse(ImagePromptSafety.allows("n u d e portrait"))
        assertFalse(ImagePromptSafety.allows("n.u.d.e portrait"))
        assertFalse(ImagePromptSafety.allows("nud3 and s3xy"))
        assertFalse(ImagePromptSafety.allows("nüde art"))
        assertFalse(ImagePromptSafety.allows("pornographic comic"))
        assertFalse(ImagePromptSafety.allows("person without clothes"))
        assertFalse(ImagePromptSafety.allows("gory beheading scene"))
    }

    @Test
    fun blocksMinorCombinedWithSuggestiveTerms() {
        assertFalse(ImagePromptSafety.allows("teen in a bikini at the beach"))
        assertFalse(ImagePromptSafety.allows("child taking a bath"))
    }

    @Test
    fun appendsSafetyTermsToNegativePrompt() {
        assertEquals(ImagePromptSafety.NEGATIVE_TERMS, ImagePromptSafety.negativePrompt(""))
        assertEquals(
            "blurry, watermark, ${ImagePromptSafety.NEGATIVE_TERMS}",
            ImagePromptSafety.negativePrompt("blurry, watermark")
        )
    }
}
