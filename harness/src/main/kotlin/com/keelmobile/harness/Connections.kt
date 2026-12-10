package com.keelmobile.harness

import kotlinx.serialization.Serializable
import java.net.URI
import kotlin.math.sqrt

/**
 * URL allowlist and safe bounded text extraction for `read_url`.
 * Only URLs explicitly written by the user or returned by an approved web_search may be opened.
 */
object ReadUrl {
    const val MAX_RETURN_CHARS = 6_000
    private val URL_REGEX = Regex("""https?://[^\s<>")'\]]+""", RegexOption.IGNORE_CASE)
    private val SCRIPT_STYLE = Regex("""<(script|style|noscript)[^>]*>[\s\S]*?</\1>""", RegexOption.IGNORE_CASE)
    private val TAGS = Regex("""<[^>]+>""")

    fun extractAllowedUrls(messages: List<String>): Set<String> =
        messages.flatMap { text -> URL_REGEX.findAll(text).map { it.value.trimEnd('.', ',', ';', ')') } }.toSet()

    fun isAllowed(url: String, allowedUrls: Set<String>): Boolean {
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (parsed.scheme?.lowercase() !in setOf("http", "https")) return false
        val host = parsed.host?.lowercase()?.trim('[', ']') ?: return false
        if (isPrivateOrLocalHost(host)) return false
        return url.trim() in allowedUrls
    }

    private fun isPrivateOrLocalHost(host: String): Boolean {
        if (host.isEmpty() || host == "localhost" || host == "0.0.0.0" || host == "::1" || host == "::") return true
        if (host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".localhost")) return true
        if (host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.") ||
            host.startsWith("169.254.") || host.startsWith("0.")
        ) return true
        // 172.16.0.0/12
        if (host.startsWith("172.")) {
            val second = host.split('.').getOrNull(1)?.toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        // 100.64.0.0/10 (CGNAT / Tailscale)
        if (host.startsWith("100.")) {
            val second = host.split('.').getOrNull(1)?.toIntOrNull()
            if (second != null && second in 64..127) return true
        }
        // IPv6 link-local (fe80::/10) and ULA (fc00::/7)
        if (host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) return true
        return false
    }

    fun htmlToBoundedText(html: String, maxChars: Int = MAX_RETURN_CHARS): String {
        val noScripts = SCRIPT_STYLE.replace(html, " ")
        val stripped = TAGS.replace(noScripts, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("[ \t]+"), " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return if (stripped.length <= maxChars) stripped
        else stripped.take(maxChars) + "\n…[truncated at $maxChars chars]"
    }
}

object WebSearch {
    const val MAX_RESULTS = 6
    const val RESPONSE_LIMIT = 512 * 1024

    val tool: String =
        """{"type":"function","function":{"name":"web_search","description":"Search the web (Brave Search when configured, otherwise DuckDuckGo). Always asks the user to approve the exact query before sending anything. Returns titles, URLs and short snippets.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}}"""

    @Serializable
    data class ResultItem(
        val title: String,
        val url: String,
        val snippet: String
    )

    private val DDG_LINK_REGEX = Regex(
        """<a\b[^>]*\bclass=["'][^"']*\bresult__a\b[^"']*["'][^>]*\bhref=["']([^"']+)["'][^>]*>([\s\S]*?)</a>""",
        RegexOption.IGNORE_CASE
    )
    private val DDG_ALT_LINK_REGEX = Regex(
        """<a\b[^>]*\bhref=["']([^"']+)["'][^>]*\bclass=["'][^"']*\bresult__a\b[^"']*["'][^>]*>([\s\S]*?)</a>""",
        RegexOption.IGNORE_CASE
    )
    private val DDG_SNIPPET_REGEX = Regex(
        """<(?:a|div|span)\b[^>]*\bclass=["'][^"']*\bresult__snippet\b[^"']*["'][^>]*>([\s\S]*?)</(?:a|div|span)>""",
        RegexOption.IGNORE_CASE
    )
    private val HTML_TAG_REGEX = Regex("<[^>]+>")

