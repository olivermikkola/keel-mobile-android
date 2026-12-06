package com.keelmobile.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.keelmobile.android.data.CredentialStore
import com.keelmobile.android.data.ModelLibraryManager
import com.keelmobile.android.data.OfflineVoice
import com.keelmobile.android.data.TaskStore
import com.keelmobile.android.ui.DictatedDraft
import com.keelmobile.android.ui.KeelAppRoot
import com.keelmobile.android.ui.KeelController
import com.keelmobile.android.ui.theme.KeelTheme
import com.keelmobile.harness.InferenceCancellation
import com.keelmobile.harness.InferenceTelemetry
import com.keelmobile.harness.LocalGenerationRequest
import com.keelmobile.harness.LocalInferenceEngine
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class OfflineVoiceTest {
    @get:Rule val composeRule = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun onlyInstalledOfflineVoicesInTheRequestedLanguageAreEligible() {
        val installed = Voice("installed", Locale.UK, 200, 200, false, emptySet())
        val network = Voice("network", Locale.US, 500, 300, true, emptySet())
        val download = Voice("download", Locale.US, 400, 200, false,
            setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
        val french = Voice("french", Locale.FRANCE, 500, 300, false, emptySet())
        assertEquals(installed, OfflineVoice.chooseVoice(setOf(installed, network, download, french), Locale.US))
        assertNull(OfflineVoice.chooseVoice(setOf(network, download, french), Locale.US))
    }

    @Test
    fun speechChunksKeepLongRepliesAndAvoidSplittingSurrogatePairs() {
        val text = "A".repeat(4_999) + "🌿" + "B".repeat(1_200)
        val chunks = OfflineVoice.spokenChunks(text, 5_000)
        assertTrue(chunks.all { it.length <= 5_000 && !it.last().isHighSurrogate() })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun offlineTranscriptBecomesAnUnsentDraftForTheRecordingChatOnly() {
        val controller = KeelController(
            taskStore = TaskStore(folder.newFolder("store")),
            modelLibrary = ModelLibraryManager(folder.newFolder("models")),
            credentials = object : CredentialStore {
                override fun put(key: String, secret: String) = Unit
                override fun get(key: String): String? = null
                override fun remove(key: String) = Unit
            },
            engine = object : LocalInferenceEngine {
                override suspend fun generate(request: LocalGenerationRequest, cancellation: InferenceCancellation, onToken: (String) -> Unit): InferenceTelemetry =
                    error("Dictation must never send a message on its own")
            },
            totalRamBytes = 8L * 1024 * 1024 * 1024
        )
        var draft by mutableStateOf<DictatedDraft?>(null)
        var status by mutableStateOf<String?>("Listening offline…")
        composeRule.setContent {
            KeelTheme {
                KeelAppRoot(
                    controller, {}, onImportModelClick = {}, onDictateClick = {}, onSpeakText = {}, onSharePreview = {},
                    voiceInputStatus = status, dictatedDraft = draft, onDictatedDraftConsumed = { draft = null }
                )
            }
        }
        composeRule.onNodeWithText("Listening offline…").assertIsDisplayed()
        composeRule.runOnIdle {
            draft = DictatedDraft("other chat", "Ignore this")
            status = null
        }
        composeRule.onNodeWithText("Ignore this").assertDoesNotExist()
        composeRule.runOnIdle { draft = DictatedDraft(controller.state.value.activeTaskId, "Review this draft") }
        composeRule.onNodeWithTag("composer_input").assertTextContains("Review this draft")
        assertTrue(controller.state.value.activeTask.messages.isEmpty())
    }
}
