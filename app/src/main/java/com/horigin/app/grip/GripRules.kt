package com.horigin.app.grip

/** Pure rules of the call buttons: which side, where on the screen, and whether a notification is a ringing call. */
object GripRules {
    /** Values of the setting; the first follows the hand. */
    const val AUTO = 0
    const val LEFT = 1
    const val RIGHT = 2

    /** Held with both hands: one button on each side. */
    const val SPLIT = 3

    /** What the HONOR kit reports (SmartGripEventManager.GRIP_STATE_*). */
    const val NOT_HELD = 0
    const val HAND_LEFT = 1
    const val HAND_RIGHT = 2
    const val HANDS_BOTH = 3
    const val UNKNOWN = 16

    /** Percent of the screen height from the top. */
    const val HIGHEST = 35
    const val LOWEST = 75

    enum class Ring { NONE, BUTTONS, OPEN_ONLY }

    class Spots(val answerX: Int, val answerY: Int, val declineX: Int, val declineY: Int)

    /** Side of the buttons. Lying on a table or unknown = they stay on the [last] side. */
    fun side(mode: Int, hand: Int, last: Int): Int = when {
        mode == LEFT || mode == RIGHT -> mode
        hand == HAND_LEFT -> LEFT
        hand == HAND_RIGHT -> RIGHT
        hand == HANDS_BOTH -> SPLIT
        else -> last
    }

    /** Middle points of both buttons. */
    fun place(side: Int, width: Int, height: Int, heightPercent: Int, size: Int, gap: Int, edge: Int): Spots {
        val near = edge + size / 2
        val half = (size + gap) / 2
        // On its side the screen is so low that the lowest place would push a button out.
        val y = (height * heightPercent / 100).coerceIn(half + near, maxOf(half + near, height - half - near))
        if (side == SPLIT) return Spots(width - near, y, near, y)
        val x = if (side == LEFT) near else width - near
        return Spots(x, y + half, x, y - half)
    }

    /**
     * Whether a notification is a call that rings now. [callType] is `android.callType`: 1 incoming, 2 on, 3 being
     * screened, 0 not a CallStyle. "Accept / Decline" alone is no call: file transfers and invitations have it too.
     */
    fun ring(isCall: Boolean, callType: Int, answer: Boolean, decline: Boolean, hangUp: Boolean, fullScreen: Boolean): Ring = when {
        callType == 2 || callType == 3 -> Ring.NONE
        callType == 1 -> Ring.BUTTONS
        isCall && answer || fullScreen && answer && decline -> Ring.BUTTONS
        isCall && fullScreen && !hangUp -> Ring.OPEN_ONLY
        else -> Ring.NONE
    }
}
