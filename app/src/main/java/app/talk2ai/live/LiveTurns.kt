package app.talk2ai.live

import app.talk2ai.talk.LiveEvents

/** Audio transcripts can arrive after response.done. Commit only complete, correctly ordered pairs. */
internal class LiveTurns(private val events: LiveEvents) {
    private class Pairing(val id: String?, var user: String? = null, var answer: String? = null)
    private val turns = ArrayDeque<Pairing>()

    fun stopped(id: String?) {
        turns.addLast(Pairing(id))
        while (turns.size > 4) turns.removeFirst()
    }

    fun heard(event: LiveEvent.Heard) {
        val turn = turns.firstOrNull { it.id == event.id && it.user == null } ?: return
        turn.user = event.text
        commit()
    }

    fun answered(text: String) {
        val turn = turns.lastOrNull() ?: return
        turn.answer = text
        commit()
    }

    private fun commit() {
        while (turns.isNotEmpty()) {
            val user = turns.first().user ?: return
            val answer = turns.first().answer ?: return
            turns.removeFirst()
            if (user.isNotBlank() && answer.isNotBlank()) {
                events.heard(user)
                events.said(answer)
            }
        }
    }
}

/** Validate final calls as one batch before performing the first side effect. */
internal class LiveCalls {
    private val seen = mutableSetOf<String>()
    private var rounds = 0
    fun newTurn() { rounds = 0 }
    fun accept(done: LiveEvent.ResponseDone): Boolean {
        if (done.status != "completed" || done.calls.isEmpty()) return false
        if (done.id.isNullOrBlank() || ++rounds > 4) return false
        if (done.calls.any { it.name == "navigate" } && done.calls.size > 1) return false
        if (done.calls.count { it.name == "navigate" || it.name == "play_music" } > 1) return false
        return done.calls.all { it.callId.isNotBlank() && seen.add(it.callId) }
    }
}
