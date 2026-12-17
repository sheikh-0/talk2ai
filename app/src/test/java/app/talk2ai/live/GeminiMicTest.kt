package app.talk2ai.live

import java.util.Base64
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class GeminiMicTest {
    @Test fun playbackNeverLeaksIntoNextQuestionEvenAcrossABlockingRead() {
        val sent = mutableListOf<JsonObject>()
        val gate = GeminiMic { sent += it }
        val before = gate.beforeRead()
        gate.pause()
        val echo = ByteArray(1280) { 1 }
        gate.accept(before, echo, echo.size)
        repeat(23) { gate.accept(gate.beforeRead(), echo, echo.size) }
        assertTrue(sent.isEmpty())
        repeat(50) { gate.accept(gate.beforeRead(), echo, echo.size) }
        assertTrue(sent.single().obj("realtimeInput")!!.flag("audioStreamEnd"))
        val tail = gate.beforeRead()
        gate.resume()
        gate.accept(tail, echo, echo.size)
        gate.accept(before, echo, echo.size)
        assertEquals(1, sent.size)
        gate.accept(gate.beforeRead(), byteArrayOf(2, 3, 4), 2)
        assertEquals(2, sent.size)
        val audio = sent.last().obj("realtimeInput")!!.obj("audio")!!
        assertArrayEquals(byteArrayOf(2, 3), Base64.getDecoder().decode(audio.str("data")))
    }
}
