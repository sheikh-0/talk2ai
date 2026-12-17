package app.talk2ai.talk

/** What one listening turn produced. */
sealed interface Heard {
    data class Speech(val text: String) : Heard

    /** Nothing was said, or the user dismissed the microphone. */
    data object Silence : Heard

    data class Failed(val message: String) : Heard
}

/** Listens for one utterance. [followUp] is true when listening again right after an answer. */
interface Listener {
    suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit): Heard

    /** A separate local turn after the destination has been read aloud. */
    suspend fun confirm(onOpen: () -> Unit, onPartial: (String) -> Unit): Heard {
        onOpen()
        return listen(true, onPartial)
    }
}

/** Speaks [text] aloud and returns once it has been said (or stopped). */
fun interface Voice {
    suspend fun say(text: String)
    suspend fun readBack(text: String): Boolean { say(text); return true }
}

/** Exclusive audio for the length of a conversation, so music pauses while talking. */
interface Focus {
    /** Returns false when Android refuses it; [onLost] runs if it is taken away later. */
    fun acquire(onLost: () -> Unit): Boolean

    fun release()
}
