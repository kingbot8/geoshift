package app.geoshift.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Everything the hooks need, written by the app to the framework's remote preferences and read in
 * system_server, the phone process and the Bluetooth process. Times are SystemClock.elapsedRealtime()
 * milliseconds, which every process on the device shares.
 */
@Serializable
data class SimConfig(
    /**
     * When the device booted (wall clock − elapsedRealtime, ms) as the app saw it. A config from an
     * earlier boot is ignored: after a reboot this moves by at least the whole previous uptime.
     */
    val bootAt: Long = 0,
    /** Android Settings.Global.BOOT_COUNT when written; exact across NTP / manual clock adjustments. */
    val bootCount: Int = -1,
    /** elapsedRealtime when written; a joystick step sent after this overrides [position]. */
    val writtenAt: Long = 0,
    /** Location simulation is running (LSPosed backend). */
    val active: Boolean = false,
    val paused: Boolean = false,
    val position: LatLon = LatLon(39.9042, 116.4074),
    /** Point mode: current speed (joystick) and heading. */
    val speed: Double = 0.0,
    val bearing: Double = 0.0,
    /** Set while a route plays; the hooks play it themselves from this anchor. */
    val route: RouteAnchor? = null,
    /** Whether the current movement mode is on foot (walk/run) so GeoshiftMotion synthesizes steps. */
    val footMotion: Boolean = true,
    val noiseSeed: Long = 0,
    val accuracy: Double = 5.0,
    val altitude: Double = 0.0,
    val jitter: Boolean = false,
    /** How often (ms) the system pump reports a simulated fix. */
    val interval: Int = 1000,
    /** Hide the real Wi-Fi, cells and satellites from apps while location simulation runs. */
    val hideEnvironment: Boolean = true,
    /** Show the simulated sky even when location simulation is off. */
    val gnss: Boolean = false,
    val satellites: Int = 12,
    /** Optional captured GNSS scene/strength profile applied while simulating an environment. */
    val gnssProfile: GnssProfile? = null,
    /** Simulated Wi-Fi connection / primary AP; applies whenever set. */
    val wifi: WifiSpec? = null,
    /** Simulated nearby Wi-Fi scan list (e.g. from an environment record or scan); falls back to [wifi] when empty. */
    val wifiScan: List<WifiSpec> = emptyList(),
    /** Simulated cells (registered serving cell first, plus neighbor cells); applies whenever non-empty. */
    val cells: List<CellSpec> = emptyList(),
    /** Only the apps in [packages] see the simulation; otherwise every app does. */
    val selectedOnly: Boolean = false,
    val packages: List<String> = emptyList(),
    /** Manual location bearing in degrees clockwise from north, including while stationary. */
    val fixedBearing: Int? = null,
    /** Auto-estimate altitude from position + per-session random offset; false uses manual [altitude]. */
    val autoAltitude: Boolean = false,
    /** Online-queried ground MSL altitude (metres) near [resolvedElevationPoint], if available. */
    val resolvedElevation: Double? = null,
    val resolvedElevationPoint: LatLon? = null,
    /** Online-sampled ground MSL altitudes (metres) uniformly spaced along the active route. */
    val routeElevations: List<Int> = emptyList(),
) {
    val locationOn get() = active
    val environmentHidden get() = active && hideEnvironment
    val gnssOn get() = gnss || gnssProfile != null || environmentHidden
    val cellsOn get() = cells.isNotEmpty() || environmentHidden
    val wifiOn get() = wifi != null || wifiScan.isNotEmpty() || environmentHidden

    fun encode(): String = JSON.encodeToString(serializer(), this)

    /**
     * Whether this config was written during the current boot. Prefers exact Android BOOT_COUNT
     * when available on both sides (immune to NTP / clock jumps), falling back to [bootAt] ±[BOOT_TOLERANCE_MS].
     */
    fun sameBoot(currentBootAt: Long, currentBootCount: Int = -1): Boolean {
        if (bootCount > 0 && currentBootCount > 0) return bootCount == currentBootCount
        return bootAt > 0 && kotlin.math.abs(bootAt - currentBootAt) < BOOT_TOLERANCE_MS
    }

    companion object {
        const val BOOT_TOLERANCE_MS = 60_000L
        /** Boot moment on this device right now. */
        fun bootMoment(wallMs: Long, elapsedMs: Long) = wallMs - elapsedMs
        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun decode(text: String): SimConfig = JSON.decodeFromString(serializer(), text)
        val OFF = SimConfig()
    }
}

