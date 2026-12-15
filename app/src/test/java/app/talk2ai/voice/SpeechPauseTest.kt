package app.talk2ai.voice

import app.talk2ai.settings.SpeechLanguage
import org.junit.Assert.*
import org.junit.Test

class SpeechPauseTest {
    @Test fun noisyDriveCannotPostponeACompletedCommandIndefinitely() {
        val pause = SpeechPause()
        assertNull(pause.beginning())
        assertEquals(1_500L, pause.segment("Switch to Russian"))
        assertEquals(2_500L, pause.beginning())
        repeat(6) {
            assertNull(pause.segment(" "))
            assertNull(pause.beginning())
        }
    }

    @Test fun allowTimeForAnAddressButIgnoreDuplicatePartials() {
        val pause = SpeechPause()
        pause.segment("Отвези")
        assertEquals(5_000L, pause.beginning())
        assertEquals(5_000L, pause.partial("רחוב"))
        assertNull(pause.segment(null))
        assertNull(pause.partial("רחוב"))
        assertEquals(5_000L, pause.partial("רחוב דיזנגוף"))
        assertEquals(1_500L, pause.segment("רחוב דיזנגוף 50"))
    }

    @Test fun showPercentOnlyWhenReported() {
        val ru = SpeechLanguage.RUSSIAN
        val queued = SpeechPack(ru, SpeechPack.Stage.QUEUED)
        assertTrue(queued.retryable)
        assertFalse(queued.label.contains('%'))
        assertTrue(SpeechPack(ru, SpeechPack.Stage.DOWNLOADING, 37).label.contains("37%"))
        assertFalse(SpeechPack(ru, SpeechPack.Stage.READY).retryable)
        assertTrue(SpeechPack(ru, SpeechPack.Stage.FAILED).retryable)
    }
}
