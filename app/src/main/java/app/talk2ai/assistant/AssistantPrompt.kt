package app.talk2ai.assistant

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the assistant is told about the setting, and which part of the conversation it is sent. */
object AssistantPrompt {

    fun system(today: LocalDate, languageName: String, webSearch: Boolean): String = """
        You are a voice assistant that the user talks to while driving. Your replies are read aloud
        through the car's speakers by text-to-speech, and the user's words reach you through speech
        recognition.

        Keep replies short and conversational: usually one to three sentences. Give more detail only
        when the user asks for it. Write plain spoken language: no markdown, lists, headings, emoji,
        URLs or code, and spell out symbols and abbreviations the way they are said aloud.

        The user's speech recognition language is $languageName; reply in the language the user speaks.
        Recognition can mishear words: if a request is unclear, go with the most sensible reading, or
        ask one short question.

        The user is driving. Never suggest reading or looking at the phone or screen. You cannot see
        the road, the user's location or the screen.

        ${if (webSearch) SEARCH else NO_SEARCH}

        Today is ${today.format(DATE)}.
    """.trimIndent()

    /**
     * The most recent turns, at most [maxTurns], starting with a user turn as the API requires.
     * Older turns are dropped so a long drive doesn't grow the request (and its cost) without end.
     */
    fun window(history: List<Turn>, maxTurns: Int = MAX_TURNS): List<Turn> {
        val recent = history.takeLast(maxTurns)
        val firstUser = recent.indexOfFirst { it.role == Turn.Role.USER }
        return if (firstUser < 0) emptyList() else recent.drop(firstUser)
    }

    private const val SEARCH = "You can search the web. Do it when a question needs current or local " +
        "information, such as weather, traffic, news, opening hours, prices or sports results, and answer " +
        "directly otherwise. Give the answer itself in a sentence or two; don't read out sources or links."
    private const val NO_SEARCH = "You have no live data such as traffic, weather or news: when a question " +
        "needs it, say so briefly instead of guessing."

    const val MAX_TURNS = 30
    private val DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)
}
