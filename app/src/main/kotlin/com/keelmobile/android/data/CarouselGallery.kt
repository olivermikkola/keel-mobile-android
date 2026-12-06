package com.keelmobile.android.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AtomicFile
import com.keelmobile.harness.CarouselSlide
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import kotlin.math.max

@Serializable
data class SavedCarousel(val id: String, val title: String, val slides: List<CarouselSlide>)

class CarouselGallery(private val directory: File) {
    private val index = AtomicFile(File(directory, "gallery.json"))

    fun load(): List<SavedCarousel> = if (!index.baseFile.exists()) emptyList() else {
        Json.decodeFromString<List<SavedCarousel>>(index.readFully().toString(Charsets.UTF_8))
    }

    fun image(item: SavedCarousel, index: Int): File = File(File(directory, item.id), "slide-${index + 1}.png")

    fun save(title: String, slides: List<CarouselSlide>, photos: List<Bitmap>, checkCancelled: () -> Unit): SavedCarousel {
        require(slides.size == photos.size + 2 && photos.isNotEmpty())
        val previous = load()
        require(previous.size < 30) { "Remove a saved carousel first. This studio can hold 30." }
        val item = SavedCarousel(UUID.randomUUID().toString(), title, slides)
        val folder = File(directory, item.id)
        check(folder.mkdirs()) { "Could not create carousel storage." }
        try {
            for ((position, slide) in slides.withIndex()) {
                checkCancelled()
                val photo = photos[(position - 1).coerceIn(0, photos.lastIndex)]
                val bitmap = CarouselRenderer.draw(slide, photo, position, slides.size)
                try {
                    image(item, position).outputStream().use { output ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Could not write slide." }
                    }
                } finally {
                    bitmap.recycle()
                }
            }
            checkCancelled()
            saveIndex(listOf(item) + previous)
            return item
        } catch (e: Exception) {
            folder.deleteRecursively()
            throw e
        }
    }

    fun delete(id: String) {
        val items = load()
        if (items.none { it.id == id }) return
        saveIndex(items.filterNot { it.id == id })
        File(directory, id).deleteRecursively()
    }

    private fun saveIndex(items: List<SavedCarousel>) {
        val output = index.startWrite()
        try {
            output.write(Json.encodeToString(items).toByteArray())
            index.finishWrite(output)
        } catch (e: Exception) {
            index.failWrite(output)
            throw e
        }
    }
}

object CarouselRenderer {
    const val WIDTH = 1080
    const val HEIGHT = 1350
    private val ink = Color.rgb(9, 23, 21)
    private val accent = Color.rgb(113, 227, 197)

    fun draw(slide: CarouselSlide, photo: Bitmap, position: Int, count: Int): Bitmap {
        val frame = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawColor(ink)
        val scale = max(WIDTH.toFloat() / photo.width, HEIGHT.toFloat() / photo.height)
        val width = photo.width * scale
        val height = photo.height * scale
        val x = (WIDTH - width) / 2f
        val y = (HEIGHT - height) / 2f
        canvas.drawBitmap(photo, null, RectF(x, y, x + width, y + height), paint)
        paint.shader = LinearGradient(
            0f, 260f, 0f, HEIGHT.toFloat(), intArrayOf(Color.TRANSPARENT, 0xd9091715.toInt(), ink),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
        paint.shader = null

        val left = 76f
        val textWidth = WIDTH - (2 * left).toInt()
        val title = fit(slide.headline, textWidth, 340, if (position == 0) 126f else 105f, true)
        val body = fit(slide.body, textWidth, 236, 49f, false)
        val top = HEIGHT - 113f - title.height - body.height - 32f
        paint.color = accent
        canvas.drawRoundRect(left, top - 42f, left + 113, top - 31f, 5f, 5f, paint)
        drawLayout(canvas, title, left, top)
        drawLayout(canvas, body, left, top + title.height + 32f)

        paint.color = 0xb0091715.toInt()
        canvas.drawRoundRect(873f, 65f, 1004f, 125f, 30f, 30f, paint)
        paint.color = Color.WHITE
        paint.textSize = 32f
        paint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("${position + 1} / $count", 938.5f, 107f, paint)
        return frame
    }

    private fun fit(value: String, width: Int, maxHeight: Int, initial: Float, bold: Boolean): StaticLayout {
        var size = initial
        while (true) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                color = Color.WHITE
                typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            }
            val layout = StaticLayout.Builder.obtain(value, 0, value.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
            if (layout.height <= maxHeight || size <= 22f) return layout
            size -= 4f
        }
    }

    private fun drawLayout(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }
}
