package app.talk2ai.actions

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.provider.Telephony
import android.service.notification.StatusBarNotification
import app.talk2ai.diagnostics.Event as Trace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Plain strings only. Never copy spans, icons, attachment URIs or an incoming message into model history. */
internal class Incoming(val source: String, val sender: String, val text: String) {
    val display get() = "$source · $sender\n$text"
}

internal fun incomingText(n: Notification, source: String): Incoming? {
    if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.category == Notification.CATEGORY_CALL) return null
    if (n.category != Notification.CATEGORY_MESSAGE && !n.extras.containsKey(Notification.EXTRA_MESSAGES)) return null
    val style = androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
    val latest = style?.messages?.lastOrNull()
    val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    val sender = if (latest != null) {
        val person = latest.person ?: return null // outgoing echo
        val from = person.name?.toString()?.takeIf(String::isNotBlank) ?: title ?: return null
        val group = style.conversationTitle?.toString()?.takeIf { style.isGroupConversation && it.isNotBlank() }
        if (group == null) from else "$from · $group"
    } else title ?: return null
    val text = (if (latest != null) latest.text else n.extras.getCharSequence(Notification.EXTRA_TEXT))
        ?.toString()?.takeIf(String::isNotBlank) ?: return null
    if (sender.isBlank() || sender.length > 200 || text.length > 5000) return null
    return Incoming(source, sender, text)
}

/** The most recent live notification only. All calls and expiry run on the main thread. */
internal class MessageInbox(private val context: Application, private val scope: CoroutineScope) {
    private val current = MutableStateFlow<Incoming?>(null)
    val preview = current.asStateFlow()
    var revision = 0L
        private set
    private var key: String? = null
    private var reply: Notification.Action? = null
    private var expiry: Job? = null
    private var lastPost: Pair<Int, Long>? = null

    fun posted(sbn: StatusBarNotification) {
        if (sbn.user != android.os.Process.myUserHandle()) return
        val source = when (sbn.packageName) {
            WHATSAPP -> "WhatsApp"
            Telephony.Sms.getDefaultSmsPackage(context) -> "SMS"
            else -> return
        }
        val n = sbn.notification
        val incoming = incomingText(n, source) ?: return remove(sbn.key)
        val stamp = sbn.key.hashCode() to n.`when`
        if (lastPost == stamp && current.value == null) return
        val same = key == sbn.key && current.value?.display == incoming.display && stamp == lastPost
        lastPost = stamp
        key = sbn.key
        val actionForReply = n.actions.orEmpty().firstOrNull { action ->
            action.actionIntent?.creatorPackage == sbn.packageName &&
                !action.actionIntent.isImmutable && !action.isAuthenticationRequired &&
                action.semanticAction in listOf(Notification.Action.SEMANTIC_ACTION_NONE, Notification.Action.SEMANTIC_ACTION_REPLY) &&
                action.remoteInputs.orEmpty().any { it.allowFreeFormInput }
        }
        if (same && reply?.actionIntent == actionForReply?.actionIntent) return
        revision++
        reply = actionForReply
        current.value = incoming
        Trace.MESSAGE_RECEIVED("whatsapp" to (source == "WhatsApp"), "replyable" to (reply != null))
        expiry?.cancel()
        expiry = scope.launch { delay(120_000L); clear() }
    }

    fun remove(removed: String) { if (key == removed) clear() }
    fun clear() {
        expiry?.cancel()
        if (key != null) revision++
        key = null
        current.value = null
        reply = null
    }

    fun canReply(target: Incoming) = current.value === target && reply != null

    fun respond(target: Incoming, body: String): String {
        if (!canReply(target)) return "The message changed or expired. Nothing sent."
        val action = reply ?: return "No reply action is available."
        val inputs = action.remoteInputs
        val input = inputs.first { it.allowFreeFormInput }
        val fill = Intent()
        RemoteInput.addResultsToIntent(inputs, fill, Bundle().apply { putCharSequence(input.resultKey, body) })
        RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
        clear()
        return try {
            action.actionIntent.send(context, 0, fill)
            Trace.MESSAGE_REPLY("submitted" to true)
            "Reply handed to " + target.source
        } catch (_: PendingIntent.CanceledException) {
            Trace.MESSAGE_REPLY("submitted" to false)
            "The reply button expired. Nothing sent."
        }
    }
}
