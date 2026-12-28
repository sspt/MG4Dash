package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import app.mg4dash.R
import app.mg4dash.showroom.CarOrbitMesh.Material
import app.mg4dash.showroom.CarOrbitMesh.Point
import app.mg4dash.ui.Themes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Camera offset in degrees relative to the default studio angle. */
internal data class OrbitPose(val heading: Float, val tilt: Float = 0f) {
    companion object {
        const val MAX_TILT = 25f
        fun from(heading: Float, tilt: Float) = OrbitPose(
            (heading % 360f + 360f) % 360f, tilt.coerceIn(-MAX_TILT, MAX_TILT))
    }
}

/** Draws the mesh on demand in a regular View so it clips and layers like the other home cards. */
internal class CarOrbitView(context: Context) : View(context) {
    private data class DrawFace(val index: Int, val centre: Point, val facingOffset: Float, var depth: Float = 0f, var facing: Float = 0f)
    private class Projection(val mesh: CarOrbitMesh.Mesh) {
        val x = FloatArray(mesh.points.size)
        val y = FloatArray(mesh.points.size)
        val faces = mesh.faces.mapIndexed { index, face ->
            // Mean camera depth is linear in position; compute face centres and fixed
            // back-face offsets once instead of traversing faces on every draw.
            var x = 0f; var y = 0f; var z = 0f
            for (i in face.points) { val p = mesh.points[i]; x += p.x; y += p.y - .71f; z += p.z }
            val count = face.points.size
            val first = mesh.points[face.points[0]]
            DrawFace(index, Point(x / count, y / count, z / count),
                face.normal.dot(Point(first.x, first.y - .71f, first.z)) * .1f)
        }
        val visible = ArrayList<DrawFace>(mesh.faces.size)
    }

