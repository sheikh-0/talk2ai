package app.talk2ai.live

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Changes the sample rate of 16-bit little-endian mono PCM by linear interpolation, chunk by
 * chunk, carrying its position across chunks so the joins are seamless. Turns the car
 * microphone's 16 kHz into the 24 kHz the Realtime API takes. Pure.
 */
class Resampler(inputRate: Int, outputRate: Int) {
    private val step = inputRate.toDouble() / outputRate

    /** Where the next output sample falls, counted from [previous] (index 0). */
    private var position = 0.0
    private var previous: Int? = null

    /** Resamples [length] bytes of [pcm]; returns the new bytes. */
    fun process(pcm: ByteArray, length: Int = pcm.size): ByteArray {
        val count = length / BYTES_PER_SAMPLE
        if (count == 0) return ByteArray(0)
        val offset = if (previous == null) 0 else 1
        val stream = IntArray(count + offset)
        previous?.let { stream[0] = it }
        for (i in 0 until count) stream[i + offset] = sample(pcm, i)

        val out = ArrayList<Int>((count / step).toInt() + 2)
        while (position + 1 < stream.size) {
            val index = floor(position).toInt()
            val fraction = position - index
            out += (stream[index] + (stream[index + 1] - stream[index]) * fraction).roundToInt()
            position += step
        }
        position -= stream.size - 1
        previous = stream.last()
        return ByteArray(out.size * BYTES_PER_SAMPLE).also { bytes ->
            out.forEachIndexed { i, value ->
                bytes[2 * i] = value.toByte()
                bytes[2 * i + 1] = (value shr BITS_PER_BYTE).toByte()
            }
        }
    }

    private fun sample(pcm: ByteArray, i: Int): Int =
        ((pcm[2 * i + 1].toInt() shl BITS_PER_BYTE) or (pcm[2 * i].toInt() and BYTE_MASK)).toShort().toInt()

    private companion object {
        const val BYTES_PER_SAMPLE = 2
        const val BITS_PER_BYTE = 8
        const val BYTE_MASK = 0xFF
    }
}
