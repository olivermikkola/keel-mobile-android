package com.keelmobile.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.keelmobile.android.data.CarouselGallery
import com.keelmobile.android.data.CredentialStore
import com.keelmobile.android.data.ModelLibraryManager
import com.keelmobile.android.data.TaskStore
import com.keelmobile.android.ui.KeelAppRoot
import com.keelmobile.android.ui.KeelController
import com.keelmobile.android.ui.KeelRoute
import com.keelmobile.android.ui.theme.KeelTheme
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CarouselsStudioTest {
    @get:Rule val composeRule = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun writesAndPreviewsThreePngSlidesFromOnePhoto() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val photo = folder.newFile("river.png")
        val photoBitmap = Bitmap.createBitmap(320, 420, Bitmap.Config.ARGB_8888)
        photoBitmap.eraseColor(Color.rgb(68, 109, 117))
        photo.outputStream().use { photoBitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        photoBitmap.recycle()
        val modelDir = folder.newFolder("models")
        File(modelDir, ModelCatalog.byId("4B")!!.fileName).writeText("registered fake model")
        val gallery = CarouselGallery(folder.newFolder("carousels"))
        val controller = KeelController(
            taskStore = TaskStore(folder.newFolder("store")),
            modelLibrary = ModelLibraryManager(modelDir),
            credentials = object : CredentialStore {
                override fun put(key: String, secret: String) = Unit
                override fun get(key: String): String? = null
                override fun remove(key: String) = Unit
            },
            engine = object : LocalInferenceEngine {
                override suspend fun generate(request: LocalGenerationRequest, cancellation: InferenceCancellation, onToken: (String) -> Unit): InferenceTelemetry {
                    assertTrue(request.prompt.contains("A walk along the river"))
                    onToken("1. Morning on the river | Take the long way.\n2. Riverside paths | Follow the water into town.\n3. Back tomorrow | Save this walk for Saturday.")
                    return InferenceTelemetry(10, 0, 10, 2, 1, "scripted")
                }
            },
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            carouselGallery = gallery
        )
        controller.navigate(KeelRoute.CAROUSELS)
        composeRule.setContent {
            KeelTheme { KeelAppRoot(controller, {}, onImportModelClick = {}, onDictateClick = {}, onSpeakText = {}, onSharePreview = {}) }
        }
        composeRule.onNodeWithText("Choose photos").assertIsDisplayed()
        composeRule.runOnIdle { controller.createCarousel(context, "A walk along the river", listOf(Uri.fromFile(photo))) }
        composeRule.waitUntil(10_000) {
            composeRule.waitForIdle()
            check(controller.state.value.carouselError == null) { controller.state.value.carouselError.orEmpty() }
            controller.state.value.carouselSelection != null
        }
        val saved = gallery.load().single()
        assertEquals(3, saved.slides.size)
        saved.slides.indices.forEach { index ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(gallery.image(saved, index).absolutePath, bounds)
            assertEquals(1080, bounds.outWidth)
            assertEquals(1350, bounds.outHeight)
        }
        composeRule.waitUntil(5_000) {
            composeRule.waitForIdle()
            runCatching { composeRule.onNodeWithContentDescription("Morning on the river").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithText("Slide 1 of 3").assertIsDisplayed()
    }
}
