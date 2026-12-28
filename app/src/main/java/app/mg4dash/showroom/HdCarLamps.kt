package app.mg4dash.showroom

import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import app.mg4dash.car.CarProps
import app.mg4dash.cards.CarCard
import app.mg4dash.pages.VehicleActivity
import org.json.JSONArray
import kotlin.math.cos
import kotlin.math.sin

/** Projected lamp segments for the exact angles in the HD asset pack. */
internal class HdCarLamps private constructor(private val frames: Array<FloatArray>) {
    data class State(
        val dipped: Boolean = false, val main: Boolean = false, val side: Boolean = false,
        val daytime: Boolean = false, val brake: Boolean = false,
        val signal: CarMotion.Signal = CarMotion.Signal.NONE,
    )

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    fun draw(canvas: Canvas, bounds: RectF, index: Int, state: State, indicatorsLit: Boolean) {
        val front = cos(index * 2.0 * Math.PI / frames.size).toFloat()
        val points = frames[index]
        fun lamp(segment: Int, color: Int, amount: Float, width: Float, start: Float = 0f) {
            if (amount <= 0f) return
            val at = segment * 4
            val x1 = bounds.left + points[at] * bounds.width()
            val y1 = bounds.top + points[at + 1] * bounds.height()
            val x2 = bounds.left + points[at + 2] * bounds.width()
            val y2 = bounds.top + points[at + 3] * bounds.height()
            stroke.color = color
            val scale = bounds.width() / 640f
            for (pass in 3 downTo 1) {
                stroke.strokeWidth = width * scale * pass
                stroke.alpha = (amount * when (pass) { 3 -> 16; 2 -> 48; else -> 232 }).toInt()
                canvas.drawLine(x1 + (x2 - x1) * start, y1 + (y2 - y1) * start, x2, y2, stroke)
            }
        }
        val face = (front * 2f).coerceIn(0f, 1f)
        val rear = (-front * 2f).coerceIn(0f, 1f)
        if (state.main || state.dipped || state.daytime || state.side) {
            val width = if (state.main) 4f else if (state.dipped) 2.6f else 1.4f
            val color = if (state.main) 0xFFF9FDFF.toInt() else 0xFFDCEFFF.toInt()
            lamp(0, color, face, width)
            lamp(1, color, face, width)
        }
        if (state.side || state.dipped || state.main || state.brake) {
            val red = if (state.brake) 0xFFFF4533.toInt() else 0xFFEA2020.toInt()
            val width = if (state.brake) 3.2f else 1.5f
            lamp(2, red, rear, width)
            lamp(3, red, rear, width)
            if (state.brake) lamp(4, red, rear, 2.2f)
        }
        if (indicatorsLit) {
            val amber = 0xFFFFAA26.toInt()
            val side = sin(index * 2.0 * Math.PI / frames.size).toFloat() * .65f
            // In the render pack, negative X is the car's right when viewed from the front.
            if (state.signal == CarMotion.Signal.RIGHT || state.signal == CarMotion.Signal.HAZARD) {
                lamp(0, amber, maxOf(face, side), 3f, .65f)
                lamp(2, amber, maxOf(rear, side), 3f, .75f)
            }
            if (state.signal == CarMotion.Signal.LEFT || state.signal == CarMotion.Signal.HAZARD) {
                lamp(1, amber, maxOf(face, -side), 3f, .65f)
                lamp(3, amber, maxOf(rear, -side), 3f, .75f)
            }
        }
    }

    companion object {
        fun load(assets: AssetManager, tilt: Int = 0): HdCarLamps? = runCatching {
            val json = assets.open("${HdCarTurntable.directory(tilt)}/lamps.json").bufferedReader().use { JSONArray(it.readText()) }
            require(json.length() == HdCarTurntable.FRAME_COUNT)
            HdCarLamps(Array(json.length()) { i ->
                val frame = json.getJSONArray(i)
                require(frame.length() == 5)
                FloatArray(20) { j -> frame.getJSONArray(j / 4).getDouble(j % 4).toFloat() }
            })
        }.getOrNull()

        /** Read-only. Unsupported properties stay off. Brake pressure is the existing pedal-based proxy. */
        fun read(previous: State): State {
            fun value(id: Int) = runCatching { CarProps.getInt(id) }.getOrNull()
            fun on(id: Int) = when (CarProps.readAnyOrNull(id)) {
                "true", "1" -> true
                "false", "0" -> false
                else -> null
            }
            val headlights = value(289410560)
            return State(
                dipped = on(555782944) ?: (headlights == 1),
                main = on(555782943) ?: (value(289410561) == 1),
                side = CarProps.readAny(VehicleActivity.SIDE_LIGHTS).let {
                    it.isNotEmpty() && it != "0" && it != "false"
                },
                daytime = on(557880145) ?: (headlights == 2),
                brake = CarMotion.brakeOf(value(CarCard.BRAKE_PRESSURE), previous.brake),
                signal = CarMotion.signalOf(value(CarCard.TURN)),
            )
        }
    }
}
