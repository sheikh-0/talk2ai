package app.talk2ai.car

import app.talk2ai.talk.TalkState
import kotlin.math.PI
import kotlin.math.sin

/**
 * How the status circle moves at a moment: the mark breathes while listening, turns while
 * thinking and pulses while speaking. Idle doesn't move, so nothing is redrawn while idle.
 */
data class OrbMotion(
    /** The mark's size relative to its resting size. */
    val scale: Float = 1f,
    val speaking: Boolean = false,
    /** The mark's rotation in degrees. */
    val rotation: Float = 0f,
    /** Listening: how far out the outgoing wave is (0 to 1), else null. */
    val wave: Float? = null,
    /** Thinking: where the spinning arc on the ring starts, in degrees, else null. */
    val arcStart: Float? = null,
) {
    companion object {
        fun animates(phase: TalkState.Phase): Boolean = phase != TalkState.Phase.IDLE

        fun at(phase: TalkState.Phase, timeMs: Long): OrbMotion = when (phase) {
            TalkState.Phase.IDLE -> OrbMotion()
            TalkState.Phase.LISTENING -> OrbMotion(
                scale = 1f + BREATH * wave(timeMs, BREATH_PERIOD_MS),
                wave = (timeMs % WAVE_PERIOD_MS) / WAVE_PERIOD_MS.toFloat(),
            )
            TalkState.Phase.CONNECTING, TalkState.Phase.THINKING -> OrbMotion(
                rotation = (timeMs % TURN_PERIOD_MS) * FULL_TURN / TURN_PERIOD_MS,
                arcStart = (timeMs % ARC_PERIOD_MS) * FULL_TURN / ARC_PERIOD_MS,
            )
            TalkState.Phase.SPEAKING -> OrbMotion(speaking = true, scale = 1f + PULSE * wave(timeMs, PULSE_PERIOD_MS))
        }

        /** A sine from -1 to 1 with the given period. */
        private fun wave(timeMs: Long, periodMs: Long): Float =
            sin(2 * PI * (timeMs % periodMs) / periodMs).toFloat()

        const val FULL_TURN = 360f
        private const val BREATH = 0.06f
        private const val BREATH_PERIOD_MS = 1600L
        private const val WAVE_PERIOD_MS = 1600L
        private const val TURN_PERIOD_MS = 4000L
        private const val ARC_PERIOD_MS = 1800L
        private const val PULSE = 0.072f
        private const val PULSE_PERIOD_MS = 480L
    }
}
