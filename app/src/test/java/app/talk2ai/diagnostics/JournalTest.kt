package app.talk2ai.diagnostics

import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.Provider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executors

class JournalTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun sessionTimingSurvivesRestartWithoutFreeTextOrExceptionMessages() {
        val dir = folder.newFolder()
        var now = 100L
        val private = "private-address-api-key"
        Journal(Segments(dir), 12, { now }).use { log ->
            log.record(Event.SESSION_START, arrayOf("provider" to Provider.GEMINI))
            now += 45L
            log.record(Event.SESSION_ERROR, arrayOf("error" to IllegalStateException(private),
                "text" to private, "action" to AssistantAction.Navigate(private), "url" to "https://host/$private"))
            log.record(Event.SESSION_END)
            log.record(Event.MARK)
            assertFalse(log.snapshot().decodeToString().contains(private))
        }
        Journal(Segments(dir), 12, { now }).use { log ->
            log.record(Event.PROCESS_START)
            val rows = log.snapshot().decodeToString().trim().lines().map { Json.parseToJsonElement(it).jsonObject }
            assertEquals(5, rows.size)
            assertEquals("GEMINI", rows[0]["provider"]!!.jsonPrimitive.content)
            assertEquals("45", rows[1]["sessionMs"].toString())
            assertEquals(rows[0]["session"], rows[2]["session"])
            assertNull(rows[3]["session"])
            assertNotEquals(rows[0]["process"], rows[4]["process"])
            log.clear()
            assertTrue(log.snapshot().isEmpty())
        }
    }

    @Test fun rotatesOldestFirstAndRecoversTornWrites() {
        val dir = folder.newFolder()
        val files = Segments(dir, 10)
        repeat(30) { files.append("row-$it") }
        File(dir, "events-0.jsonl").appendText("broken")
        val recovered = Segments(dir, 10)
        assertEquals("row-26\nrow-27\nrow-28\nrow-29\n", recovered.snapshot().decodeToString())
        recovered.append("row-30")
        assertTrue(recovered.snapshot().size <= 40)
        assertEquals(4, dir.listFiles()!!.size)
        recovered.clear()
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun concurrentProducersAreSerializedAndClearIsABarrier() {
        Journal(Segments(folder.newFolder()), 12, { 10L }).use { log ->
            val pool = Executors.newFixedThreadPool(4)
            try {
                List(4) { pool.submit { repeat(100) { log.record(Event.SEGMENT) } } }.forEach { it.get() }
                val seq = log.snapshot().decodeToString().trim().lines().map {
                    Json.parseToJsonElement(it).jsonObject["seq"].toString().toInt()
                }
                assertEquals((1..400).toList(), seq)
                log.record(Event.LIVE_ERROR)
                log.clear()
                log.record(Event.MARK)
                val result = log.snapshot().decodeToString()
                assertFalse(result.contains("LIVE_ERROR"))
                assertTrue(result.contains("MARK"))
            } finally { pool.shutdown() }
        }
    }

    @Test fun storageFailureDoesNotStopTheRecorder() {
        val dir = folder.newFile()
        var errors = 0
        Journal(Segments(dir), 12, { 10L }, { errors++ }).use { log ->
            log.record(Event.MARK)
            runCatching { log.snapshot() }
            assertEquals(1, errors)
            assertTrue(dir.delete())
            log.record(Event.MARK)
            assertTrue(log.snapshot().decodeToString().contains("\"dropped\":1"))
        }
    }
}
