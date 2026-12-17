package app.talk2ai.actions

import app.talk2ai.car.StatusPane
import app.talk2ai.car.CarStatus
import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.Provider
import app.talk2ai.talk.ContactPlan
import app.talk2ai.talk.TalkState
import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Intent
import android.os.Process
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class MessageInboxTest {
    private val app = RuntimeEnvironment.getApplication()
    private val person = Person.Builder().setName("Кошка").build()
    private val me = Person.Builder().setName("Me").build()
    private val body = "שלום 👩🏾‍🚀❤️ Привет"
    private val pending = PendingIntent.getBroadcast(app, 42,
        Intent("fake.reply").setPackage(app.packageName), PendingIntent.FLAG_MUTABLE)

    @Suppress("DEPRECATION")
    private fun message(id: Int, sender: Person? = person, text: String = body): StatusBarNotification {
        val style = Notification.MessagingStyle(me).addMessage(text, id.toLong(), sender)
        val reply = Notification.Action.Builder(null, "Reply", pending)
            .addRemoteInput(RemoteInput.Builder("test").build())
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).build()
        val notification = Notification.Builder(app, "test").setCategory(Notification.CATEGORY_MESSAGE)
            .setWhen(id.toLong()).setStyle(style).addAction(reply).build()
        return StatusBarNotification(WHATSAPP, WHATSAPP, id, null, 1000, 0, 0,
            notification, Process.myUserHandle(), id.toLong())
    }

    @Test fun textOnlyAndExpiredReplies() = runTest {
        shadowOf(pending).setCreatorPackage(WHATSAPP)
        val inbox = MessageInbox(app, this)
        inbox.posted(message(1))
        val first = requireNotNull(inbox.preview.value)
        assertEquals(body, first.text)
        assertEquals("Кошка", first.sender)
        assertTrue(inbox.canReply(first))
        inbox.posted(message(2))
        assertFalse(inbox.canReply(first))
        assertTrue(inbox.respond(first, "old").contains("Nothing sent"))
        val second = requireNotNull(inbox.preview.value)
        assertTrue(inbox.canReply(second))
        testScheduler.advanceUntilIdle()
        assertNull(inbox.preview.value)
        assertFalse(inbox.canReply(second))
    }

    @Test fun unicodePayloadGoesOnlyToTheBoundSyntheticReply() = runTest {
        shadowOf(pending).setCreatorPackage(WHATSAPP)
        val inbox = MessageInbox(app, this)
        inbox.posted(message(1))
        val first = requireNotNull(inbox.preview.value)
        val answer = "בעוד חמש דקות 👍"
        assertTrue(inbox.respond(first, answer).contains("WhatsApp"))
        assertNull(inbox.preview.value)
        val sent = shadowOf(app).broadcastIntents.single { it.action == "fake.reply" }
        assertEquals(answer, RemoteInput.getResultsFromIntent(sent).getCharSequence("test"))
        assertFalse(inbox.canReply(first))
    }

    @Test fun ignoreOwnRepliesSummariesAndUntrustedButtons() = runTest {
        val inbox = MessageInbox(app, this)
        inbox.posted(message(1, null))
        assertNull(inbox.preview.value)
        val summary = message(2)
        summary.notification.flags = summary.notification.flags or Notification.FLAG_GROUP_SUMMARY
        inbox.posted(summary)
        assertNull(inbox.preview.value)
        inbox.posted(message(3))
        val preview = requireNotNull(inbox.preview.value)
        assertFalse(inbox.canReply(preview))
        inbox.remove(message(3).key)
        assertNull(inbox.preview.value)
    }

    @Test fun changingTheNotificationCancelsEvenWhenTheNameAndBodyAreIdentical() = runTest {
        shadowOf(pending).setCreatorPackage(WHATSAPP)
        val inbox = MessageInbox(app, this)
        val actions = ContactActions(app, inbox) { false }
        val request = AssistantAction.Contact(AssistantAction.Operation.REPLY, body = "👍")
        inbox.posted(message(1))
        actions.beginTurn()
        val plan = actions.prepare(request) as ContactPlan.Confirm
        inbox.posted(message(2))
        assertTrue(actions.prepare(request) is ContactPlan.Notice)
        assertTrue(plan.perform()!!.contains("Nothing sent"))
        assertTrue(shadowOf(app).broadcastIntents.none { it.action == "fake.reply" })
    }

    @Test fun missingTargetsAllowFallbackButExpiredRepliesAndDuplicateNumbersDoNot() = runTest {
        val inbox = MessageInbox(app, this)
        val actions = ContactActions(app, inbox) { false }
        actions.beginTurn()
        val reply = AssistantAction.Contact(AssistantAction.Operation.REPLY, body = "Hello")
        val call = AssistantAction.Contact(AssistantAction.Operation.PHONE, "Alex")
        assertTrue(actions.prepare(reply) is ContactPlan.Unmatched)
        inbox.posted(message(1))
        actions.beginTurn()
        inbox.clear()
        assertTrue(actions.prepare(reply) is ContactPlan.Notice)
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.CALL_PHONE)
        fun contacts(vararg names: String) {
            contactRows(names.mapIndexed { i, name -> arrayOf<Any>(i.toLong(), name, 1L, "123456$i") }.toTypedArray())
        }
        contacts("Other")
        assertTrue(actions.prepare(call) is ContactPlan.Unmatched)
        contacts("Alex", "Alex")
        assertTrue(actions.prepare(call) is ContactPlan.Notice)
        contacts("Alex")
        assertTrue(actions.prepare(call) is ContactPlan.Confirm)
    }

    @Test fun contactReadbackNeverAppearsInCarRows() {
        for (chat in listOf(false, true)) {
            val state = TalkState(TalkState.Phase.SPEAKING, local = "Alex 1234 private", privateReadback = true)
            val template = StatusPane({}, {}).build(7, state, Provider.GEMINI,
                CarStatus(incoming = body), showingTranscript = chat)
            assertEquals("Listen to confirm", template.pane.rows.single().texts.last().toString())
        }
    }

    @Test fun optedInMessageAppearsAsTextInBothCarPanes() {
        for (chat in listOf(false, true)) {
            val template = StatusPane({}, {}).build(7, TalkState(), Provider.GEMINI,
                CarStatus(incoming = body), showingTranscript = chat)
            assertEquals(body, template.pane.rows.single().texts.last().toString())
            assertNull(template.pane.rows.single().image)
            if (chat) assertNull(template.pane.image)
        }
    }

    // RoboCursor exposes the actual projection and selection used by the contacts query.
    @Suppress("DEPRECATION")
    private fun contactRows(rows: Array<Array<Any>>) = org.robolectric.fakes.RoboCursor().apply {
        setResults(rows)
        shadowOf(app.contentResolver).setCursor(android.provider.ContactsContract.Data.CONTENT_URI, this)
    }

    @Test fun resolvesVoiceRowAndBuildsAnExplicitWhatsAppIntentWithoutOpeningIt() = runTest {
        val cursor = contactRows(arrayOf(arrayOf(42L, "Катя", 3L, WA_CALL)))
        val match = ContactBook(app).find("Катя", true).single()
        assertArrayEquals(arrayOf(WA_CALL, WHATSAPP), cursor.selectionArgs)
        assertFalse(cursor.projection.contains(android.provider.ContactsContract.Data.DATA1))
        val intent = match.callIntent()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(WHATSAPP, intent.`package`)
        assertEquals(WA_CALL, intent.type)
        assertEquals("content://com.android.contacts/data/42", intent.dataString)
    }

    @Test fun bothCarViewsOfferButtonsOnlyForTheCurrentQuestion() {
        val callback = object : androidx.car.app.OnDoneCallback {}
        for (chat in listOf(false, true)) {
            val replies = mutableListOf<Pair<Long, Boolean>>()
            val template = StatusPane({ error("switch") }, { error("toggle") }).build(7,
                TalkState(TalkState.Phase.LISTENING, confirmationId = 32L), Provider.GEMINI,
                CarStatus(), showingTranscript = chat, answer = { id, yes -> replies.add(id to yes) })
            assertEquals(listOf("No", "Yes"), template.pane.actions.map { it.title.toString() })
            template.pane.actions.forEach { it.onClickDelegate!!.sendClick(callback) }
            assertEquals(listOf(32L to false, 32L to true), replies)
        }
    }
}
