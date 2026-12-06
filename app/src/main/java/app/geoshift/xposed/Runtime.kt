package app.geoshift.xposed

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import app.geoshift.core.Clock
import app.geoshift.core.LatLon
import app.geoshift.core.RoutePlan
import app.geoshift.core.SimConfig
import io.github.libxposed.api.XposedInterface
import kotlinx.serialization.builtins.ListSerializer
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Names shared by the app and the hooks. */
object Bridge {
    const val PREFS_GROUP = "geoshift"
    const val KEY_CONFIG = "config"
    /** sendExtraCommand provider name for the diagnostics / joystick channel. */
    const val COMMAND = "geoshift"
    /** Shared key for the optional GeoshiftMotion companion module's read-only MOTION query. */
    const val MOTION_KEY = "geoshift.motion.v1"
    const val SELF = "app.geoshift"
    const val MOTION_PKG = "app.geoshift.motion"
    private val SAFE_ROUTE_ID = Regex("[A-Za-z0-9_-]{1,64}")
    fun routeFile(id: String): String {
        require(SAFE_ROUTE_ID.matches(id)) { "非法路线 ID" }
        return "route-$id.json"
    }
    val ROUTE_SERIALIZER = ListSerializer(LatLon.serializer())
}

/** Contexts inside a hooked process, fetched lazily (none exists yet when the module loads). */
object Contexts {
    @Volatile private var cached: Context? = null

    fun get(): Context? {
        cached?.let { return it }
        return try {
            val at = Class.forName("android.app.ActivityThread")
            val app = at.getMethod("currentApplication").invoke(null) as? Context
            val ctx = app ?: at.getMethod("currentActivityThread").invoke(null)?.let { thread ->
                at.getMethod("getSystemContext").invoke(thread) as? Context
            }
            ctx?.also { cached = it }
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * The simulation config in this process. The app writes it to the framework's remote preferences; the
 * framework pushes every change here. Hooks read [config], a plain volatile field, so they never block.
 */
object Sim {
    private val configLock = Any()
    @Volatile private var raw: SimConfig = SimConfig.OFF
    @Volatile private var effective: SimConfig = SimConfig.OFF
    @Volatile private var published: SimConfig = SimConfig.OFF
    @Volatile var plan: RoutePlan? = null
        private set
    @Volatile private var planHash: String = ""
    @Volatile private var cachedBootCount: Int? = null
    /** Joystick position sent straight to system_server; newer than the stored config while moving. */
    private var move: Move? = null
    @Volatile private var lastRawText: String? = null
    @Volatile private var lastPullAttemptAt = 0L

    private class Move(val point: LatLon, val speed: Double, val bearing: Double, val at: Long)

    private lateinit var xposed: XposedInterface
    private var prefs: SharedPreferences? = null
    // Strong reference required: SharedPreferences / RemotePreferences keep listeners in a WeakHashMap.
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val worker by lazy { Handler(HandlerThread("geoshift-config").apply { start() }.looper) }
    private val listeners = ArrayList<() -> Unit>()

    /** The config hooks should act on: the stored one, valid only for the boot it was written in. */
    val config: SimConfig get() = published

    val clock get() = Clock.SYSTEM

    fun start(xposed: XposedInterface) {
        this.xposed = xposed
        worker.post {
            try {
                val p = xposed.getRemotePreferences(Bridge.PREFS_GROUP)
                prefs = p
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == Bridge.KEY_CONFIG) worker.post { load() }
                }
                prefListener = listener
                p.registerOnSharedPreferenceChangeListener(listener)
                load()
            } catch (e: Throwable) {
                Log.e("remote preferences unavailable", e)
                Diag.report(Diag.configKey, false, "error", "无法读取框架远程配置：${e.javaClass.simpleName}（框架需支持 libxposed API 101+）", error = e)
            }
        }
    }

    fun onChange(listener: () -> Unit) = synchronized(listeners) { listeners.add(listener) }

    /**
     * The config sent straight from the app (system_server only). Vector does not push remote
     * preference changes into system_server, so the app also delivers each write here.
     */
    fun accept(text: String) { worker.post { load(text) } }

    /**
     * Asynchronously pulls the active config from `system_server` (for phone / Bluetooth processes
     * on ROMs where RemotePreferences push is delayed or unsupported). Rate-limited and non-blocking.
     */
    fun pullFromSystemServerAsync(minIntervalMs: Long = 2000L) {
        if (Diag.isSystemServer) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPullAttemptAt < minIntervalMs) return
        lastPullAttemptAt = now
        worker.post {
            val ctx = Contexts.get() ?: return@post
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager ?: return@post
            val extras = Bundle()
            val ok = runCatching { lm.sendExtraCommand(Bridge.COMMAND, "PULL", extras) }.isSuccess
            if (!ok) return@post
            val text = extras.getString("config")
            if (!text.isNullOrEmpty() && text != lastRawText) {
                load(text)
            }
        }
    }

