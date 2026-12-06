package app.geoshift.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.geoshift.core.Geo
import app.geoshift.core.RoutePlan
import app.geoshift.core.SimConfig
import app.geoshift.core.TerrainElevation
import app.geoshift.data.Capabilities
import app.geoshift.data.CellPreset
import app.geoshift.data.EnvironmentRecord
import app.geoshift.data.Geoshift
import app.geoshift.data.LogEntry
import app.geoshift.data.Report
import app.geoshift.data.Runtime
import app.geoshift.data.SavedPlace
import app.geoshift.data.SavedRoute
import app.geoshift.data.Settings
import app.geoshift.data.WifiPreset
import app.geoshift.data.net.ElevationLookup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/** Everything the screens show. */
data class AppState(
    val version: String,
    val settings: Settings,
    val runtime: Runtime,
    val caps: Capabilities,
    val places: List<SavedPlace>,
    val routes: List<SavedRoute>,
    val wifiPresets: List<WifiPreset>,
    val cellPresets: List<CellPreset>,
    val environments: List<EnvironmentRecord>,
    val environmentFolders: List<String> = emptyList(),
    val logs: List<LogEntry>,
    val reports: Map<String, Report>,
    /** Wall-clock start time of the current active simulation session reported by system_server. */
    val sessionStartedAt: Long = 0L,
    /** AMap Android key saved: official AMap map, search and routes. */
    val sdkKeyConfigured: Boolean,
) {
    /** The selected route, looked up once per state. */
    val currentRouteRecord: SavedRoute? by lazy { routes.firstOrNull { it.id == runtime.routeId } }

    /** Points of the selected route, or none. */
    val currentRoute: List<app.geoshift.core.LatLon> get() = currentRouteRecord?.points.orEmpty()

    /** Length of the selected route in metres (cached on the record). */
    val currentRouteLength: Double get() = currentRouteRecord?.length ?: 0.0

    /** Name of the favourite (or environment) at the simulated position, or "". */
    val positionName: String by lazy { app.geoshift.data.positionName(runtime, places, environments) }

    /** Resolved ground MSL elevation (metres) for the current point or route. */
    val displayGroundElevationMsl: Double by lazy {
        val routePts = if (runtime.routeMode && !runtime.paused) currentRoute else emptyList()
        val routeElevs = if (routePts.size >= 2) {
            val hash = RoutePlan.idOf(routePts)
            if (runtime.routeElevationHash == hash) runtime.routeElevations else ElevationLookup.cachedRoute(hash).orEmpty()
        } else {
            emptyList()
        }
        if (routeElevs.size >= 2) {
            val plan = RoutePlan(runtime.routeId, routePts)
            val along = runtime.anchor?.let { plan.live(it, runtime.paused, SystemClock.elapsedRealtime()).along }
                ?: (runtime.progress.coerceIn(0.0, 1.0) * plan.total)
            return@lazy TerrainElevation.interpolateRouteElevation(routeElevs, plan, along)
        }
        val online = runtime.autoElevation ?: ElevationLookup.cachedPoint(runtime.position)
        val onlineAt = if (runtime.autoElevation != null) runtime.autoElevationPoint else runtime.position
        val stub = SimConfig(
            position = runtime.position,
            noiseSeed = runtime.noiseSeed,
            autoAltitude = settings.autoAltitude,
            resolvedElevation = online,
            resolvedElevationPoint = onlineAt,
        )
        TerrainElevation.resolveGroundMsl(stub, runtime.position)
    }

    /** Target MSL altitude (metres) actually applied: manual setting or auto ground + random offset. */
    val displayAltitudeMsl: Double by lazy {
        if (!settings.autoAltitude) settings.altitude
        else displayGroundElevationMsl + TerrainElevation.sessionOffsetMeters(runtime.noiseSeed)
    }

    /** Whether [displayGroundElevationMsl] came from an online lookup within 2 km or route lookup. */
    val displayAltitudeOnline: Boolean by lazy {
        if (runtime.routeMode && !runtime.paused && currentRoute.size >= 2) {
            val hash = RoutePlan.idOf(currentRoute)
            (runtime.routeElevationHash == hash && runtime.routeElevations.size >= 2) ||
                (ElevationLookup.cachedRoute(hash)?.size ?: 0) >= 2
        } else {
            val online = runtime.autoElevation ?: ElevationLookup.cachedPoint(runtime.position)
            val onlineAt = if (runtime.autoElevation != null) runtime.autoElevationPoint else runtime.position
            online != null && onlineAt != null && runtime.position.valid && onlineAt.valid &&
                Geo.distance(runtime.position, onlineAt) <= 2_000.0
        }
    }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val engine = Geoshift.get(app)
    private val store = engine.store

    /** The map has already been centred on the real position for this launch (done once, not per tab visit). */
    var launchCentered = false

    private val records = combine(
        store.places.items,
        store.routes.items,
        store.wifiPresets.items,
        store.cellPresets.items,
        combine(store.environments.items, store.environmentFolders, ::Pair),
    ) { a, b, c, d, ef ->
        val mergedFolders = (ef.second + ef.first.mapNotNull { it.folder.trim().takeIf(String::isNotEmpty) }).distinct()
        Records(a, b, c, d, ef.first, mergedFolders)
    }

    private class Records(
        val places: List<SavedPlace>,
        val routes: List<SavedRoute>,
        val wifi: List<WifiPreset>,
        val cells: List<CellPreset>,
        val environments: List<EnvironmentRecord>,
        val environmentFolders: List<String>,
    )

    val state: StateFlow<AppState?> = combine(
        store.ready,
        combine(store.settings, store.runtime, engine.caps, ::Triple),
        records,
        combine(store.logs, engine.bridge.reports, engine.bridge.sessionStartedAt, store.sdkKey) { logs, reports, sessionAt, sdkKey ->
            DiagBundle(logs, reports, sessionAt, sdkKey)
        },
    ) { ready, (settings, runtime, caps), r, d ->
        if (!ready) null
        else AppState(Geoshift.VERSION, settings, runtime, caps, r.places, r.routes, r.wifi, r.cells, r.environments,
            r.environmentFolders, d.logs, d.reports, d.sessionStartedAt, d.sdkKey.isNotEmpty())
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private class DiagBundle(val logs: List<LogEntry>, val reports: Map<String, Report>, val sessionStartedAt: Long, val sdkKey: String)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    private val busyCount = AtomicInteger(0)
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _frameworkHelp = MutableStateFlow(false)
    val frameworkHelp: StateFlow<Boolean> = _frameworkHelp.asStateFlow()
    fun showFrameworkHelp() { _frameworkHelp.value = true }
    fun hideFrameworkHelp() { _frameworkHelp.value = false }

    private val _foreground = MutableStateFlow(true)
    var foreground: Boolean
        get() = _foreground.value
        set(value) { _foreground.value = value }

    init {
        // Permissions and the module's state change outside the app; suspend completely in background.
        viewModelScope.launch(Dispatchers.IO) {
            _foreground.collectLatest { visible ->
                if (!visible) return@collectLatest
                var tick = 0
                while (isActive) {
                    val s = store.settings.value
                    runCatching { engine.capabilities(includePing = s.xposed && tick % 2 == 0) }
                    tick++
                    delay(if (s.lowPerformanceMode) 6000L else 3000L)
                }
            }
        }
    }

    fun refresh() { viewModelScope.launch(Dispatchers.IO) { runCatching { engine.capabilities(includePing = true) } } }

    fun toast(message: String) { _messages.tryEmit(message) }

    /**
     * Runs an operation off the main thread. Shows [success] or the error; [onDone] / [onError] run
     * on the main thread. Set [refresh] only when the action may alter capabilities/module state.
     */
    fun <T> run(
        success: String? = null,
        refresh: Boolean = false,
        onDone: ((T) -> Unit)? = null,
        onError: (() -> Unit)? = null,
        block: Geoshift.() -> T,
    ) {
        viewModelScope.launch {
            if (busyCount.incrementAndGet() > 0) _busy.value = true
            try {
                val result = withContext(Dispatchers.IO) { engine.block() }
                success?.let { _messages.emit(it) }
                onDone?.invoke(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onError?.invoke()
                val message = e.message ?: e.javaClass.simpleName
                _messages.emit(message)
                val logEntry = if (e is app.geoshift.data.UserError) {
                    message
                } else {
                    android.util.Log.e("Geoshift", message, e)
                    "错误 [${e.javaClass.simpleName}] $message\n${app.geoshift.xposed.Diag.formatStack(e, maxFrames = 6, maxChars = 600)}"
                }
                withContext(Dispatchers.IO) { store.log(logEntry) }
            } finally {
                if (busyCount.decrementAndGet() <= 0) _busy.value = false
                if (refresh) refresh()
            }
        }
    }
}
