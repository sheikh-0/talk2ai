package app.talk2ai.voice

import app.talk2ai.diagnostics.Event as Trace
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.car.app.CarContext
import androidx.car.app.media.CarAudioRecord
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.io.File
import java.io.InputStream

/**
 * Raw speech audio: 16 kHz, mono, 16-bit little-endian PCM, the format the car's microphone
 * delivers and the speech recognizer is told to expect.
 */
fun interface AudioInput {
    /** Starts recording. Throws [MicrophoneException] when it can't. */
    fun open(): AudioStream

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}

interface AudioStream : Closeable {
    /** Blocks for the next bytes; returns how many were read, or -1 once the input has ended. */
    fun read(buffer: ByteArray): Int
}

class MicrophoneException(message: String) : Exception(message)

private fun requirePermission(context: Context) {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        throw MicrophoneException("Allow the microphone in the Talk2AI phone app")
    }
}

/**
 * The car's microphone. The car shows its own microphone indicator while recording; if the
 * user dismisses it there, [AudioStream.read] returns -1.
 */
class CarMicInput(private val carContext: CarContext) : AudioInput {
    @SuppressLint("MissingPermission") // checked by requirePermission
    override fun open(): AudioStream {
        requirePermission(carContext)
        val record = CarAudioRecord.create(carContext)
        record.startRecording()
        Trace.MIC_OPEN("car" to true)
        return object : AudioStream {
            override fun read(buffer: ByteArray): Int = try {
                record.read(buffer, 0, buffer.size)
            } catch (_: IllegalStateException) {
                -1 // stopped from another thread
            }

            override fun close() {
                Trace.MIC_CLOSED("car" to true)
                record.stopRecording()
            }
        }
    }
}

/** The phone's own microphone, for trying the assistant without a car. */
class PhoneMicInput(private val context: Context) : AudioInput {
    @SuppressLint("MissingPermission") // checked by requirePermission
    override fun open(): AudioStream {
        requirePermission(context)
        val minBuffer = AudioRecord.getMinBufferSize(AudioInput.SAMPLE_RATE, CHANNEL, ENCODING)
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, AudioInput.SAMPLE_RATE, CHANNEL, ENCODING, minBuffer * 4)
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw MicrophoneException("The phone's microphone is busy")
        }
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicrophoneException("The phone's microphone is busy")
        } catch (e: Exception) {
            record.release()
            throw e
        }
        Trace.MIC_OPEN("car" to false)
        return object : AudioStream {
            override fun read(buffer: ByteArray): Int {
                val read = record.read(buffer, 0, buffer.size)
                return if (read < 0) -1 else read
            }

            override fun close() {
                Trace.MIC_CLOSED("car" to false)
                record.stop()
                record.release()
            }
        }
    }

    private companion object {
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}

/**
 * A recorded WAV file (16 kHz mono 16-bit) played in real time, then silence: lets a debug build
 * test the whole voice loop without anyone speaking.
 */
class WavFileInput(private val file: File) : AudioInput {
    private var played = false

    /** Plays the file on the first listen only; follow-up listens hear silence, as if no one spoke. */
    override fun open(): AudioStream {
        val bytes = if (played) ByteArray(0) else file.readBytes()
        played = true
        val input: InputStream = bytes.inputStream(if (bytes.isEmpty()) 0 else dataOffset(bytes), bytes.size)
        return object : AudioStream {
            private var ended = false

            override fun read(buffer: ByteArray): Int {
                val read = if (ended) -1 else input.read(buffer)
                if (read < 0) {
                    ended = true
                    buffer.fill(0) // silence after the recording, so end of speech is detected
                }
                val bytes = if (read < 0) buffer.size else read
                Thread.sleep(bytes * MS_PER_SECOND / (AudioInput.SAMPLE_RATE * BYTES_PER_SAMPLE))
                return bytes
            }

            override fun close() = input.close()
        }
    }

    /** Where the samples start: after the "data" chunk header (macOS adds filler chunks before it). */
    private fun dataOffset(bytes: ByteArray): Int {
        val marker = "data".toByteArray()
        val at = (WAV_FIRST_CHUNK until bytes.size - marker.size).firstOrNull { i ->
            marker.indices.all { bytes[i + it] == marker[it] }
        } ?: return WAV_FIRST_CHUNK
        return at + CHUNK_HEADER_BYTES
    }

    private companion object {
        const val WAV_FIRST_CHUNK = 12
        const val CHUNK_HEADER_BYTES = 8
        const val MS_PER_SECOND = 1_000L
        const val BYTES_PER_SAMPLE = 2
    }
}
