package app.geoshift.data

import app.geoshift.core.Geo
import app.geoshift.core.LatLon
import java.util.Locale

const val AUTO_CAPTURE_FOLDER = "自动采集"

/** Returns true when a real location fix satisfies both the time interval and distance thresholds for auto-capture. */
fun shouldAutoCapture(
    nowMs: Long,
    lastCaptureAtMs: Long,
    lastCapturePos: LatLon?,
    currentPos: LatLon,
    intervalSec: Int,
    minDistanceMeters: Int,
): Boolean {
    if (!currentPos.valid) return false
    if (lastCapturePos == null || lastCaptureAtMs <= 0L) return true
    val elapsedOk = (nowMs - lastCaptureAtMs) >= intervalSec.coerceIn(15, 3600) * 1000L
    val distOk = Geo.distance(lastCapturePos, currentPos) >= minDistanceMeters.coerceIn(10, 5000).toDouble()
    return elapsedOk && distOk
}

/**
 * Selects oldest `autoCaptured` record IDs to prune before saving 1 new auto-captured environment
 * so both [maxAutoRecords] and [totalLimit] are respected without ever deleting manual records.
 */
fun selectPrunedAutoCaptureIds(
    records: List<EnvironmentRecord>,
    maxAutoRecords: Int,
    totalLimit: Int = Validate.MAX_RECORDS,
): Set<String> {
    val auto = records.filter { it.autoCaptured }.sortedBy { it.createdAt }
    if (auto.isEmpty()) return emptySet()
    val cap = maxAutoRecords.coerceAtLeast(1)
    val dropForAutoCap = (auto.size - cap + 1).coerceAtLeast(0)
    val dropForTotalCap = (records.size - totalLimit + 1).coerceAtLeast(0)
    val dropCount = maxOf(dropForAutoCap, dropForTotalCap).coerceAtMost(auto.size)
    if (dropCount <= 0) return emptySet()
    return auto.take(dropCount).mapTo(LinkedHashSet()) { it.id }
}

/** Formats storage sizes concisely for data management UI. */
fun formatStorageSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.ROOT, "%.1f KB", safe / 1024.0)
        else -> String.format(Locale.ROOT, "%.2f MB", safe / (1024.0 * 1024.0))
    }
}
