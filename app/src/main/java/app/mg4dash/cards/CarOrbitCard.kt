package app.mg4dash.cards

import android.content.Context
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarOrbitView
import app.mg4dash.showroom.HdCarTurntable
import app.mg4dash.showroom.HdCarLamps
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.OptionsPopup
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** A rotatable MG4 EV using the configuration selected in Colours and style. */
internal class CarOrbitCard(context: Context) : LinearLayout(context), HomeCard {
    override val card = HomeSlots.Card.CAR_3D
    override val view: View get() = this

    private val look = CarLook(context)
    private val studioPaint = MutableStateFlow(look.paint.hex)
    private val car = CarOrbitView(context)
    private val options = CardPrefs(context, card)
    private val studio = HdCarTurntable.find(context.assets)
    private val lampProjections = mutableMapOf<Int, HdCarLamps?>()
    private val live = CardScope()
    private var onScreen = false

    init {
        orientation = VERTICAL
        CardKit.pad(this)
        addView(car, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (studio != null) {
            car.studioTilts = studio.supportsTilt
            car.lampProjection = HdCarLamps.load(context.assets)
            lampProjections[0] = car.lampProjection
        }
    }

    override fun shown(on: Boolean) {
        onScreen = on
        if (on) {
            car.applyLook(look)
            studioPaint.value = look.paint.hex
        }
        updateMode()
    }

    override fun options(popup: OptionsPopup): OptionsPopup? {
        if (studio == null) return null
        return popup.toggle(context.getString(R.string.car_3d_hd), context.getString(R.string.car_3d_hd_desc),
            { options.bool(HD, true) }) { enabled ->
            options.setBool(HD, enabled)
            updateMode()
        }.note { HdCarTurntable.CREDIT }
    }

    private fun updateMode() {
        val turntable = studio ?: return
        val detailed = onScreen && options.bool(HD, true)
        car.studioActive = detailed
        live.set(detailed) {
            launch {
                turntable.collect(car.poses, studioPaint) { index, tilt, bitmap ->
                    if (!lampProjections.containsKey(tilt)) lampProjections[tilt] = withContext(Dispatchers.IO) { HdCarLamps.load(context.assets, tilt) }
                    car.detailedFrameIndex = index
                    car.detailedTilt = tilt
                    car.lampProjection = lampProjections[tilt]
                    car.detailedFrame = bitmap
                }
            }
            if (!BuildConfig.MOCK && lampProjections[0] != null) launch {
                while (isActive) {
                    val previous = car.lamps
                    car.lamps = withContext(Dispatchers.IO) { HdCarLamps.read(previous) }
                    delay(CarCard.MOTION_MS)
                }
            }
        }
        if (!detailed) {
            car.detailedFrame = null
            car.lamps = HdCarLamps.State()
            turntable.clear()
        }
    }

    private companion object {
        const val HD = "hd"
    }
}
