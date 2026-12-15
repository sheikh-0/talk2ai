package app.talk2ai.live

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class ResamplerTest {
    private fun pcm(samples: IntArray) = ByteArray(samples.size * 2).also { b ->
        samples.forEachIndexed { i, s ->
            b[2 * i] = s.toByte()
            b[2 * i + 1] = (s shr 8).toByte()
        }
    }

    private fun samples(pcm: ByteArray) = IntArray(pcm.size / 2) { i ->
        ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)).toShort().toInt()
    }

    private fun tone(n: Int, rate: Int, hz: Double = 440.0) = IntArray(n) { (10_000 * sin(2 * PI * hz * it / rate)).toInt() }

    @Test
    fun `16 kHz becomes 24 kHz, one and a half samples for each`() {
        val out = Resampler(16_000, 24_000).process(pcm(tone(16_000, 16_000)))
        assertTrue(abs(out.size / 2 - 24_000) <= 2)
    }

    @Test
    fun `chunks join seamlessly, as if it were one piece`() {
        val input = pcm(tone(1_600, 16_000))
        val whole = Resampler(16_000, 24_000).process(input)
        val chunked = Resampler(16_000, 24_000).let { r ->
            input.toList().chunked(640).map { r.process(it.toByteArray()) }.reduce { a, b -> a + b }
        }
        assertArrayEquals(whole, chunked)
    }

    @Test
    fun `the sound stays the same tone`() {
        val out = samples(Resampler(16_000, 24_000).process(pcm(tone(16_000, 16_000))))
        val expected = tone(out.size, 24_000)
        val worst = out.indices.maxOf { abs(out[it] - expected[it]) }
        assertTrue("worst error $worst", worst < 200) // under 2% of the amplitude
        assertEquals(0, Resampler(16_000, 24_000).process(ByteArray(0)).size)
    }
}
