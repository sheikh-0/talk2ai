package app.talk2ai.voice

import kotlin.math.max

/**
 * Decides from loudness alone when the user has finished speaking, or never started. The noise
 * floor is measured at the start and keeps adapting, so road noise isn't taken for speech.
 * Pure: fed 16-bit little-endian mono PCM in chunks of any size.
 */
class Endpointer(private val config: Config = Config()) {

    data class Config(
        val sampleRate: Int = 16_000,
        /** Give up when nothing is said for this long. */
        val noSpeechTimeoutMs: Long = 8_000,
        /** Speech has ended after this much quiet. */
        val endSilenceMs: Long = 1_850,
        /** A single utterance is cut off after this long. */
        val maxUtteranceMs: Long = 30_000,
        /** Sound this long counts as speech, not a click or a bump. */
        val minSpeechMs: Long = 150,
        /** The first part of the audio sets the starting noise floor. */
        val calibrationMs: Long = 200,
        /** Hard cap even if callbacks keep reporting fragments against road noise. */
        val maxSessionMs: Long = Long.MAX_VALUE,
    )

    enum class Decision { CONTINUE, END_OF_SPEECH, NO_SPEECH, TOO_LONG }

    private var elapsedMs = 0.0
    private var noiseFloor = -1.0
    private var calibrationSum = 0.0
    private var calibrationMs = 0.0
    private var voicedRunMs = 0.0
    private var speechStartMs = -1.0
    private var silenceMs = 0.0

    val heardSpeech: Boolean get() = speechStartMs >= 0

    fun accept(pcm: ByteArray, length: Int, recognizedWords: Boolean = false): Decision {
        val samples = length / BYTES_PER_SAMPLE
        if (samples == 0) return Decision.CONTINUE
        val durationMs = samples * MS_PER_SECOND / config.sampleRate
        val energy = meanSquare(pcm, samples)
        elapsedMs += durationMs
        if (elapsedMs >= config.maxSessionMs) return Decision.TOO_LONG

        if (calibrationMs < config.calibrationMs) {
            calibrationSum += energy * durationMs
            calibrationMs += durationMs
            noiseFloor = max(calibrationSum / calibrationMs, MIN_NOISE_FLOOR)
            return Decision.CONTINUE
        }

        val voiced = energy > max(noiseFloor * SPEECH_TO_NOISE, MIN_SPEECH_ENERGY)
        if (voiced) {
            voicedRunMs += durationMs
            silenceMs = 0.0
            if (!heardSpeech && voicedRunMs >= config.minSpeechMs) speechStartMs = elapsedMs - voicedRunMs
        } else {
            voicedRunMs = 0.0
            silenceMs += durationMs
            // Follow the noise down quickly and up slowly, so speech can't raise it much.
            val rate = if (energy < noiseFloor) FLOOR_FALL else FLOOR_RISE
            noiseFloor = max(noiseFloor + (energy - noiseFloor) * rate, MIN_NOISE_FLOOR)
        }

        // Quiet words and speech during calibration can sit under the energy threshold.
        // Leave those turns to the recognizer's bounded word/pause timer.
        return when {
            !heardSpeech && recognizedWords -> Decision.CONTINUE
            heardSpeech && silenceMs >= config.endSilenceMs -> Decision.END_OF_SPEECH
            heardSpeech && elapsedMs - speechStartMs >= config.maxUtteranceMs -> Decision.TOO_LONG
            !heardSpeech && elapsedMs >= config.noSpeechTimeoutMs -> Decision.NO_SPEECH
            else -> Decision.CONTINUE
        }
    }

    private fun meanSquare(pcm: ByteArray, samples: Int): Double {
        var sum = 0.0
        for (i in 0 until samples) {
            val low = pcm[2 * i].toInt() and BYTE_MASK
            val sample = (pcm[2 * i + 1].toInt() shl BITS_PER_BYTE) or low
            val value = sample.toShort().toDouble()
            sum += value * value
        }
        return sum / samples
    }

    private companion object {
        const val BYTES_PER_SAMPLE = 2
        const val MS_PER_SECOND = 1_000.0
        const val BYTE_MASK = 0xFF
        const val BITS_PER_BYTE = 8

        /** Speech must be this many times the noise energy (about 8 dB). */
        const val SPEECH_TO_NOISE = 6.0

        /** Below this (an amplitude of about 300 of 32,768) nothing counts as speech. */
        const val MIN_SPEECH_ENERGY = 300.0 * 300.0
        const val MIN_NOISE_FLOOR = 30.0 * 30.0
        const val FLOOR_FALL = 0.2
        const val FLOOR_RISE = 0.02
    }
}
