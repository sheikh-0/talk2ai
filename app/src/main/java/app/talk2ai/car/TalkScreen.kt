package app.talk2ai.car

import android.Manifest
import android.content.pm.PackageManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import app.talk2ai.AppGraph
import app.talk2ai.R
import app.talk2ai.talk.TalkEngine
import app.talk2ai.voice.CarMicInput
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/**
 * The custom screen owns the surface. Both views control the same conversation.
 */
class TalkScreen(carContext: CarContext, private val engine: TalkEngine) : Screen(carContext) {

    init {
        lifecycleScope.launch {
            engine.state.distinctUntilChangedBy { it.active }.collect {
                invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        val talk = Action.Builder()
            .setIcon(icon(if (engine.state.value.active) R.drawable.ic_stop else R.drawable.ic_mic))
            .setOnClickListener(::toggleTalk)
            .build()
        val newChat = Action.Builder()
            .setIcon(icon(R.drawable.ic_new_chat))
            .setOnClickListener {
                engine.newConversation()
                CarToast.makeText(carContext, "New conversation", CarToast.LENGTH_SHORT).show()
            }
            .build()
        val display = Action.Builder()
            .setIcon(icon(R.drawable.ic_display))
            .setOnClickListener {
                screenManager.push(StatusScreen(carContext, engine, ::toggleTalk))
            }
            .build()
        // NavigationTemplate requires an action strip; it shows on the surface's top edge.
        return NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(talk).addAction(display).addAction(newChat).build())
            .build()
    }

    /** Starts listening, or stops whatever is going on. Main thread. */
    fun toggleTalk() {
        if (engine.state.value.active) {
            engine.stop()
            return
        }
        if (carContext.carAppApiLevel < CarAppApiLevels.LEVEL_5) {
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
                    CarToast.makeText(carContext, "Allow microphone access on the phone when parked", CarToast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun startTalking() = AppGraph.talk(CarMicInput(carContext))

    private fun icon(res: Int) = CarIcon.Builder(IconCompat.createWithResource(carContext, res)).build()
}
