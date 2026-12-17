package app.talk2ai.wake

import app.talk2ai.diagnostics.Event as Trace
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.util.Log
import app.talk2ai.AppGraph
import app.talk2ai.R
import app.talk2ai.ui.MainActivity
import app.talk2ai.voice.AudioInput
import app.talk2ai.voice.PhoneMicInput
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Explicitly armed from the visible phone activity. No boot receiver, auto-restart or idle network requests. */
class DriveService : Service() {
    private val scope = MainScope()
    private val taps = Channel<AudioInput>(Channel.CONFLATED)
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            Trace.DRIVE_STOP("notification" to true)
            stopSelf()
            return START_NOT_STICKY
        }
        if (instance != null) return START_NOT_STICKY
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Drive mode", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, DriveService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Talk2AI · Drive mode")
            .setContentText("Say “Hey Jarvis” or tap to talk")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop drive mode", stop).build())
            .build()
        try {
            startForeground(17, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: SecurityException) {
            Trace.DRIVE_ERROR("error" to e)
            error.value = "Allow the microphone and start drive mode from the phone."
            stopSelf()
            return START_NOT_STICKY
        }
        instance = this
        Trace.DRIVE_START("named" to AppGraph.settings.namedWake.value, "maxMs" to MAX_DRIVE_MS)
        enabled.value = true
        error.value = null
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Talk2AI:Drive")
            .apply { acquire(MAX_DRIVE_MS) }
        scope.launch {
            try {
                if (withTimeoutOrNull(MAX_DRIVE_MS) { drive() } == null) {
                    Trace.DRIVE_EXPIRED()
                    Log.d(TAG, "Drive mode expired after 8 hours")
                    error.value = "Drive mode ended after 8 hours. Turn it on again before your next trip."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Trace.DRIVE_ERROR("error" to e)
                error.value = "Drive mode stopped. Check microphone access and try again."
            } catch (e: LinkageError) {
                Trace.DRIVE_ERROR("error" to e)
                error.value = "This device cannot load the wake word model."
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun drive() = withContext(Dispatchers.IO) {
        val phone = PhoneMicInput(applicationContext)
        KeywordDetector(applicationContext).use { detector ->
            Log.d(TAG, "Wake detector ready, named=${AppGraph.settings.namedWake.value}")
            Trace.WAKE_READY("named" to AppGraph.settings.namedWake.value)
            val pcm = ByteArray(640)
            while (isActive) {
                withContext(Dispatchers.Main) { AppGraph.engine.awaitIdle() }
                detector.reset()
                // Close the idle recorder before giving the conversation exclusive use of either mic.
                var phrase: WakePhrase? = null
                var request = taps.tryReceive().getOrNull()
                if (request == null) phone.open().use { stream ->
                    Trace.WAKE_LISTENING("named" to AppGraph.settings.namedWake.value)
                    var frames = 0
                    var silent = 0
                    while (isActive) {
                        if (AppGraph.engine.state.value.active) break
                        request = taps.tryReceive().getOrNull()
                        if (request != null) break
                        val n = stream.read(pcm)
                        check(n > 0)
                        // Aggregate only. A muted recorder can keep delivering all-zero frames.
                        if (pcm[0] == 0.toByte() && pcm[1] == 0.toByte() && (0 until n).all { pcm[it] == 0.toByte() }) silent++
                        if (++frames == 1500) {
                            Trace.WAKE_HEARTBEAT("frames" to frames, "silent" to silent,
                                "named" to AppGraph.settings.namedWake.value)
                            frames = 0
                            silent = 0
                        }
                        phrase = detector.accept(pcm, n, AppGraph.settings.namedWake.value)
                        if (phrase != null) break
                    }
                }
                withContext(Dispatchers.Main) {
                    Trace.WAKE_PAUSED("tap" to (request != null), "phrase" to phrase)
                    if (phrase != null) Log.d(TAG, "Wake phrase accepted, named=${phrase.provider != null}")
                    if (request != null || phrase != null) {
                        AppGraph.startTurn(request ?: phone, wake = request == null, override = phrase?.provider)
                    }
                    AppGraph.engine.awaitIdle()
                }
                delay(350) // keep the assistant's own last syllable out of the next detection window
            }
        }
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            AppGraph.settings.pauseAutoDrive()
            Trace.DRIVE_STOP("destroyed" to true)
            Log.d(TAG, "Drive mode stopped")
            enabled.value = false
            scope.cancel()
            AppGraph.engine.stop()
            taps.close()
            lock?.let { if (it.isHeld) it.release() }
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Talk2AI"
        private const val CHANNEL = "drive"
        private const val STOP = "app.talk2ai.stopDrive"
        private const val MAX_DRIVE_MS = 8 * 60 * 60 * 1000L
        private val enabled = MutableStateFlow(false)
        val active = enabled.asStateFlow()
        val error = MutableStateFlow<String?>(null)
        private var instance: DriveService? = null

        /** Called on main. A tap and a keyword must never start competing audio recorders. */
        fun request(input: AudioInput): Boolean {
            val service = instance ?: return false
            val accepted = !AppGraph.engine.state.value.active && service.taps.trySend(input).isSuccess
            Trace.DRIVE_TAP("queued" to accepted)
            return true
        }
    }
}
