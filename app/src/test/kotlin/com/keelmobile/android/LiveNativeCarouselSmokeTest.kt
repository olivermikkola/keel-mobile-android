package com.keelmobile.android

import com.keelmobile.android.inference.AndroidLocalInference
import com.keelmobile.android.inference.LlamaNative
import com.keelmobile.harness.CarouselScript
import com.keelmobile.harness.InferenceCancellation
import com.keelmobile.harness.LocalGenerationRequest
import com.keelmobile.harness.ModelCatalog
import com.keelmobile.harness.ModelPrompt
import com.keelmobile.harness.PromptMessage
import com.keelmobile.harness.ToolCallText
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveNativeCarouselSmokeTest {
    @Test
    fun pinnedChatModelWritesACompleteThreeSlideCarousel() = runBlocking {
        val path = System.getenv("KEEL_CAROUSEL_GGUF").orEmpty()
        assumeTrue(path.isNotEmpty())
        assertTrue(File(path).isFile && LlamaNative.isAvailable, "Expected the pinned model and host JNI")
        val model = ModelCatalog.byId("4B")!!
        val prompt = ModelPrompt.render(
            family = model.family,
            system = CarouselScript.system(1),
            messages = listOf(PromptMessage(
                "user",
                CarouselScript.user("A warm introduction to a Saturday riverside walk in Turku.", emptyList())
            ))
        )
        val engine = AndroidLocalInference(availableThreads = 2).apply { preferVulkanGpu = false }
        try {
            val reply = StringBuilder()
            engine.generate(LocalGenerationRequest(model, path, prompt, 96 + 56 * 3), InferenceCancellation()) {
                reply.append(it)
            }
            println("Native carousel model wrote:\n$reply")
            val slides = CarouselScript.parse(ToolCallText.visibleReply(reply.toString()), 1)
            assertEquals(3, slides.size)
            assertTrue(slides.all { it.headline.isNotBlank() && it.body.isNotBlank() })
        } finally {
            engine.unload()
        }
    }
}
