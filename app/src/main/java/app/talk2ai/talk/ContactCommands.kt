package app.talk2ai.talk

import app.talk2ai.assistant.AssistantAction.Contact
import app.talk2ai.assistant.AssistantAction.Operation
import app.talk2ai.assistant.AssistantTools

/** Handle common direct dictation locally before the ordinary text assistant sees it. */
internal object ContactCommands {
    private val call = Regex("""(?:please\s+)?(?:(?:call|phone|позвони(?:ть)?|набери|liga para)\s+|(?:התקשר ל|תתקשר ל)\s*)(.+)""", RegexOption.IGNORE_CASE)
    private val callQuestion = Regex("""^(?:me|numbers?)(?=\s|$|[,.!?])""", RegexOption.IGNORE_CASE)
    private val answerInstruction = Regex(
        """^(?:(?:in|to|on|with|briefly|на|мне|em)(?=\s|$|[,.!?])|по-|ב(?:עברית|אנגלית|רוסית))""",
        RegexOption.IGNORE_CASE,
    )
    private val via = Regex("""\s+(?:(?:on|via|using|through|по|через|в|ב|no)\s*)?(?:whats?\s*app|ватсап[пуе]?|вотсап[пуе]?|וואטסאפ)$""", RegexOption.IGNORE_CASE)
    private val answer = Regex("""(?:reply|ответь|responde|תענה)[,:]?\s+(.+)""", RegexOption.IGNORE_CASE)
    private val sms = Regex("""(?:text|sms(?: to)?|send (?:an? )?sms to|отправь смс)\s+(.+?)(?:\s+(?:saying|that|что)\s+|[:,]\s*)(.+)""", RegexOption.IGNORE_CASE)
    private val read = Regex("""(?:read (?:my |the )?(?:last |latest )?(?:message|text|sms)|прочитай (?:последнее )?сообщение|תקרא את ההודעה)[.!?]?""", RegexOption.IGNORE_CASE)

    fun parse(text: String): Contact? {
        val phrase = text.trim()
        if (read.matches(phrase)) return Contact(Operation.READ)
        call.matchEntire(phrase.trimEnd('.', '!', '?'))?.let {
            val name = it.groupValues[1].trim()
            val whatsapp = via.containsMatchIn(name)
            val contact = name.replace(via, "").trimEnd(' ', ',')
            if (!whatsapp && callQuestion.containsMatchIn(contact)) return null
            return AssistantTools.contact(if (whatsapp) Operation.WHATSAPP else Operation.PHONE, contact)
        }
        sms.matchEntire(phrase)?.let { return AssistantTools.contact(Operation.SMS, it.groupValues[1], it.groupValues[2]) }
        answer.matchEntire(phrase)?.let {
            val body = it.groupValues[1]
            // Leave requested translation or a named recipient to the language model.
            if (answerInstruction.containsMatchIn(body)) return null
            return AssistantTools.contact(Operation.REPLY, body = body)
        }
        return null
    }
}

/** An effect is bound to the exact record that was read back. Never resolve a different target after yes. */
sealed interface ContactPlan {
    /** A bare phone or reply command without a local target can be an ordinary question. */
    data class Unmatched(val text: String) : ContactPlan
    data class Notice(val text: String) : ContactPlan
    class Confirm(val question: String, val perform: suspend () -> String?) : ContactPlan
}
