package com.keelmobile.harness

import kotlinx.serialization.Serializable

@Serializable
data class CarouselSlide(val headline: String, val body: String)

object CarouselScript {
    const val MAX_PHOTOS = 6
    const val MAX_BRIEF = 600
    private val row = Regex("""^(\d+)[.):]\s*([^|]+)\|\s*(.+)$""")

    fun system(photoCount: Int): String {
        require(photoCount in 1..MAX_PHOTOS)
        return """
            Write a short social carousel with a cover, one slide for each of $photoCount photos in order, and a closing slide.
            The user's brief supplies the facts and tone. Photo notes are guesses and may be ignored if they do not fit.
            Give exactly ${photoCount + 2} numbered lines, one for each slide. A line looks like: 1. Headline | Short caption
            Each headline has at most seven words and each caption at most 24 words.
            Keep the language concrete. Do not invent details, add hashtags, or write anything outside the numbered lines.
        """.trimIndent()
    }

    fun user(brief: String, notes: List<String>): String = buildString {
        val subject = clean(brief)
        require(subject.isNotEmpty() && subject.length <= MAX_BRIEF) { "Describe the carousel in up to $MAX_BRIEF characters." }
        append("Carousel brief:\n").append(subject)
        notes.take(MAX_PHOTOS).forEachIndexed { index, note ->
            if (note.isNotBlank()) append("\nPhoto ${index + 1}: ").append(clean(note).take(220))
        }
    }

    fun parse(reply: String, photoCount: Int): List<CarouselSlide> {
        require(photoCount in 1..MAX_PHOTOS)
        val count = photoCount + 2
        val parsed = mutableMapOf<Int, CarouselSlide>()
        val visible = reply.substringAfter("</think>", reply)
        for (line in visible.lineSequence()) {
            val match = row.matchEntire(line.trim().trimStart('*', '#', ' ', '-')) ?: continue
            val index = match.groupValues[1].toIntOrNull() ?: continue
            if (index !in 1..count) continue
            val headline = words(match.groupValues[2], 7, 85)
            val body = words(match.groupValues[3], 24, 230)
            if (headline.isNotEmpty() && body.isNotEmpty()) {
                require(index !in parsed) { "The model wrote a slide twice. Try a shorter brief." }
                parsed[index] = CarouselSlide(headline, body)
            }
        }
        require(parsed.size == count) { "The model did not write every slide. Try a shorter brief." }
        return (1..count).map(parsed::getValue)
    }

    private fun words(value: String, count: Int, chars: Int): String =
        clean(value.trim(' ', '*', '"', '“', '”')).split(' ').take(count).joinToString(" ").take(chars).trim()

    private fun clean(value: String): String = value.trim().replace(Regex("\\s+"), " ")
}