    private fun load(text: String? = prefs?.getString(Bridge.KEY_CONFIG, null)) {
        lastRawText = text
        raw = try {
            if (text.isNullOrEmpty()) SimConfig.OFF else SimConfig.decode(text)
        } catch (e: Throwable) {
            Log.e("config decode failed", e)
            Diag.report(Diag.configKey, false, "error", "配置格式无法识别：${e.javaClass.simpleName}", error = e)
            SimConfig.OFF
        }
        loadRoute(raw)
        validate()
    }

    private fun currentBootCount(): Int {
        cachedBootCount?.let { return it }
        val cr = Contexts.get()?.contentResolver ?: return -1
        val count = runCatching { android.provider.Settings.Global.getInt(cr, android.provider.Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)
        if (count > 0) cachedBootCount = count
        return count
    }

    /** A config from an earlier boot must not resume after a restart. */
    private fun validate() {
        val c = raw
        if (c == SimConfig.OFF) { publish(SimConfig.OFF); return }
        val now = SimConfig.bootMoment(System.currentTimeMillis(), SystemClock.elapsedRealtime())
        if (!c.sameBoot(now, currentBootCount())) {
            publish(SimConfig.OFF)
            Diag.report(Diag.configKey, true, "stale", "配置来自上次开机，已忽略；打开 App 重新开始模拟")
        } else {
            publish(c)
            Diag.report(Diag.configKey, true, "synced", "已收到配置：" + if (c.active) "模拟中" else "未模拟")
        }
    }

    private fun refreshPublishedLocked() {
        val c = effective
        val m = move
        if (!c.active || c.route != null) {
            move = null
            published = c
            return
        }
        published = if (m != null && m.at >= c.writtenAt) {
            c.copy(position = m.point, speed = m.speed, bearing = m.bearing)
        } else {
            c
        }
    }

    private fun publish(c: SimConfig) {
        val (prev, changed) = synchronized(configLock) {
            val prev = effective
            val changed = c != prev
            effective = c
            refreshPublishedLocked()
            prev to changed
        }
        if (c.active && !prev.active) Diag.markSessionStarted()
        if (changed) synchronized(listeners) { listeners.toList() }.forEach {
            runCatching(it).onFailure { e -> Log.e("config change listener failed", e) }
        }
    }

    private fun loadRoute(c: SimConfig) {
        val anchor = c.route ?: return
        val id = anchor.routeId
        val hash = anchor.contentHash
        if (plan?.id == id && planHash == hash) return
        try {
            val text = xposed.openRemoteFile(Bridge.routeFile(id)).use { pfd ->
                java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().readText()
            }
            val points = SimConfig.JSON.decodeFromString(Bridge.ROUTE_SERIALIZER, text)
            plan = RoutePlan(id, points)
            planHash = hash
        } catch (e: Throwable) {
            Log.e("route load failed: $id", e)
            Diag.report(Diag.configKey, false, "error", "路线文件读取失败：${e.javaClass.simpleName}；暂用 App 上报的位置", error = e)
        }
    }

    /** Joystick step from the app (system_server only). */
    fun moveTo(point: LatLon, speed: Double, bearing: Double) {
        synchronized(configLock) {
            move = Move(point, speed, bearing, SystemClock.elapsedRealtime())
            refreshPublishedLocked()
        }
    }
}

/**
 * Diagnostics. system_server keeps the reports and hands them to the app on PING; the phone and
 * Bluetooth processes forward theirs to system_server (REPORT). Repeats are throttled.
 */
object Diag {
    @Volatile var isSystemServer = false
    @Volatile var processName = ""
    /** Wall-clock time when the current active simulation session started in system_server. */
    @Volatile var sessionStartedAt = 0L
    /** Each process reports its own config state. */
    val configKey get() = when {
        isSystemServer -> "config_system"
        processName.contains("phone") -> "config_phone"
        else -> "config_bluetooth"
    }
    val reports = ConcurrentHashMap<String, JSONObject>()
    private val lastSent = ConcurrentHashMap<String, Pair<Long, String>>()
    private const val THROTTLE_MS = 3000L
    val hookErrorCount = java.util.concurrent.atomic.AtomicLong()
    @Volatile var lastHookError: String = ""
    private val hookErrorLoggedAt = ConcurrentHashMap<String, Long>()
    private val reportingHookError = ThreadLocal<Boolean>()
    private const val HOOK_ERROR_WINDOW_NS = 30_000_000_000L
    @Volatile private var lastForwardWarnNs = 0L
    private const val FORWARD_WARN_WINDOW_NS = 60_000_000_000L

