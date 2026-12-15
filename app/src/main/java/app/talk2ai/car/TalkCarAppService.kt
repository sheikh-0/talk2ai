package app.talk2ai.car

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

/**
 * Declared in the NAVIGATION category only to get a free-form drawing surface.
 * Never starts navigation.
 */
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
                AppGraph.car = carContext
            }

            override fun onDestroy(owner: LifecycleOwner) {
                AppGraph.disconnect(carContext)
            }
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        val screen = TalkScreen(carContext, AppGraph.engine)
        // Suspend rendering while the standard pane covers this screen.
        SurfaceRenderer(carContext, screen.lifecycle, AppGraph.engine, AppGraph.conversationProvider, onOrbTap = screen::toggleTalk)
        return screen
    }
}
