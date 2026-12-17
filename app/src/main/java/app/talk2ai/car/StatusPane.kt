package app.talk2ai.car

import android.graphics.Canvas
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import app.talk2ai.BuildConfig
import app.talk2ai.assistant.Provider
import app.talk2ai.talk.TalkState

internal const val SHOW_CHAT = "Show chat"
internal const val CAR_TITLE = "Talk2AI · v${BuildConfig.VERSION_NAME}"

/** The status label excludes raw errors, which may contain a private address. */
internal fun paneStatus(state: TalkState, status: CarStatus): String = when (state.phase) {
    TalkState.Phase.IDLE -> status.download(state)?.label
        ?: if (state.message != null) "Stopped · ${status.wakeLabel}" else status.wakeLabel
    TalkState.Phase.CONNECTING -> "Connecting…"
    TalkState.Phase.LISTENING -> "Listening…"
    TalkState.Phase.THINKING -> "Thinking…"
    TalkState.Phase.SPEAKING -> "Speaking…"
}

/** Both car views allow opt-in incoming text and handoff guidance. Keep contact readbacks off screen. */
internal fun paneDetail(state: TalkState, status: CarStatus) = when {
    state.confirmationId != null -> "Yes or no?"
    state.privateReadback -> "Listen to confirm"
    else -> state.local ?: status.incoming?.takeIf { !state.active }
}

internal class ProviderIcons {
    private val cache = mutableMapOf<Provider, CarIcon>()
    operator fun get(provider: Provider): CarIcon = cache.getOrPut(provider) {
        val bitmap = createBitmap(320, 320)
        ProviderMark().draw(Canvas(bitmap), provider, 160f, 160f, 118f, OrbMotion(), 0L)
        CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()
    }
}

internal class StatusPane(private val switchAssistant: () -> Unit, private val toggle: () -> Unit) {
    private val icons = ProviderIcons()

    @Suppress("DEPRECATION") // Older hosts predate Header and the pane's separate image.
    fun build(
        api: Int, state: TalkState, provider: Provider, status: CarStatus,
        newChat: Action? = null, showChat: Action? = null, showingTranscript: Boolean = false,
        default: Provider = provider,
        answer: (Long, Boolean) -> Unit = { _, _ -> },
    ): PaneTemplate {
        // Keep the title and row count constant so status changes qualify as template refreshes.
        val row = Row.Builder().setTitle("Voice assistant")
            .addText("${provider.label} · ${paneStatus(state, status)}")
        paneDetail(state, status)?.let { row.addText(it.replace('\n', ' ')) }
        val pane = Pane.Builder()
        if (!showingTranscript) {
            val image = icons[provider]
            if (api >= CarAppApiLevels.LEVEL_4) pane.setImage(image)
            else row.setImage(image, Row.IMAGE_TYPE_LARGE)
        }
        pane.addRow(row.build())
        val id = state.confirmationId
        if (id != null) {
            pane.addAction(Action.Builder().setTitle("No").setOnClickListener { answer(id, false) }.build())
            pane.addAction(Action.Builder().setTitle("Yes").setOnClickListener { answer(id, true) }.build())
        } else {
            pane.addAction(Action.Builder()
                .setTitle(when {
                    state.active -> "Stop"
                    provider != default -> "Talk to ${default.label}"
                    else -> "Talk"
                })
                .setOnClickListener { toggle() }.build())
            pane.addAction(Action.Builder().setTitle("Switch AI").setOnClickListener { switchAssistant() }.build())
        }
        val template = PaneTemplate.Builder(pane.build())
        if (api >= CarAppApiLevels.LEVEL_7) {
            val header = Header.Builder().setStartHeaderAction(if (showingTranscript) Action.BACK else Action.APP_ICON)
                .setTitle(CAR_TITLE)
            showChat?.let(header::addEndHeaderAction)
            newChat?.let(header::addEndHeaderAction)
            template.setHeader(header.build())
        } else {
            template.setHeaderAction(Action.APP_ICON).setTitle(CAR_TITLE)
            if (newChat != null) template.setActionStrip(ActionStrip.Builder().addAction(newChat).build())
        }
        return template.build()
    }
}
