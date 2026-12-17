package app.talk2ai.diagnostics

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Only fixed event names and scalar metadata. Never serialize a request, transcript, URL or error message. */
internal enum class Event {
    PROCESS_START, PREVIOUS_EXIT, MARK, LOG_RESUMED, PHONE_VISIBLE, PHONE_HIDDEN, PERMISSIONS, SETTING,
    CAR_CONNECTED, CAR_DISCONNECTED, CAR_VISIBLE, CAR_HIDDEN, CAR_SCREEN, CAR_INTENT, CAR_TAP, CAR_MIC_DENIED,
    SURFACE_AVAILABLE, SURFACE_LOST, SURFACE_ERROR,
    GPS_WATCH, GPS_STOP, GPS_PAUSED, GPS_UNAVAILABLE, GPS_TRIGGER,
    DRIVE_REQUEST, DRIVE_START, DRIVE_STOP, DRIVE_EXPIRED, DRIVE_ERROR, DRIVE_TAP,
    WAKE_READY, WAKE_LISTENING, WAKE_HEARTBEAT, WAKE_RESULT, WAKE_PAUSED,
    TALK_REQUEST, TALK_BUSY, SESSION_START, SESSION_END, SESSION_ERROR, SESSION_STOP, NEW_CHAT, PHASE,
    FOCUS, FOCUS_CHANGE, FOCUS_RELEASE, MIC_OPEN, MIC_CLOSED, MIC_ERROR, CUE,
    LISTEN, PACK_MISSING, RECOGNIZER_START, RECOGNIZER_READY, RECOGNIZER_RETRY, RECOGNIZER_ERROR,
    LANGUAGE_DETECTION, SPEECH_START, SPEECH_END, FIRST_PARTIAL, SEGMENT, SPEECH_RESULT,
    SPEECH_PAUSE, END_WORD, ENDPOINT, RECOGNITION_END, PACK_STATE, PACK_ERROR,
    REQUEST, RESPONSE, HTTP_CALL, HTTP_ERROR, HTTP_RESPONSE, NO_KEY, LIMIT, LOCATION,
    LIVE_OPEN, LIVE_CONNECTED, LIVE_READY, LIVE_CLOSING, LIVE_ERROR, LIVE_TIMEOUT, LIVE_INPUT,
    LIVE_OUTPUT, LIVE_INTERRUPTED, LIVE_TOOL, LIVE_WAIT, LIVE_EMPTY, LIVE_COMPLETE, LIVE_CLOSED,
    SPEAK, SPEAK_END, VOICE_UNAVAILABLE, VOICE_ERROR,
    TOOL, ACTION_START, ACTION_END, ROUTE_CHECK, READBACK, CONFIRM_LISTEN, CONFIRM_RESULT,
    CONTACT_MATCH, CONTACT_RESULT, MESSAGE_RECEIVED, MESSAGE_READ, MESSAGE_REPLY, NAV_REQUEST, NAV_SENT, NAV_BLOCKED, NAV_ERROR, MUSIC_SEARCH, MUSIC_PLAYER, SLACK_REPLY;

    operator fun invoke(vararg fields: Pair<String, Any?>) {
        Recorder.journal?.record(this, fields)
    }
}

internal object Recorder {
    @Volatile var journal: Journal? = null
}

/** Accessed only by the journal writer. A crash can truncate a line, never promote it to a valid event. */
internal class Segments(private val dir: File, private val maxBytes: Int = 1024 * 1024) {
    private val files = List(4) { File(dir, "events-$it.jsonl") }
    private var recovered = false

    private fun recover() {
        if (recovered) return
        if (!dir.isDirectory) check(dir.mkdirs())
        val current = files.first()
        if (current.exists()) RandomAccessFile(current, "rw").use { file ->
            var end = file.length()
            while (end > 0) {
                file.seek(end - 1)
                if (file.read() == 10) break
                end--
            }
            if (end < file.length()) file.setLength(end)
        }
        recovered = true
    }

    fun append(line: String) {
        recover()
        val bytes = (line + "\n").toByteArray()
        require(bytes.size <= maxBytes)
        if (files.first().length() + bytes.size > maxBytes) {
            for (i in files.lastIndex downTo 1) {
                val previous = files[i - 1]
                if (previous.exists()) check(previous.renameTo(files[i]))
            }
        }
        try {
            files.first().appendBytes(bytes)
        } catch (e: Exception) {
            recovered = false
            throw e
        }
    }

    fun snapshot(): ByteArray {
        recover()
        val out = ByteArrayOutputStream()
        files.asReversed().filter { it.exists() }.forEach { file -> file.inputStream().use { it.copyTo(out) } }
        return out.toByteArray()
    }

    fun clear() {
        files.forEach { if (it.exists()) check(it.delete()) }
    }
}

/** Enqueue on the calling thread, serialize, rotate and flush off the main and audio threads.
 * Export and clear are barriers on this same queue. No open file is ever shared with a reader. */
internal class Journal(
    private val storage: Segments,
    private val version: Long,
    private val elapsed: () -> Long,
    private val onError: () -> Unit = {},
) : AutoCloseable {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "talk-diagnostics").apply { isDaemon = true } }
    private val pending = AtomicInteger()
    private val dropped = AtomicInteger()
    private val process = java.util.UUID.randomUUID().toString().take(8)
    private var sequence = 0L
    private var session = 0L
    private var started = 0L

    @Synchronized fun record(event: Event, fields: Array<out Pair<String, Any?>> = emptyArray()) {
        val tick = elapsed()
        val time = System.currentTimeMillis()
        val seq = ++sequence
        if (event == Event.SESSION_START) {
            session = seq
            started = tick
        }
        val id = session
        val duration = tick - started
        if (event == Event.SESSION_END) session = 0L
        if (pending.get() >= 1024) {
            dropped.incrementAndGet()
            return
        }
        pending.incrementAndGet()
        writer.execute {
            val lost = dropped.getAndSet(0)
            try {
                val line = buildJsonObject {
                    put("at", Instant.ofEpochMilli(time).toString())
                    put("elapsedMs", tick)
                    put("build", version)
                    put("process", process)
                    put("seq", seq)
                    if (id != 0L) {
                        put("session", id)
                        put("sessionMs", duration)
                    }
                    if (lost > 0) put("dropped", lost)
                    put("event", event.name)
                    for ((key, value) in fields) {
                        if (!key.matches(FIELD)) continue
                        when (value) {
                            is Boolean -> put(key, value)
                            is Int -> put(key, value)
                            is Long -> put(key, value)
                            is Enum<*> -> put(key, value.name)
                            is Throwable -> {
                                put(key, value.javaClass.simpleName)
                                value.stackTrace.firstOrNull()?.let { put("frame", "${it.className}.${it.methodName}:${it.lineNumber}") }
                            }
                            // Strings and arbitrary objects intentionally have no serialization path.
                        }
                    }
                }
                storage.append(line.toString())
            } catch (_: Exception) {
                dropped.addAndGet(lost + 1)
                onError()
            } finally {
                pending.decrementAndGet()
            }
        }
    }

    fun snapshot(): ByteArray = writer.submit<ByteArray> { storage.snapshot() }.get(15, TimeUnit.SECONDS)
    fun clear() = writer.submit { storage.clear() }.get(15, TimeUnit.SECONDS)
    override fun close() { writer.shutdown() }

    private companion object {
        val FIELD = Regex("[a-z][A-Za-z0-9]{0,40}")
    }
}
