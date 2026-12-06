package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.Geo
import app.geoshift.core.GnssProfile
import app.geoshift.core.LatLon
import app.geoshift.core.Repeat
import app.geoshift.core.RouteAnchor
import app.geoshift.core.RoutePlan
import app.geoshift.core.WifiSpec
import app.geoshift.map.MapSource
import kotlinx.serialization.Serializable
import java.util.Locale

/** User-facing message for a rejected operation. */
class UserError(message: String) : Exception(message)

fun fail(message: String): Nothing = throw UserError(message)

/** How simulated locations reach apps. */
enum class Backend(val label: String) {
    /** Android test providers ("模拟位置信息应用"); no root or Xposed. */
    MOCK("系统模拟位置"),
    /** System-wide hooks through an Xposed framework (libxposed API 101+). */
    XPOSED("Xposed 系统模块"),
}

enum class SpeedMode(val label: String, val metresPerSecond: Double) {
    WALK("步行", 1.4), RUN("跑步", 3.0), BIKE("骑行", 6.0), DRIVE("驾车", 13.9), FLY("飞行", 50.0)
}

/** How a route section between two tapped points is drawn. [road]: snapped to real roads. */
enum class RoadProfile(val label: String, val road: Boolean, val osrm: String) {
    /** Pure hand-picked path: the tapped points joined by straight lines, no road service. */
    STRAIGHT("手选", false, ""),
    FOOT("步行", true, "foot"),
    RUN("跑步", true, "foot"),
    BIKE("骑行", true, "bike"),
    CAR("驾车", true, "car"),
    /** Straight lines between the tapped points, played at flying speed. */
    FLY("飞行", false, "");

    /** Playback speed that suits a route drawn this way. */
    val speed: SpeedMode? get() = when (this) {
        FOOT -> SpeedMode.WALK; RUN -> SpeedMode.RUN; BIKE -> SpeedMode.BIKE; CAR -> SpeedMode.DRIVE; FLY -> SpeedMode.FLY; STRAIGHT -> null
    }
}

enum class ThemeMode(val label: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }

