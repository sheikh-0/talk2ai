package app.talk2ai.voice

/** Some recognizers report only a partial for the last phrase, others repeat the entire prefix. */
internal fun mergeSpeech(segments: List<String>, partial: String?): String {
    val prefix = segments.joinToString(" ").trim()
    val tail = partial.orEmpty().trim()
    if (prefix.isEmpty() || tail.startsWith("$prefix ", true)) return tail
    if (tail.isEmpty() || prefix.equals(tail, true) || prefix.endsWith(" $tail", true)) return prefix
    return "$prefix $tail"
}
