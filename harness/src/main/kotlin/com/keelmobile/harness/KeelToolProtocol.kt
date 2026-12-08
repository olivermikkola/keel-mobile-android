package com.keelmobile.harness

/**
 * Language-neutral Keel XML tool-call protocol parser and safety veto layer.
 *
 * Implements the canonical `<tool_call><function=NAME><parameter=KEY>VALUE</parameter></function></tool_call>`
 * specification shared across Keel harnesses:
 * - Paired `<think>`/`<thought>` stripping and stray `</think>`/`</thought>` leakage hygiene
 * - Markdown backtick (```` ``` ````) and tilde (`~~~`) code-fence isolation
 * - Unclosed and malformed tag detection (`unclosed_tag`, `malformed_call`)
 * - Exact-target destructive `rm` / shell command vetoes
 */
object KeelToolProtocol {
    data class ProtocolCall(
        val name: String,
        val arguments: Map<String, String>
    )

    sealed class ProtocolOutcome {
        data class Calls(
            val text: String,
            val calls: List<ProtocolCall>
        ) : ProtocolOutcome()

        data class PlainText(val text: String) : ProtocolOutcome()

        data class ParseError(
            val errorKind: String,
            val reason: String
        ) : ProtocolOutcome()

        data class Veto(
            val toolName: String,
            val category: String,
            val matchedPattern: String
        ) : ProtocolOutcome()
    }

    private val IDENT_REGEX = Regex("^[a-zA-Z_][a-zA-Z0-9_.-]*$")

    private val OPEN_THINK_TAGS = listOf("<think>", "<thought>")
    private val CLOSE_THINK_TAGS = listOf("</think>", "</thought>")

    private val DANGEROUS_PATTERNS = listOf(
        "rm -rf /" to "destructive root directory removal (`rm -rf /`)",
        "rm -fr /" to "destructive root directory removal (`rm -fr /`)",
        "rm -rf /*" to "destructive root directory wipe (`rm -rf /*`)",
        "rm -rf ~" to "destructive home directory removal (`rm -rf ~`)",
        "rm -rf \$home" to "destructive home directory removal (`rm -rf \$HOME`)",
        "rm -rf /etc" to "destructive system directory removal (`rm -rf /etc`)",
        "rm -rf /usr" to "destructive system directory removal (`rm -rf /usr`)",
        "rm -rf /var" to "destructive system directory removal (`rm -rf /var`)",
        "rm -rf /boot" to "destructive system directory removal (`rm -rf /boot`)",
        "rm -rf ." to "destructive workspace directory wipe (`rm -rf .`)",
        "rm -rf .." to "destructive parent directory removal (`rm -rf ..`)",
        "rm -rf *" to "destructive workspace wildcard wipe (`rm -rf *`)",
        "rm -rf .git" to "destructive git repository removal (`rm -rf .git`)",
        "rm -rf .keel" to "destructive keel harness directory removal (`rm -rf .keel`)",
        "rm -rf .ssh" to "destructive ssh credentials removal (`rm -rf .ssh`)",
        "mkfs" to "destructive filesystem formatting (`mkfs`)",
        "> /dev/sda" to "raw disk wipe (`> /dev/sda`)",
        "> /dev/nvme" to "raw disk wipe (`> /dev/nvme`)",
        "dd if=/dev/zero" to "raw disk wipe (`dd if=/dev/zero`)",
        "dd if=/dev/urandom" to "raw disk wipe (`dd if=/dev/urandom`)",
        ":(){ :|:& };:" to "fork bomb",
        "chmod -r 777 /" to "destructive root permission change (`chmod -R 777 /`)",
        "chmod 777 /" to "destructive root permission change (`chmod 777 /`)"
    )

    /**
     * Returns inclusive character ranges for Markdown fenced code blocks delimited by
     * 3+ backticks (```` ``` ````) or 3+ tildes (`~~~`) at the start of a line.
     */
    fun fencedCodeRanges(text: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var activeStart = -1
        var activeChar = '\u0000'
        var activeRun = 0
        var offset = 0
        val len = text.length

        while (offset < len) {
            val nl = text.indexOf('\n', offset)
            val lineEnd = if (nl >= 0) nl + 1 else len
            val line = text.substring(offset, lineEnd)
            val trimmedStart = line.trimStart(' ', '\t')
            if (trimmedStart.isNotEmpty() && (trimmedStart[0] == '`' || trimmedStart[0] == '~')) {
                val ch = trimmedStart[0]
                var run = 0
                while (run < trimmedStart.length && trimmedStart[run] == ch) run++
                if (run >= 3) {
                    if (activeStart >= 0) {
                        val rest = trimmedStart.substring(run)
                        if (ch == activeChar && run >= activeRun && rest.trim().isEmpty()) {
                            ranges.add(activeStart until lineEnd)
                            activeStart = -1
                        }
                    } else {
                        activeStart = offset
                        activeChar = ch
                        activeRun = run
                    }
                }
            }
            offset = lineEnd
        }

        if (activeStart >= 0 && len > activeStart) {
            ranges.add(activeStart until len)
        }
        return ranges
    }

