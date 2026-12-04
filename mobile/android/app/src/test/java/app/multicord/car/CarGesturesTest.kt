// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.car

import app.multicord.car.CarGestures.Action.CANCEL
import app.multicord.car.CarGestures.Action.DOWN
import app.multicord.car.CarGestures.Action.MOVE
import app.multicord.car.CarGestures.Action.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarGesturesTest {
    private val w = 1000
    private val h = 600

    private fun List<CarGestures.Touch>.shape() = map { Triple(it.action, it.x, it.y) }

    @Test
    fun aTapIsDownAndUpWhereItIs() {
        val touches = CarGestures().click(120f, 80f, 1_000)
        assertEquals(listOf(Triple(DOWN, 120f, 80f), Triple(UP, 120f, 80f)), touches.shape())
        assertEquals(1_000L, touches[0].time)
        assertEquals(1_000L + CarGestures.TAP_MS, touches[1].time)
        assertTrue(touches.all { it.downTime == 1_000L })
    }

    @Test
    fun aScrollPutsTheFingerDownInTheMiddleAndMovesItAgainstTheDistance() {
        val gestures = CarGestures()
        // Content scrolled 30 px down (distanceY > 0): the finger moved 30 px up.
        assertEquals(listOf(Triple(DOWN, 500f, 300f), Triple(MOVE, 500f, 270f)), gestures.scroll(0f, 30f, 1_000, w, h).shape())
        assertEquals(listOf(Triple(MOVE, 490f, 250f)), gestures.scroll(10f, 20f, 1_016, w, h).shape())
        assertTrue(gestures.pressed)
        val up = gestures.lift(1_200)
        assertEquals(listOf(Triple(UP, 490f, 250f)), up.shape())
        assertEquals(1_000L, up[0].downTime)
        assertFalse(gestures.pressed)
        assertEquals(emptyList<CarGestures.Touch>(), gestures.lift(1_300))
    }

    @Test
    fun aScrollStartsWhereTheUserLastTappedWhileTheyKeepTouching() {
        val gestures = CarGestures()
        gestures.click(100f, 400f, 1_000)
        assertEquals(listOf(Triple(DOWN, 100f, 400f), Triple(MOVE, 100f, 350f)), gestures.scroll(0f, 50f, 2_000, w, h).shape())
        gestures.lift(2_100)
        // Each gesture keeps the aim: 4.9 s after the last scroll, still there.
        assertEquals(Triple(DOWN, 100f, 400f), gestures.scroll(0f, 10f, 2_000 + CarGestures.AIM_MS - 100, w, h).shape().first())
        gestures.lift(7_000)
        // Untouched for longer than AIM_MS: the middle.
        assertEquals(Triple(DOWN, 500f, 300f), gestures.scroll(0f, 10f, 7_000 + CarGestures.AIM_MS + 1, w, h).shape().first())
    }

    @Test
    fun aLayoutChangeForgetsTheTap() {
        val gestures = CarGestures()
        gestures.start = 150f to 300f
        gestures.click(900f, 100f, 1_000)
        gestures.forgetTap()
        assertEquals(Triple(DOWN, 150f, 300f), gestures.scroll(0f, 10f, 1_500, w, h).shape().first())
    }

    @Test
    fun aScrollWithNoTapStartsWhereItIsTold() {
        val gestures = CarGestures()
        assertEquals(Triple(DOWN, 500f, 300f), gestures.scroll(0f, 50f, 2_000, w, h).shape().first())
        gestures.lift(2_100)
        gestures.start = 150f to 300f
        assertEquals(listOf(Triple(DOWN, 150f, 300f), Triple(MOVE, 150f, 250f)), gestures.scroll(0f, 50f, 3_000, w, h).shape())
        gestures.lift(3_100)
        // A start off the screen is the middle.
        gestures.start = 5_000f to 300f
        assertEquals(Triple(DOWN, 500f, 300f), gestures.scroll(0f, 1f, 4_000, w, h).shape().first())
    }

    @Test
    fun aFingerThatWouldLeaveTheScreenStartsAgain() {
        val gestures = CarGestures()
        gestures.scroll(0f, 250f, 1_000, w, h)
        // At y 50, 80 more would leave the top: up there, down again in the middle, then the move.
        assertEquals(
            listOf(Triple(UP, 500f, 50f), Triple(DOWN, 500f, 300f), Triple(MOVE, 500f, 220f)),
            gestures.scroll(0f, 80f, 1_016, w, h).shape(),
        )
        // A move that leaves the screen even from the start is dropped, the finger down there.
        assertEquals(listOf(Triple(UP, 500f, 220f), Triple(DOWN, 500f, 300f)), gestures.scroll(0f, 400f, 1_032, w, h).shape())
    }

    @Test
    fun aFlingEndsTheScrollWithItsSpeed() {
        val gestures = CarGestures()
        gestures.scroll(0f, 10f, 1_000, w, h)
        val touches = gestures.fling(0f, -2_000f, 1_016, w, h)
        assertEquals(listOf(MOVE, MOVE, MOVE, UP), touches.map { it.action })
        // 2000 px/s up, 10 ms apart: 20 px each.
        assertEquals(listOf(270f, 250f, 230f, 230f), touches.map { it.y })
        assertEquals(listOf(1_026L, 1_036L, 1_046L, 1_046L), touches.map { it.time })
        assertFalse(gestures.pressed)
    }

    @Test
    fun aFlingWithNoScrollPutsTheFingerDownFirstAndKeepsItOnTheScreen() {
        val touches = CarGestures().fling(100_000f, 0f, 1_000, w, h)
        assertEquals(DOWN, touches.first().action)
        assertTrue(touches.all { it.x in 0f..(w - 1f) })
    }

    @Test
    fun eventsNeverGoBackInTime() {
        val gestures = CarGestures()
        val all = gestures.fling(0f, 1_000f, 1_000, w, h) + gestures.click(10f, 10f, 1_001) + gestures.scroll(0f, 5f, 1_002, w, h)
        assertEquals(all.map { it.time }.sorted(), all.map { it.time })
    }

    @Test
    fun aScrollThatBarelyMovedIsCancelledNotATap() {
        val gestures = CarGestures()
        gestures.scroll(0f, 5f, 1_000, w, h)
        assertEquals(listOf(CANCEL), gestures.lift(1_200).map { it.action })
        gestures.scroll(0f, 30f, 2_000, w, h)
        assertEquals(listOf(UP), gestures.lift(2_200).map { it.action })
    }

    @Test
    fun aTapLiftsAScrollingFingerFirst() {
        val gestures = CarGestures()
        gestures.scroll(0f, 10f, 1_000, w, h)
        assertEquals(listOf(CANCEL, DOWN, UP), gestures.click(5f, 5f, 1_010).map { it.action })
    }
}
