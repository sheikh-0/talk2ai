package app.talk2ai

import android.content.Context
import androidx.car.app.OnDoneCallback
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Row
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.core.graphics.drawable.IconCompat
import app.talk2ai.assistant.Provider
import app.talk2ai.car.*
import app.talk2ai.talk.TalkState

/** Real AndroidX builders and delegates on the device. Does not open the mic or call any provider. */
@Suppress("DEPRECATION")
internal fun checkCarControls(context: Context): Int {
    val result = object : OnDoneCallback {}
    var opened = 0
    var toggled = 0
    var shown = 0
    val layout = StatusPane({ opened++ }, { toggled++ })
    val newChat = Action.Builder().setIcon(CarIcon.Builder(
        IconCompat.createWithResource(context, R.drawable.ic_new_chat)).build()).setOnClickListener {}.build()
    val showChat = Action.Builder().setTitle(SHOW_CHAT).setOnClickListener { shown++ }.build()
    val picker = AssistantList()
    var total = 0
    val configured = setOf(Provider.GEMINI, Provider.CLAUDE)
    for (api in listOf(1, 4, 5, 7, 8)) {
        var selected: Provider? = null
        val list = picker.build(api, assistantChoices(Provider.CLAUDE, configured) { "Voice" }) { selected = it }
        val rows = checkNotNull(list.singleList).items.map { it as Row }
        check(rows.size == Provider.entries.size)
        check(rows.take(2).all { it.onClickDelegate != null })
        check(rows.drop(2).all { it.onClickDelegate == null })
        checkNotNull(rows.first { it.title.toString() == "Gemini" }.onClickDelegate).sendClick(result)
        check(selected == Provider.GEMINI)
        for (provider in Provider.entries) for (phase in TalkState.Phase.entries) {
            val state = TalkState(phase, partial = "private")
            val template = layout.build(api, state, provider, CarStatus(false), newChat, showChat.takeIf { api >= 7 })
            val pane = template.pane
            check(pane.rows.single().texts.single().toString().contains(provider.label))
            check(!pane.rows.single().texts.single().toString().contains("private"))
            check((pane.image ?: pane.rows.single().image) != null)
            check(pane.actions.map { it.title.toString() } == listOf(if (state.active) "Stop" else "Talk", "Switch AI"))
            checkNotNull(pane.actions.last().onClickDelegate).sendClick(result)
            checkNotNull(pane.actions.first().onClickDelegate).sendClick(result)
            if (api >= 7) {
                val header = checkNotNull(template.header)
                check(header.title.toString().contains(BuildConfig.VERSION_NAME))
                val chat = header.endHeaderActions.single { it.title?.toString() == SHOW_CHAT }
                checkNotNull(chat.onClickDelegate).sendClick(result)
                val animated = layout.build(api, state, provider, CarStatus(false), newChat, showingTranscript = true)
                check(animated.header?.startHeaderAction == Action.BACK)
                check(animated.pane.actions.last().title.toString() == "Switch AI")
                MapWithContentTemplate.Builder().setContentTemplate(animated).build()
                total++
            } else check(template.title.toString().contains(BuildConfig.VERSION_NAME))
            total++
        }
    }
    check(toggled == 100 && opened == 100 && shown == 40)
    return total
}
