package app.talk2ai.settings

import java.util.Locale

/** The language the user speaks: used for speech recognition and for the voice that answers. */
enum class SpeechLanguage(val tag: String, val label: String) {
    ENGLISH("en-US", "English"),
    HEBREW("he-IL", "Hebrew"),
    RUSSIAN("ru-RU", "Russian"),
    UKRAINIAN("uk-UA", "Ukrainian"),
    FRENCH("fr-FR", "French"),
    SPANISH("es-ES", "Spanish"),
    GERMAN("de-DE", "German"),
    PORTUGUESE("pt-PT", "Portuguese"),
    ;

    val locale: Locale get() = Locale.forLanguageTag(tag)

    companion object {
        fun byTag(tag: String?): SpeechLanguage? = entries.firstOrNull { it.tag == tag }

        /** The entry matching [locale]'s language, or English. */
        fun forLocale(locale: Locale): SpeechLanguage =
            entries.firstOrNull { it.locale.language == locale.language } ?: ENGLISH
    }
}
