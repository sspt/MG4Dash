package app.mg4dash.showroom

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlinx.coroutines.withContext

/** Optional studio renders of a high-resolution mesh. Only decoded views in the recent orbit are cached. */
internal class HdCarTurntable private constructor(private val assets: AssetManager, val tilts: List<Int>) {
    private data class Frame(val index: Int, val tilt: Int, val paint: Int)
    val supportsTilt: Boolean get() = tilts.size > 1
    private val cache = object : LruCache<Frame, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: Frame, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun collect(poses: StateFlow<OrbitPose>, paints: StateFlow<Int>, display: suspend (Int, Int, Bitmap?) -> Unit) {
        // Keep only the most recent pending pose while the worker decodes one frame.
        // Unlike collectLatest, this does not continuously cancel the decoder during a gesture.
        poses.combine(paints) { pose, paint ->
            if (!supportsTilt && pose.tilt != 0f) null
            else Frame(indexOf(pose.heading), tilts.minByOrNull { abs(it - pose.tilt) } ?: 0, paint)
        }.distinctUntilChanged().conflate().collect { frame ->
            if (frame == null) {
                display(0, 0, null)
                return@collect
            }
            var bitmap = cache.get(frame)
            if (bitmap == null) {
                bitmap = withContext(Dispatchers.IO) {
                    try {
                        val opts = BitmapFactory.Options().apply {
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                            inMutable = frame.paint != CarPaint.OFFICIAL[4].hex
                        }
                        assets.open("${directory(frame.tilt)}/${fileName(frame.index)}").use {
                            BitmapFactory.decodeStream(it, null, opts)
                        }?.let { recolor(it, frame.paint) }
                    } catch (_: IOException) {
                        null
                    }
                }
                bitmap?.let { cache.put(frame, it) }
            }
            display(frame.index, frame.tilt, bitmap)
        }
    }

    fun clear() = cache.evictAll()

    private fun recolor(source: Bitmap, paint: Int): Bitmap {
        if (paint == CarPaint.OFFICIAL[4].hex) return source
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            if (pixel ushr 24 == 0) continue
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
        // The decoder supplied a mutable bitmap for recolouring; avoid a second full bitmap.
        source.setPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        return source
    }

    companion object {
        const val CREDIT = "MattDoesBlender · CC BY-NC-SA 4.0"
        private const val DIRECTORY = "mg4_hd"
        fun directory(tilt: Int) = if (tilt == 0) DIRECTORY else "$DIRECTORY/tilt_$tilt"
        fun indexOf(heading: Float) = ((OrbitPose.from(heading, 0f).heading * FRAME_COUNT / 360f + .5f).toInt()) % FRAME_COUNT
        const val FRAME_COUNT = 120

        private fun fileName(index: Int) = "car_${index.toString().padStart(3, '0')}.webp"

        fun find(assets: AssetManager): HdCarTurntable? {
            val names = try {
                assets.list(DIRECTORY)?.toSet().orEmpty()
            } catch (_: IOException) {
                return null
            }
            if ("ATTRIBUTION.txt" !in names || (0 until FRAME_COUNT).any { fileName(it) !in names }) return null
            val extra = (-25..25 step 5).filter { tilt ->
                tilt != 0 && try {
                    val frames = assets.list(directory(tilt))?.toSet().orEmpty()
                    (0 until FRAME_COUNT).all { fileName(it) in frames }
                } catch (_: IOException) { false }
            }
            // Partial packs without both limits use the original single row and mesh fallback.
            val tilts = if (-25 in extra && 25 in extra) (extra + 0).sorted() else listOf(0)
            return HdCarTurntable(assets, tilts)
        }
    }
}