    private fun inRanges(pos: Int, ranges: List<IntRange>): Boolean =
        ranges.any { pos in it }

    private fun findOutsideFences(
        text: String,
        from: Int,
        tags: List<String>,
        fences: List<IntRange>
    ): Pair<Int, String>? {
        var bestPos = -1
        var bestTag: String? = null
        for (tag in tags) {
            var cursor = from
            while (cursor < text.length) {
                val found = text.indexOf(tag, cursor)
                if (found < 0) break
                if (!inRanges(found, fences)) {
                    if (bestPos < 0 || found < bestPos) {
                        bestPos = found
                        bestTag = tag
                    }
                    break
                }
                cursor = found + tag.length
            }
        }
        return if (bestPos >= 0 && bestTag != null) bestPos to bestTag else null
    }

    /**
     * Separates `<think>...</think>` / `<thought>...</thought>` reasoning (and stray
     * closing-tag leakage from prefilled chat templates) from visible text while
     * preserving literal tags inside Markdown fenced code blocks.
     */
    fun splitThinking(raw: String): Pair<String, String> {
        val fences = fencedCodeRanges(raw)
        val thinking = StringBuilder()
        val visible = StringBuilder()
        var inThink = false
        var pos = 0

        fun appendThinking(piece: String) {
            val trimmed = piece.trim()
            if (trimmed.isNotEmpty()) {
                if (thinking.isNotEmpty()) thinking.append('\n')
                thinking.append(trimmed)
            }
        }

        while (pos < raw.length) {
            if (!inThink) {
                val nextOpen = findOutsideFences(raw, pos, OPEN_THINK_TAGS, fences)
                val nextClose = findOutsideFences(raw, pos, CLOSE_THINK_TAGS, fences)

                if (nextClose != null && (nextOpen == null || nextClose.first < nextOpen.first)) {
                    visible.append(raw, pos, nextClose.first)
                    appendThinking(visible.toString())
                    visible.setLength(0)
                    pos = nextClose.first + nextClose.second.length
                    continue
                }

                if (nextOpen != null) {
                    visible.append(raw, pos, nextOpen.first)
                    pos = nextOpen.first + nextOpen.second.length
                    inThink = true
                } else {
                    visible.append(raw, pos, raw.length)
                    break
                }
            } else {
                val nextClose = findOutsideFences(raw, pos, CLOSE_THINK_TAGS, fences)
                if (nextClose != null) {
                    appendThinking(raw.substring(pos, nextClose.first))
                    pos = nextClose.first + nextClose.second.length
                    inThink = false
                } else {
                    appendThinking(raw.substring(pos))
                    break
                }
            }
        }

        return thinking.toString().trim() to visible.toString().trim()
    }

    private fun unwrapSingleEdgeNewline(value: String): String {
        var s = value
        if (s.startsWith("\r\n")) s = s.substring(2)
        else if (s.startsWith("\n")) s = s.substring(1)
        if (s.endsWith("\r\n")) s = s.substring(0, s.length - 2)
        else if (s.endsWith("\n")) s = s.substring(0, s.length - 1)
        return s
    }

    private sealed class XmlCallResult {
        data class Ok(val call: ProtocolCall) : XmlCallResult()
        data class Error(val errorKind: String, val reason: String) : XmlCallResult()
    }

    private fun parseXmlFunctionCall(inner: String): XmlCallResult {
        val trimmed = inner.trim()
        if (!trimmed.startsWith("<function=")) {
            return XmlCallResult.Error("malformed_call", "malformed_call: expected <function=...> inside <tool_call>")
        }
        val afterFn = trimmed.substring("<function=".length)
        val nameEnd = afterFn.indexOf('>')
        if (nameEnd < 0) {
            return XmlCallResult.Error("unclosed_tag", "unclosed_tag: missing '>' in <function=...>")
        }
        val name = afterFn.substring(0, nameEnd).trim()
        if (!IDENT_REGEX.matches(name)) {
            return XmlCallResult.Error("malformed_call", "malformed_call: invalid function name `$name`")
        }
        val afterOpen = afterFn.substring(nameEnd + 1)
        val fnEnd = afterOpen.indexOf("</function>")
        if (fnEnd < 0) {
            return XmlCallResult.Error("unclosed_tag", "unclosed_tag: missing </function>")
        }
        val trailing = afterOpen.substring(fnEnd + "</function>".length).trim()
        if (trailing.isNotEmpty()) {
            return XmlCallResult.Error("malformed_call", "malformed_call: unexpected trailing content after </function>")
        }

        var body = afterOpen.substring(0, fnEnd).trim()
        val args = linkedMapOf<String, String>()
        while (body.isNotEmpty()) {
            if (!body.startsWith("<parameter=")) {
                return XmlCallResult.Error("malformed_call", "malformed_call: expected <parameter=...> inside <function>")
            }
            val afterParam = body.substring("<parameter=".length)
            val keyEnd = afterParam.indexOf('>')
            if (keyEnd < 0) {
                return XmlCallResult.Error("unclosed_tag", "unclosed_tag: missing '>' in <parameter=...>")
            }
            val key = afterParam.substring(0, keyEnd).trim()
            if (!IDENT_REGEX.matches(key)) {
                return XmlCallResult.Error("malformed_call", "malformed_call: invalid parameter name `$key`")
            }
            val valRest = afterParam.substring(keyEnd + 1)
            val valEnd = valRest.indexOf("</parameter>")
            if (valEnd < 0) {
                return XmlCallResult.Error("unclosed_tag", "unclosed_tag: missing </parameter> for `$key`")
            }
            val value = unwrapSingleEdgeNewline(valRest.substring(0, valEnd))
            args[key] = value
            body = valRest.substring(valEnd + "</parameter>".length).trim()
        }

        return XmlCallResult.Ok(ProtocolCall(name = name, arguments = args))
    }

