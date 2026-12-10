package com.keelmobile.harness

import kotlinx.serialization.Serializable

/**
 * Tracks what a chat's context holds to guard outbound calls against prompt
 * injection (the lethal trifecta: private data + outside untrusted text +
 * outbound call). Parity with iOS `TurnTaint`.
 *
 * Once a chat holds both private data and outside text, every outbound call
 * targeting a different destination escalates to [Gate.ASK_EVERY_TIME] and
 * "Always allow" cannot bypass it.
 */
@Serializable
data class TurnTaint(
    val privateOrigins: Set<String> = emptySet(),
    val outsideText: Boolean = false
) {
    val isEmpty: Boolean get() = privateOrigins.isEmpty() && !outsideText
    val hasPrivateData: Boolean get() = privateOrigins.isNotEmpty()

    fun merged(other: TurnTaint): TurnTaint = TurnTaint(
        privateOrigins = privateOrigins + other.privateOrigins,
        outsideText = outsideText || other.outsideText
    )

    enum class Gate {
        /** Run without asking. */
        RUN,
        /** Ask; the user may choose "Always allow". */
        ASK,
        /** Ask every time with no "Always allow" bypass. */
        ASK_EVERY_TIME
    }

    /**
     * Decides how to gate a call sending model-chosen arguments to [destination].
     * Only private data from an origin other than [destination] escalates.
     */
    fun gate(destination: String, needsApproval: Boolean, alwaysAllowed: Boolean): Gate {
        val carried = privateOrigins - destination
        if (outsideText && carried.isNotEmpty()) return Gate.ASK_EVERY_TIME
        if (needsApproval) return Gate.ASK
        if (carried.isNotEmpty() && !alwaysAllowed) return Gate.ASK
        return Gate.RUN
    }

    companion object {
        const val PHONE = "phone"
        const val GITHUB = "github"
        const val WEB = "web"

        fun connector(serverId: String): String = "connector:$serverId"

        const val EVERY_TIME_REASON =
            "This chat holds your private data and text from outside (a web page, a connector or a repository). Keel asks every time before anything leaves the phone, so planted instructions cannot send your data out."

        /** What a finished tool's result adds to the context. */
        fun effect(
            toolName: String,
            connectorId: String? = null,
            inRepository: Boolean = false
        ): TurnTaint {
            if (connectorId != null) {
                return TurnTaint(privateOrigins = setOf(connector(connectorId)), outsideText = true)
            }
            return when (toolName) {
                "read_file", "search_file", "search_repo", "run_js", "run_sql" ->
                    if (inRepository) {
                        TurnTaint(privateOrigins = setOf(GITHUB), outsideText = true)
                    } else {
                        TurnTaint(privateOrigins = setOf(PHONE))
                    }
                "recall", "calendar_events", "reminders_list", "contacts", "health" ->
                    TurnTaint(privateOrigins = setOf(PHONE))
                "clipboard" ->
                    TurnTaint(privateOrigins = setOf(PHONE), outsideText = true)
                "github_repos" ->
                    TurnTaint(privateOrigins = setOf(GITHUB))
                "read_url", "web_search", "wikipedia", "weather", "maps_search" ->
                    TurnTaint(outsideText = true)
                else -> TurnTaint()
            }
        }

        /** Initial taint for a turn: every earlier result plus any private prompt context. */
        fun initial(history: List<TurnTaint?>, privatePrompt: Boolean): TurnTaint {
            var taint = TurnTaint(privateOrigins = if (privatePrompt) setOf(PHONE) else emptySet())
            for (item in history) {
                if (item != null) taint = taint.merged(item)
            }
            return taint
        }
    }
}
