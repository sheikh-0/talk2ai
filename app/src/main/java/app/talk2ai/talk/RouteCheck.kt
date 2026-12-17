package app.talk2ai.talk

import app.talk2ai.settings.SpeechLanguage
import java.util.Locale

/** Unknown destinations need an independent, affirmative utterance before any map handoff. */
object RouteCheck {
    fun question(destination: String, language: SpeechLanguage) = when (language) {
        SpeechLanguage.RUSSIAN -> "Едем по адресу $destination? После сигнала скажите да или нет."
        SpeechLanguage.HEBREW -> "לנווט אל $destination? אחרי הצליל, כן או לא?"
        SpeechLanguage.UKRAINIAN -> "Їдемо до $destination? Після сигналу скажіть так чи ні."
        SpeechLanguage.GERMAN -> "Nach $destination fahren? Nach dem Ton bitte Ja oder Nein sagen."
        SpeechLanguage.FRENCH -> "Aller à $destination ? Après le signal, dites oui ou non."
        SpeechLanguage.PORTUGUESE -> "Ir para $destination? Depois do sinal, diga sim ou não."
        SpeechLanguage.SPANISH -> "¿Ir a $destination? Después del tono, diga sí o no."
        SpeechLanguage.ENGLISH -> "Go to $destination? After the tone, say yes or no."
    }

    private val yes = setOf("yes", "yes please", "да", "да поехали", "כן", "так", "ja", "oui", "sim", "sí", "si")
    private val no = setOf("no", "no thanks", "нет", "לא", "ні", "nein", "non", "não", "nao", "cancel", "stop")
    fun accepted(text: String) = normalized(text) in yes
    fun declined(text: String) = normalized(text) in no
    /** A different language can turn one short word into an unrelated syllable. Never retry
     * an explicit negative, an actual approval, or a longer answer containing a correction. */
    fun tryOtherLanguage(text: String): Boolean {
        val word = normalized(text)
        return word.length in 1..5 && word.all(Char::isLetter) && word !in yes && word !in no
    }

    private fun normalized(text: String) = text.lowercase(Locale.ROOT).replace(Regex("[\\p{P}]+"), " ")
        .trim().replace(Regex("\\s+"), " ")
}
