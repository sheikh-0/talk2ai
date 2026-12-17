package app.talk2ai.place

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Where the phone is, as words for the assistant's prompt: the street address Android's geocoder
 * gives, with the coordinates. A recent fix is reused, so asking costs no wait while driving.
 */
class PhoneLocation(private val context: Application) {
    private var cached: Pair<Location, String>? = null

    /** The place, or null without permission or a fix. */
    suspend fun describe(): String? {
        if (!allowed()) return null
        val location = current() ?: return null
        cached?.let { (at, text) -> if (at.distanceTo(location) < REUSE_METERS) return text }
        val address = withTimeoutOrNull(GEOCODE_TIMEOUT_MS) { address(location) }
        val text = PlaceText.of(address?.getAddressLine(0), location.latitude, location.longitude)
        cached = location to text
        return text
    }

    fun allowed(): Boolean = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    @Suppress("MissingPermission") // checked by allowed()
    private suspend fun current(): Location? {
        val manager = context.getSystemService(LocationManager::class.java)
        val recent = PROVIDERS.filter(manager::isProviderEnabled)
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos }
        if (recent != null && usable(recent)) return recent
        val provider = PROVIDERS.firstOrNull(manager::isProviderEnabled) ?: return null
        val fresh = withTimeoutOrNull(FIX_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val cancel = android.os.CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                manager.getCurrentLocation(provider, cancel, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
            }
        }
        return fresh?.takeIf(::usable) ?: null.also { Log.d(TAG, "Location: no fresh fix") }
    }

    private suspend fun address(location: Location): Address? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext null
        suspendCancellableCoroutine { cont ->
            Geocoder(context, Locale.getDefault()).getFromLocation(
                location.latitude,
                location.longitude,
                1,
                object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) = cont.resume(addresses.firstOrNull())
                    override fun onError(errorMessage: String?) = cont.resume(null)
                },
            )
        }
    }

    private fun usable(location: Location) = ageMs(location) in 0 until FRESH_MS && location.hasAccuracy() && location.accuracy <= 250f

    private fun ageMs(location: Location) =
        (android.os.SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / NANOS_PER_MS

    private companion object {
        const val TAG = "Talk2AI"
        val PROVIDERS = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        const val FRESH_MS = 60_000L
        const val FIX_TIMEOUT_MS = 3_000L
        const val GEOCODE_TIMEOUT_MS = 2_000L
        const val REUSE_METERS = 150f
        const val NANOS_PER_MS = 1_000_000L
    }
}
