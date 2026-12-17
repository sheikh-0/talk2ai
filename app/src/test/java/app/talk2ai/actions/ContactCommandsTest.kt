package app.talk2ai.actions

import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.AssistantAction.Operation
import app.talk2ai.assistant.AssistantTools
import app.talk2ai.talk.ContactCommands
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class ContactCommandsTest {
    private val saved = ContactTarget(9, "Кошка", "", true)

    @Test fun englishCommandAndCyrillicName() {
        for (phrase in listOf("Call Кошка on whatsapp", "Call Koshka on WhatsApp.", "Позвони Кошке по ватсапу")) {
            val command = requireNotNull(ContactCommands.parse(phrase))
            assertEquals(Operation.WHATSAPP, command.operation)
            assertEquals(saved, matchingContacts(command.name, listOf(saved)).single())
        }
        assertEquals(Operation.PHONE, ContactCommands.parse("Call Кошка")?.operation)
        assertNull(ContactCommands.parse("Calligraphy is fun"))
    }

    @Test fun inflectedRussianNamesPreferLiteralMatchesAndLeaveTiesForClarification() {
        for ((spoken, name) in listOf("Ивану" to "Иван", "Алексею" to "Алексей", "Игорю" to "Игорь",
            "Маше" to "Маша", "Кате" to "Катя", "Марии" to "Мария", "Кошку" to "Кошка")) {
            val person = saved.copy(name = name)
            assertEquals(spoken, listOf(person), matchingContacts(spoken, listOf(person)))
            val literal = saved.copy(row = 2, name = spoken)
            assertEquals(literal, matchingContacts(spoken, listOf(person, literal)).single())
        }
        val both = listOf(saved.copy(name = "Катя А"), saved.copy(name = "Катя Б", row = 10))
        assertEquals(both, matchingContacts("Кате", both))
    }

    @Test fun noGuessingAcrossPeopleOrNumbers() {
        val both = listOf(saved, saved.copy(row = 7))
        assertEquals(2, matchingContacts("Кошка", both).size)
        assertTrue(matchingContacts("Кош", both).isEmpty())
        assertTrue(matchingContacts("!", both).isEmpty())
        val phone = ContactTarget(2, "São João", "+351111111111", false)
        assertEquals(phone, matchingContacts("Sao Joao", listOf(phone, phone.copy(row = 44))).single())
        assertEquals(2, matchingContacts("Joao", listOf(phone, phone.copy(number = "1234567"))).size)
    }

    @Test fun unicodeMessageAndExplicitTranslation() {
        val body = "אני בדרך ❤️ Привет 👋🏾"
        assertEquals(body, ContactCommands.parse("Reply $body")?.body)
        assertNull(ContactCommands.parse("Reply in Hebrew I am on my way"))
        assertEquals(AssistantAction.Contact(Operation.SMS, "Кошка", body),
            ContactCommands.parse("Text Кошка saying $body"))
        assertEquals(AssistantAction.Contact(Operation.REPLY, body = body),
            AssistantTools.action("reply_message", buildJsonObject { put("body", body) }))
        assertNull(AssistantTools.action("compose_sms", buildJsonObject { put("draft", "Missing body") }))
        assertEquals(AssistantAction.Contact(Operation.WHATSAPP, "Кошка"),
            AssistantTools.action("whatsapp_call", buildJsonObject { put("name", "Кошка") }))
    }

    @Test fun rejectBidiOverridesAndIsolatesInNamesAndDrafts() {
        for (control in ('\u202a'..'\u202e') + ('\u2066'..'\u2069')) {
            assertNull(AssistantTools.contact(Operation.PHONE, "Кош$control ка"))
            assertNull(AssistantTools.contact(Operation.REPLY, body = "שלום$control 👋"))
        }
    }

    @Test fun wazeKeepsAddressAndCannotInjectParameters() {
        val destination = "תל אביב 50 + A&B"
        assertEquals(AssistantAction.Navigate(destination, true),
            AssistantTools.action("navigate_waze", buildJsonObject { put("destination", destination) }))
        assertEquals("https://waze.com/ul?q=%D7%AA%D7%9C%20%D7%90%D7%91%D7%99%D7%91%2050%20%2B%20A%26B&navigate=yes", wazeDestination(destination))
    }
}
