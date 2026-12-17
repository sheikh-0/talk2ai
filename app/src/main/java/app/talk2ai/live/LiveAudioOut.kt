package app.talk2ai.live

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.Closeable

internal interface VoiceOutput : Closeable {
    fun play(pcm: ByteArray)
    suspend fun awaitPlayed()
}

/**
 * Plays the model's voice (24 kHz 16-bit mono PCM) as it streams in, as assistant speech, so the
 * car plays it through its speakers like the read-aloud answers.
 */
internal class LiveAudioOut : VoiceOutput {
    private val track = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setSampleRate(RealtimeProtocol.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build(),
        )
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(BUFFER_BYTES)
        .build()

    // The device can require a full streaming buffer before starting. A short "yes"
    // then never plays, so awaitPlayed() never hands the microphone back.
    private val threshold = track.setStartThresholdInFrames(RealtimeProtocol.SAMPLE_RATE * 80 / 1000)
    private val chunks = Channel<ByteArray>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Frames handed to [play] so far; only touched from the caller's thread. */
    private var framesQueued = 0L
    @Volatile private var failed = false

    init {
        track.play()
        scope.launch {
            for (chunk in chunks) {
                var offset = 0
                while (offset < chunk.size) {
                    val n = runCatching { track.write(chunk, offset, chunk.size - offset) }.getOrDefault(-1)
                    if (n <= 0) {
                        failed = true
                        return@launch
                    }
                    offset += n
                }
            }
        }
    }

    /** Queues [pcm] to play after what is already queued. */
    override fun play(pcm: ByteArray) {
        framesQueued += pcm.size / BYTES_PER_FRAME
        chunks.trySend(pcm)
    }

    /** Waits until everything queued so far has been heard. */
    override suspend fun awaitPlayed() {
        val target = framesQueued
        if (target == 0L) return
        // Supply enough silence to restart even after an underrun on the last chunk.
        // Count it toward later turns on this track, but wait only for actual speech.
        play(ByteArray(threshold * BYTES_PER_FRAME))
        val limit = android.os.SystemClock.elapsedRealtime() + 60_000
        while ((track.playbackHeadPosition.toLong() and UNSIGNED) < target) {
            check(!failed && android.os.SystemClock.elapsedRealtime() < limit) { "Audio output stalled" }
            delay(POLL_MS)
        }
    }

    override fun close() {
        chunks.close()
        scope.cancel()
        track.pause()
        track.flush()
        track.release()
    }

    private companion object {
        const val BYTES_PER_FRAME = 2
        const val BUFFER_BYTES = 24_000 * 2 / 2 // half a second
        const val POLL_MS = 50L
        const val UNSIGNED = 0xFFFFFFFFL
    }
}
