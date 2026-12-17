package app.talk2ai.wake

import app.talk2ai.diagnostics.Event as Trace
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.awaitCancellation

/** Called only while the phone activity is resumed. Cancelling the scope unregisters GPS immediately. */
internal class DriveMonitor(private val context: Context) {
    fun precise() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    suspend fun watch(status: (String?) -> Unit, start: () -> Unit) {
        val manager = context.getSystemService(LocationManager::class.java)
        Trace.GPS_WATCH("precise" to precise(), "available" to manager.hasProvider(LocationManager.GPS_PROVIDER))
        if (!precise()) return status("Allow precise location for GPS auto-start.")
        if (!manager.hasProvider(LocationManager.GPS_PROVIDER)) return status("GPS is unavailable on this phone.")
        val speed = DrivingSpeed()
        var registered = false
        var triggered = false
        val listener = LocationListener { fix ->
            if (registered && !triggered && speed.sample(
                fix.elapsedRealtimeNanos / 1_000_000L, SystemClock.elapsedRealtime(),
                if (fix.hasSpeed()) fix.speed else Float.NaN,
                if (fix.hasSpeedAccuracy()) fix.speedAccuracyMetersPerSecond else Float.NaN,
            )) {
                Trace.GPS_TRIGGER()
                triggered = true
                start()
            }
        }
        try {
            if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                Trace.GPS_UNAVAILABLE()
                status("Turn on GPS to detect speed.")
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED) return
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, context.mainExecutor, listener)
            registered = true
            awaitCancellation()
        } catch (_: SecurityException) {
            status("Allow precise location for GPS auto-start.")
        } finally {
            Trace.GPS_STOP("registered" to registered, "triggered" to triggered)
            if (registered) {
                registered = false
                manager.removeUpdates(listener)
            }
        }
    }
}
