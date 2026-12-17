package app.talk2ai.car

import app.talk2ai.diagnostics.Event as Trace
import android.content.Intent
import android.util.Log
import app.talk2ai.wake.DriveService
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.talk2ai.AppGraph

/** Place lookup and voice controls. The host chooses the actual navigation provider. */
class TalkCarAppService : CarAppService() {
    // Acceptable for a personal app distributed only through internal testing.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = TalkSession()
}

class TalkSession : Session() {
    init {
        // Lets the assistant's actions reach the car screen (navigation) while this session lives.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                Log.d("Talk2AI", "Car connected, drive=${DriveService.active.value}, named=${AppGraph.settings.namedWake.value}")
                Trace.CAR_CONNECTED("api" to carContext.carAppApiLevel, "drive" to DriveService.active.value,
                    "named" to AppGraph.settings.namedWake.value)
                AppGraph.car = carContext
            }

            override fun onStart(owner: LifecycleOwner) { Trace.CAR_VISIBLE() }
            override fun onStop(owner: LifecycleOwner) { Trace.CAR_HIDDEN() }
            override fun onDestroy(owner: LifecycleOwner) {
                Trace.CAR_DISCONNECTED("talking" to AppGraph.engine.state.value.active)
                AppGraph.disconnect(carContext)
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        Trace.CAR_INTENT("navigate" to (intent.action == androidx.car.app.CarContext.ACTION_NAVIGATE))
        super.onNewIntent(intent)
    }

    override fun onCreateScreen(intent: Intent): Screen {
        Trace.CAR_INTENT("initial" to true, "navigate" to (intent.action == androidx.car.app.CarContext.ACTION_NAVIGATE))
        return TalkScreen(carContext, AppGraph.engine)
    }
}
