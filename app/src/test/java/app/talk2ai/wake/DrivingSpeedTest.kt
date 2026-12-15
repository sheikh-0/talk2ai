package app.talk2ai.wake

import org.junit.Assert.*
import org.junit.Test

class DrivingSpeedTest {
    private val speed = DrivingSpeed()
    private fun fix(time: Long, mps: Float = 4f, accuracy: Float = 0.4f, now: Long = time) =
        speed.sample(time, now, mps, accuracy)

    @Test fun requiresSixSecondsAboveTenKph() {
        assertFalse(fix(0))
        assertFalse(fix(2_000))
        assertFalse(fix(4_000))
        assertTrue(fix(6_000))
    }

    @Test fun slowOrUnreliableFixRestartsTheWindow() {
        assertFalse(fix(0))
        assertFalse(fix(3_000))
        assertFalse(fix(6_000, 10f / 3.6f))
        assertFalse(fix(9_000))
        assertFalse(fix(12_000, accuracy = 2f))
        assertFalse(fix(15_000))
        assertFalse(fix(18_000, Float.NaN))
        assertFalse(fix(21_000))
        assertFalse(fix(24_000, accuracy = Float.NaN))
        assertFalse(fix(27_000))
        assertFalse(fix(30_000))
        assertTrue(fix(33_000))
    }

    @Test fun staleDuplicateAndWidelySpacedFixesCannotStartRecording() {
        assertFalse(fix(0, now = 15_000))
        assertFalse(fix(2_000))
        assertFalse(fix(2_000))
        assertFalse(fix(15_000))
        assertFalse(fix(16_000))
        assertFalse(fix(18_000))
        assertTrue(fix(21_000))
    }
}
