package app.talk2ai.car

import android.content.Intent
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
                AppGraph.car = carContext
            }

            override fun onDestroy(owner: LifecycleOwner) {
                if (AppGraph.car === carContext) AppGraph.car = null
            }
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        val screen = TalkScreen(carContext, AppGraph.engine)
        // Registers itself with the session lifecycle; torn down when the session is destroyed.
        SurfaceRenderer(carContext, lifecycle, AppGraph.engine, AppGraph.settings.provider, onOrbTap = screen::toggleTalk)
        return screen
    }
}
