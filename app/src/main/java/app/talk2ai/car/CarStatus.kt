package app.talk2ai.car

import app.talk2ai.AppGraph
import app.talk2ai.talk.TalkState
import app.talk2ai.voice.SpeechListener
import app.talk2ai.voice.SpeechPack
import app.talk2ai.wake.DriveService
import kotlinx.coroutines.flow.combine

/** Both car views report the same wake settings and the primary speech pack's status. */
internal data class CarStatus(val drive: Boolean = false, val named: Boolean = false, val pack: SpeechPack? = null, val incoming: String? = null) {
    val wakeLabel: String get() = when {
        !drive -> "Wake off"
        named -> "Hey Jarvis / Yo + name"
        else -> "Say “Hey Jarvis”"
    }

    fun download(state: TalkState) = pack?.takeIf { state.message == SpeechListener.LANGUAGE_MISSING.message }

    companion object {
        fun observe() = combine(DriveService.active, AppGraph.settings.namedWake,
            AppGraph.settings.language, AppGraph.speechPacks.status, AppGraph.inbox.preview) { drive, named, language, packs, preview ->
            CarStatus(drive, named, packs[language], preview?.display)
        }

        fun current() = CarStatus(DriveService.active.value, AppGraph.settings.namedWake.value,
            AppGraph.speechPacks.status.value[AppGraph.settings.language.value], AppGraph.inbox.preview.value?.display)
    }
}
