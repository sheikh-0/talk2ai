package app.talk2ai

import android.app.Application

class Talk2AiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
    }
}
