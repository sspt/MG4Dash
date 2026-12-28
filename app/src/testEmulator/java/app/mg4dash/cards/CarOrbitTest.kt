package app.mg4dash.cards

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.descendants
import app.mg4dash.Pictures
import app.mg4dash.R
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarOrbitView
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.HdCarTurntable
import app.mg4dash.showroom.OrbitPose
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.SwipeBox
import app.mg4dash.ui.Themes
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class CarOrbitTest {
    @Test fun twoFingerDragRotatesAndOneFingerSwipesChangeCard() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ctx = Themes.themed(activity)
        val widget = HomeCards.create(HomeSlots.Card.CAR_3D, ctx) as CarOrbitCard
        val car = widget.descendants.filterIsInstance<CarOrbitView>().single()
        val swipes = mutableListOf<Int>()
        val slot = SwipeBox(ctx) { swipes.add(it) }
        slot.addView(widget.view)
        layout(slot, 594, 410)

        val before = car.heading
        drag(slot, 250f, 180f, 72f, 96f, twoFingers = true)
        val after = car.heading
        assertEquals(before + 72f * 360f / car.width, after, .01f)
        assertEquals(96f * 50f / car.height, car.tilt, .01f)
        assertEquals(emptyList<Int>(), swipes)
        drag(slot, 250f, 180f, 120f, 0f)
        drag(slot, 250f, 180f, 0f, -96f)
        assertEquals(after, car.heading, .01f)
        assertEquals(listOf(-1, 1), swipes)
        assertEquals(96f * 50f / car.height, car.tilt, .01f)
        drag(slot, 250f, 180f, 0f, car.height.toFloat(), twoFingers = true)
        assertEquals(25f, car.tilt, .01f)
        assertEquals(after, car.heading, .01f)
        drag(slot, 250f, 180f, 0f, -2f * car.height, twoFingers = true)
        assertEquals(-25f, car.tilt, .01f)
        assertEquals(after, car.heading, .01f)
    }

    @Test fun headingWrapsAndTiltClamps() {
        assertEquals(0f, OrbitPose.from(360f, 50f).heading, .01f)
        assertEquals(359f, OrbitPose.from(-1f, -50f).heading, .01f)
        assertEquals(25f, OrbitPose.from(360f, 50f).tilt, .01f)
        assertEquals(-25f, OrbitPose.from(-1f, -50f).tilt, .01f)
        assertEquals(0, HdCarTurntable.indexOf(359.9f))
        assertEquals(119, HdCarTurntable.indexOf(-3f))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun showsDifferentViewsOfTheMesh() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for ((theme, name) in listOf(1 to "dark", 2 to "light")) {
            Prefs(activity).raw.edit().putInt("theme_mode", theme).commit()
            val ctx = Themes.themed(activity)
            CardPrefs(ctx, HomeSlots.Card.CAR_3D).setBool("hd", false)
            val look = CarLook(ctx)
            look.stock()
            if (name == "light") {
                look.paint = CarPaint.byId("orange")
                look.roof = true
            }
            val widget = HomeCards.create(HomeSlots.Card.CAR_3D, ctx) as CarOrbitCard
            val frame = LayoutInflater.from(ctx).inflate(R.layout.card_frame, null, false) as FrameLayout
            frame.addView(widget.view, FrameLayout.LayoutParams(-1, -1))
            widget.shown(true)
            layout(frame, 594, 410)
            val car = widget.descendants.filterIsInstance<CarOrbitView>().single()
            val front = capture(frame)
            drag(car, car.width / 2f, car.height / 2f, 0f, car.height / 4f, twoFingers = true)
            assertFalse(front.sameAs(capture(frame)))
            drag(car, car.width / 2f, car.height / 2f, 0f, -car.height / 4f, twoFingers = true)
            repeat(4) { car.performClick() }
            val standardRear = capture(frame)
            assertFalse(front.sameAs(standardRear))
            val rear = if (name == "light") {
                // Keep paint, roof and heading fixed to isolate the physical changes in the Luxury trim.
                look.choose(CarLook.Version.LUXURY)
                look.roof = true
                widget.shown(false)
                widget.shown(true)
                capture(frame).also { assertFalse(standardRear.sameAs(it)) }
            } else standardRear
            if (Pictures.wanted) {
                val out = File("build/screenshots/cards").apply { mkdirs() }
                for ((angle, bitmap) in listOf("front" to front, "rear" to rear)) {
                    File(out, "car_3d_${angle}_$name.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
            }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun optionalStudioPackLoadsWhileVisibleAndUpdatesTheAngle() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ctx = Themes.themed(activity)
        assumeTrue(HdCarTurntable.find(ctx.assets) != null)
        val widget = HomeCards.create(HomeSlots.Card.CAR_3D, ctx) as CarOrbitCard
        val panel = LayoutInflater.from(ctx).inflate(R.layout.card_frame, null, false) as FrameLayout
        panel.addView(widget.view, FrameLayout.LayoutParams(-1, -1))
        layout(panel, 594, 410)
        val car = widget.descendants.filterIsInstance<CarOrbitView>().single()

        fun awaitFrame(previous: Bitmap?): Bitmap {
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
            while (System.nanoTime() < until) {
                shadowOf(Looper.getMainLooper()).idle()
                car.detailedFrame?.takeIf { it !== previous }?.let { return it }
                Thread.sleep(10)
            }
            error("Studio render did not load at heading ${car.heading}")
        }

        try {
            widget.shown(true)
            val blue = awaitFrame(null)
            CarLook(ctx).paint = CarPaint.byId("orange")
            widget.shown(true)
            val first = awaitFrame(blue)
            assertFalse(blue.sameAs(first))
            val front = capture(panel)
            val before = car.heading
            drag(car, car.width * .25f, car.height / 2f, car.width / 2f, 0f, twoFingers = true)
            assertEquals(before + 180f, car.heading, .01f)
            val other = awaitFrame(first)
            assertFalse(first.sameAs(other))
            val rear = capture(panel)
            assertFalse(front.sameAs(rear))
            if (Pictures.wanted) {
                val out = File("build/screenshots/cards").apply { mkdirs() }
                for ((angle, bitmap) in listOf("front" to front, "rear" to rear)) {
                    File(out, "car_3d_hd_$angle.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
            }
        } finally {
            widget.shown(false)
        }
        assertEquals(null, car.detailedFrame)
    }

    private fun capture(view: View): Bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        .also { view.draw(Canvas(it)) }

    private fun drag(view: View, x: Float, y: Float, dx: Float, dy: Float, twoFingers: Boolean = false) {
        val secondPointer = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        val steps = buildList {
            add(MotionEvent.ACTION_DOWN to 0f)
            if (twoFingers) add((MotionEvent.ACTION_POINTER_DOWN or secondPointer) to 0f)
            add(MotionEvent.ACTION_MOVE to .5f)
            add(MotionEvent.ACTION_MOVE to 1f)
            if (twoFingers) add((MotionEvent.ACTION_POINTER_UP or secondPointer) to 1f)
            add(MotionEvent.ACTION_UP to 1f)
        }
        for ((index, step) in steps.withIndex()) {
            val (action, fraction) = step
            val eventX = x + dx * fraction
            val eventY = y + dy * fraction
            val count = if (twoFingers && index in 1 until steps.lastIndex) 2 else 1
            val properties = Array(count) { pointer -> MotionEvent.PointerProperties().apply {
                id = pointer
                toolType = MotionEvent.TOOL_TYPE_FINGER
            } }
            val coordinates = Array(count) { pointer -> MotionEvent.PointerCoords().apply {
                this.x = eventX + pointer * 20f
                this.y = eventY
                pressure = 1f
                size = 1f
            } }
            val event = MotionEvent.obtain(0L, index * 20L, action, count, properties, coordinates,
                0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun layout(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }
}
