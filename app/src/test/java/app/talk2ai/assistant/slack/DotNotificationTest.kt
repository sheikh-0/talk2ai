package app.talk2ai.assistant.slack

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DotNotificationTest {
    private val names = listOf("pseiferdot", "pseifer-dot", "Dot")

    @Test
    fun `a notification from the dot matches, whatever its punctuation`() {
        assertTrue(DotNotification.matches(listOf("pseifer-dot", null), names))
        assertTrue(DotNotification.matches(listOf(null, "Thread in PSEIFER-DOT"), names))
    }

    @Test
    fun `other people don't match, even with dot in their name`() {
        assertFalse(DotNotification.matches(listOf("Dotan Levi", null), names))
        assertFalse(DotNotification.matches(listOf(null, null), names))
    }

    @Test
    fun `a short name is used when it is the only one`() {
        assertTrue(DotNotification.matches(listOf("Dot"), listOf("Dot")))
    }
}
