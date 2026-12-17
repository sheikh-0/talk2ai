package app.talk2ai.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class EndpointerTest {

    private val config = Endpointer.Config(noSpeechTimeoutMs = 3_000, endSilenceMs = 1_000, maxUtteranceMs = 5_000)
    private val random = Random(42)

    /** 20 ms of 16 kHz audio: a 220 Hz tone of [amplitude], or noise when [noise]. */
    private fun chunk(amplitude: Int, noise: Boolean = false): ByteArray {
        val samples = 320
        val bytes = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val value = if (noise) random.nextInt(-amplitude, amplitude + 1) else (amplitude * sin(2 * PI * 220 * i / 16_000)).toInt()
            bytes[2 * i] = (value and 0xFF).toByte()
            bytes[2 * i + 1] = (value shr 8).toByte()
        }
        return bytes
    }

    /** Feeds [ms] of the chunk; returns the first decision that isn't CONTINUE, or CONTINUE. */
    private fun Endpointer.feed(ms: Int, chunk: () -> ByteArray): Endpointer.Decision {
        repeat(ms / 20) {
            val bytes = chunk()
            val decision = accept(bytes, bytes.size)
            if (decision != Endpointer.Decision.CONTINUE) return decision
        }
        return Endpointer.Decision.CONTINUE
    }

    @Test fun approvalAcceptsVeryShortWordsAndEndsWithinASecondOfQuiet() {
        val input = Endpointer(ConfirmationWindow.endpoint)
        input.feed(220) { chunk(40) }
        input.feed(80) { chunk(5000) }
        assertTrue(input.heardSpeech)
        assertEquals(Endpointer.Decision.CONTINUE, input.feed(720) { chunk(40) })
        assertEquals(Endpointer.Decision.END_OF_SPEECH, input.feed(20) { chunk(40) })
    }

    @Test fun silenceAndEndlessFragmentsHaveSeparateShortCaps() {
        assertEquals(Endpointer.Decision.NO_SPEECH,
            Endpointer(ConfirmationWindow.endpoint).feed(3200) { chunk(0) })
        val input = Endpointer(ConfirmationWindow.endpoint)
        val frame = chunk(10)
        repeat(199) { assertEquals(Endpointer.Decision.CONTINUE, input.accept(frame, frame.size, true)) }
        assertEquals(Endpointer.Decision.TOO_LONG, input.accept(frame, frame.size, true))
    }

    @Test
    fun `quiet road noise alone ends as no speech at the timeout`() {
        val endpointer = Endpointer(config)
        assertEquals(Endpointer.Decision.CONTINUE, endpointer.feed(2_900) { chunk(60, noise = true) })
        assertEquals(Endpointer.Decision.NO_SPEECH, endpointer.feed(200) { chunk(60, noise = true) })
        assertFalse(endpointer.heardSpeech)
    }

    @Test
    fun `speech followed by a second of quiet is the end of speech`() {
        val endpointer = Endpointer(config)
        endpointer.feed(300) { chunk(60, noise = true) }
        assertEquals(Endpointer.Decision.CONTINUE, endpointer.feed(1_500) { chunk(8_000) })
        assertTrue(endpointer.heardSpeech)
        assertEquals(Endpointer.Decision.CONTINUE, endpointer.feed(900) { chunk(60, noise = true) })
        assertEquals(Endpointer.Decision.END_OF_SPEECH, endpointer.feed(200) { chunk(60, noise = true) })
    }

    @Test
    fun `short pauses between words don't end the utterance`() {
        val endpointer = Endpointer(config)
        endpointer.feed(300) { chunk(60, noise = true) }
        repeat(5) {
            assertEquals(Endpointer.Decision.CONTINUE, endpointer.feed(400) { chunk(8_000) })
            assertEquals(Endpointer.Decision.CONTINUE, endpointer.feed(500) { chunk(60, noise = true) })
        }
    }

    @Test
    fun `a click shorter than a syllable isn't speech`() {
        val endpointer = Endpointer(config)
        endpointer.feed(300) { chunk(60, noise = true) }
        endpointer.feed(100) { chunk(8_000) }
        assertFalse(endpointer.heardSpeech)
        assertEquals(Endpointer.Decision.NO_SPEECH, endpointer.feed(3_000) { chunk(60, noise = true) })
    }

    @Test
    fun `an utterance that never pauses is cut off`() {
        val endpointer = Endpointer(config)
        endpointer.feed(300) { chunk(60, noise = true) }
        assertEquals(Endpointer.Decision.CONTINUE, endpointer.feed(4_900) { chunk(8_000) })
        assertEquals(Endpointer.Decision.TOO_LONG, endpointer.feed(200) { chunk(8_000) })
    }

    @Test
    fun `loud steady noise is learned as the floor and only louder speech counts`() {
        val endpointer = Endpointer(config)
        assertEquals(Endpointer.Decision.CONTINUE, endpointer.feed(2_000) { chunk(3_000, noise = true) })
        assertFalse(endpointer.heardSpeech)
        endpointer.feed(600) { chunk(20_000) }
        assertTrue(endpointer.heardSpeech)
    }
}
