package app.talk2ai.car

import app.talk2ai.talk.TalkState.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbMotionTest {
    private fun scales(phase: Phase) = (0L until 2000L step 20).map { OrbMotion.at(phase, it).scale }

    @Test
    fun `idle stands still, so no frames are drawn`() {
        assertFalse(OrbMotion.animates(Phase.IDLE))
        assertEquals(OrbMotion(), OrbMotion.at(Phase.IDLE, 12_345))
        Phase.entries.filter { it != Phase.IDLE }.forEach { assertTrue(OrbMotion.animates(it)) }
    }

    @Test
    fun `listening breathes and sends out a wave`() {
        val breath = scales(Phase.LISTENING)
        assertTrue(breath.max() > 1.04f && breath.min() < 0.96f)
        val waves = (0L until 1600L step 100).map { OrbMotion.at(Phase.LISTENING, it).wave!! }
        assertTrue(waves.all { it in 0f..1f })
        assertEquals(waves.sorted(), waves) // moves outward, then starts again
        assertNull(OrbMotion.at(Phase.LISTENING, 0).arcStart)
    }

    @Test
    fun `thinking turns, and the arc goes round`() {
        val turns = (0L until 4000L step 500).map { OrbMotion.at(Phase.THINKING, it).rotation }
        assertEquals(turns.sorted(), turns)
        assertTrue(turns.last() > 300f)
        assertNotNull(OrbMotion.at(Phase.THINKING, 0).arcStart)
        assertEquals(1f, OrbMotion.at(Phase.THINKING, 777).scale)
    }

    @Test
    fun `speaking pulses faster and harder than listening breathes`() {
        val pulse = scales(Phase.SPEAKING)
        assertTrue(pulse.max() - pulse.min() > scales(Phase.LISTENING).let { it.max() - it.min() })
        val ups = pulse.zipWithNext().count { (a, b) -> a < 1f && b >= 1f }
        assertTrue("pulses in 2 s: $ups", ups >= 4)
    }
}
