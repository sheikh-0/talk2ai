package app.talk2ai.actions

import app.talk2ai.diagnostics.Event as Trace
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.net.toUri
import androidx.car.app.CarContext
import androidx.car.app.HostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/** CarContext requires plus-separated words. Preserve literal + signs and non-Latin text. */
internal fun carDestination(destination: String) = "geo:0,0?q=" + URLEncoder.encode(destination.trim(), "UTF-8")

internal fun phoneDestination(destination: String): String {
    val query = URLEncoder.encode(destination.trim(), "UTF-8").replace("+", "%20")
    return "google.navigation:q=$query&mode=d"
}

internal fun wazeDestination(destination: String): String =
    "https://waze.com/ul?q=" + URLEncoder.encode(destination.trim(), "UTF-8").replace("+", "%20") + "&navigate=yes"

/**
 * Starts turn-by-turn navigation: on the car screen through the host (it opens the driver's
 * navigation app, Waze or Google Maps), else on the phone.
 */
class Navigator(
    private val context: Context,
    private val phoneVisible: () -> Boolean,
    private val car: () -> CarContext?,
) {
    private fun phoneIntent(destination: String, waze: Boolean): Intent {
        if (waze) return Intent(Intent.ACTION_VIEW, wazeDestination(destination).toUri())
            .setPackage("com.waze").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val route = Intent(Intent.ACTION_VIEW, phoneDestination(destination).toUri())
        val pm = context.packageManager
        val flags = PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
        val targets = pm.queryIntentActivities(route, flags).map { it.activityInfo.packageName }
        if (targets.isEmpty()) throw ActivityNotFoundException()
        // The resolver screen can also be returned as the "default". Only pin a real handler.
        fun preferred(intent: Intent) = pm.resolveActivity(intent, flags)?.activityInfo?.packageName
            ?.takeIf { it in targets }
        val target = preferred(route) ?: preferred(Intent(Intent.ACTION_VIEW, carDestination(destination).toUri()))
        return route.setPackage(target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Returns null when the request was sent, else why not, to be read out. */
    suspend fun navigate(
        destination: String, waze: Boolean = false, beforeCarWaze: suspend () -> Unit = {},
    ): String? = withContext(Dispatchers.Main) {
        val carContext = car()
        Trace.NAV_REQUEST("waze" to waze, "car" to (carContext != null), "phoneVisible" to phoneVisible())
        if (carContext == null) Log.d(TAG, "Navigation: no car session")
        if (carContext != null && waze) {
            beforeCarWaze()
            currentCoroutineContext().ensureActive()
            if (car() !== carContext) {
                Trace.NAV_BLOCKED("disconnected" to true)
                return@withContext "Android Auto disconnected. Reconnect and ask again."
            }
        }
        try {
            if (carContext != null) {
                carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, carDestination(destination).toUri()))
            } else {
                // Android may silently drop a background activity launch, even from a drive service.
                if (!phoneVisible() || context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                    Trace.NAV_BLOCKED("visible" to phoneVisible())
                    return@withContext "Open Talk2AI on Android Auto or on your phone when parked, then ask again."
                }
                context.startActivity(phoneIntent(destination, waze))
            }
            Trace.NAV_SENT("car" to (carContext != null))
            Log.d(TAG, "Navigation request sent (${if (carContext != null) "car" else "phone"})")
            null
        } catch (e: HostException) {
            Trace.NAV_ERROR("error" to e)
            Log.w(TAG, "Navigation refused by the car")
            if (carContext != null) CAR_FAILED else MSG_FAILED
        } catch (e: IllegalArgumentException) {
            Trace.NAV_ERROR("error" to e)
            Log.w(TAG, "Navigation intent rejected")
            if (carContext != null) CAR_FAILED else MSG_FAILED
        } catch (e: SecurityException) {
            Trace.NAV_ERROR("error" to e)
            Log.w(TAG, "Navigation refused")
            if (carContext != null) CAR_FAILED else MSG_FAILED
        } catch (e: ActivityNotFoundException) {
            Trace.NAV_ERROR("error" to e)
            Log.w(TAG, "No navigation app")
            when {
                carContext != null -> CAR_FAILED
                waze -> "Waze is unavailable on your phone"
                else -> "There's no navigation app on the phone"
            }
        }
    }

    private companion object {
        const val TAG = "Talk2AI"
        const val CAR_FAILED = "Android Auto couldn't open navigation. Open your map app in Android Auto and try again."
        const val MSG_FAILED = "Couldn't start navigation"
    }
}
