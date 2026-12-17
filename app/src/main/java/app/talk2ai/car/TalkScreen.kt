package app.talk2ai.car

import app.talk2ai.diagnostics.Event as Trace
import android.Manifest
import android.content.pm.PackageManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import app.talk2ai.AppGraph
import app.talk2ai.R
import app.talk2ai.talk.TalkEngine
import app.talk2ai.voice.CarMicInput
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Leave the navigation slot free for the map, including in the dashboard split view. */
class TalkScreen(carContext: CarContext, private val engine: TalkEngine, private val transcript: Boolean = false) : Screen(carContext) {
    private val layout = StatusPane(
        switchAssistant = {
            Trace.CAR_TAP("switchAssistant" to true)
            screenManager.push(AssistantScreen(carContext))
        },
        toggle = ::toggleTalk,
    )

    init {
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                Trace.CAR_SCREEN("transcript" to transcript)
            }
        })
        if (transcript) {
            SurfaceRenderer(carContext, lifecycle, engine, AppGraph.conversationProvider, onOrbTap = ::toggleTalk)
        }
        lifecycleScope.launch {
            combine(engine.state, AppGraph.conversationProvider, CarStatus.observe(), AppGraph.settings.provider) {
                state, provider, status, default ->
                Triple(provider, paneStatus(state, status) to paneDetail(state, status), default to state.confirmationId)
            }.distinctUntilChanged().collect { invalidate() }
        }
    }

    override fun onGetTemplate(): Template {
        val api = carContext.carAppApiLevel
        val newChat = Action.Builder()
            .setIcon(icon(R.drawable.ic_new_chat))
            .setOnClickListener {
                Trace.CAR_TAP("newChat" to true)
                engine.newConversation()
                CarToast.makeText(carContext, "New conversation", CarToast.LENGTH_SHORT).show()
            }.build()
        val showChat = if (!transcript && api >= CarAppApiLevels.LEVEL_7) {
            Action.Builder().setTitle(SHOW_CHAT).setOnClickListener {
                Trace.CAR_TAP("transcript" to true)
                screenManager.push(TalkScreen(carContext, engine, transcript = true))
            }.build()
        } else null
        val pane = layout.build(api, engine.state.value, AppGraph.conversationProvider.value,
            CarStatus.current(), newChat, showChat, transcript, AppGraph.settings.provider.value, engine::answerConfirmation)
        return if (transcript && api >= CarAppApiLevels.LEVEL_7) {
            MapWithContentTemplate.Builder().setContentTemplate(pane).build()
        } else pane
    }

    /** Starts listening, or stops whatever is going on. Main thread. */
    fun toggleTalk() {
        Trace.CAR_TAP("stop" to engine.state.value.active, "transcript" to transcript)
        if (engine.state.value.active) {
            engine.stop()
            return
        }
        if (carContext.carAppApiLevel < CarAppApiLevels.LEVEL_5) {
            Trace.CAR_MIC_DENIED("api" to carContext.carAppApiLevel)
            CarToast.makeText(carContext, "This car can't share its microphone with apps", CarToast.LENGTH_LONG).show()
            return
        }
        if (ContextCompat.checkSelfPermission(carContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startTalking()
        } else {
            // Shows the permission prompt on the phone, which the driver may not be looking at.
            CarToast.makeText(carContext, "Allow microphone access on the phone when parked", CarToast.LENGTH_LONG).show()
            carContext.requestPermissions(listOf(Manifest.permission.RECORD_AUDIO)) { granted, _ ->
                if (Manifest.permission.RECORD_AUDIO in granted) {
                    startTalking()
                } else {
                    Trace.CAR_MIC_DENIED("permission" to true)
                    CarToast.makeText(carContext, "Allow microphone access on the phone when parked", CarToast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun startTalking() = AppGraph.talk(CarMicInput(carContext))

    private fun icon(res: Int) = CarIcon.Builder(IconCompat.createWithResource(carContext, res)).build()
}
