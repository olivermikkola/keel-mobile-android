package com.keelmobile.harness

import java.net.URI
import java.util.Locale

/**
 * Which web pages `read_url` may open in a chat: only addresses the user
 * wrote in their own messages. File contents, tool results and earlier
 * replies are untrusted; if they could choose an address, a planted line
 * could send the chat's files out in a query string.
 */
object WebAddress {
    const val MAX_URL_BYTES = 4096

    const val REFUSAL =
        "Not opened: read_url opens only web addresses the user wrote in this chat. Ask the user for the address."

    private val expression = Regex(
        """(?i)(?<![\p{L}\p{N}_@./-])(?:https?://[^\s<>"`]+|(?:[\p{L}\p{N}-]+\.)+[\p{L}\p{N}-]+(?::[0-9]+)?(?:[/?#][^\s<>"`]+)?)"""
    )
    private val schemePrefix = Regex("""(?i)\Ahttps?://""")

    /** Validates that [value] is an http(s) URL within size limits with a host and no embedded credentials. */
    fun validatedUri(value: String): URI? {
        if (value.toByteArray(Charsets.UTF_8).size > MAX_URL_BYTES) return null
        val uri = try {
            URI(value)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host ?: return null
        if (host.isEmpty() || uri.rawUserInfo != null) return null
        return uri
    }

    /** Conservative check for whether Chat might need its link-reading tool. */
    fun containsAddress(messages: List<String>): Boolean =
        messages.any { expression.containsMatchIn(it) }

    /**
     * Match a complete address from user text. Host names ignore case;
     * paths and queries do not. A missing root slash is equivalent, and a
     * bare domain may use HTTP or HTTPS. An explicit scheme must be kept.
     */
    fun userWrote(address: String, userMessages: List<String>): Boolean {
        val requested = canonical(address) ?: return false
        for (message in userMessages) {
            for (match in expression.findAll(message)) {
                var candidate = match.value
                // Prose punctuation and a Markdown wrapper are not part of a link.
                while (candidate.isNotEmpty() && candidate.last() in ".,;!") {
                    candidate = candidate.dropLast(1)
                }
                for ((opening, closing) in listOf('(' to ')', '[' to ']', '{' to '}')) {
                    while (candidate.endsWith(closing) &&
                        candidate.count { it == closing } > candidate.count { it == opening }
                    ) {
                        candidate = candidate.dropLast(1)
                    }
                }
                if (!schemePrefix.containsMatchIn(candidate)) {
                    candidate = "${requested.scheme}://$candidate"
                }
                if (canonical(candidate) == requested) return true
            }
        }
        return false
    }

    private data class CanonicalAddress(
        val scheme: String,
        val host: String,
        val port: Int,
        val path: String,
        val query: String?
    )

    private fun canonical(text: String): CanonicalAddress? {
        val uri = validatedUri(text) ?: return null
        val scheme = uri.scheme.lowercase(Locale.ROOT)
        val host = uri.host.lowercase(Locale.ROOT)
        val port = if (uri.port != -1) uri.port else if (scheme == "https") 443 else 80
        val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        return CanonicalAddress(
            scheme = scheme,
            host = host,
            port = port,
            path = path,
            query = uri.rawQuery
        )
    }
}