enum class Repeat { ONCE, LOOP, BOUNCE }

/**
 * Route playback anchor: at [at] (elapsedRealtime ms) the route had played [distance] metres
 * (unrolled for loops), moving at base [speed] m/s. The points travel separately (see [routeId]).
 */
@Serializable
data class RouteAnchor(
    val routeId: String,
    val distance: Double = 0.0,
    val at: Long = 0,
    val speed: Double = 0.0,
    val repeat: Repeat = Repeat.ONCE,
    /**
     * Traffic: intersections slow down at random and some stop for a red light. The seed picks which;
     * null = off. App and hooks derive the same lights from it.
     */
    val traffic: Long? = null,
    /** Content fingerprint from [RoutePlan.idOf] so edited routes reload on system_server even with the same [routeId]. */
    val contentHash: String = "",
)

@Serializable
data class WifiSpec(
    val ssid: String,
    val bssid: String,
    val rssi: Int = -48,
    val frequency: Int = 2437,
) {
    val safeRssi get() = rssi.coerceIn(-127, 0)
    val safeFrequency get() = if (frequency in 2400..7125) frequency else 2437
}

@Serializable
enum class GnssScene(val label: String) {
    INDOOR("室内弱信号"),
    SEMI_INDOOR("半室内 / 遮挡"),
    OUTDOOR("室外开阔"),
}

/**
 * Environment-level GNSS reception profile: records indoor vs outdoor satellite count and CN0
 * characteristics without freezing real satellite orbital geometry.
 */
@Serializable
data class GnssProfile(
    val scene: GnssScene = GnssScene.OUTDOOR,
    val visibleSatellites: Int = 12,
    val usedSatellites: Int = 9,
    val meanCn0: Double = 32.0,
    val maxCn0: Double = 40.0,
) {
    companion object {
        private fun round1(x: Double): Double = kotlin.math.round(x * 10.0) / 10.0

        fun fromObservation(visible: Int, used: Int, meanCn0: Double, maxCn0: Double): GnssProfile {
            val v = visible.coerceIn(0, 64)
            val u = used.coerceIn(0, v)
            val mean = if (meanCn0.isFinite()) meanCn0.coerceIn(0.0, 60.0) else 0.0
            val peak = if (maxCn0.isFinite()) maxCn0.coerceIn(mean, 60.0) else mean
            val scene = when {
                u >= 10 || (v >= 14 && mean >= 28.0) || (mean >= 31.0 && v >= 8) -> GnssScene.OUTDOOR
                v <= 6 || mean < 22.0 || (u <= 3 && mean < 25.0) -> GnssScene.INDOOR
                else -> GnssScene.SEMI_INDOOR
            }
            return GnssProfile(
                scene = scene,
                visibleSatellites = v,
                usedSatellites = u,
                meanCn0 = round1(mean),
                maxCn0 = round1(peak),
            )
        }
    }
}

enum class CellType { LTE, GSM, NR, WCDMA, CDMA }

@Serializable
data class CellSpec(
    val type: CellType = CellType.LTE,
    val mcc: String = "",
    val mnc: String = "",
    val cid: Long = -1L,
    /** TAC for LTE/NR, LAC for GSM/WCDMA, NID for CDMA; -1 means unavailable (neighbor cell). */
    val area: Int = -1,
    /** PCI for LTE/NR, PSC for WCDMA, SID for CDMA; -1 means unavailable. */
    val pci: Int = 0,
    /** EARFCN for LTE, ARFCN for GSM, NR-ARFCN for NR, UARFCN for WCDMA; -1 means unavailable. */
    val channel: Int = 0,
    val dbm: Int = -85,
    val registered: Boolean = true,
)
