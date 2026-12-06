package app.geoshift.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import app.geoshift.MainActivity
import app.geoshift.core.GnssProfile
import app.geoshift.core.LatLon
import app.geoshift.core.mockFlag
import app.geoshift.data.Geoshift
import app.geoshift.data.shouldAutoCapture
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Background location-triggered automatic environment collector. Runs only while all simulation
 * toggles are off, sampling real coordinates, nearby cells, Wi-Fi APs, and GNSS indoor/outdoor profiles
 * into the "自动采集" folder whenever time and distance thresholds are met.
 */
class AutoCaptureService : Service() {
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private lateinit var engine: Geoshift
    private var locationManager: LocationManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val capturing = AtomicBoolean(false)
    @Volatile private var session = NO_SESSION
    @Volatile private var listening = false
    @Volatile private var destroyed = false
    @Volatile private var lastCaptureAtMs = 0L
    @Volatile private var lastCapturePos: LatLon? = null

    private val gnssLock = Any()
    private var latestGnss: GnssProfile? = null
    private var latestGnssAtMs = 0L

    private val locationListener = LocationListener { fix ->
        onRealLocation(fix)
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            val total = status.satelliteCount
            var positiveCount = 0
            var used = 0
            var cn0Sum = 0.0
            var cn0Max = 0.0
            for (i in 0 until total) {
                val cn0 = status.getCn0DbHz(i).toDouble()
                if (cn0 > 0.0 && cn0.isFinite()) {
                    positiveCount++
                    cn0Sum += cn0
                    if (cn0 > cn0Max) cn0Max = cn0
                }
                if (status.usedInFix(i)) used++
            }
            val profile = GnssProfile.fromObservation(
                visible = maxOf(positiveCount, used),
                used = used,
                meanCn0 = if (positiveCount > 0) cn0Sum / positiveCount else 0.0,
                maxCn0 = cn0Max,
            )
            synchronized(gnssLock) {
                latestGnss = profile
                latestGnssAtMs = SystemClock.elapsedRealtime()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("geoshift-autocapture").apply { start() }
        worker = Handler(workerThread.looper)
        engine = Geoshift.get(this)
        locationManager = getSystemService(LOCATION_SERVICE) as? LocationManager
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel(CHANNEL, "环境自动采集", NotificationManager.IMPORTANCE_LOW))
        val fgsType = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("等待定位触发自动采集"), fgsType)
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            11,
            Intent(this, AutoCaptureService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_SESSION, session),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(app.geoshift.R.drawable.ic_stat_geoshift)
            .setContentTitle("Geoshift 环境自动采集")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止采集", stop).build())
            .build()
    }

    private fun updateNotification(text: String) {
        if (destroyed) return
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification(text))
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requested = intent?.getLongExtra(EXTRA_SESSION, NO_SESSION) ?: NO_SESSION
        if (intent?.action == ACTION_STOP) {
            if (requested == session) {
                engine.finishAutoCapture(session)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (requested == NO_SESSION) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (requested == session) return START_NOT_STICKY
        session = requested
        lastCaptureAtMs = 0L
        lastCapturePos = null
        worker.post {
            val deadline = SystemClock.elapsedRealtime() + 3000L
            while (!engine.store.ready.value && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(25)
            }
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                engine.store.log("自动采集未启动：缺少精确位置权限")
                engine.finishAutoCapture(requested)
                mainHandler.post { stopSelfResult(startId) }
                return@post
            }
            if (destroyed || !engine.activateAutoCapture(requested)) {
                engine.finishAutoCapture(requested)
                mainHandler.post { stopSelfResult(startId) }
                return@post
            }
            mainHandler.post {
                if (!destroyed && session == requested) {
                    if (listening) updateNotification("等待定位触发自动采集") else startListening()
                }
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startListening() {
        if (listening) return
        val lm = locationManager ?: run { stopSelf(); return }
        val providers = buildList {
            add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) {
            engine.store.log("自动采集未启动：系统定位未开启")
            stopSelf()
            return
        }
        var registered = 0
        for (p in providers) {
            runCatching {
                lm.requestLocationUpdates(p, 5_000L, 5f, locationListener, Looper.getMainLooper())
            }.onSuccess { registered++ }
        }
        if (registered == 0) {
            engine.store.log("自动采集未启动：无法订阅系统定位")
            stopSelf()
            return
        }
        if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 30) {
                    lm.registerGnssStatusCallback(Runnable::run, gnssCallback)
                } else {
                    registerLegacyGnss(lm)
                }
            }
        }
        listening = true
        val st = engine.store.settings.value
        updateNotification("已开启 · 间隔 ${st.autoCaptureIntervalSec}s / ≥${st.autoCaptureDistanceMeters}m")
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun registerLegacyGnss(lm: LocationManager) {
        lm.registerGnssStatusCallback(gnssCallback, mainHandler)
    }

    private fun onRealLocation(fix: Location) {
        if (destroyed || fix.mockFlag) return
        val r = engine.store.runtime.value
        val s = engine.store.settings.value
        if (r.enabled || r.wifiEnabled || r.cellEnabled || s.gnss || !r.autoCapture) return
        val pos = LatLon(fix.latitude, fix.longitude)
        val nowMs = SystemClock.elapsedRealtime()
        if (!shouldAutoCapture(
                nowMs = nowMs,
                lastCaptureAtMs = lastCaptureAtMs,
                lastCapturePos = lastCapturePos,
                currentPos = pos,
                intervalSec = s.autoCaptureIntervalSec,
                minDistanceMeters = s.autoCaptureDistanceMeters,
            )
        ) return
        if (!capturing.compareAndSet(false, true)) return
        val captureSession = session
        worker.post {
            try {
                val curR = engine.store.runtime.value
                val curS = engine.store.settings.value
                if (curR.enabled || curR.wifiEnabled || curR.cellEnabled || curS.gnss || !curR.autoCapture) {
                    return@post
                }
                val cells = runCatching { engine.scanner.cells() }.getOrDefault(emptyList())
                // Android can throttle active scans in the background. Use recent platform results if available.
                val recentWifiSinceUs = (nowMs - 5_000L).coerceAtLeast(0L) * 1_000L
                val wifi = runCatching { engine.scanner.wifi(recentWifiSinceUs) }
                val gnss = synchronized(gnssLock) {
                    latestGnss?.takeIf { SystemClock.elapsedRealtime() - latestGnssAtMs <= 30_000L }
                }
                val saved = engine.saveAutoCapturedEnvironment(captureSession, pos, cells, wifi.getOrDefault(emptyList()), gnss)
                if (!saved || session != captureSession) return@post
                lastCaptureAtMs = SystemClock.elapsedRealtime()
                lastCapturePos = pos
                val count = engine.store.runtime.value.autoCaptureCount
                val scanStatus = if (wifi.isFailure) " · Wi-Fi 未采集" else ""
                updateNotification("已自动采集 $count 条 · 间隔 ${curS.autoCaptureIntervalSec}s / ≥${curS.autoCaptureDistanceMeters}m$scanStatus")
            } catch (e: Exception) {
                engine.store.log("自动环境采集失败：${e.message}")
            } finally {
                capturing.set(false)
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        listening = false
        locationManager?.let { lm ->
            runCatching { lm.removeUpdates(locationListener) }
            runCatching { lm.unregisterGnssStatusCallback(gnssCallback) }
        }
        mainHandler.removeCallbacksAndMessages(null)
        worker.removeCallbacksAndMessages(null)
        workerThread.quitSafely()
        engine.finishAutoCapture(session)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 103
        private const val CHANNEL = "geoshift_auto_capture"
        private const val ACTION_STOP = "STOP"
        private const val EXTRA_SESSION = "session"
        private const val NO_SESSION = 0L

        fun start(c: Context, session: Long) {
            c.startForegroundService(Intent(c, AutoCaptureService::class.java).putExtra(EXTRA_SESSION, session))
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, AutoCaptureService::class.java))
        }
    }
}
