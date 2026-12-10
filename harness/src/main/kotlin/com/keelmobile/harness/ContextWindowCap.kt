package com.keelmobile.harness

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Optional user-selected ceiling on the active model's context window.
 * Stepping context down on tighter-RAM phones reduces KV-cache memory and heat
 * without switching models; the effective window never exceeds what the model supports.
 */
@Serializable
enum class ContextWindowCap(
    val id: String,
    /** Maximum token window for this cap, or null for [AUTO] (use the model's full default). */
    val maxTokens: Int?,
    val label: String,
    val detail: String
) {
    @SerialName("auto")
    AUTO(
        id = "auto",
        maxTokens = null,
        label = "Auto",
        detail = "Use each model's default context window."
    ),

    @SerialName("k4")
    K4(
        id = "k4",
        maxTokens = 4_096,
        label = "4K",
        detail = "Smallest memory footprint and coolest replies (4,096 tokens)."
    ),

    @SerialName("k8")
    K8(
        id = "k8",
        maxTokens = 8_192,
        label = "8K",
        detail = "Balanced memory and chat length (8,192 tokens)."
    ),

    @SerialName("k16")
    K16(
        id = "k16",
        maxTokens = 16_384,
        label = "16K",
        detail = "Longer conversations on devices with headroom (16,384 tokens)."
    );

    /**
     * Resolves the effective context size for a model whose default is [modelDefault].
     * Never enlarges a model past its own safe default.
     */
    fun effectiveContextSize(modelDefault: Int): Int {
        if (modelDefault <= 0) return 0
        val cap = maxTokens ?: return modelDefault
        return minOf(modelDefault, cap)
    }

    /** Compact badge text when a cap is actively trimming the model's default window, or null when unchanged. */
    fun activeBadge(modelDefault: Int): String? {
        val effective = effectiveContextSize(modelDefault)
        if (effective >= modelDefault) return null
        return "${effective / 1024}K cap"
    }

    companion object {
        /** Returns only the caps that meaningfully apply to a model of size [modelDefault] ([AUTO] plus any strictly smaller cap). */
        fun selectableOptions(modelDefault: Int): List<ContextWindowCap> =
            listOf(AUTO) + entries.filter { cap ->
                val tokens = cap.maxTokens
                tokens != null && tokens < modelDefault
            }

        fun fromId(raw: String?): ContextWindowCap =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}
