package app.talk2ai.actions

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import androidx.car.app.CarContext
import androidx.car.app.HostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/** CarContext requires plus-separated words. Preserve literal + signs and non-Latin text. */
internal fun carDestination(destination: String) = "geo:0,0?q=" + URLEncoder.encode(destination.trim(), "UTF-8")

/**
 * Starts turn-by-turn navigation: on the car screen through the host (it opens the driver's
 * navigation app, Waze or Google Maps), else on the phone.
 */
class Navigator(private val context: Context, private val car: () -> CarContext?) {

    /** Returns null when the request was sent, else why not, to be read out. */
    suspend fun navigate(destination: String): String? = withContext(Dispatchers.Main) {
        val carContext = car()
        if (carContext == null) Log.d(TAG, "Navigation: no car session, using the phone")
        try {
            if (carContext != null) {
                carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, carDestination(destination).toUri()))
            } else {
                val uri = ("geo:0,0?q=" + android.net.Uri.encode(destination)).toUri()
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Log.d(TAG, "Navigation request sent (${if (carContext != null) "car" else "phone"})")
            null
        } catch (e: HostException) {
            Log.w(TAG, "Navigation refused by the car")
            MSG_FAILED
        } catch (_: IllegalArgumentException) {
            Log.w(TAG, "Navigation intent rejected")
            MSG_FAILED
        } catch (e: SecurityException) {
            Log.w(TAG, "Navigation refused")
            MSG_FAILED
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No navigation app")
            "There's no navigation app on the phone"
        }
    }

    private companion object {
        const val TAG = "Talk2AI"
        const val MSG_FAILED = "Couldn't start navigation"
    }
}
