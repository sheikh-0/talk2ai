package app.talk2ai.actions

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.session.MediaController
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
            Log.d(TAG, "Music: opened in YouTube Music")
            null
        }
    }

    private fun playIn(controller: MediaController, link: String): String? {
        controller.transportControls.playFromUri(link.toUri(), Bundle())
        Log.d(TAG, "Music: playing through YouTube Music's session")
        return null
    }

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
        const val MSG_NO_ACCESS = "To play music, allow notification access in the Talk2AI phone app"
        const val MSG_NOT_INSTALLED = "YouTube Music isn't installed"
        const val MSG_NOT_RUNNING = "Start YouTube Music once, then ask me again"
        private const val TAG = "Talk2AI"
        private const val WAKE_TIMEOUT_MS = 6_000L
        private const val POLL_MS = 250L
    }
}
