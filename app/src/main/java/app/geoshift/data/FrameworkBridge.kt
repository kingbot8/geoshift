package app.geoshift.data

import android.content.Context
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import app.geoshift.core.LatLon
import app.geoshift.core.RoutePlan
import app.geoshift.core.SimConfig
import app.geoshift.xposed.Bridge
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The app's side of the Xposed module. The framework hands the app a service binder when the module
 * is enabled; through it the app writes the simulation config to remote preferences, which the
 * framework pushes to every hooked process. Diagnostics and joystick steps go to system_server
 * directly (LocationManager.sendExtraCommand), which answers only this app.
 */
class FrameworkBridge(private val context: Context) : XposedServiceHelper.OnServiceListener {
    private val _service = MutableStateFlow<XposedService?>(null)
    private val _framework = MutableStateFlow<Framework?>(null)
    val framework: StateFlow<Framework?> = _framework.asStateFlow()

    private val _reports = MutableStateFlow<Map<String, Report>>(emptyMap())
    val reports: StateFlow<Map<String, Report>> = _reports.asStateFlow()

    private val _sessionStartedAt = MutableStateFlow(0L)
    val sessionStartedAt: StateFlow<Long> = _sessionStartedAt.asStateFlow()

    /** elapsedRealtime of the last PING system_server answered. */
    @Volatile var seenAt = -1L
        private set
    val hookActive get() = seenAt >= 0 && SystemClock.elapsedRealtime() - seenAt < 60_000

    /** What the hooks last reported they act on (PING), for the diagnostics page. */
    @Volatile var hookConfig: SimConfig? = null
        private set

    /** routeId -> uploaded content hash so edited routes re-upload even when routeId is preserved. */
    private var uploadedRoutes = HashMap<String, String>()
    private data class MotionSnapshot(val point: LatLon, val speed: Double, val bearing: Double)
    private var lastStable: SimConfig? = null
    private var lastWriteAt = 0L
    private var lastMoveMotion: MotionSnapshot? = null
    private var lastWrittenMotion: MotionSnapshot? = null
    @Volatile private var cachedBootCount: Int? = null
    private val bindLock = ReentrantLock()
    private val bindChanged = bindLock.newCondition()
    /** Called when the service (re)binds so the current config is written to it. */
    var onBind: (() -> Unit)? = null

    fun register() = XposedServiceHelper.registerListener(this)

    override fun onServiceBind(service: XposedService) {
        _service.value = service
        synchronized(this) {
            uploadedRoutes = HashMap()
            lastStable = null
            lastMoveMotion = null
            lastWrittenMotion = null
        }
        _framework.value = describe(service)
        bindLock.withLock { bindChanged.signalAll() }
        onBind?.invoke()
    }