@Serializable
data class Settings(
    val backend: Backend = Backend.MOCK,
    val privacyAccepted: Boolean = false,
    /** Reporting interval, ms. */
    val interval: Int = 1000,
    val speedMode: SpeedMode = SpeedMode.WALK,
    val speedMultiplier: Double = 1.0,
    /** User-set ground speed in km/h; 0 = use [speedMode] × [speedMultiplier]. */
    val customSpeedKmh: Double = 0.0,
    /** Routes: intersections slow down at random and some stop for a red light. */
    val trafficLights: Boolean = true,
    val accuracy: Double = 5.0,
    val autoAltitude: Boolean = true,
    val altitude: Double = 0.0,
    val jitter: Boolean = false,
    /** Test providers: keep reporting while standing still (some apps stop listening otherwise). */
    val keepReporting: Boolean = true,
    /** Test providers: report each fix twice (helps apps that drop the first one). */
    val doubleReport: Boolean = false,
    /** Xposed: hide the real Wi-Fi, cells, satellites and BLE beacons while simulating. */
    val hideEnvironment: Boolean = true,
    val gnss: Boolean = false,
    val satellites: Int = 12,
    /** Xposed: only these apps see the simulation. */
    val onlySelected: Boolean = false,
    val packages: List<String> = emptyList(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val haptics: Boolean = true,
    val mapSource: MapSource = MapSource.AMAP,
    val mapTipDismissed: Boolean = false,
    val roadProfile: RoadProfile = RoadProfile.STRAIGHT,
    val searchHistory: List<String> = emptyList(),
    val fixedBearing: Int? = null,
    val tabBarGlass: Boolean = true,
    val lowPerformanceMode: Boolean = false,
    /** Floating joystick engages direction lock after holding one heading for [joystickLockSeconds]. */
    val joystickAutoLock: Boolean = true,
    val joystickLockSeconds: Int = 3,
    /** Background automatic environment recording thresholds & quota. */
    val autoCaptureIntervalSec: Int = 60,
    val autoCaptureDistanceMeters: Int = 100,
    val autoCaptureMaxRecords: Int = 200,
    /** Render saved / auto-captured environment markers on the map canvas. */
    val showEnvironmentMarkers: Boolean = true,
) {
    val xposed get() = backend == Backend.XPOSED
    val tabBarGlassEnabled get() = tabBarGlass && !lowPerformanceMode
    val hapticsEnabled get() = haptics && !lowPerformanceMode
    /** Ground speed: the custom speed when set, otherwise the movement mode and multiplier, m/s. */
    val speed get() = if (customSpeedKmh > 0) customSpeedKmh / 3.6 else speedMode.metresPerSecond * speedMultiplier.coerceIn(0.01, 1000.0)
    val customSpeed get() = customSpeedKmh > 0
    /** Short label for the current speed: the mode, or "32 km/h" when custom. */
    val speedLabel get() = if (customSpeed) "${formatKmh(customSpeedKmh)} km/h" else speedMode.label
}

enum class SimMode { POINT, ROUTE }

/** The simulation as it stands. Nothing keeps running across an app process restart. */
@Serializable
data class Runtime(
    val enabled: Boolean = false,
    val paused: Boolean = false,
    val mode: SimMode = SimMode.POINT,
    val position: LatLon = LatLon(39.9042, 116.4074),
    /** Whether a virtual point is currently pinned on the map (false after clearing the simulated point). */
    val positionSet: Boolean = true,
    val bearing: Double = 0.0,
    val speed: Double = 0.0,
    val routeId: String = "",
    val routeName: String = "",
    val repeat: Repeat = Repeat.ONCE,
    /** Set while a route plays (see RoutePlan). */
    val anchor: RouteAnchor? = null,
    val progress: Double = 0.0,
    val routeIndex: Int = 0,
    val joystick: Boolean = false,
    val error: String = "",
    val wifiEnabled: Boolean = false,
    val wifi: WifiSpec? = null,
    val wifiScan: List<WifiSpec> = emptyList(),
    val wifiPresetId: String = "",
    val cellEnabled: Boolean = false,
    val cells: List<CellSpec> = emptyList(),
    val cellPresetId: String = "",
    val environmentName: String = "",
    val gnssProfile: GnssProfile? = null,
    val noiseSeed: Long = 0,
    val autoElevation: Double? = null,
    val autoElevationPoint: LatLon? = null,
    val routeElevations: List<Int> = emptyList(),
    val routeElevationHash: String = "",
    val autoCapture: Boolean = false,
    val autoCaptureCount: Int = 0,
    val autoCaptureLastAt: Long = 0L,
) {
    val routeMode get() = mode == SimMode.ROUTE
    /** Played to the end and holding there; "continue" then starts again. */
    val routeFinished get() = routeMode && paused && repeat == Repeat.ONCE && progress >= 0.999
}

// ---- Records ------------------------------------------------------------------------------------

interface Record {
    val id: String
    val name: String
    val createdAt: Long
}

@Serializable
data class SavedPlace(
    override val id: String,
    override val name: String,
    val position: LatLon,
    val address: String = "",
    override val createdAt: Long = System.currentTimeMillis(),
) : Record

@Serializable
data class SavedRoute(
    override val id: String,
    override val name: String,
    /** What playback follows. */
    val points: List<LatLon>,
    /** The tapped points of a road route. */
    val waypoints: List<LatLon> = emptyList(),
    val profile: RoadProfile = RoadProfile.STRAIGHT,
    override val createdAt: Long = System.currentTimeMillis(),
) : Record {
    val length by lazy { Geo.routeLength(points) }
    val waypointCount get() = if (profile.road && waypoints.isNotEmpty()) waypoints.size else points.size
}

@Serializable
data class WifiPreset(
    override val id: String,
    override val name: String,
    val ssid: String,
    val bssid: String,
    override val createdAt: Long = System.currentTimeMillis(),
) : Record {
    val spec get() = WifiSpec(ssid, bssid.lowercase())
}

@Serializable
data class CellPreset(
    override val id: String,
    override val name: String,
    val cell: CellSpec,
    override val createdAt: Long = System.currentTimeMillis(),
) : Record

/** One access point from a real scan. */
@Serializable
data class ScannedWifi(val ssid: String, val bssid: String, val rssi: Int, val frequency: Int)

/** One cell from a real scan, preserving both serving cells and partial neighbor cells. */
@Serializable
data class ScannedCell(
    val type: String,
    val mcc: String = "",
    val mnc: String = "",
    val cid: Long? = null,
    val area: Int? = null,
    val pci: Int? = null,
    val channel: Int? = null,
    val dbm: Int = -85,
    val registered: Boolean = false,
) {
    /**
     * Converts a scanned serving or neighbor cell to [CellSpec] (unavailable fields become "" / -1,
     * and out-of-range signal strengths fall back to -85 dBm).
     */
    fun toSpec(): CellSpec? {
        val t = when (type.uppercase(Locale.ROOT)) {
            "LTE" -> CellType.LTE
            "GSM" -> CellType.GSM
            "NR" -> CellType.NR
            "WCDMA" -> CellType.WCDMA
            "CDMA" -> CellType.CDMA
            else -> return null
        }
        val cleanMcc = mcc.trim()
        val cleanMnc = mnc.trim()
        val hasPlmn = t != CellType.CDMA && Validate.isValidMcc(cleanMcc) && Validate.isValidMnc(cleanMnc)
        val safeCid = cid?.takeIf { it in 0..Validate.maxCid(t) } ?: -1L
        val safeArea = area?.takeIf { it in 0..Validate.maxArea(t) } ?: -1
        val safePci = if (t == CellType.GSM) -1 else (pci?.takeIf { it in 0..Validate.maxPci(t) } ?: -1)
        val safeChannel = channel?.takeIf { it in 0..Validate.maxChannel(t) } ?: -1
        val safeDbm = dbm.takeIf { it in Validate.dbmRange(t) } ?: -85
        val spec = CellSpec(
            type = t,
            mcc = if (hasPlmn) cleanMcc else "",
            mnc = if (hasPlmn) cleanMnc else "",
            cid = safeCid,
            area = safeArea,
            pci = safePci,
            channel = safeChannel,
            dbm = safeDbm,
            registered = registered,
        )
        return spec.takeIf { Validate.cellSimOk(it) }
    }
}

private data class CellIdentityKey(
    val type: CellType,
    val mcc: String,
    val mnc: String,
    val cid: Long,
    val area: Int,
    val pci: Int,
    val channel: Int,
)

/**
 * Converts all scanned cells (serving + neighbors) into a conflict-free ordered simulation list:
 * deduplicates identical physical cells across SIM subscriptions and collapses multiple serving
 * cells down to one primary serving cell (plus an optional same-PLMN 5G NSA companion).
 */
internal fun buildSimCells(scanned: List<ScannedCell>, sdkInt: Int): List<CellSpec> {
    val ordered = scanned.mapNotNull { it.toSpec() }
        .filter { it.type != CellType.NR || sdkInt >= 29 }
        .sortedWith(
            compareByDescending<CellSpec> { it.registered }
                .thenByDescending { it.cid >= 0 }
                .thenByDescending { it.dbm },
        )
        .distinctBy { CellIdentityKey(it.type, it.mcc, it.mnc, it.cid, it.area, it.pci, it.channel) }
        .take(Validate.MAX_CELLS)
    if (ordered.isEmpty()) return ordered
    val primary = ordered.firstOrNull { it.registered } ?: return ordered
    var nsaCompanionUsed = false
    val allowNsaPair = primary.type == CellType.LTE || primary.type == CellType.NR
    val expectedCompanion = if (primary.type == CellType.LTE) CellType.NR else CellType.LTE
    return ordered.map { spec ->
        when {
            spec === primary -> spec
            !spec.registered -> spec
            allowNsaPair && !nsaCompanionUsed && spec.type == expectedCompanion &&
                primary.mcc.isNotEmpty() && primary.mnc.isNotEmpty() &&
                spec.mcc == primary.mcc && spec.mnc == primary.mnc -> {
                nsaCompanionUsed = true
                spec
            }
            else -> spec.copy(registered = false)
        }
    }
}

/** Converts all scanned Wi-Fi access points (including hidden SSIDs) into a deduplicated scan list. */
internal fun buildSimWifiScan(scanned: List<ScannedWifi>): List<WifiSpec> =
    scanned.mapNotNull { Validate.wifiScanSpec(it.ssid, it.bssid, it.rssi, it.frequency) }
        .sortedByDescending { it.rssi }
        .distinctBy { it.bssid }
        .take(Validate.MAX_WIFI)

/** Picks the primary connected Wi-Fi candidate, preferring the strongest visible-SSID AP. */
internal fun primaryWifi(scan: List<WifiSpec>): WifiSpec? =
    scan.firstOrNull { it.ssid.isNotBlank() } ?: scan.firstOrNull()

/** Clears location simulation along with Wi-Fi and cell simulation toggles while keeping configured presets. */
internal fun stopRuntime(r: Runtime): Runtime =
    r.copy(enabled = false, paused = false, speed = 0.0, anchor = null, wifiEnabled = false, cellEnabled = false, gnssProfile = null)

/**
 * Applies one joystick movement step. When an active route is running, pauses the route instead of
 * cancelling it so the user keeps route state and progress and can resume from the overlay.
 * Returns `(nextRuntime, pausedRouteNow)`.
 */
internal fun stepRuntimeWithJoystick(
    r: Runtime,
    metres: Double,
    heading: Double,
    speed: Double,
    nowMs: Long,
    plan: RoutePlan?,
): Pair<Runtime, Boolean> {
    if (metres <= 0.0) return r.copy(speed = 0.0) to false
    if (r.enabled && r.routeMode) {
        if (!r.paused) {
            val anchor = r.anchor
            val validPlan = if (anchor != null && plan != null && plan.id == anchor.routeId) plan else null
            val live = if (anchor != null && validPlan != null) validPlan.live(anchor, false, nowMs) else null
            val frozenAnchor = if (anchor != null && validPlan != null) {
                anchor.copy(distance = validPlan.distanceAt(anchor, false, nowMs), at = nowMs)
            } else {
                anchor
            }
            val base = live?.point ?: r.position
            return r.copy(
                position = Geo.move(base, metres, heading),
                positionSet = true,
                bearing = heading,
                speed = speed,
                paused = true,
                anchor = frozenAnchor,
                progress = live?.progress ?: r.progress,
                routeIndex = live?.index ?: r.routeIndex,
            ) to true
        }
        return r.copy(
            position = Geo.move(r.position, metres, heading),
            positionSet = true,
            bearing = heading,
            speed = speed,
            paused = true,
        ) to false
    }
    return r.copy(
        position = Geo.move(r.position, metres, heading),
        positionSet = true,
        bearing = heading,
        speed = speed,
    ) to false
}

/** Exits route playback while keeping point simulation active at the current coordinates. */
internal fun exitRouteModeRuntime(r: Runtime): Runtime = r.copy(
    mode = SimMode.POINT,
    routeId = "",
    routeName = "",
    anchor = null,
    paused = false,
    speed = 0.0,
    progress = 0.0,
    routeIndex = 0,
    routeElevations = emptyList(),
    routeElevationHash = "",
)

/** Atomically applies an environment's location, cells, Wi-Fi and GNSS reception profile and starts point simulation. */
internal fun applyEnvironmentRuntime(
    current: Runtime,
    env: EnvironmentRecord,
    cells: List<CellSpec>,
    wifi: WifiSpec?,
    wifiScan: List<WifiSpec>,
    noiseSeed: Long,
): Runtime = current.copy(
    enabled = true,
    paused = false,
    error = "",
    mode = SimMode.POINT,
    position = env.position,
    positionSet = true,
    anchor = null,
    speed = 0.0,
    progress = 0.0,
    routeIndex = 0,
    noiseSeed = noiseSeed,
    cells = cells,
    cellEnabled = cells.isNotEmpty(),
    cellPresetId = "",
    wifi = wifi,
    wifiScan = wifiScan,
    wifiEnabled = wifiScan.isNotEmpty(),
    wifiPresetId = "",
    environmentName = env.name,
    gnssProfile = env.gnss,
)

/** Formats a captured indoor/outdoor satellite reception profile for UI display. */
fun formatGnssSummary(g: GnssProfile): String = when {
    g.visibleSatellites <= 0 -> "${g.scene.label} · 0 颗可见"
    g.meanCn0 >= 1.0 -> "${g.scene.label} · ${g.visibleSatellites} 颗可见（用 ${g.usedSatellites}）· 均值 ${String.format(Locale.ROOT, "%.1f", g.meanCn0)} dB-Hz"
    else -> "${g.scene.label} · ${g.visibleSatellites} 颗可见（用 ${g.usedSatellites}）"
}

internal enum class ServiceReadiness { READY, READY_PENDING_FRAMEWORK }

/**
 * Validates whether the background service can host or follow an active simulation.
 * On cold restart with Xposed active in system_server, hookActive can become true before
 * XposedServiceHelper completes its asynchronous bind; tolerate a null framework binder there
 * so resuming the app does not kill an already-running location simulation.
 */
internal fun checkServiceReadiness(settings: Settings, caps: Capabilities): ServiceReadiness {
    if (!settings.privacyAccepted) fail("请先阅读并同意使用说明。")
    if (!caps.preciseLocation) fail("请先授予精确位置权限。")
    if (!caps.locationEnabled) fail("请先打开系统定位开关。")
    if (settings.xposed) {
        if (!caps.hookActive) {
            if (caps.framework == null) fail("未连接到 Xposed 框架：请在框架管理器中启用 Geoshift。")
            fail("Geoshift 模块尚未在系统框架中运行：请确认作用域包含「系统框架」并重启手机。")
        }
        return if (caps.framework == null) ServiceReadiness.READY_PENDING_FRAMEWORK else ServiceReadiness.READY
    }
    if (!caps.mockSelected) fail("请在开发者选项的「选择模拟位置信息应用」中选择 Geoshift。")
    return ServiceReadiness.READY
}

/** User-facing stop message reflecting whether Wi-Fi / cell simulation were turned off alongside location. */
fun stopToastMessage(r: Runtime): String = when {
    r.wifiEnabled && r.cellEnabled -> "已关闭定位、Wi-Fi 和基站模拟"
    r.wifiEnabled -> "已关闭定位和 Wi-Fi 模拟"
    r.cellEnabled -> "已关闭定位和基站模拟"
    else -> "模拟定位已关闭"
}

/** Formats the default environment name as "<address> <time>", falling back to "位置环境 <time>" within 120 chars. */
fun buildDefaultEnvironmentName(address: String, timeText: String): String {
    val cleanTime = timeText.trim()
    val cleanAddress = address.trim().replace(Regex("\\s+"), " ")
    val rawPrefix = cleanAddress.ifEmpty { "位置环境" }
    val maxPrefix = if (cleanTime.isEmpty()) 120 else (120 - cleanTime.length - 1).coerceAtLeast(1)
    val prefix = if (rawPrefix.length <= maxPrefix) {
        rawPrefix
    } else {
        rawPrefix.take((maxPrefix - 1).coerceAtLeast(1)).trimEnd() + "…"
    }
    return if (cleanTime.isEmpty()) prefix.take(120) else "$prefix $cleanTime"
}

internal fun cellCidLabel(type: String): String = when (type.uppercase(Locale.ROOT)) {
    "NR" -> "NCI"
    "CDMA" -> "BID"
    else -> "CID"
}

internal fun cellPciLabel(type: String): String = when (type.uppercase(Locale.ROOT)) {
    "WCDMA" -> "PSC"
    "CDMA" -> "SID"
    else -> "PCI"
}

internal fun cellAreaLabel(type: String): String = when (type.uppercase(Locale.ROOT)) {
    "GSM", "WCDMA" -> "LAC"
    "CDMA" -> "NID"
    else -> "TAC"
}

/** Formats radio identifiers for a scanned or simulated cell consistently across UI and summaries. */
internal fun formatCellMetrics(
    type: String,
    mcc: String,
    mnc: String,
    area: Int?,
    cid: Long?,
    pci: Int?,
    channel: Int?,
    dbm: Int,
    includeCarrier: Boolean = true,
): String {
    val upper = type.uppercase(Locale.ROOT)
    return buildList {
        if (includeCarrier && mcc.isNotBlank() && mnc.isNotBlank()) add(Geoshift.carrier(mcc, mnc))
        area?.takeIf { it >= 0 }?.let { add("${cellAreaLabel(upper)} $it") }
        cid?.takeIf { it >= 0 }?.let { add("${cellCidLabel(upper)} $it") }
        if (upper != "GSM") pci?.takeIf { it >= 0 }?.let { add("${cellPciLabel(upper)} $it") }
        channel?.takeIf { it >= 0 }?.let { add("CH $it") }
        add("$dbm dBm")
    }.joinToString(" · ")
}

/** A real radio scan saved at a place, to replay later (location + cells + Wi-Fi + GNSS profile). */
@Serializable
data class EnvironmentRecord(
    override val id: String,
    override val name: String,
    val position: LatLon,
    override val createdAt: Long = System.currentTimeMillis(),
    val cells: List<ScannedCell> = emptyList(),
    val wifi: List<ScannedWifi> = emptyList(),
    val gnss: GnssProfile? = null,
    /** Where the phone said it was when scanning, and how far that was from [position]. */
    val deviceDistance: Double? = null,
    val note: String = "",
    val simulatedAtCapture: Boolean = false,
    val folder: String = "",
    val autoCaptured: Boolean = false,
) : Record

/** How close (metres) the simulated position must be to a saved place to carry its name. */
const val NAMED_PLACE_RADIUS = 20.0

/**
 * Name of the saved place (or environment record) the simulated position sits on, or "" — so a
 * favourite being simulated shows as "公司" rather than bare coordinates. Not during route playback.
 */
fun positionName(r: Runtime, places: List<SavedPlace>, environments: List<EnvironmentRecord>): String {
    if (r.routeMode) return ""
    val p = r.position
    val nearPolar = kotlin.math.abs(p.lat) > 75.0
    var bestPlace: SavedPlace? = null
    var bestPlaceDist = Double.MAX_VALUE
    for (item in places) {
        if (!nearPolar && (kotlin.math.abs(p.lat - item.position.lat) > 0.0003 || kotlin.math.abs(p.lon - item.position.lon) > 0.0007)) continue
        val d = Geo.distance(p, item.position)
        if (d <= NAMED_PLACE_RADIUS && d < bestPlaceDist) {
            bestPlaceDist = d
            bestPlace = item
        }
    }
    if (bestPlace != null) return bestPlace.name
    var bestEnv: EnvironmentRecord? = null
    var bestEnvDist = Double.MAX_VALUE
    for (item in environments) {
        if (!nearPolar && (kotlin.math.abs(p.lat - item.position.lat) > 0.0003 || kotlin.math.abs(p.lon - item.position.lon) > 0.0007)) continue
        val d = Geo.distance(p, item.position)
        if (d <= NAMED_PLACE_RADIUS && d < bestEnvDist) {
            bestEnvDist = d
            bestEnv = item
        }
    }
    return bestEnv?.name.orEmpty()
}

@Serializable
data class LogEntry(val time: Long, val message: String)

/** One diagnostics report from a hooked process. */
data class Report(
    val ok: Boolean,
    val time: Long,
    val stage: String,
    val detail: String,
    val process: String,
    val stack: String = "",
)

/** What the device and framework allow right now. */
data class Capabilities(
    val preciseLocation: Boolean = false,
    val locationEnabled: Boolean = false,
    val notifications: Boolean = false,
    val overlay: Boolean = false,
    val phone: Boolean = false,
    val mockSelected: Boolean = false,
    val nearbyWifi: Boolean = false,
    /** An Xposed framework service is bound (module enabled). */
    val framework: Framework? = null,
    /** system_server answered a PING within the last minute. */
    val hookActive: Boolean = false,
    val gnssSimulation: Boolean = android.os.Build.VERSION.SDK_INT >= 30,
)

data class Framework(val name: String, val version: String, val api: Int, val scope: List<String>, val remote: Boolean)

/** A place from search. */
data class Place(val name: String, val address: String, val position: LatLon)

/** A row of a real Wi-Fi or cell scan, for pickers. */
data class ScanRow<T>(val title: String, val subtitle: String, val value: T)

/** "32" or "4.5": km/h without trailing zeros. */
fun formatKmh(kmh: Double): String =
    if (kotlin.math.abs(kmh - kotlin.math.round(kmh)) < 0.05) kotlin.math.round(kmh).toLong().toString()
    else String.format(java.util.Locale.ROOT, "%.1f", kmh)
