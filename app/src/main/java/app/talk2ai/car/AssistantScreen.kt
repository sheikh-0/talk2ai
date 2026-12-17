package app.talk2ai.car

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.versioning.CarAppApiLevels
import androidx.lifecycle.lifecycleScope
import app.talk2ai.AppGraph
import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.Provider
import app.talk2ai.diagnostics.Event as Trace
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Only display names, mode and setup status go to the host. */
internal data class AssistantChoice(val provider: Provider, val configured: Boolean, val current: Boolean, val mode: String) {
    val detail: String get() = when {
        !configured -> "Set up on phone"
        current -> "Default · $mode"
        else -> mode
    }
}

internal fun assistantChoices(
    default: Provider,
    configured: Set<Provider>,
    mode: (Provider) -> String,
): List<AssistantChoice> = Provider.entries.map {
    AssistantChoice(it, it in configured, it == default, mode(it))
}.sortedByDescending { it.configured }

internal class AssistantScreen(context: CarContext) : Screen(context) {
    private val settings = AppGraph.settings
    private val layout = AssistantList()
    init {
        lifecycleScope.launch {
            combine(settings.provider, settings.keyHints, settings.models, settings.geminiLive, settings.liveVoice) {
                _, _, _, _, _ -> Unit
            }.collect { invalidate() }
        }
    }

    override fun onGetTemplate(): ListTemplate {
        val choices = assistantChoices(settings.provider.value,
            Provider.entries.filterTo(mutableSetOf()) { settings.keyHints.value[it] != null }) { provider ->
            when {
                provider == Provider.DOT -> "Slack"
                !settings.usesLive(provider) -> settings.model(provider).shortLabel
                provider == Provider.GEMINI -> AiModel.GEMINI_LIVE.label
                else -> "Voice mode"
            }
        }
        return layout.build(carContext.carAppApiLevel, choices) { provider ->
            // Recheck because credentials may change while the list is visible.
            if (settings.apiKey(provider).isNullOrBlank()) {
                CarToast.makeText(carContext, "Set up ${provider.label} on your phone when parked", CarToast.LENGTH_LONG).show()
                invalidate()
            } else {
                Trace.CAR_TAP("selected" to provider)
                AppGraph.chooseProvider(provider)
                screenManager.pop()
            }
        }
    }
}

internal class AssistantList {
    private val icons = ProviderIcons()

    @Suppress("DEPRECATION")
    fun build(api: Int, choices: List<AssistantChoice>, select: (Provider) -> Unit): ListTemplate {
        val rows = ItemList.Builder()
        for (choice in choices) {
            val row = Row.Builder().setTitle(choice.provider.label)
                .setImage(icons[choice.provider], Row.IMAGE_TYPE_SMALL)
                .addText(choice.detail)
            if (choice.configured) row.setOnClickListener { select(choice.provider) }
            rows.addItem(row.build())
        }
        val template = ListTemplate.Builder().setSingleList(rows.build())
        val title = "Choose default assistant"
        if (api >= CarAppApiLevels.LEVEL_7) {
            template.setHeader(Header.Builder().setStartHeaderAction(Action.BACK).setTitle(title).build())
        } else {
            template.setHeaderAction(Action.BACK).setTitle(title)
        }
        return template.build()
    }
}
