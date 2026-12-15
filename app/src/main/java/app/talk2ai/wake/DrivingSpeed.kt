package app.talk2ai.wake

/** Three or more consecutive fresh GPS fixes spanning at least six seconds. No coordinates retained. */
internal class DrivingSpeed {
    private var first = -1L
    private var last = -1L
    private var count = 0

    fun sample(fixMs: Long, nowMs: Long, speedMps: Float, accuracyMps: Float): Boolean {
        if (nowMs - fixMs !in 0L..5_000L || fixMs <= last) return false
        if (last >= 0 && fixMs - last > 5_000) count = 0
        last = fixMs
        if (!speedMps.isFinite() || speedMps <= 10f / 3.6f || accuracyMps !in 0f..1.5f) {
            count = 0
            return false
        }
        if (count++ == 0) first = fixMs
        return count >= 3 && fixMs - first >= 6_000
    }
}
