package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TurnTaintTest {
    @Test
    fun escalatesToAskEveryTimeWhenPrivateDataMeetsOutsideText() {
        val localRead = TurnTaint.effect("read_file", inRepository = false)
        val webRead = TurnTaint.effect("web_search")
        val combined = localRead.merged(webRead)

        assertTrue(combined.hasPrivateData)
        assertTrue(combined.outsideText)
        assertEquals(
            TurnTaint.Gate.ASK_EVERY_TIME,
            combined.gate(destination = TurnTaint.WEB, needsApproval = false, alwaysAllowed = true)
        )
        assertEquals(
            TurnTaint.Gate.ASK_EVERY_TIME,
            combined.gate(destination = TurnTaint.connector("mail"), needsApproval = false, alwaysAllowed = true)
        )
    }

    @Test
    fun sameOriginDoesNotEscalateToAskEveryTime() {
        val mailRead = TurnTaint.effect("list_messages", connectorId = "mail")
        assertEquals(
            TurnTaint.Gate.RUN,
            mailRead.gate(destination = TurnTaint.connector("mail"), needsApproval = false, alwaysAllowed = true)
        )
        assertEquals(
            TurnTaint.Gate.ASK,
            mailRead.gate(destination = TurnTaint.connector("mail"), needsApproval = true, alwaysAllowed = true)
        )
        assertEquals(
            TurnTaint.Gate.ASK_EVERY_TIME,
            mailRead.gate(destination = TurnTaint.WEB, needsApproval = false, alwaysAllowed = true)
        )
    }

    @Test
    fun initialMergesHistoryAndPrivatePrompt() {
        val clean = TurnTaint.initial(history = listOf(null, TurnTaint()), privatePrompt = false)
        assertTrue(clean.isEmpty)
        assertFalse(clean.hasPrivateData)
        assertEquals(
            TurnTaint.Gate.RUN,
            clean.gate(destination = TurnTaint.WEB, needsApproval = false, alwaysAllowed = false)
        )

        val repoAndPrompt = TurnTaint.initial(
            history = listOf(TurnTaint.effect("read_file", inRepository = true)),
            privatePrompt = true
        )
        assertEquals(setOf(TurnTaint.PHONE, TurnTaint.GITHUB), repoAndPrompt.privateOrigins)
        assertTrue(repoAndPrompt.outsideText)
        assertEquals(
            TurnTaint.Gate.ASK_EVERY_TIME,
            repoAndPrompt.gate(destination = TurnTaint.GITHUB, needsApproval = false, alwaysAllowed = true)
        )
    }
}
