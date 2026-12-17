package app.talk2ai.actions

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import app.talk2ai.settings.SpeechLanguage
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Telephony
import android.telecom.TelecomManager
import app.talk2ai.R
import app.talk2ai.assistant.AssistantAction.Contact
import app.talk2ai.assistant.AssistantAction.Operation
import app.talk2ai.diagnostics.Event as Trace
import app.talk2ai.talk.ContactPlan
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class ContactActions(
    private val context: Context,
    private val inbox: MessageInbox,
    private val language: () -> SpeechLanguage = { SpeechLanguage.ENGLISH },
    private val visible: () -> Boolean,
) {
    private var turnRevision = -1L
    fun beginTurn() { turnRevision = inbox.revision }

    private val book = ContactBook(context)
    private fun allowed(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    suspend fun prepare(request: Contact): ContactPlan {
        val op = request.operation
        if (op == Operation.REPLY || op == Operation.READ) {
            if (op == Operation.REPLY && inbox.revision != turnRevision) {
                return ContactPlan.Notice("The message changed or expired. Please review it and try again.")
            }
            val item = inbox.preview.value ?: return ContactPlan.Unmatched("No recent message. Enable messages and notification access on the phone.")
            if (op == Operation.READ) return ContactPlan.Notice(item.display)
            if (!inbox.canReply(item)) return ContactPlan.Notice("This notification has no reply button.")
            return ContactPlan.Confirm("Reply to ${item.sender} on ${item.source}? ${request.body}. After the tone, yes or no?") {
                inbox.respond(item, request.body)
            }
        }
        if (!allowed(Manifest.permission.READ_CONTACTS)) return ContactPlan.Unmatched("Allow contacts in Talk2AI on the phone when parked.")
        val whatsapp = op == Operation.WHATSAPP
        val matches = book.find(request.name, whatsapp)
        Trace.CONTACT_MATCH("operation" to op, "matches" to matches.size)
        if (matches.isEmpty()) return ContactPlan.Unmatched(if (whatsapp)
            "No matching WhatsApp voice contact. Check contact sync on the phone." else "No matching phone contact.")
        val target = matches.singleOrNull() ?: return ContactPlan.Notice("Several matches. Try the full name or a unique contact name.")
        if (op == Operation.PHONE && !allowed(Manifest.permission.CALL_PHONE)) {
            return ContactPlan.Notice("Enable phone calls in Talk2AI on the phone when parked.")
        }
        val question = when (op) {
            Operation.PHONE -> "Call ${target.name} by phone, number ending in ${target.number.takeLast(4)}?"
            Operation.WHATSAPP -> "Call ${target.name} on WhatsApp?"
            Operation.SMS -> "Draft an SMS to ${target.name}, number ending in ${target.number.takeLast(4)}? ${request.body}."
        }
        return ContactPlan.Confirm("$question After the tone, yes or no?") {
            val checked = book.find(request.name, whatsapp).singleOrNull()
            currentCoroutineContext().ensureActive()
            if (checked != target) "Contact changed. Cancelled." else launch(target, request)
        }
    }

    private fun launch(target: ContactTarget, request: Contact): String? {
        Trace.CONTACT_RESULT("operation" to request.operation, "visible" to visible())
        return when (request.operation) {
            Operation.WHATSAPP -> handoff(target.callIntent(), request.operation)
            Operation.SMS -> {
                val sms = Telephony.Sms.getDefaultSmsPackage(context) ?: return "No default SMS app."
                val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", target.number, null))
                    .setPackage(sms).putExtra("sms_body", request.body)
                handoff(intent, request.operation) ?: "Review and send the draft on your phone when parked."
            }
            Operation.PHONE -> {
                if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                    return "Phone permission is off."
                }
                val telecom = context.getSystemService(TelecomManager::class.java) ?: return "Phone calls are unavailable."
                try {
                    telecom.placeCall(Uri.fromParts("tel", target.number, null), Bundle.EMPTY)
                    null
                } catch (_: SecurityException) {
                    "Android denied this phone call. Check Phone permission when parked."
                }
            }
            else -> error("Unexpected contact operation")
        }
    }

    /** Android blocks launching arbitrary phone activities behind Android Auto. Keep an explicit user gesture. */
    internal fun handoff(intent: Intent, operation: Operation): String? {
        val whatsapp = operation == Operation.WHATSAPP
        val title = if (whatsapp) "WhatsApp voice call" else "SMS draft"
        val copy = handoffText(language())
        return try {
            deliver(intent, title, if (whatsapp) copy else null)
        } catch (_: ActivityNotFoundException) {
            "$title couldn't open. Check the app on your phone when parked."
        } catch (_: SecurityException) {
            "Android blocked the $title. When parked, open Talk2AI on your phone and try again."
        }
    }

    private fun deliver(intent: Intent, title: String, copy: HandoffText?): String? {
        if (intent.resolveActivity(context.packageManager) == null) return "$title is unavailable on this phone."
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (visible() && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            context.startActivity(intent)
            return null
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!allowed(Manifest.permission.POST_NOTIFICATIONS) || !manager.areNotificationsEnabled()) {
            return copy?.alertsOff ?: "Notifications are off. When parked, open Talk2AI on your phone and try again."
        }
        val channel = "handoff"
        manager.createNotificationChannel(NotificationChannel(channel, "Calls and drafts", NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return copy?.alertsOff ?: "Enable calls and drafts notifications on the phone when parked."
        }
        val tap = PendingIntent.getActivity(context, 145, intent, PendingIntent.FLAG_IMMUTABLE or
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT)
        manager.notify(145, Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_mic).setContentTitle(title)
            .setContentText("Tap when parked to continue. Expires in one minute.")
            .setContentIntent(tap).setVisibility(Notification.VISIBILITY_SECRET)
            .setAutoCancel(true).setTimeoutAfter(60_000L).build())
        return copy?.callPending ?: "SMS draft pending. When parked, tap the Talk2AI notification within one minute."
    }
}
