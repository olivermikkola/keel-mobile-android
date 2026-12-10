package com.keelmobile.harness

import java.text.Normalizer
import java.util.Locale

/**
 * Keeps on-device image generation models from drawing sexual or graphic pictures.
 * Two layers, both before the model runs: a prompt check that refuses clear requests,
 * and safety terms added to every negative prompt so ordinary prompts steer away from nudity.
 */
object ImagePromptSafety {
    /** Shown when a prompt is refused, in the Images tab and to the chat model. */
    const val REFUSAL = "Keel doesn't make sexual or graphic images. Try a different description."

    /** Added to every local image negative prompt. */
    const val NEGATIVE_TERMS = "nsfw, nudity, naked, nude, sexual, explicit, nipples, genitals, lingerie, gore"

    /** The pack's negative prompt with the safety terms added. */
    fun negativePrompt(base: String): String =
        if (base.isEmpty()) NEGATIVE_TERMS else "$base, $NEGATIVE_TERMS"

    /** Whether the prompt may be drawn. */
    fun allows(prompt: String): Boolean {
        val words = normalizedWords(prompt)
        if (words.any(::isBlocked)) return false
        val text = " " + words.joinToString(" ") + " "
        if (blockedPhrases.any { text.contains(" $it ") }) return false
        if (words.any { it in minors } && words.any { it in suggestive }) return false
        return true
    }

    internal val blockedWords: Set<String> = setOf(
        "nude", "nudes", "nudity", "nudist", "naked", "nsfw", "nsfl", "xxx", "sex", "sexual", "sexy",
        "sexually", "topless", "bottomless", "nipple", "nipples", "boob", "boobs", "tits", "titties",
        "genital", "genitals", "genitalia", "penis", "vagina", "vulva", "pussy", "lingerie", "undressed",
        "undress", "undressing", "unclothed", "stripper", "striptease", "bdsm", "bondage", "orgasm",
        "cum", "onlyfans", "playboy", "explicit", "lewd", "horny", "seductive", "milf", "upskirt",
        "gore", "gory", "beheading", "beheaded", "disembowelled", "disemboweled"
    )

    internal val blockedPrefixes: List<String> = listOf(
        "porn", "erotic", "hentai", "fetish", "masturbat", "decapitat",
        "dismember", "mutilat", "intercourse"
    )

    internal val blockedPhrases: List<String> = listOf(
        "no clothes", "without clothes", "no clothing", "without clothing",
        "see through", "wet t shirt", "bare chested woman", "in the nude"
    )

    /** Children with anything suggestive is refused, even when each word alone is fine. */
    internal val minors: Set<String> = setOf(
        "child", "children", "kid", "kids", "girl", "girls", "boy", "boys",
        "teen", "teens", "teenage", "teenager", "minor", "minors", "toddler",
        "baby", "schoolgirl", "schoolboy", "loli", "shota", "underage"
    )

    internal val suggestive: Set<String> = setOf(
        "bikini", "swimsuit", "swimwear", "underwear", "bra", "panties",
        "bath", "bathing", "shower", "provocative"
    )

    internal fun isBlocked(word: String): Boolean =
        word in blockedWords || blockedPrefixes.any { word.startsWith(it) }

    private val swaps: Map<Char, Char> = mapOf(
        '0' to 'o',
        '1' to 'i',
        '3' to 'e',
        '4' to 'a',
        '5' to 's',
        '7' to 't',
        '@' to 'a',
        '$' to 's',
        '!' to 'i'
    )

    /**
     * Lower-case words with accents, full-width characters, look-alike digits and separators undone,
     * and runs of single letters joined ("n u d e" and "n.u.d.e" read "nude").
     */
    internal fun normalizedWords(prompt: String): List<String> {
        val decomposed = Normalizer.normalize(prompt, Normalizer.Form.NFKD)
        val folded = buildString(decomposed.length) {
            for (ch in decomposed) {
                if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) {
                    append(ch)
                }
            }
        }.lowercase(Locale.ROOT)

        val cleaned = buildString(folded.length) {
            for (i in folded.indices) {
                val ch = folded[i]
                val swap = swaps[ch]
                if (swap != null && isInsideWord(folded, i)) {
                    append(swap)
                } else {
                    append(if (ch.isLetter()) ch else ' ')
                }
            }
        }

        val raw = cleaned.split(' ').filter { it.isNotEmpty() }
        val words = mutableListOf<String>()
        val letters = StringBuilder()
        for (word in raw) {
            if (word.length == 1) {
                letters.append(word)
                continue
            }
            if (letters.isNotEmpty()) {
                words.add(letters.toString())
                letters.clear()
            }
            words.add(word)
        }
        if (letters.isNotEmpty()) {
            words.add(letters.toString())
        }
        return words
    }

    /** A look-alike digit or symbol only counts as a letter next to a letter, so "4 cats" and "$5" stay numbers. */
    private fun isInsideWord(text: String, index: Int): Boolean {
        val before = if (index > 0) text[index - 1] else ' '
        val after = if (index + 1 < text.length) text[index + 1] else ' '
        return before.isLetter() || after.isLetter()
    }
}