    /** Waits briefly for [XposedServiceHelper] to complete its async bind callback on cold start. */
    fun awaitFramework(timeoutMs: Long): Framework? {
        _framework.value?.let { return it }
        if (timeoutMs <= 0L) return null
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        bindLock.withLock {
            while (_framework.value == null) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) break
                try {
                    bindChanged.await(remaining, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            return _framework.value
        }
    }

    @Synchronized fun invalidateRoute(id: String) {
        uploadedRoutes.remove(id)
        lastStable = null
        lastMoveMotion = null
        lastWrittenMotion = null
    }

    override fun onServiceDied(service: XposedService) {
        if (_service.value === service) {
            _service.value = null
            _framework.value = null
        }
    }

    private fun describe(s: XposedService): Framework? = try {
        Framework(s.frameworkName, s.frameworkVersion, s.apiVersion, s.scope,
            remote = (s.frameworkProperties and XposedService.PROP_CAP_REMOTE) != 0L)
    } catch (e: Throwable) {
        android.util.Log.w("Geoshift", "describe XposedService failed", e)
        null
    }

    fun refreshFramework() { _service.value?.let { _framework.value = describe(it) } }

    fun bootAt(): Long = SimConfig.bootMoment(System.currentTimeMillis(), SystemClock.elapsedRealtime())

    /** Monotonic Android boot counter (immune to NTP / manual clock adjustments), or -1 if unavailable. */
    fun bootCount(): Int {
        cachedBootCount?.let { return it }
        val count = runCatching { AndroidSettings.Global.getInt(context.contentResolver, AndroidSettings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)
        if (count > 0) cachedBootCount = count
        return count
    }

    /**
     * Writes the config for the hooks. While a route plays or the joystick moves, the position changes
     * all the time: route steps the hooks compute themselves, joystick steps go out as MOVE commands,
     * and the stored config is rewritten only when something else changed (or every few seconds).
     */
    @Synchronized fun push(config: SimConfig, routePoints: (String) -> List<LatLon>?, joystick: Boolean) {
        val service = _service.value
        if (service == null) {
            // Even before XposedService binds (or while it reconnects), deliver an explicit full-stop directly to system_server.
            if (!config.active && !config.wifiOn && !config.cellsOn && !config.gnssOn) {
                command("SET", Bundle().apply {
                    putString("config", config.copy(writtenAt = SystemClock.elapsedRealtime()).encode())
                })
            }
            return
        }
        // Zero out bootAt & writtenAt for change-deduplication: wall-clock jitter of 1–2 ms would
        // otherwise defeat deduplication and spam RemotePreferences/SET on every tick.
        val stable = config.copy(bootAt = 0, writtenAt = 0).let {
            if (it.route != null || joystick) it.copy(position = LatLon(0.0, 0.0), speed = 0.0, bearing = 0.0) else it
        }
        val now = SystemClock.elapsedRealtime()
        val joystickLive = joystick && config.active && config.route == null
        val currentMotion = if (joystickLive) MotionSnapshot(config.position, config.speed, config.bearing) else null
        if (joystickLive && currentMotion != lastMoveMotion) {
            move(config.position, config.speed, config.bearing)
            lastMoveMotion = currentMotion
        } else if (!joystickLive) {
            lastMoveMotion = null
        }
        val needsJoystickFlush = joystickLive && currentMotion != lastWrittenMotion && now - lastWriteAt >= 3000
        if (stable == lastStable && !needsJoystickFlush) return
        try {
            config.route?.let { anchor ->
                val id = anchor.routeId
                val points = routePoints(id) ?: fail("路线不存在")
                val hash = anchor.contentHash.ifEmpty { RoutePlan.idOf(points) }
                if (uploadedRoutes[id] != hash) {
                    service.openRemoteFile(Bridge.routeFile(id)).use { pfd ->
                        FileOutputStream(pfd.fileDescriptor).use { out ->
                            out.channel.truncate(0)
                            out.write(SimConfig.JSON.encodeToString(Bridge.ROUTE_SERIALIZER, points).toByteArray())
                        }
                    }
                    uploadedRoutes[id] = hash
                }
            }
            val text = config.copy(writtenAt = now).encode()
            service.getRemotePreferences(Bridge.PREFS_GROUP).edit().putString(Bridge.KEY_CONFIG, text).apply()
            // Vector does not push preference changes into system_server; hand it the config directly.
            command("SET", Bundle().apply { putString("config", text) })
            lastStable = stable
            lastWriteAt = now
            lastWrittenMotion = currentMotion
        } catch (e: UserError) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            android.util.Log.e("Geoshift", "push xposed config failed", e)
            throw UserError("写入 Xposed 配置失败：${e.javaClass.simpleName}。请确认框架支持 libxposed API 101+。")
        }
    }

    /** Joystick step straight to system_server. */
    fun move(p: LatLon, speed: Double, bearing: Double) {
        command("MOVE", Bundle().apply {
            putDouble("lat", p.lat); putDouble("lon", p.lon); putDouble("speed", speed); putDouble("bearing", bearing)
        })
    }

    /** Asks system_server for its reports. Returns whether it answered. */
    fun ping(): Boolean {
        val b = command("PING", Bundle()) ?: return false
        if (!b.getBoolean("active")) return false
        seenAt = SystemClock.elapsedRealtime()
        hookConfig = b.getString("config")?.let { runCatching { SimConfig.decode(it) }.getOrNull() }
        _sessionStartedAt.value = b.getLong("session_started_at", 0L)
        val json = runCatching { JSONObject(b.getString("reports") ?: "{}") }.getOrNull() ?: return true
        _reports.value = json.keys().asSequence().mapNotNull { key ->
            json.optJSONObject(key)?.let {
                key to Report(
                    ok = it.optBoolean("ok"),
                    time = it.optLong("time"),
                    stage = it.optString("stage"),
                    detail = it.optString("detail"),
                    process = it.optString("process"),
                    stack = it.optString("stack"),
                )
            }
        }.toMap()
        return true
    }

    private fun command(name: String, extras: Bundle): Bundle? = try {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm.sendExtraCommand(Bridge.COMMAND, name, extras)
        extras.getString("error")?.takeIf { it.isNotBlank() }?.let { err ->
            android.util.Log.e("Geoshift", "system_server command $name error: $err")
        }
        extras
    } catch (e: Throwable) {
        android.util.Log.w("Geoshift", "command $name failed", e)
        null
    }
}
