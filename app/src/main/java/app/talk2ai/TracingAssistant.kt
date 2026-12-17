package app.talk2ai

import app.talk2ai.diagnostics.Event as Trace
import android.os.SystemClock
import android.util.Log
import app.talk2ai.assistant.Assistant
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn

/** Logs each request's size, model, tokens and time. Never the words or the key. */
class TracingAssistant(private val delegate: Assistant) : Assistant {
    override suspend fun reply(history: List<Turn>): Reply {
        val started = SystemClock.elapsedRealtime()
        Trace.REQUEST("history" to history.size)
        val reply = delegate.reply(history)
        val ms = SystemClock.elapsedRealtime() - started
        val done = reply as? Reply.Done
        Trace.RESPONSE("ok" to (done != null), "ms" to ms, "model" to done?.usage?.model,
            "inputTokens" to done?.usage?.inputTokens, "outputTokens" to done?.usage?.outputTokens,
            "chars" to done?.text?.length, "tools" to done?.actions?.size)
        when (reply) {
            is Reply.Done -> Log.d(
                TAG,
                "reply(${history.size} turns): ${reply.usage?.model?.id} ${reply.usage?.inputTokens} in / " +
                    "${reply.usage?.outputTokens} out, ${reply.usage?.searches} searches, ${reply.text.length} chars, " +
                    "actions ${reply.actions.map { it.toolName }} in $ms ms",
            )
            is Reply.Failed -> Log.d(TAG, "reply(${history.size} turns) failed in $ms ms")
        }
        return reply
    }

    private companion object {
        const val TAG = "Talk2AI"
    }
}
