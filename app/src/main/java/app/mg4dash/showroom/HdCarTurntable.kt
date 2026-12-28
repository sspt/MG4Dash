package app.mg4dash.showroom

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/** Optional studio renders of a high-resolution mesh. Only decoded views in the recent orbit are cached. */
internal class HdCarTurntable private constructor(private val assets: AssetManager) {
    private data class Frame(val index: Int, val paint: Int)
    private val cache = object : LruCache<Frame, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: Frame, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun collect(headings: StateFlow<Float>, paints: StateFlow<Int>, display: (Int, Bitmap?) -> Unit) {
        var previous: Frame? = null
        headings.combine(paints) { heading, paint ->
            Frame(((heading * FRAME_COUNT / 360f + .5f).toInt()) % FRAME_COUNT, paint)
        }.collect { frame ->
            if (frame == previous) return@collect
            previous = frame
            var bitmap = cache.get(frame)
            if (bitmap == null) {
                bitmap = withContext(Dispatchers.IO) {
                    try {
                        assets.open("$DIRECTORY/${fileName(frame.index)}").use { BitmapFactory.decodeStream(it) }
                            ?.let { recolor(it, frame.paint) }
                    } catch (_: IOException) {
                        null
                    }
                }
                bitmap?.let { cache.put(frame, it) }
            }
            display(frame.index, bitmap)
        }
    }

    fun clear() = cache.evictAll()

    private fun recolor(source: Bitmap, paint: Int): Bitmap {
        if (paint == CarPaint.OFFICIAL[4].hex) return source
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val red = pixel shr 16 and 255
            val green = pixel shr 8 and 255
            val blue = pixel and 255
            // The studio body is blue. Leave neutral glass, metal and tyres, and red lamps untouched.
            val weight = ((minOf(blue - red, (green - red) * 2) - 13f) / 25f).coerceIn(0f, 1f)
            if (weight == 0f || blue <= green) continue
            val light = (blue / 172f).coerceAtMost(1.25f)
            val reflection = ((red - 76f) * .63f).coerceAtLeast(0f)
            fun channel(shift: Int): Int {
                val old = pixel shr shift and 255
                val target = (paint shr shift and 255) * light + reflection
                return (old + (target - old) * weight).toInt().coerceIn(0, 255)
            }
            pixels[i] = (pixel and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
        return Bitmap.createBitmap(pixels, source.width, source.height, Bitmap.Config.ARGB_8888)
    }

    companion object {
        const val CREDIT = "MattDoesBlender · CC BY-NC-SA 4.0"
        private const val DIRECTORY = "mg4_hd"
        const val FRAME_COUNT = 120

        private fun fileName(index: Int) = "car_${index.toString().padStart(3, '0')}.webp"

        fun find(assets: AssetManager): HdCarTurntable? {
            val names = try {
                assets.list(DIRECTORY)?.toSet().orEmpty()
            } catch (_: IOException) {
                return null
            }
            if ("ATTRIBUTION.txt" !in names || (0 until FRAME_COUNT).any { fileName(it) !in names }) return null
            return HdCarTurntable(assets)
        }
    }
}
