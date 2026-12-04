// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.car

import org.junit.Assert.assertEquals
import org.junit.Test

class CarDisplayTest {
    @Test
    fun laysThePagesOutInTheCarsOwnDp() {
        // A 160 dpi head unit and a 480 dpi phone: a CSS pixel is one of the car's dp.
        assertEquals(3f, CarDisplay.layoutScale(800, 480, 480, 160), 0.001f)
        assertEquals(1.5f, CarDisplay.layoutScale(800, 480, 480, 320), 0.001f)
    }

    @Test
    fun capsThePixelsItLaysOut() {
        // 1190x700 at 3x would be 7.5 million pixels: capped at 4 million, the pages show larger instead.
        val scale = CarDisplay.layoutScale(1190, 700, 480, 160)
        assertEquals(4_000_000f, 1190 * 700 * scale * scale, 1_000f)
    }

    @Test
    fun neverDrawsThePagesLargerThanLaidOut() {
        assertEquals(1f, CarDisplay.layoutScale(1920, 720, 160, 240), 0.001f)
        assertEquals(1f, CarDisplay.layoutScale(4000, 4000, 480, 160), 0.001f)
        assertEquals(1f, CarDisplay.layoutScale(0, 0, 480, 0), 0.001f)
    }
}
