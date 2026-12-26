package com.horigin.app.grip

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hihonor.smartgripkit.SmartGripEventListener
import com.hihonor.smartgripkit.SmartGripEventManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * The hand that holds the phone, from HONOR's AI FreeGrip. One listener for the whole app, as HONOR advises, and only
 * while someone needs it. Main thread only.
 */
object GripSense {
    data class Reading(
        /** Answer of the kit (SmartGripEventManager.SMART_GRIP_*); [NOT_ASKED] or [BROKEN] otherwise. */
        val support: Int = NOT_ASKED,
        val listening: Boolean = false,
        val hand: Int = GripRules.UNKNOWN,
        val error: String = "",
    )

    const val NOT_ASKED = -1
    const val BROKEN = -2

    /** Passing the phone over goes through "both hands"; the buttons should make one move, not two. */
    private const val SETTLE_MS = 150L

    private val main = Handler(Looper.getMainLooper())
    private val users = HashSet<Any>()
    private var listener: SmartGripEventListener? = null
    private var pending = GripRules.UNKNOWN
    private val settle = Runnable { _reading.update { it.copy(hand = pending) } }

    private val _reading = MutableStateFlow(Reading())
    val reading: StateFlow<Reading> = _reading

    /** Starts for [user]. With [ask] it asks the phone anew: the permission may have changed meanwhile. */
    fun use(context: Context, user: Any, ask: Boolean = true) {
        users += user
        if (!ask && listener != null) return
        val app = context.applicationContext
        try {
            val support = SmartGripEventManager.getSmartGripSupportState(app)
            if (support != SmartGripEventManager.SMART_GRIP_SUPPORT) {
                stop(app)
            } else if (listener == null) {
                val mine = object : SmartGripEventListener() {
                    override fun onSmartGripEventChanged(state: Int) {
                        main.post { if (listener === this) heard(state) }
                    }
                }
                if (SmartGripEventManager.registerSmartGripMotionListener(app, mine)) listener = mine
            }
            _reading.update { it.copy(support = support, listening = listener != null, error = "") }
        } catch (e: Throwable) { // Also a missing class: the kit calls into HONOR's own framework.
            _reading.value = Reading(BROKEN, error = e.toString())
        }
    }

    fun release(context: Context, user: Any) {
        if (users.remove(user) && users.isEmpty()) stop(context.applicationContext)
    }

    private fun heard(state: Int) {
        pending = state
        main.removeCallbacks(settle)
        val known = _reading.value.hand
        // The first hand counts at once.
        if (known == GripRules.UNKNOWN || known == GripRules.NOT_HELD) settle.run() else main.postDelayed(settle, SETTLE_MS)
    }

    private fun stop(app: Context) {
        main.removeCallbacks(settle)
        val old = listener ?: return
        listener = null
        val error = try {
            SmartGripEventManager.unregisterSmartGripMotionListener(app, old)
            ""
        } catch (e: Throwable) {
            e.toString()
        }
        _reading.update { it.copy(listening = false, hand = GripRules.UNKNOWN, error = error) }
    }
}
