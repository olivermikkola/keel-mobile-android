package com.keelmobile.android.data

import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

internal object OfflineVoice {
    fun chooseVoice(voices: Set<Voice>, locale: Locale): Voice? = voices.asSequence()
        .filter {
            !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() &&
                it.locale.language == locale.language
        }
        .sortedWith(compareByDescending<Voice> { it.locale == locale }.thenByDescending { it.quality }.thenBy { it.name })
        .firstOrNull()

    fun spokenChunks(text: String, maxChars: Int): List<String> = buildList {
        require(maxChars >= 2)
        var remaining = text.trim()
        while (remaining.length > maxChars) {
            var end = remaining.take(maxChars).indexOfLast(Char::isWhitespace)
            if (end < maxChars / 2) {
                end = maxChars
                if (remaining[end - 1].isHighSurrogate() && remaining[end].isLowSurrogate()) end--
            }
            add(remaining.take(end))
            remaining = remaining.substring(end).trimStart()
        }
        if (remaining.isNotEmpty()) add(remaining)
    }

    fun recognitionError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
            "Install offline speech recognition for your language in Android settings."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow microphone access to dictate."
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            "No speech was recognized. Tap the microphone to try again."
        else -> "Offline dictation stopped. Tap the microphone to try again."
    }
}