    fun markSessionStarted() {
        if (isSystemServer) sessionStartedAt = System.currentTimeMillis()
    }

    /** Records an unexpected exception inside a hook callback (rate-limited for logs and diagnostics). */
    fun recordHookError(phase: String, target: java.lang.reflect.Executable?, error: Throwable) {
        if (reportingHookError.get() == true) return
        reportingHookError.set(true)
        try {
            val count = hookErrorCount.incrementAndGet()
            val label = "${target?.declaringClass?.name?.substringAfterLast('.') ?: "?"}.${target?.name ?: "?"}"
            val summary = "Hook 异常（累计 $count 次）· $phase $label：${error.javaClass.simpleName} ${error.message.orEmpty()}".trim()
            lastHookError = summary
            val key = "$phase#$label#${error.javaClass.name}"
            val now = System.nanoTime()
            val prev = hookErrorLoggedAt[key]
            if (prev == null || now - prev >= HOOK_ERROR_WINDOW_NS) {
                if (hookErrorLoggedAt.size > 64) hookErrorLoggedAt.clear()
                hookErrorLoggedAt[key] = now
                Log.e(summary, error)
                runCatching { report("hook_errors", false, "error", summary, error = error) }
            }
        } finally {
            reportingHookError.remove()
        }
    }

    internal fun resetForTest() {
        hookErrorCount.set(0L)
        lastHookError = ""
        hookErrorLoggedAt.clear()
        reports.clear()
        lastSent.clear()
        lastForwardWarnNs = 0L
    }

    fun report(feature: String, ok: Boolean, stage: String, detail: String, error: Throwable? = null) {
        val now = SystemClock.elapsedRealtime()
        val last = lastSent[feature]
        if (last != null && now - last.first < THROTTLE_MS && last.second == stage) return
        lastSent[feature] = now to stage
        val json = JSONObject().put("ok", ok).put("stage", stage).put("detail", detail.take(300))
            .put("time", System.currentTimeMillis()).put("process", processName.take(100))
        if (error != null) json.put("stack", formatStack(error))
        if (isSystemServer) reports[feature] = json else forward(feature, json)
    }

    internal fun formatStack(error: Throwable, maxFrames: Int = 10, maxChars: Int = 1200): String {
        val out = StringBuilder()
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 3 && out.length < maxChars) {
            if (depth > 0) out.append("\nCaused by: ")
            out.append(cur.javaClass.name)
            cur.message?.takeIf { it.isNotBlank() }?.let { out.append(": ").append(it) }
            val frames = cur.stackTrace
            for (i in 0 until minOf(frames.size, maxFrames)) {
                out.append("\n  at ").append(frames[i])
                if (out.length >= maxChars) break
            }
            if (frames.size > maxFrames && out.length < maxChars) {
                out.append("\n  ... ${frames.size - maxFrames} more")
            }
            cur = cur.cause
            depth++
        }
        return if (out.length > maxChars) out.substring(0, maxChars) else out.toString()
    }

    private fun forward(feature: String, json: JSONObject) {
        try {
            val ctx = Contexts.get() ?: return
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager ?: return
            lm.sendExtraCommand(Bridge.COMMAND, "REPORT", Bundle().apply {
                putString("feature", feature)
                putString("report", json.toString())
            })
        } catch (e: Throwable) {
            val now = System.nanoTime()
            val prev = lastForwardWarnNs
            if (prev == 0L || now - prev >= FORWARD_WARN_WINDOW_NS) {
                lastForwardWarnNs = now
                Log.w("diag forward $feature failed in $processName", e)
            }
        }
    }

    fun snapshot(): JSONObject {
        val out = JSONObject()
        for ((k, v) in reports) out.put(k, v)
        if (Reflect.missing.isNotEmpty()) {
            val latestMissingAt = Reflect.missingAt.values.maxOrNull() ?: System.currentTimeMillis()
            out.put("missing", JSONObject().put("ok", false).put("stage", "error").put("time", latestMissingAt)
                .put("process", "system_server")
                .put("detail", Reflect.missing.entries.joinToString("；") { "${it.key}（${it.value}）" }.take(600)))
        }
        return out
    }
}
