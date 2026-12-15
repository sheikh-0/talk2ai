package app.talk2ai.talk

import app.talk2ai.settings.SpeechLanguage
import java.util.Locale

/** Unknown destinations need an independent, affirmative utterance before any map handoff. */
object RouteCheck {
    fun question(destination: String, language: SpeechLanguage) = when (language) {
        SpeechLanguage.RUSSIAN -> "Едем по адресу $destination? Скажите да или нет."
        SpeechLanguage.HEBREW -> "לנווט אל $destination? כן או לא?"
        SpeechLanguage.UKRAINIAN -> "Їдемо до $destination? Так чи ні?"
        SpeechLanguage.GERMAN -> "Nach $destination fahren? Ja oder nein?"
        SpeechLanguage.FRENCH -> "Aller à $destination ? Oui ou non ?"
        SpeechLanguage.PORTUGUESE -> "Ir para $destination? Sim ou não?"
        SpeechLanguage.SPANISH -> "¿Ir a $destination? ¿Sí o no?"
        SpeechLanguage.ENGLISH -> "Go to $destination? Say yes or no."
    }

    private val yes = setOf("yes", "yes please", "да", "да поехали", "כן", "так", "ja", "oui", "sim", "sí", "si")
    fun accepted(text: String) = text.lowercase(Locale.ROOT).replace(Regex("[\\p{P}]+"), " ")
        .trim().replace(Regex("\\s+"), " ") in yes
}
