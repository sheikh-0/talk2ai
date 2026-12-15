package app.talk2ai.voice

/**
 * Road noise can produce endless speech-start and blank segment events. Give a possible
 * continuation one bounded grace period. Only new words can keep the turn open after that.
 */
internal class SpeechPause {
    private var grace = 0L
    private var partial: String? = null

    /** Null means keep the existing timer, including any pending end-word decision. */
    fun segment(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        grace = if (text.length <= 10) 5_000L else 2_500L
        partial = null
        return 1_500L
    }

    fun beginning(): Long? = grace.takeIf { it > 0 }?.also { grace = 0 }

    fun partial(text: String?): Long? {
        if (text.isNullOrBlank() || text == partial) return null
        partial = text
        grace = 0
        return 5_000L
    }
}
