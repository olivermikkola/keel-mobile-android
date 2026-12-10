package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ContextWindowCapTest {
    @Test
    fun capsEffectiveContextWithoutEnlargingModelDefault() {
        assertEquals(32_768, ContextWindowCap.AUTO.effectiveContextSize(32_768))
        assertEquals(8_192, ContextWindowCap.K8.effectiveContextSize(32_768))
        assertEquals(4_096, ContextWindowCap.K16.effectiveContextSize(4_096))
        assertEquals(0, ContextWindowCap.K4.effectiveContextSize(0))
    }

    @Test
    fun filtersSelectableOptionsAndFormatsActiveBadge() {
        assertEquals(
            listOf(ContextWindowCap.AUTO, ContextWindowCap.K4, ContextWindowCap.K8, ContextWindowCap.K16),
            ContextWindowCap.selectableOptions(32_768)
        )
        assertEquals(
            listOf(ContextWindowCap.AUTO, ContextWindowCap.K4),
            ContextWindowCap.selectableOptions(8_192)
        )
        assertEquals(
            listOf(ContextWindowCap.AUTO),
            ContextWindowCap.selectableOptions(4_096)
        )

        assertNull(ContextWindowCap.AUTO.activeBadge(32_768))
        assertNull(ContextWindowCap.K16.activeBadge(8_192))
        assertEquals("8K cap", ContextWindowCap.K8.activeBadge(32_768))
        assertEquals("4K cap", ContextWindowCap.K4.activeBadge(16_384))
        assertEquals(ContextWindowCap.K8, ContextWindowCap.fromId("k8"))
        assertEquals(ContextWindowCap.AUTO, ContextWindowCap.fromId("unknown"))
    }
}
