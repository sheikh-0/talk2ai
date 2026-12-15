package app.talk2ai.car

import android.graphics.Canvas
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import app.talk2ai.AppGraph
import app.talk2ai.assistant.Provider
import app.talk2ai.talk.TalkEngine
import app.talk2ai.talk.TalkState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Only predefined labels reach the host. Even an error can contain a private address. */
internal fun paneStatus(state: TalkState, status: CarStatus): String = when (state.phase) {
    TalkState.Phase.IDLE -> status.download(state)?.label
        ?: if (state.message != null) "Stopped · ${status.wakeLabel}" else status.wakeLabel
    TalkState.Phase.CONNECTING -> "Connecting…"
    TalkState.Phase.LISTENING -> "Listening…"
    TalkState.Phase.THINKING -> "Thinking…"
    TalkState.Phase.SPEAKING -> "Speaking…"
}

internal class StatusScreen(
    carContext: CarContext,
    private val engine: TalkEngine,
    private val toggle: () -> Unit,
) : Screen(carContext) {
    private val layout = StatusPane(toggle)

    init {
        lifecycleScope.launch {
            combine(engine.state, AppGraph.conversationProvider, CarStatus.observe()) { state, provider, status ->
                provider to paneStatus(state, status)
            }.distinctUntilChanged().collect { invalidate() }
        }
    }

    override fun onGetTemplate(): PaneTemplate = layout.build(
        carContext.carAppApiLevel, engine.state.value, AppGraph.conversationProvider.value, CarStatus.current(),
    )
}

internal class StatusPane(private val toggle: () -> Unit) {
    private val icons = mutableMapOf<Provider, CarIcon>()

    @Suppress("DEPRECATION") // Older hosts predate Header and the pane's separate image.
    fun build(api: Int, state: TalkState, provider: Provider, status: CarStatus): PaneTemplate {
        val image = icons.getOrPut(provider) {
            val bitmap = createBitmap(320, 320)
            ProviderMark().draw(Canvas(bitmap), provider, 160f, 160f, 118f, OrbMotion(), 0L)
            CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()
        }
        // Keep the title and row count constant so status changes qualify as template refreshes.
        val row = Row.Builder().setTitle("Voice assistant")
            .addText("${provider.label} · ${paneStatus(state, status)}")
        val pane = Pane.Builder()
        if (api >= CarAppApiLevels.LEVEL_4) pane.setImage(image)
        else row.setImage(image, Row.IMAGE_TYPE_LARGE)
        pane.addRow(row.build()).addAction(Action.Builder()
            .setTitle(if (state.active) "Stop" else "Talk")
            .setOnClickListener { toggle() }.build())
        val template = PaneTemplate.Builder(pane.build())
        if (api >= CarAppApiLevels.LEVEL_7) {
            template.setHeader(Header.Builder().setStartHeaderAction(Action.BACK).setTitle("Talk2AI").build())
        } else {
            template.setHeaderAction(Action.BACK).setTitle("Talk2AI")
        }
        return template.build()
    }
}
