package app.talk2ai.voice

import app.talk2ai.settings.SpeechLanguage.*
import org.junit.Assert.*
import org.junit.Test

class SpeechHandoffTest {
    @Test fun cueIsSilentButSpeechInTheSameFrameIsKept() {
        val stream = CueMask(object : AudioStream {
            override fun read(buffer: ByteArray): Int { buffer.fill(7); return buffer.size }
            override fun close() {}
        }, 100)
        val frame = ByteArray(1280)
        repeat(2) { stream.read(frame); assertTrue(frame.all { it.toInt() == 0 }) }
        stream.read(frame)
        assertArrayEquals(ByteArray(1280) { if (it < 640) 0 else 7 }, frame)
        stream.read(frame)
        assertTrue(frame.all { it.toInt() == 7 })
    }

    @Test fun changingScriptsForAStreetDoesNotSwitchTheReply() {
        val turn = TurnLanguage(RUSSIAN, HEBREW)
        turn.detect("he-IL", true)
        assertEquals(RUSSIAN, turn.resolve("Отвези меня на רחוב דיזנגוף 50"))
        assertEquals(HEBREW, turn.resolve("סע לרחוב Пушкина"))
    }

    @Test fun latinPairUsesFirstConfidentConfiguredDetectionOnly() {
        val turn = TurnLanguage(ENGLISH, PORTUGUESE)
        turn.detect("de-DE", true)
        turn.detect("pt-PT", false)
        assertEquals(ENGLISH, turn.resolve("Hello"))
        turn.detect("pt-BR", true)
        turn.detect("en-US", true)
        assertEquals(PORTUGUESE, turn.resolve("Como está o tempo em London?"))
        assertEquals(ENGLISH, TurnLanguage(ENGLISH, PORTUGUESE).resolve("Hello"))
    }

    @Test fun retryPreservesBeginningAndContinuesFromTheSameRecorder() {
        val source = object : AudioStream {
            var next = 0
            override fun read(buffer: ByteArray): Int {
                buffer.indices.forEach { buffer[it] = (next++).toByte() }
                return buffer.size
            }
            override fun close() {}
        }
        val stream = RetryAudio(source)
        val frame = ByteArray(640)
        repeat(5) { stream.read(frame) }
        assertTrue(stream.rewind())
        repeat(2) { stream.read(frame) }
        assertTrue(stream.rewind())
        repeat(7) { index ->
            assertEquals(640, stream.read(frame))
            assertArrayEquals(ByteArray(640) { (640 * index + it).toByte() }, frame)
        }
        assertEquals(640 * 7, source.next)
        repeat(150) { stream.read(frame) }
        assertFalse(stream.rewind())
    }

    @Test fun lateRecorderIsReleasedAndAStalledReadDoesNotBlockCancellation() = kotlinx.coroutines.runBlocking {
        val openGate = java.util.concurrent.CountDownLatch(1)
        val started = java.util.concurrent.CountDownLatch(1)
        val closed = java.util.concurrent.CountDownLatch(1)
        val stream = object : AudioStream {
            override fun read(buffer: ByteArray): Int { closed.await(3, java.util.concurrent.TimeUnit.SECONDS); return -1 }
            override fun close() { closed.countDown() }
        }
        val value = kotlinx.coroutines.withTimeoutOrNull(250) {
            ConfirmationWindow.open {
                started.countDown()
                openGate.await(3, java.util.concurrent.TimeUnit.SECONDS)
                stream
            }
        }
        assertNull(value)
        assertEquals(0L, started.count)
        assertNull(kotlinx.coroutines.withTimeoutOrNull(150) { ConfirmationWindow.read(stream, ByteArray(640)) })
        openGate.countDown()
        assertTrue(closed.await(2, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test fun quietRecognizedWordsOutliveNoSpeechTimer() {
        val detector = Endpointer(Endpointer.Config(noSpeechTimeoutMs = 300))
        repeat(20) { assertEquals(Endpointer.Decision.CONTINUE, detector.accept(ByteArray(640), 640, true)) }
    }
}
