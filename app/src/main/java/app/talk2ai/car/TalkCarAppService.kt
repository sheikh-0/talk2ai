package app.talk2ai.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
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
    override fun onCreateScreen(intent: Intent): Screen {
        // Registers itself with the session lifecycle; torn down when the session is destroyed.
        SurfaceRenderer(carContext, lifecycle, AppGraph.engine)
        return TalkScreen(carContext, AppGraph.engine)
    }
}
