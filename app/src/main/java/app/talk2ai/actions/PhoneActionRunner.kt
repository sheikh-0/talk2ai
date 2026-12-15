package app.talk2ai.actions

import android.util.Log
import app.talk2ai.assistant.AssistantAction
import app.talk2ai.settings.TalkSettings
import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.talk.ActionRunner

/** Carries out the assistant's actions on this phone (and its car screen). */
class PhoneActionRunner(
    private val settings: TalkSettings,
    private val prepareSpeech: (SpeechLanguage) -> Unit,
    private val navigator: Navigator,
    private val music: MusicPlayer,
    private val search: YouTubeMusicSearch,
) : ActionRunner {
    override fun confirmation(destination: String): String? {
        // Only a verbatim match to a saved address (never a fuzzy substring) can skip readback.
        val known = settings.facts.value.any { (key, value) ->
            (key in setOf("home", "work", "school") || key.startsWith("place.")) && value.equals(destination, true)
        }
        Log.d(TAG, if (known) "Navigation: saved destination" else "Navigation: confirmation required")
        return if (known) null else app.talk2ai.talk.RouteCheck.question(destination, settings.voiceLanguage)
    }

    override suspend fun run(action: AssistantAction): String? {
        val problem = perform(action)
        // The action's kind and outcome only: never the destination or the song.
        Log.d(TAG, "Action ${action.toolName}: ${if (problem == null) "done" else "failed"}")
        return problem
    }

    private suspend fun perform(action: AssistantAction): String? = when (action) {
        is AssistantAction.Remember -> settings.saveFact(action.key, action.value)
        is AssistantAction.Forget -> settings.saveFact(action.key, null)
        is AssistantAction.Navigate -> navigator.navigate(action.destination)
        is AssistantAction.PlayMusic -> {
            val song = search.find(action.query)
            Log.d(TAG, "Music: ${if (song == null) "nothing found" else "found a song"}")
            if (song == null) MSG_NOT_FOUND else music.play(YouTubeMusicSearch.watchLink(song))
        }
        is AssistantAction.SetLanguage -> {
            // "Switch to Russian": speak and hear Russian.
            settings.setLanguage(action.language)
            prepareSpeech(action.language)
            settings.setAnswerLanguage(null)
            Log.d(TAG, "Language: ${action.language.tag}")
            null
        }
        is AssistantAction.SetAnswerLanguage -> {
            settings.setAnswerLanguage(action.language)
            Log.d(TAG, "Answer language: ${action.language?.tag ?: "same"}")
            null
        }
    }

    private companion object {
        const val TAG = "Talk2AI"
        const val MSG_NOT_FOUND = "Couldn't find that in YouTube Music"
    }
}
