package app.talk2ai.actions

import app.talk2ai.diagnostics.Event as Trace
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.media.session.MediaSessionManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Plays a YouTube Music link through YouTube Music's media session ("play from link"), without
 * opening any screen. Tested on a Pixel (Dec 2026): it takes links from other apps but refuses
 * "play from search", its media browser service refuses other apps, and a media button doesn't
 * wake it. The session is visible (with notification access) while YouTube Music is playing or
 * paused; otherwise the link is opened in YouTube Music, which Android allows only while Talk2AI
 * is on the phone's screen.
 */
class MusicPlayer(private val context: Context, private val listener: ComponentName) {

    /** Plays [link]; returns null when it started, else why not, to be read out. */
    suspend fun play(link: String): String? = withContext(Dispatchers.Main) {
        session()?.let { return@withContext playIn(it, link) }
        if (!hasAccess()) return@withContext MSG_NO_ACCESS
        wakeService()?.let { return@withContext playIn(it, link) }
        Trace.MUSIC_PLAYER("fallback" to true)
        Log.d(TAG, "Music: no YouTube Music session, opening the link")
        if (!hasAccess()) return@withContext MSG_NO_ACCESS
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, link.toUri())
                    .setPackage(YOUTUBE_MUSIC)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: ActivityNotFoundException) {
            Log.d(TAG, "Music: YouTube Music isn't installed")
            return@withContext MSG_NOT_INSTALLED
        }
        // If Android let it open, the link plays by itself; its session then shows up.
        val woken = withTimeoutOrNull(WAKE_TIMEOUT_MS) {
            var found = session()
            while (found == null) {
                delay(POLL_MS)
                found = session()
            }
            found
        }
        if (woken == null) {
            Log.d(TAG, "Music: YouTube Music didn't start")
            MSG_NOT_RUNNING
        } else {
            // Opening the link wakes YouTube Music but doesn't always play it: send it to the
            // new session too, as a second request would.
            Log.d(TAG, "Music: YouTube Music woke up")
            playIn(woken, link)
        }
    }

    /**
     * Wakes YouTube Music the way Android Auto does, by connecting to its media browser service,
     * which starts it and creates its session even when it turns the connection down. Needs no
     * screen, so Android allows it from the background. Returns the session once it shows up.
     */
    private suspend fun wakeService(): MediaController? {
        var connected = false
        val callback = object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                connected = true
            }
        }
        val connecting = MediaBrowser(context, ComponentName(YOUTUBE_MUSIC, BROWSER_SERVICE), callback, null)
        return try {
            connecting.connect()
            withTimeoutOrNull(SERVICE_WAKE_MS) {
                var found: MediaController? = null
                while (found == null) {
                    delay(POLL_MS)
                    found = session() ?: connecting.takeIf { connected }?.let { MediaController(context, it.sessionToken) }
                }
                found
            }.also { Log.d(TAG, "Music: waking YouTube Music's service ${if (it == null) "didn't help" else "worked"}") }
        } catch (e: IllegalStateException) {
            Log.d(TAG, "Music: YouTube Music's service can't be reached: ${e.javaClass.simpleName}")
            null
        } finally {
            connecting.disconnect()
        }
    }

    /** Sends [link] to the session and waits for it to play, asking once more if it doesn't. */
    private suspend fun playIn(controller: MediaController, link: String): String? {
        repeat(PLAY_ATTEMPTS) { attempt ->
            controller.transportControls.playFromUri(link.toUri(), Bundle())
            val playing = withTimeoutOrNull(PLAY_TIMEOUT_MS) {
                while (!isPlaying(controller)) delay(POLL_MS)
                true
            } ?: false
            Trace.MUSIC_PLAYER("attempt" to (attempt + 1), "playing" to playing)
            Log.d(TAG, "Music: attempt ${attempt + 1}, ${if (playing) "playing" else "state ${controller.playbackState?.state}"}")
            if (playing) return null
        }
        return MSG_NOT_PLAYING
    }

    private fun isPlaying(controller: MediaController): Boolean =
        controller.playbackState?.state in setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING)

    private fun hasAccess(): Boolean = try {
        context.getSystemService(MediaSessionManager::class.java).getActiveSessions(listener)
        true
    } catch (_: SecurityException) {
        false
    }

    /** YouTube Music's media session, if notification access is granted and it has one. */
    private fun session(): MediaController? = try {
        context.getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(listener)
            .firstOrNull { it.packageName == YOUTUBE_MUSIC }
    } catch (_: SecurityException) {
        null
    }

    companion object {
        const val YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"
        private const val BROWSER_SERVICE = "com.google.android.apps.youtube.music.mediabrowser.MusicBrowserService"
        const val MSG_NO_ACCESS = "To play music, allow notification access in the Talk2AI phone app"
        const val MSG_NOT_INSTALLED = "YouTube Music isn't installed"
        const val MSG_NOT_RUNNING = "Start YouTube Music once, then ask me again"
        const val MSG_NOT_PLAYING = "YouTube Music didn't start playing. Ask me again"
        private const val TAG = "Talk2AI"
        private const val WAKE_TIMEOUT_MS = 6_000L
        private const val POLL_MS = 250L
        private const val SERVICE_WAKE_MS = 3_000L
        private const val PLAY_ATTEMPTS = 2
        private const val PLAY_TIMEOUT_MS = 4_000L
    }
}
