package app.talk2ai.voice

/**
 * Android can reject a bilingual request after the driver has already started talking.
 * Reuse the same recorder and replay its prefix into the replacement recognizer. Never
 * replay an incomplete prefix or retain the samples beyond this listen.
 */
internal class RetryAudio(private val source: AudioStream) : AudioStream {
    private val prefix = ByteArray(3 * AudioInput.SAMPLE_RATE * 2)
    private var size = 0
    private var cursor = 0
    private var overflow = false

    fun rewind(): Boolean {
        if (overflow) return false
        cursor = 0
        return true
    }

    override fun read(buffer: ByteArray): Int {
        if (cursor < size) {
            val count = minOf(buffer.size, size - cursor)
            prefix.copyInto(buffer, 0, cursor, cursor + count)
            cursor += count
            return count
        }
        val count = source.read(buffer)
        if (!overflow && count > 0) {
            if (size + count > prefix.size) overflow = true
            else {
                buffer.copyInto(prefix, size, 0, count)
                size += count
                cursor = size
            }
        }
        return count
    }

    override fun close() = source.close()
}