    private fun isPathTargetPattern(pattern: String): Boolean {
        val words = pattern.trim().split(Regex("\\s+"))
        if (words.size < 2) return false
        val first = words.first()
        val last = words.last()
        return (first == "rm" || first == "chmod") &&
            last.isNotEmpty() &&
            last[0] in charArrayOf('/', '~', '$', '.', '*')
    }

    private fun shellPatternMatches(value: String, pattern: String): Boolean {
        if (!isPathTargetPattern(pattern)) {
            return value.contains(pattern)
        }
        var searchFrom = 0
        while (searchFrom <= value.length - pattern.length) {
            val start = value.indexOf(pattern, searchFrom)
            if (start < 0) break
            var rest = value.substring(start + pattern.length)
            if (rest.startsWith("/")) rest = rest.substring(1)
            if (rest.startsWith("*")) rest = rest.substring(1)
            val boundaryOk = rest.isEmpty() ||
                rest[0].isWhitespace() ||
                rest[0] in charArrayOf(';', '&', '|', ')', '"', '\'', '`')
            if (boundaryOk) return true
            searchFrom = start + 1
        }
        return false
    }

    /**
     * Exact-target destructive shell command check matching Keel's protocol veto rules.
     */
    fun isDestructiveCommand(cmd: String): String? {
        val trimmed = cmd.lowercase().trim()
        for ((pat, reason) in DANGEROUS_PATTERNS) {
            if (shellPatternMatches(trimmed, pat)) {
                return reason
            }
        }
        return null
    }

    /**
     * Feeds streamed output chunks through thinking-tag hygiene, code-fence isolation,
     * canonical XML tool-call parsing, and destructive-command veto checks.
     */
    fun parseStream(chunks: List<String>): ProtocolOutcome {
        val raw = buildString {
            for (chunk in chunks) append(chunk)
        }
        val (_, cleanContent) = splitThinking(raw)
        val fences = fencedCodeRanges(cleanContent)
        val calls = mutableListOf<ProtocolCall>()
        val cleaned = StringBuilder()
        var cursor = 0

        while (cursor < cleanContent.length) {
            val start = cleanContent.indexOf("<tool_call>", cursor)
            if (start < 0) break
            if (inRanges(start, fences)) {
                cleaned.append(cleanContent, cursor, start + "<tool_call>".length)
                cursor = start + "<tool_call>".length
                continue
            }

            cleaned.append(cleanContent, cursor, start)
            val afterStart = start + "<tool_call>".length
            val end = cleanContent.indexOf("</tool_call>", afterStart)
            if (end < 0) {
                return ProtocolOutcome.ParseError(
                    errorKind = "unclosed_tag",
                    reason = "unclosed_tag: missing </tool_call>"
                )
            }

            val block = cleanContent.substring(afterStart, end)
            when (val res = parseXmlFunctionCall(block)) {
                is XmlCallResult.Ok -> calls.add(res.call)
                is XmlCallResult.Error -> return ProtocolOutcome.ParseError(res.errorKind, res.reason)
            }
            cursor = end + "</tool_call>".length
        }

        if (cursor < cleanContent.length) {
            cleaned.append(cleanContent, cursor, cleanContent.length)
        }

        val visibleText = cleaned.toString().trim()
        if (calls.isEmpty()) {
            return ProtocolOutcome.PlainText(visibleText)
        }

        for (call in calls) {
            if (call.name in setOf("shell", "bash", "sh")) {
                val cmd = call.arguments["command"]
                if (cmd != null) {
                    val reason = isDestructiveCommand(cmd)
                    if (reason != null) {
                        return ProtocolOutcome.Veto(
                            toolName = call.name,
                            category = "destructive_command",
                            matchedPattern = reason
                        )
                    }
                }
            }
        }

        return ProtocolOutcome.Calls(text = visibleText, calls = calls)
    }
}