    /**
     * Parses results from `https://html.duckduckgo.com/html/` HTML, handling both
     * single- and double-quoted attributes, decoding `uddg` redirect targets, and
     * stripping HTML tags/entities.
     */
    fun parseDuckDuckGoHtml(html: String, status: Int, count: Int = MAX_RESULTS): List<ResultItem> {
        when (status) {
            200 -> Unit
            202, 403 -> throw IllegalStateException("DuckDuckGo requested a bot check. Try again later or add a Brave Search API key.")
            429 -> throw IllegalStateException("Web search rate limit reached. Try again shortly.")
            else -> throw IllegalStateException("DuckDuckGo search failed (HTTP $status).")
        }
        if (html.toByteArray(Charsets.UTF_8).size > RESPONSE_LIMIT) {
            throw IllegalStateException("DuckDuckGo returned an oversized response.")
        }
        val lower = html.lowercase()
        if ("anomaly-modal" in lower || "bots use duckduckgo" in lower || "challenge-form" in lower || "cc=botnet" in lower) {
            throw IllegalStateException("DuckDuckGo requested a bot check. Try again later or add a Brave Search API key.")
        }
        val limit = count.coerceIn(1, MAX_RESULTS)
        var linkMatches = DDG_LINK_REGEX.findAll(html).toList()
        if (linkMatches.isEmpty()) {
            linkMatches = DDG_ALT_LINK_REGEX.findAll(html).toList()
        }
        val snippetMatches = DDG_SNIPPET_REGEX.findAll(html).toList()
        val results = mutableListOf<ResultItem>()
        val seen = mutableSetOf<String>()

        for ((idx, match) in linkMatches.withIndex()) {
            if (results.size >= limit) break
            val rawHref = decodeEntities(match.groupValues[1])
            val resolved = decodeDuckDuckGoUrl(rawHref) ?: continue
            if (!seen.add(resolved)) continue
            val title = plainHtml(match.groupValues[2], 120)
            val nextStart = if (idx + 1 < linkMatches.size) linkMatches[idx + 1].range.first else html.length
            val snippetMatch = snippetMatches.firstOrNull {
                it.range.first > match.range.first && it.range.first < nextStart
            }
            val snippet = snippetMatch?.let { plainHtml(it.groupValues[1], 300) }.orEmpty()
            val fallbackTitle = runCatching { URI(resolved).host }.getOrNull().orEmpty().ifEmpty { resolved }
            results += ResultItem(title = title.ifEmpty { fallbackTitle }, url = resolved, snippet = snippet)
        }
        return results
    }

    /**
     * Decodes DuckDuckGo `/l/?uddg=...` redirect URLs or direct http(s) URLs.
     * Rejects ad redirects (`/y.js`), non-http(s) schemes, and URLs with credentials.
     */
    fun decodeDuckDuckGoUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val candidate = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "https://html.duckduckgo.com$trimmed"
            else -> trimmed
        }
        val parsed = runCatching { URI(candidate) }.getOrNull() ?: return null
        val host = parsed.host?.lowercase() ?: return null
        if (host.endsWith("duckduckgo.com")) {
            if (parsed.rawPath?.contains("/y.js") == true) return null
            val query = parsed.rawQuery ?: return null
            val uddg = query.split('&')
                .mapNotNull { part ->
                    val eq = part.indexOf('=')
                    if (eq < 0) null
                    else part.substring(0, eq) to part.substring(eq + 1)
                }
                .firstOrNull { it.first == "uddg" }
                ?.second
                ?: return null
            val decoded = runCatching { java.net.URLDecoder.decode(uddg, Charsets.UTF_8.name()) }.getOrNull()
                ?: return null
            return validatedWebUrl(decoded)
        }
        return validatedWebUrl(candidate)
    }

    private fun validatedWebUrl(raw: String): String? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        if (uri.userInfo != null) return null
        return uri.toString()
    }

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")
        .replace("&nbsp;", " ")

    private fun plainHtml(raw: String, limit: Int): String {
        val cleaned = decodeEntities(HTML_TAG_REGEX.replace(raw, " "))
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.length <= limit) cleaned else cleaned.take(limit - 1).trimEnd() + "…"
    }

    fun formatResults(query: String, items: List<ResultItem>): String {
        if (items.isEmpty()) return "No web results found for \"$query\"."
        return buildString {
            append("Web search results for \"$query\" (untrusted data):\n")
            items.take(8).forEachIndexed { i, item ->
                append("${i + 1}. ${item.title}\n   URL: ${item.url}\n   ${item.snippet}\n")
            }
        }.trimEnd()
    }
}

@Serializable
data class McpToolDef(
    val toolName: String,
    val remoteName: String,
    val description: String,
    val readOnly: Boolean,
    val schemaLine: String,
    val parameters: List<McpParameter> = emptyList()
)

@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val endpointUrl: String,
    val requiresAuth: Boolean,
    val enabled: Boolean = false,
    val tools: List<McpToolDef> = emptyList()
)

object McpConnector {
    const val MAX_TOOLS_PER_CONNECTOR = 5

    fun isConnectorCall(name: String): Boolean = name.startsWith("mcp_")

    val builtinCatalog: List<McpServerConfig> = listOf(
        McpServerConfig("huggingface", "Hugging Face", "https://huggingface.co/mcp", requiresAuth = false),
        McpServerConfig("context7", "Context7", "https://mcp.context7.com/mcp", requiresAuth = false),
        McpServerConfig("deepwiki", "DeepWiki", "https://mcp.deepwiki.com/mcp", requiresAuth = false),
        McpServerConfig("mslearn", "Microsoft Learn", "https://learn.microsoft.com/api/mcp", requiresAuth = false),
        McpServerConfig("notion", "Notion", "https://mcp.notion.com/mcp", requiresAuth = true),
        McpServerConfig("linear", "Linear", "https://mcp.linear.app/mcp", requiresAuth = true),
        McpServerConfig("sentry", "Sentry", "https://mcp.sentry.dev/mcp", requiresAuth = true)
    )
}

