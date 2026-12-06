package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CarouselScriptTest {
    @Test
    fun completeDeckHasCoverOneSlidePerPhotoAndClosing() {
        val slides = CarouselScript.parse("""
            <think>planning</think>
            1. A morning in Turku | Follow the river.
            3. See you there | Bring a camera.
            2. First stop | The café opens early.
        """.trimIndent(), 1)
        assertEquals(listOf("A morning in Turku", "First stop", "See you there"), slides.map { it.headline })
        assertFailsWith<IllegalArgumentException> { CarouselScript.parse("1. Opening | Message", 1) }
        assertFailsWith<IllegalArgumentException> {
            CarouselScript.parse("1. Opening | Message\n1. Duplicate | Message\n2. Middle | Message\n3. Close | Bye", 1)
        }
    }
}
