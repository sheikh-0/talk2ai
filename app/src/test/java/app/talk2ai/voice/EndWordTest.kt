package app.talk2ai.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndWordTest {
    @Test
    fun `a turn ending in the radio word is done, in any language`() {
        assertTrue(EndWord.endsWith("Take me to Rua Augusta 100, over"))
        assertTrue(EndWord.endsWith("What's the weather tomorrow? Over."))
        assertTrue(EndWord.endsWith("Включи Кино. Приём"))
        assertTrue(EndWord.endsWith("поехали домой прием"))
        assertTrue(EndWord.endsWith("Leva-me para casa, câmbio"))
        assertTrue(EndWord.endsWith("On y va, à vous !"))
        assertTrue(EndWord.endsWith("Over"))
    }

    @Test
    fun `the word inside a sentence, or as part of another word, doesn't end it`() {
        assertFalse(EndWord.endsWith("Take me over the bridge to Almada"))
        assertFalse(EndWord.endsWith("Play Hangover by Taio Cruz"))
        assertFalse(EndWord.endsWith("Play Leftovers"))
        assertFalse(EndWord.endsWith("Play Hangover"))
        assertFalse(EndWord.endsWith("приёмная врача"))
        assertFalse(EndWord.endsWith("   "))
    }
}
