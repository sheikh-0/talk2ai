package app.talk2ai.assistant.slack

import app.talk2ai.diagnostics.Event as Trace
import android.app.Notification
import app.talk2ai.AppGraph
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.atomic.AtomicReference

/**
 * Keeps the Reply button of the newest Slack notification, so [send] can answer as the user:
 * Slack sends a notification reply as the user, which Dot answers, while it ignores messages
 * posted through the API. Slack uses only titles and reply actions.
 * Optional WhatsApp and SMS previews have a separate, short-lived path and never go to Slack.
 */
class SlackReplyListener : NotificationListenerService() {

    /** The reply action of one Slack notification, with the titles that say who it's from. */
    private class Route(val titles: List<String?>, val action: Notification.Action)

    override fun onListenerConnected() {
        runCatching { activeNotifications }.getOrNull().orEmpty()
            .sortedBy { it.postTime }
            .forEach(::remember)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == DotNotification.SLACK_PACKAGE) remember(sbn)
        else if (AppGraph.settings.messages.value) runCatching { AppGraph.inbox.posted(sbn) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        AppGraph.inbox.remove(sbn.key)
    }

    override fun onListenerDisconnected() {
        AppGraph.inbox.clear()
        routes.set(emptyList())
    }

    private fun remember(sbn: StatusBarNotification) {
        if (sbn.packageName != DotNotification.SLACK_PACKAGE) return
        val n = sbn.notification
        val action = replyAction(n)
        Log.d(TAG, "Slack notification: ${if (action == null) "no reply button" else "kept its reply button"}")
        action ?: return
        val extras = n.extras
        val titles = listOf(
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
        )
        routes.updateAndGet { (it + Route(titles, action)).takeLast(KEEP) }
    }

    private fun replyAction(n: Notification): Notification.Action? =
        (n.actions.orEmpty().asList() + Notification.WearableExtender(n).actions)
            .firstOrNull { a -> a.remoteInputs.orEmpty().any(RemoteInput::getAllowFreeFormInput) }

    companion object {
        private const val TAG = "Talk2AI"
        private const val KEEP = 10
        private val routes = AtomicReference<List<Route>>(emptyList())

        /**
         * Replies [text] to the newest Slack notification from the dot known by [names];
         * false when there is none or Slack no longer takes it.
         */
        fun send(context: Context, names: List<String>, text: String): Boolean {
            val route = routes.get().lastOrNull { DotNotification.matches(it.titles, names) }
            if (route == null) {
                Trace.SLACK_REPLY("available" to false)
                Log.d(TAG, "Dot: no Slack notification to reply to")
                return false
            }
            val inputs = route.action.remoteInputs
            val results = Bundle().apply {
                inputs.filter(RemoteInput::getAllowFreeFormInput).forEach { putCharSequence(it.resultKey, text) }
            }
            val fill = Intent()
            RemoteInput.addResultsToIntent(inputs, fill, results)
            RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
            return try {
                route.action.actionIntent.send(context, 0, fill)
                Trace.SLACK_REPLY("sent" to true)
                Log.d(TAG, "Dot: replied through a Slack notification")
                true
            } catch (e: PendingIntent.CanceledException) {
                Trace.SLACK_REPLY("expired" to true)
                Log.d(TAG, "Dot: Slack's reply button has expired")
                routes.updateAndGet { it - route }
                false
            }
        }
    }
}
