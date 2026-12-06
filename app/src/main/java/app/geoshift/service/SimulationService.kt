package app.geoshift.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import app.geoshift.MainActivity
import app.geoshift.core.Clock
import app.geoshift.core.FixBuilder
import app.geoshift.core.toLocation
import app.geoshift.data.Backend
import app.geoshift.data.Geoshift
import app.geoshift.data.positionName
import app.geoshift.data.stopRuntime

/**
 * Foreground owner of a running simulation. With the Android mock backend it feeds the test
 * providers at the set interval; with Xposed, system_server injects and plays routes on its own and
 * this only keeps the app's view current and shows the "stop" notification.
 */
class SimulationService : Service() {
    private val stateLock = Any()
    private lateinit var workerThread: HandlerThread
    private lateinit var clock: Handler
    private val ticker = Runnable { tick() }
    private lateinit var engine: Geoshift
    private var manager: LocationManager? = null
    @Volatile private var providers = false
    @Volatile private var destroyed = false
    private var shownNotifKey: String? = null

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("geoshift-sim").apply { start() }
        clock = Handler(workerThread.looper)
        engine = Geoshift.get(this)
        manager = getSystemService(LOCATION_SERVICE) as LocationManager
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel(CHANNEL, "位置模拟", NotificationManager.IMPORTANCE_LOW))
        val fgsType = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("定位服务准备中", routeAction = null), fgsType)
        synchronized(stateLock) {
            destroyed = false
            running = this
        }
    }

    private fun notification(text: String, routeAction: String?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, SimulationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(app.geoshift.R.drawable.ic_stat_geoshift)
            .setContentTitle("Geoshift")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
        if (routeAction != null) {
            val toggle = PendingIntent.getService(this, 3, Intent(this, SimulationService::class.java).setAction(ACTION_TOGGLE_PAUSE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null, routeAction, toggle).build())
            if (routeAction == "继续") {
                val endRoute = PendingIntent.getService(this, 4, Intent(this, SimulationService::class.java).setAction(ACTION_EXIT_ROUTE),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                builder.addAction(Notification.Action.Builder(null, "结束路线", endRoute).build())
            }
        }
        return builder.addAction(Notification.Action.Builder(null, "停止", stop).build()).build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (intent?.action == ACTION_STOP) {
            clock.post { engine.stop() }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TOGGLE_PAUSE) {
            clock.post {
                val r = engine.store.runtime.value
                if (r.enabled && r.routeMode) runCatching { engine.pauseRoute(!r.paused) }
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_EXIT_ROUTE) {
            clock.post {
                val r = engine.store.runtime.value
                if (r.enabled && r.routeMode) runCatching { engine.exitRouteToPoint() }
            }
            return START_NOT_STICKY
        }
        clock.post {
            try {
                // Ensure Store and cold-start Xposed recovery have settled before validating capabilities.
                val deadline = SystemClock.elapsedRealtime() + 3000L
                while (!engine.store.ready.value && SystemClock.elapsedRealtime() < deadline) Thread.sleep(25)
                engine.awaitResumed(3000L)
                if (!engine.store.runtime.value.enabled) {
                    stopSelf()
                    return@post
                }
                engine.ensureServiceReady()
                if (engine.store.settings.value.backend == Backend.MOCK && !providers) installProviders()
                emitNow()
            } catch (e: Exception) {
                fail(e)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        synchronized(stateLock) {
            destroyed = true
            if (running === this) running = null
            clock.removeCallbacksAndMessages(null)
            workerThread.quitSafely()
        }
        removeProviders()
        // With Xposed, system_server keeps simulating on its own; some ROMs destroy the service when
        // the task is swiped away, and that must not end the simulation. Only the mock backend stops
        // here (its providers are gone). A deliberate stop has already cleared the runtime.
        if (engine.store.settings.value.backend == Backend.MOCK && engine.store.runtime.value.enabled)
            engine.store.updateRuntime { stopRuntime(it) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun installProviders() {
        val m = manager ?: throw Exception("系统定位服务不可用。")
        try {
            for (name in PROVIDERS) {
                runCatching { m.removeTestProvider(name) }
                val gps = name == LocationManager.GPS_PROVIDER
                if (Build.VERSION.SDK_INT >= 31) {
                    m.addTestProvider(
                        name, !gps, gps, false, false, true, true, true,
                        ProviderProperties.POWER_USAGE_LOW, ProviderProperties.ACCURACY_FINE,
                    )
                } else {
                    addLegacyTestProvider(m, name, gps)
                }
                m.setTestProviderEnabled(name, true)
            }
            providers = true
        } catch (e: Exception) {
            removeProviders()
            throw Exception("建立模拟定位失败，请重新检查开发者选项中的模拟位置应用。", e)
        }
    }

    @SuppressLint("WrongConstant")
    @Suppress("DEPRECATION")
    private fun addLegacyTestProvider(m: LocationManager, name: String, gps: Boolean) {
        m.addTestProvider(
            name, !gps, gps, false, false, true, true, true,
            android.location.Criteria.POWER_LOW, android.location.Criteria.ACCURACY_FINE,
        )
    }

    private fun removeProviders() {
        manager?.let { m -> for (name in PROVIDERS) runCatching { m.removeTestProvider(name) } }
        providers = false
    }

    /** Restarts the clock so the current position is reported at once. */
    private fun emitNow() {
        if (destroyed) return
        clock.removeCallbacks(ticker)
        tick()
    }

    private fun tick() {
        if (destroyed) return
        val r = engine.store.runtime.value
        if (!r.enabled) { stopSelf(); return }
        try {
            engine.advanceRoute()
            val s = engine.store.settings.value
            val now = engine.store.runtime.value
            val name = positionName(now, engine.store.places.items.value, engine.store.environments.items.value)
            val text = when {
                now.paused -> "路线已暂停；保持当前位置"
                name.isNotEmpty() -> "正在模拟：$name"
                else -> "位置模拟运行中，可随时停止"
            }
            val routeAction = if (now.routeMode) {
                when {
                    now.routeFinished -> "重播"
                    now.paused -> "继续"
                    else -> "暂停"
                }
            } else null
            val notifKey = "$text|${routeAction.orEmpty()}"
            if (shownNotifKey != notifKey) {
                shownNotifKey = notifKey
                (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification(text, routeAction))
            }
            if (providers) {
                emit()
                if (s.doubleReport) emit()
            }
            val interval = s.interval.coerceIn(100, 60000).toLong()
            val next = when {
                // In Xposed mode system_server plays/pushes fixes directly; the service only needs a
                // periodic tick while an active unpaused route is updating progress and ETA.
                s.backend == Backend.XPOSED -> if (now.routeMode && !now.paused) {
                    if (engine.uiVisible || now.joystick) minOf(interval, 5000L) else 10_000L
                } else -1L
                now.routeMode || s.keepReporting || now.paused -> interval
                else -> -1L
            }
            if (next > 0) synchronized(stateLock) {
                if (!destroyed) clock.postDelayed(ticker, next)
            }
        } catch (e: Exception) {
            fail(e)
        }
    }

    private fun emit() {
        val s = engine.store.settings.value
        val r = engine.store.runtime.value
        val config = engine.localConfig(s, r)
        val plan = r.anchor?.let { engine.plan(it.routeId) }
        val at = SystemClock.elapsedRealtime()
        for (name in PROVIDERS) manager?.setTestProviderLocation(name, FixBuilder.build(config, name, at, Clock.SYSTEM, plan).toLocation(mock = true))
    }

    private fun fail(e: Exception) {
        if (destroyed) return
        val message = e.message ?: "模拟服务异常"
        engine.store.log(message)
        engine.store.updateRuntime { stopRuntime(it).copy(error = message) }
        stopSelf()
    }

    companion object {
        private const val NOTIFICATION_ID = 101
        private const val CHANNEL = "geoshift_location"
        private const val ACTION_STOP = "STOP"
        private const val ACTION_TOGGLE_PAUSE = "TOGGLE_PAUSE"
        private const val ACTION_EXIT_ROUTE = "EXIT_ROUTE"
        private val PROVIDERS = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        @Volatile private var running: SimulationService? = null

        fun start(c: Context) { c.startForegroundService(Intent(c, SimulationService::class.java)) }

        /** A simulation is on but its service is not (the process was restarted): start it. */
        fun ensure(c: Context) {
            if (running == null && Geoshift.get(c).store.runtime.value.enabled) runCatching { start(c) }
        }

        /** Test providers a killed process left behind keep GPS frozen at their last fix: remove them. */
        fun removeLeftoverProviders(c: Context) {
            if (running != null) return
            val m = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            for (name in PROVIDERS) runCatching { m.removeTestProvider(name) }
        }
        fun stop(c: Context) { c.stopService(Intent(c, SimulationService::class.java)) }
        /** The position or state changed: report it now instead of at the next tick. */
        fun nudge() {
            running?.let { svc ->
                synchronized(svc.stateLock) {
                    if (!svc.destroyed) svc.clock.post { svc.emitNow() }
                }
            }
        }
    }
}
