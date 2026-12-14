package app.talk2ai.actions

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.car.app.CarContext
import androidx.car.app.HostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Starts turn-by-turn navigation: on the car screen through the host (it opens the driver's
 * navigation app, Waze or Google Maps), else on the phone.
 */
class Navigator(private val context: Context, private val car: () -> CarContext?) {

    /** Returns null when navigation started, else why not, to be read out. */
    suspend fun navigate(destination: String): String? = withContext(Dispatchers.Main) {
        val uri = ("geo:0,0?q=" + Uri.encode(destination)).toUri()
        val carContext = car()
        if (carContext == null) Log.d(TAG, "Navigation: no car session, using the phone")
        try {
            if (carContext != null) {
                carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, uri))
            } else {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Log.d(TAG, "Navigation started (${if (carContext != null) "car" else "phone"})")
            null
        } catch (e: HostException) {
            Log.w(TAG, "Navigation refused by the car", e)
            MSG_FAILED
        } catch (e: SecurityException) {
            Log.w(TAG, "Navigation refused", e)
            MSG_FAILED
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No navigation app", e)
            "There's no navigation app on the phone"
        }
    }

    private companion object {
        const val TAG = "Talk2AI"
        const val MSG_FAILED = "Couldn't start navigation"
    }
}
