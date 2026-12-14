package app.talk2ai.place

import java.util.Locale

/** How a position is described to the assistant. Pure, so it is tested on the JVM. */
object PlaceText {
    fun of(address: String?, latitude: Double, longitude: Double): String {
        val coordinates = String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
        return address?.trim()?.takeIf(String::isNotEmpty)?.let { "$it (coordinates $coordinates)" } ?: "coordinates $coordinates"
    }
}
