package app.talk2ai.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTextTest {

    @Test
    fun `short text is one piece`() {
        assertEquals(listOf("Paris is the capital."), SpokenText.chunks("  Paris is the capital. ", 100))
    }

    @Test
    fun `long text is split at sentence ends`() {
        val chunks = SpokenText.chunks("First sentence here. Second one is here. Third.", 30)
        assertEquals(listOf("First sentence here.", "Second one is here. Third."), chunks)
    }

    @Test
    fun `without sentence ends it splits at spaces, and never loses text`() {
        val text = "word ".repeat(40).trim()
        val chunks = SpokenText.chunks(text, 23)
        assertTrue(chunks.all { it.length <= 23 })
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test
    fun `an unbroken run is hard-cut`() {
        assertEquals(listOf("aaaaa", "aaaaa", "aa"), SpokenText.chunks("a".repeat(12), 5))
    }

    @Test
    fun `blank text is nothing to say`() {
        assertTrue(SpokenText.chunks("   ", 10).isEmpty())
    }
}
