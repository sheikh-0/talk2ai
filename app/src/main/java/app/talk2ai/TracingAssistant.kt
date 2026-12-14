package app.talk2ai

import android.os.SystemClock
import android.util.Log
import app.talk2ai.assistant.Assistant
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn

/** Logs each request's size, model, tokens and time. Never the words or the key. */
class TracingAssistant(private val delegate: Assistant) : Assistant {
    override suspend fun reply(history: List<Turn>): Reply {
        val started = SystemClock.elapsedRealtime()
        val reply = delegate.reply(history)
        val ms = SystemClock.elapsedRealtime() - started
        when (reply) {
            is Reply.Done -> Log.d(
                TAG,
                "reply(${history.size} turns): ${reply.usage?.model?.id} ${reply.usage?.inputTokens} in / " +
                    "${reply.usage?.outputTokens} out, ${reply.usage?.searches} searches, ${reply.text.length} chars, " +
                    "actions ${reply.actions.map { it.javaClass.simpleName }} in $ms ms",
            )
            is Reply.Failed -> Log.d(TAG, "reply(${history.size} turns) failed in $ms ms: ${reply.message}")
        }
        return reply
    }

    private companion object {
        const val TAG = "Talk2AI"
    }
}
