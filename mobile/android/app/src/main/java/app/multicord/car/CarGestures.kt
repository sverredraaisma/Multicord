// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.car

/**
 * Android Auto's gestures on the car's screen as one finger's touches on the pages (CarDisplay sends them as
 * MotionEvents). Android Auto says where a tap is, but not where a scroll starts, only how far it went: a scroll
 * puts the finger down where the user last tapped, while they have touched the screen within AIM_MS (each
 * gesture keeps that aim; [forgetTap] drops it), else at [start] (the drawer's middle while it is open) or the
 * middle of the screen; the finger lifts when the scrolling stops ([lift]) or with a fling, whose speed the last moves carry so the page
 * goes on scrolling as after a flick on the phone. A finger that would leave the screen is put down again at
 * its starting point. A scroll's finger that lifts having moved less than TAP_SLOP is cancelled, not lifted:
 * Android Auto pauses between scroll events, and such a short press would be a tap on whatever has scrolled
 * under it. Positions are the surface's pixels; times are uptime milliseconds.
 */
class CarGestures {
    enum class Action { DOWN, MOVE, UP, CANCEL }

    data class Touch(val action: Action, val x: Float, val y: Float, val downTime: Long, val time: Long)

    private var down: Long? = null
    private var x = 0f
    private var y = 0f
    /** Where the finger went down, and how far from there it has been. */
    private var downX = 0f
    private var downY = 0f
    private var moved = 0f
    /** The last event's time: events go out in order even when a fling's moves are dated ahead. */
    private var last = 0L
    /** Where a scroll puts the finger down with no tap to aim it; null: the middle of the screen. */
    var start: Pair<Float, Float>? = null
    /** The last tap, which aims scrolls while the screen is touched again within AIM_MS. */
    private var tap: Pair<Float, Float>? = null
    private var touched = 0L

    /** A tap at (x, y): down and up there. A finger still down from a scroll lifts first. */
    fun click(x: Float, y: Float, now: Long): List<Touch> {
        val touches = lift(now).toMutableList()
        val time = at(now)
        tap = x to y
        touched = now
        touches += Touch(Action.DOWN, x, y, time, time)
        touches += Touch(Action.UP, x, y, time, at(time + TAP_MS))
        return touches
    }

    /**
     * Scrolled by (distanceX, distanceY) since the last scroll, as Android's GestureDetector reports it (the
     * content's way: the finger moved the other way). The finger goes down first if it is not.
     */
    fun scroll(distanceX: Float, distanceY: Float, now: Long, width: Int, height: Int): List<Touch> {
        val touches = ArrayList<Touch>()
        aim(now)
        if (down == null) touches += press(now, width, height)
        var toX = x - distanceX
        var toY = y - distanceY
        if (!inside(toX, toY, width, height)) {
            // Off the screen: lifted, and put down again where it started, to go on from there.
            touches += lift(now)
            touches += press(now, width, height)
            toX = x - distanceX
            toY = y - distanceY
            if (!inside(toX, toY, width, height)) return touches
        }
        touches += move(toX, toY, now)
        return touches
    }

    /** A fling at (velocityX, velocityY) pixels a second, the finger's way: a few quick moves at that speed, then up. */
    fun fling(velocityX: Float, velocityY: Float, now: Long, width: Int, height: Int): List<Touch> {
        val touches = ArrayList<Touch>()
        aim(now)
        if (down == null) touches += press(now, width, height)
        var time = at(now)
        repeat(FLING_MOVES) {
            time += FLING_STEP_MS
            val toX = (x + velocityX * FLING_STEP_MS / 1000f).coerceIn(0f, width - 1f)
            val toY = (y + velocityY * FLING_STEP_MS / 1000f).coerceIn(0f, height - 1f)
            touches += move(toX, toY, time)
        }
        touches += lift(time)
        return touches
    }

    /** The finger lifts, if it is down; it is cancelled if it moved less than TAP_SLOP. */
    fun lift(now: Long): List<Touch> {
        val downTime = down ?: return emptyList()
        down = null
        return listOf(Touch(if (moved < TAP_SLOP) Action.CANCEL else Action.UP, x, y, downTime, at(now)))
    }

    val pressed: Boolean get() = down != null

    /** The pages' layout changed (the drawer opened or closed, another view showed): the last tap aims no more. */
    fun forgetTap() {
        tap = null
    }

    /** A tap aims this gesture if the screen was touched within AIM_MS, and the gesture keeps it. */
    private fun aim(now: Long) {
        if (now - touched > AIM_MS) tap = null
        touched = now
    }

    private fun press(now: Long, width: Int, height: Int): Touch {
        val (startX, startY) = (tap ?: start)?.takeIf { inside(it.first, it.second, width, height) } ?: ((width / 2f) to (height / 2f))
        x = startX
        y = startY
        downX = x
        downY = y
        moved = 0f
        val time = at(now)
        down = time
        return Touch(Action.DOWN, x, y, time, time)
    }

    private fun move(toX: Float, toY: Float, now: Long): Touch {
        x = toX
        y = toY
        moved = maxOf(moved, kotlin.math.hypot(x - downX, y - downY))
        return Touch(Action.MOVE, x, y, down!!, at(now))
    }

    /** `now`, or later than the last event. */
    private fun at(now: Long): Long = maxOf(now, last).also { last = it }

    private fun inside(x: Float, y: Float, width: Int, height: Int) = x >= 0 && y >= 0 && x < width && y < height

    companion object {
        /** How far, in the surface's pixels, a scroll's finger must move to be lifted rather than cancelled. */
        const val TAP_SLOP = 16f
        /** How long a tap's finger stays down. */
        const val TAP_MS = 40L
        /** How long a tap aims scrolls after the screen was last touched. */
        const val AIM_MS = 5_000L
        /** How long after the last scroll the finger lifts. */
        const val IDLE_MS = 150L
        const val FLING_MOVES = 3
        const val FLING_STEP_MS = 10L
    }
}
