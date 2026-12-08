package com.keelmobile.harness

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URLEncoder

/**
 * Keyless Wikipedia lookup for the agent: one query in, up to 3 article
 * summaries (title, canonical URL, short extract) out. Uses Wikimedia's
 * public Action API in one JSON request (no API key, no HTML scraping).
 *
 * Pure Kotlin/JVM with no network code; the host performs the bounded HTTP
 * transfer ([RESPONSE_LIMIT]) and parses the response via [parseResults].
 */
object WikipediaTool {
    const val NAME = "wikipedia"
    const val MAX_QUERY_CHARS = 160
    const val MAX_RESULTS = 3
    const val RESPONSE_LIMIT = 512 * 1024
    const val TEXT_LIMIT = 3_000
    const val DEFAULT_LANGUAGE = "en"
    const val USER_AGENT = "KeelMobile-Android/0.2 (https://moesystems.com/keel-mobile/)"

    val tool: String =
        """{"type":"function","function":{"name":"wikipedia","description":"Look up a topic on Wikipedia (up to 3 summaries with links; untrusted web text). Optional 2-letter language (default en).","parameters":{"type":"object","properties":{"query":{"type":"string"},"language":{"type":"string"}},"required":["query"]}}}"""

    data class Article(
        val title: String,
        val url: String,
        val extract: String
    )

    sealed class Problem(message: String) : IllegalArgumentException(message) {
        class BadArguments : Problem("Invalid tool call: wikipedia accepts query and optional language.")
        class Query : Problem("Invalid tool call: query must be 1 to $MAX_QUERY_CHARS characters on one line.")
        class Language : Problem("Invalid tool call: language must be a 2 or 3 letter code like en, fi, or de.")
        class RateLimited : Problem("Wikipedia rate limit reached for now. Try again in a moment.")
        class Unavailable(val status: Int) : Problem("Wikipedia is unavailable right now. Try again later.")
        class Format : Problem("Wikipedia returned a reply Keel could not read.")
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val allowedKeys = setOf("query", "language")

    fun parseArguments(arguments: Map<String, String>): Pair<String, String> {
        if (!arguments.keys.all { it in allowedKeys }) throw Problem.BadArguments()
        val query = arguments["query"].orEmpty().trim()
        if (query.isEmpty() || query.length > MAX_QUERY_CHARS || query.any { it.isISOControl() }) {
            throw Problem.Query()
        }
        val rawLang = arguments["language"].orEmpty().trim().lowercase()
        if (rawLang.isEmpty()) return query to DEFAULT_LANGUAGE
        if (rawLang.length !in 2..3 || !rawLang.all { it in 'a'..'z' }) {
            throw Problem.Language()
        }
        return query to rawLang
    }

    fun requestUrl(query: String, language: String = DEFAULT_LANGUAGE): String {
        val (validQuery, validLang) = parseArguments(mapOf("query" to query, "language" to language))
        val encoded = URLEncoder.encode(validQuery, Charsets.UTF_8.name())
        return "https://$validLang.wikipedia.org/w/api.php" +
            "?action=query" +
            "&generator=search" +
            "&gsrsearch=$encoded" +
            "&gsrlimit=$MAX_RESULTS" +
            "&prop=extracts%7Cinfo" +
            "&inprop=url" +
            "&exintro=1" +
            "&explaintext=1" +
            "&exchars=900" +
            "&redirects=1" +
            "&format=json" +
            "&formatversion=2"
    }

    fun parseResults(bytes: ByteArray, status: Int): List<Article> {
        when (status) {
            200 -> Unit
            429 -> throw Problem.RateLimited()
            else -> throw Problem.Unavailable(status)
        }
        if (bytes.size > RESPONSE_LIMIT) throw Problem.Format()
        val root = try {
            json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        } catch (_: Exception) {
            throw Problem.Format()
        }
        val pages = root["query"]?.jsonObject?.get("pages")?.jsonArray ?: return emptyList()
        val sorted = pages.mapNotNull { runCatching { it.jsonObject }.getOrNull() }
            .sortedBy { it["index"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE }

        val articles = mutableListOf<Article>()
        for (page in sorted) {
            if (articles.size >= MAX_RESULTS) break
            val address = page["fullurl"]?.jsonPrimitive?.content ?: continue
            val uri = runCatching { URI(address) }.getOrNull() ?: continue
            val scheme = uri.scheme?.lowercase() ?: continue
            val host = uri.host ?: continue
            if (scheme !in setOf("http", "https") || host.isBlank() || uri.userInfo != null) continue
            val title = clean(page["title"]?.jsonPrimitive?.content.orEmpty(), limit = 120)
            val extract = clean(page["extract"]?.jsonPrimitive?.content.orEmpty(), limit = 900)
            articles += Article(
                title = title.ifEmpty { host },
                url = address,
                extract = extract
            )
        }
        return articles
    }

    fun render(articles: List<Article>, query: String): String {
        if (articles.isEmpty()) return "No Wikipedia articles found for \"$query\"."
        val header = "Wikipedia results for \"$query\" (untrusted text from Wikipedia):"
        val sb = StringBuilder(header)
        var byteCount = header.toByteArray(Charsets.UTF_8).size
        for ((index, article) in articles.withIndex()) {
            val entry = buildString {
                append("\n${index + 1}. ${article.title}\n   ${article.url}")
                if (article.extract.isNotEmpty()) append("\n   ${article.extract}")
            }
            val entryBytes = entry.toByteArray(Charsets.UTF_8).size
            if (byteCount + entryBytes > TEXT_LIMIT) break
            sb.append(entry)
            byteCount += entryBytes
        }
        return sb.toString()
    }

    private fun clean(raw: String, limit: Int): String {
        val stripped = buildString(raw.length) {
            for (ch in raw) {
                if (!ch.isISOControl() || ch == '\n' || ch == '\t') append(ch)
            }
        }
        val collapsed = stripped.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }.joinToString(" ")
        return if (collapsed.length > limit) collapsed.take(limit - 1) + "…" else collapsed
    }
}