    private var style = CarOrbitMesh.Style(PaintShop.Wheel.AERO17, spoiler = false, blackSills = true)
    private var projection: Projection? = null
    private val backToFront = compareBy<DrawFace> { it.depth }
    private val path = Path()
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = .55f
    }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val opacity = if (Themes.isLight(context)) 0x46000000 else 0x8A000000.toInt()
        shader = RadialGradient(0f, 0f, 1f, opacity, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }
    private val imageBrush = Paint(Paint.FILTER_BITMAP_FLAG)
    private val imageBounds = RectF()
    internal var lampProjection: HdCarLamps? = null
    internal var detailedFrameIndex = 0
    internal var detailedTilt = 0
    internal var studioActive = false
        set(value) {
            if (field == value) return
            field = value
            awaitingDetailedFrame = value
            invalidate()
        }
    internal var studioTilts = false
    private var awaitingDetailedFrame = false
    private var signalSince = 0L
    internal var lamps = HdCarLamps.State()
        set(value) {
            if (field == value) return
            if (field.signal != value.signal) signalSince = android.os.SystemClock.uptimeMillis()
            field = value
            invalidate()
        }
    internal var detailedFrame: Bitmap? = null
        set(value) {
            field = value
            awaitingDetailedFrame = false
            invalidate()
        }
    private var paint = CarPaint.OFFICIAL[4]
    private var blackRoof = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var downPose = OrbitPose(52f)
    private var twoFingerSwipe = false
    private var dragging = false
    private var tap = false
    private val rotation = MutableStateFlow(OrbitPose(52f))
    val poses = rotation.asStateFlow()
    internal val heading: Float get() = rotation.value.heading
    internal val tilt: Float get() = rotation.value.tilt

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.car_3d_rotate)
    }

    fun applyLook(look: CarLook) {
        val version = look.version
        val newStyle = CarOrbitMesh.Style(look.wheel, version.body == 1, version.trim)
        val newPaint = look.paint
        val newRoof = look.roof
        if (style == newStyle && paint == newPaint && blackRoof == newRoof) return
        if (style != newStyle) projection = null
        style = newStyle
        paint = newPaint
        blackRoof = newRoof
        invalidate()
    }

    private fun rotateTo(angle: Float, tilt: Float = this.tilt) {
        val next = OrbitPose.from(angle, tilt)
        val old = rotation.value
        if (next == old) return
        rotation.value = next
        // The studio frame callback redraws only when a new image arrives.
        // The procedural mesh must follow every gesture, including legacy packs' tilt fallback.
        if (!studioActive || !studioTilts && (next.tilt != 0f || old.tilt != 0f || detailedFrame == null)) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                twoFingerSwipe = false
                tap = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                twoFingerSwipe = event.pointerCount == 2
                tap = false
                if (twoFingerSwipe) {
                    downX = (event.getX(0) + event.getX(1)) / 2f
                    downY = (event.getY(0) + event.getY(1)) / 2f
                    downPose = rotation.value
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_MOVE -> if (twoFingerSwipe) {
                val dx = (event.getX(0) + event.getX(1)) / 2f - downX
                val dy = (event.getY(0) + event.getY(1)) / 2f - downY
                if (!dragging && dx * dx + dy * dy <= touchSlop * touchSlop) return true
                dragging = true
                rotateTo(downPose.heading + dx * 360f / width.coerceAtLeast(1),
                    downPose.tilt + dy * 50f / height.coerceAtLeast(1))
                // Rebase each move so reversing at a tilt limit responds immediately.
                downPose = rotation.value
                downX += dx
                downY += dy
            } else if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                tap = false
            }
            MotionEvent.ACTION_POINTER_UP -> twoFingerSwipe = false
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP && tap) performClick()
                twoFingerSwipe = false
                tap = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        rotateTo(heading + 45f)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (studioActive && (studioTilts || tilt == 0f)) {
            detailedFrame?.let { frame ->
                drawDetailed(canvas, frame)
                return
            }
            if (awaitingDetailedFrame) return
        }
        val yaw = Math.toRadians(heading.toDouble()).toFloat()
        val sinYaw = sin(yaw)
        val cosYaw = cos(yaw)
        val elevation = BASE_ELEVATION + Math.toRadians(tilt.toDouble()).toFloat()
        val sinElevation = sin(elevation)
        val cosElevation = cos(elevation)
        // A steeper view exposes more of the car length. Fit the full body in the card.
        val verticalExtent = maxOf(2.65f, 4.6f * abs(sinElevation) + 1.5f * cosElevation)
        val scale = min(width / 5.2f, height / verticalExtent)
        if (scale <= 0f) return
        val centreX = width * .5f
        val centreY = height * .46f
        val eye = Point(cosYaw * cosElevation, sinElevation, sinYaw * cosElevation)
        val project = projection ?: Projection(CarOrbitMesh.build(style)).also { projection = it }
        val mesh = project.mesh
        val x = project.x
        val y = project.y
        val visible = project.visible
        canvas.save()
        canvas.translate(centreX, centreY + cosElevation * .71f * scale)
        canvas.scale(scale * (1.05f + 1.04f * abs(sinYaw)), scale * (.38f + .29f * abs(cosYaw)))
        canvas.drawCircle(0f, 0f, 1f, shadow)
        canvas.restore()
        for (at in TYRE_CONTACTS) {
            val distance = cosYaw * at.x + sinYaw * at.z
            val perspective = 10f / (10f - distance * cosElevation + .71f * sinElevation)
            canvas.save()
            canvas.translate(
                centreX + (sinYaw * at.x - cosYaw * at.z) * perspective * scale,
                centreY + (distance * sinElevation + cosElevation * .71f) * perspective * scale,
            )
            canvas.scale(scale * .41f, scale * .15f)
            canvas.drawCircle(0f, 0f, 1f, shadow)
            canvas.restore()
        }

        mesh.points.forEachIndexed { index, p ->
            val horizontal = sinYaw * p.x - cosYaw * p.z
            val away = cosYaw * p.x + sinYaw * p.z
            val vertical = p.y - .71f
            val z = away * cosElevation + vertical * sinElevation
            val perspective = 10f / (10f - z)
            x[index] = centreX + horizontal * perspective * scale
            y[index] = centreY + (away * sinElevation - vertical * cosElevation) * perspective * scale
        }
        visible.clear()
        for (face in project.faces) {
            val geometry = mesh.faces[face.index]
            // A perspective camera sees a slightly different normal from each face's location.
            face.facing = geometry.normal.dot(eye) - face.facingOffset
            if (face.facing <= .001f) continue
            face.depth = face.centre.dot(eye) + geometry.depthBias
            visible.add(face)
        }
        visible.sortWith(backToFront)
        for (face in visible) {
            val geometry = mesh.faces[face.index]
            path.rewind()
            val start = geometry.points[0]
            path.moveTo(x[start], y[start])
            for (i in 1 until geometry.points.size) {
                val point = geometry.points[i]
                path.lineTo(x[point], y[point])
            }
            path.close()
            val centre = mesh.points[start]
            brush.color = lit(geometry.material, geometry.normal, face.facing, centre.y)
            canvas.drawPath(path, brush)
        }
    }

    private fun drawDetailed(canvas: Canvas, frame: Bitmap) {
        val scale = min(width.toFloat() / frame.width, height.toFloat() / frame.height)
        if (scale <= 0f) return
        val w = frame.width * scale
        val h = frame.height * scale
        val left = (width - w) * .5f
        val top = (height - h) * .5f
        imageBounds.set(left, top, left + w, top + h)
        val broadside = abs(sin(detailedFrameIndex * 2.0 * Math.PI / HdCarTurntable.FRAME_COUNT)).toFloat()
        canvas.save()
        canvas.translate(width * .5f, top + h * (.81f + detailedTilt * .002f))
        canvas.scale(w * (.16f + .22f * broadside), h * .115f)
        canvas.drawCircle(0f, 0f, 1f, shadow)
        canvas.restore()
        canvas.drawBitmap(frame, null, imageBounds, imageBrush)
        lampProjection?.let { projection ->
            val elapsed = android.os.SystemClock.uptimeMillis() - signalSince
            val signalling = lamps.signal != CarMotion.Signal.NONE
            projection.draw(canvas, imageBounds, detailedFrameIndex, lamps, signalling && CarMotion.blinkOn(elapsed))
            if (signalling) postInvalidateDelayed(CarMotion.BLINK_MS - elapsed % CarMotion.BLINK_MS)
        }
    }

    private fun lit(material: Material, normal: Point, facing: Float, height: Float): Int {
        val base = when (material) {
            Material.BODY -> paint.hex
            Material.ROOF -> if (blackRoof) 0x1C2130 else paint.hex
            Material.GLASS -> 0x202B3A
            Material.TRIM -> 0x22252D
            Material.SEAM -> ((paint.hex and 0xFCFCFC) ushr 1) or 0x141619
            Material.TYRE -> 0x24262A
            Material.RIM -> 0xC4CAD1
            Material.HUB -> 0x303640
            Material.BRAKE -> 0x6B737C
            Material.CALIPER -> 0xDF6B1C
            Material.HEADLIGHT -> 0xE1F7FF
            Material.TAILLIGHT -> 0xFF3B4D
            Material.REFLECTOR -> 0xA0232E
            Material.BADGE -> 0xEFF3F6
        }
        val diffuse = normal.dot(LIGHT).coerceAtLeast(0f)
        val fill = normal.dot(FILL).coerceAtLeast(0f)
        val intensity = when (material) {
            Material.HEADLIGHT, Material.TAILLIGHT, Material.BADGE -> 1f
            else -> .55f + .45f * diffuse + .22f * fill
        }
        val grazing = 1f - facing.coerceIn(0f, 1f)
        val sheen = when (material) {
            Material.BODY, Material.ROOF -> {
                val finish = when (paint.finish) {
                    PaintShop.Finish.MATTE, PaintShop.Finish.SATIN -> .55f
                    PaintShop.Finish.CHROME -> 1.65f
                    else -> 1f
                }
                val sky = (height * .8f + normal.y * .38f).coerceIn(0f, 1f)
                finish * (12f * grazing + 28f * diffuse * diffuse + 17f * sky)
            }
            Material.GLASS -> 48f * grazing + 32f * diffuse
            else -> 5f * diffuse
        }
        fun channel(shift: Int) = (((base shr shift) and 255) * intensity + sheen).toInt().coerceIn(0, 255)
        return Color.rgb(channel(16), channel(8), channel(0))
    }

    private companion object {
        const val BASE_ELEVATION = .4006f
        val LIGHT = Point(.45f, .84f, .35f).unit()
        val FILL = Point(-.35f, .5f, -.8f).unit()
        val TYRE_CONTACTS = listOf(Point(1.3525f, 0f, .775f), Point(-1.3525f, 0f, .775f),
            Point(1.3525f, 0f, -.775f), Point(-1.3525f, 0f, -.775f))
    }
}