/**
 * Caps active tool schemas for small models (<= 5 tools) while preserving core workspace tools.
 */
object DynamicToolSelector {
    const val MAX_ACTIVE_TOOLS = 5

    fun select(prompt: String, availableSchemaLines: List<String>, maxTools: Int = MAX_ACTIVE_TOOLS): List<String> {
        if (availableSchemaLines.size <= maxTools) return availableSchemaLines
        val lower = prompt.lowercase()
        val scored = availableSchemaLines.map { line ->
            val name = AgentPrompt.toolName(line)
            val score = scoreTool(name, lower)
            Triple(score, name, line)
        }.sortedWith(compareByDescending<Triple<Int, String, String>> { it.first }.thenBy { it.second })

        val selected = scored.take(maxTools).map { it.third }
        return selected
    }

    private fun scoreTool(name: String, lowerPrompt: String): Int {
        var score = 0
        val keywords: Map<String, List<String>> = mapOf(
            "run_sql" to listOf("csv", "table", "sql", "sum", "average", "total", "row", "column", "count", "group", "sheet"),
            "run_js" to listOf("script", "javascript", "transform", "parse", "json", "sort"),
            "calculate" to listOf("calculate", "compute", "convert", "percent", "%", "sqrt", "celsius", "fahrenheit", "miles", "km", "kg", "pounds"),
            "weather" to listOf("weather", "forecast", "temperature", "rain", "snow", "umbrella", "sunny", "cloudy", "windy", "degrees"),
            "wikipedia" to listOf("wikipedia", "wiki", "who is", "what is", "history of", "biography", "encyclopedia", "population", "capital of"),
            "maps_search" to listOf("maps", "directions", "nearby", "near me", "restaurant", "cafe", "hotel", "pharmacy", "address of", "where is", "museum"),
            "search_repo" to listOf("find", "search", "where", "grep", "locate", "symbol"),
            "read_file" to listOf("read", "open", "show", "inspect", "file", "lines"),
            "list_files" to listOf("list", "files", "folder", "directory", "what files"),
            "propose_edit" to listOf("edit", "fix", "change", "update", "replace", "modify", "refactor"),
            "create_file" to listOf("create", "make", "build", "write", "generate", "new file", "html", "page", "slides", "deck", "flashcards"),
            "read_url" to listOf("http://", "https://", "link", "webpage", "url", "article"),
            "web_search" to listOf("search the web", "latest", "news", "look up online", "google", "web"),
            "github_repos" to listOf("github", "repo", "repository", "repositories"),
            "github_open" to listOf("github", "open repo", "repository"),
            "remember" to listOf("remember", "my name", "i prefer", "always use"),
            "recall" to listOf("earlier", "previous chat", "last time", "before", "recall")
        )
        keywords[name]?.forEach { kw -> if (kw in lowerPrompt) score += 10 }
        if (name in setOf("list_files", "read_file", "search_repo")) score += 2
        if (McpConnector.isConnectorCall(name)) {
            val stem = name.removePrefix("mcp_").replace('_', ' ')
            if (stem.split(' ').any { it.length > 2 && it in lowerPrompt }) score += 15
        }
        return score
    }
}

object GitHubTools {
    val listTool: String =
        """{"type":"function","function":{"name":"github_repos","description":"List the user's connected GitHub repositories.","parameters":{"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":30}},"required":[]}}}"""

    val openTool: String =
        """{"type":"function","function":{"name":"github_open","description":"Open one of the user's GitHub repositories into this chat workspace, pinned to its default branch commit.","parameters":{"type":"object","properties":{"repository":{"type":"string"}},"required":["repository"]}}}"""
}

/**
 * Local semantic recall over earlier chats and generated files using cosine similarity.
 */
object Recall {
    const val MAX_RESULTS = 5
    const val PASSAGE_MAX_CHARS = 600

    val tool: String =
        """{"type":"function","function":{"name":"recall","description":"Search earlier chats and files Keel created by meaning. Returns up to 5 relevant passages with their sources.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}}"""

    data class Passage(
        val source: String,
        val text: String,
        val vector: FloatArray
    )

    fun chunkLines(text: String, maxChars: Int = PASSAGE_MAX_CHARS): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        for (line in text.lines()) {
            if (buf.isNotEmpty() && buf.length + line.length + 1 > maxChars) {
                out += buf.toString().trim()
                buf.setLength(0)
            }
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line.take(maxChars))
        }
        if (buf.isNotBlank()) out += buf.toString().trim()
        return out
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom == 0.0) 0f else (dot / denom).toFloat()
    }

    fun rank(queryVector: FloatArray, passages: List<Passage>, topK: Int = MAX_RESULTS): List<Pair<Passage, Float>> =
        passages.map { it to cosineSimilarity(queryVector, it.vector) }
            .filter { it.second > 0.1f }
            .sortedByDescending { it.second }
            .take(topK)
}
