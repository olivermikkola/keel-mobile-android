package com.keelmobile.android

import android.app.ActivityManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.keelmobile.android.data.CredentialStore
import com.keelmobile.android.data.DecisionStore
import com.keelmobile.android.data.ModelLibraryManager
import com.keelmobile.android.data.TaskStore
import com.keelmobile.android.inference.DecisionEngine
import com.keelmobile.android.ui.KeelAppRoot
import com.keelmobile.android.ui.KeelController
import com.keelmobile.android.ui.KeelRoute
import com.keelmobile.android.ui.PreviewPayload
import com.keelmobile.android.ui.theme.KeelTheme
import com.keelmobile.harness.DecisionAnswer
import com.keelmobile.harness.DecisionDocument
import com.keelmobile.harness.DecisionKind
import com.keelmobile.harness.DecisionQuestion
import com.keelmobile.harness.DecisionResult
import com.keelmobile.harness.InferenceCancellation
import com.keelmobile.harness.InferenceTelemetry
import com.keelmobile.harness.LocalGenerationRequest
import com.keelmobile.harness.LocalInferenceEngine
import com.keelmobile.harness.ModelCatalog
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DecideStudioTest {
    @get:Rule val composeRule = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun pasteQuestionRunAndShareSavedDecisionInCompose() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(ActivityManager::class.java)!!
        shadowOf(manager).setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 1_000_000_000L })
        val modelDir = folder.newFolder("models")
        File(modelDir, ModelCatalog.decide.fileName).writeText("registered fake decision model")
        val store = DecisionStore(File(folder.newFolder("decide-store"), "decide.json"))
        val controller = KeelController(
            taskStore = TaskStore(folder.newFolder("chat-store")),
            modelLibrary = ModelLibraryManager(modelDir),
            credentials = object : CredentialStore {
                override fun put(key: String, secret: String) = Unit
                override fun get(key: String): String? = null
                override fun remove(key: String) = Unit
            },
            engine = object : LocalInferenceEngine {
                override suspend fun generate(request: LocalGenerationRequest, cancellation: InferenceCancellation, onToken: (String) -> Unit): InferenceTelemetry =
                    error("Decide must not use the chat engine")
            },
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            decisionStore = store,
            decisionEngine = object : DecisionEngine {
                override fun cancel() = Unit

                override suspend fun run(
                    modelPath: String,
                    documents: List<DecisionDocument>,
                    questions: List<DecisionQuestion>,
                    cancellation: InferenceCancellation,
                    onProgress: suspend (String) -> Unit
                ): List<DecisionResult> {
                    assertEquals(ModelCatalog.decide.fileName, File(modelPath).name)
                    assertEquals("The café opens at nine.", documents.single().text)
                    assertEquals(DecisionKind.YES_NO, questions.single().kind)
                    return listOf(DecisionResult(documents.single().title, 1, 1, questions.single(), DecisionAnswer(0, listOf(0.94, 0.06))))
                }
            }
        )
        var shared: PreviewPayload? = null
        controller.navigate(KeelRoute.DECIDE)
        composeRule.setContent {
            KeelTheme { KeelAppRoot(controller, {}, onImportModelClick = {}, onDictateClick = {}, onSpeakText = {}, onSharePreview = { shared = it }) }
        }
        composeRule.onNodeWithText("Paste text").performClick()
        composeRule.onNodeWithText("Document text").performTextInput("The café opens at nine.")
        composeRule.onNodeWithText("Add document").performClick()
        composeRule.onNodeWithText("Add question").performClick()
        composeRule.onNodeWithText("Question").performTextInput("Does the café open at nine?")
        composeRule.onNodeWithText("Save question").performClick()
        composeRule.onNodeWithText("Run Decide").performClick()
        composeRule.onNodeWithText("Close other apps to free memory for the Decide model.").assertIsDisplayed()
        assertTrue(controller.state.value.decision.results.isEmpty())
        composeRule.runOnIdle {
            shadowOf(manager).setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = 5_000_000_000L })
        }
        composeRule.onNodeWithText("Run Decide").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.waitForIdle()
            check(controller.state.value.decisionError == null) { controller.state.value.decisionError.orEmpty() }
            controller.state.value.decision.results.isNotEmpty()
        }
        composeRule.onNodeWithText("Yes · 94%").assertIsDisplayed()
        composeRule.onNodeWithText("Share CSV").performClick()
        assertTrue(shared?.rawText.orEmpty().contains("\"Yes\",\"0.94\""))
        assertEquals("Yes", store.load().results.single().label)
    }
}
