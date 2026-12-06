package com.keelmobile.android

import android.graphics.Bitmap
import android.graphics.Color
import com.keelmobile.android.data.CarouselGallery
import com.keelmobile.harness.CarouselSlide
import kotlinx.coroutines.CancellationException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CarouselCancellationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun cancelledRenderRemovesItsPartialImagesAndKeepsTheGalleryEmpty() {
        val root = folder.newFolder("gallery")
        val gallery = CarouselGallery(root)
        val photo = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        photo.eraseColor(Color.BLUE)
        try {
            var checks = 0
            val slides = List(3) { CarouselSlide("Slide ${it + 1}", "Example caption") }
            assertFailsWith<CancellationException> {
                gallery.save("Draft", slides, listOf(photo)) {
                    if (++checks == 2) throw CancellationException("Test cancelled after the first image")
                }
            }
            assertTrue(gallery.load().isEmpty())
            assertTrue(root.listFiles().orEmpty().isEmpty())
        } finally {
            photo.recycle()
        }
    }
}
