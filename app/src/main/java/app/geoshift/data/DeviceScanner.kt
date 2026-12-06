package app.geoshift.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoCdma
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import app.geoshift.core.GnssProfile
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Real Wi-Fi and cell scans of the phone's current radio environment. Blocking; call off the main thread. */
class DeviceScanner(private val context: Context, private val caps: () -> Capabilities) {
    private fun requireLocation() {
        val c = caps()
        if (!c.preciseLocation) fail("请先授予精确位置权限。")
        if (!c.locationEnabled) fail("请打开系统定位开关后重试。")
    }

    fun wifi(): List<ScannedWifi> {
        requireLocation()
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm == null || !wm.isWifiEnabled) fail("请先开启 Wi-Fi。Android 会限制扫描刷新频率。")
        val results = try {
            @Suppress("DEPRECATION") wm.startScan()
            wm.scanResults
        } catch (e: SecurityException) {
            fail("Wi-Fi 扫描权限不可用，请检查精确位置和附近 Wi-Fi 权限。")
        }
        @Suppress("DEPRECATION")
        return results.orEmpty()
            .filter { !it.BSSID.isNullOrBlank() }
            .sortedByDescending { it.level }
            .distinctBy { it.BSSID.orEmpty().lowercase(Locale.ROOT) }
            .map { ScannedWifi(it.SSID.orEmpty(), it.BSSID.orEmpty().lowercase(Locale.ROOT), it.level, it.frequency) }
    }

    fun cells(): List<ScannedCell> {
        requireLocation()
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) fail("此设备没有蜂窝通信硬件。")
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: fail("系统电话服务不可用。")
        val managers = ArrayList<TelephonyManager>()
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            try {
                val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                sm?.activeSubscriptionInfoList?.forEach { managers.add(tm.createForSubscriptionId(it.subscriptionId)) }
            } catch (_: SecurityException) {
            }
        }
        if (managers.isEmpty()) managers.add(tm)
        val out = LinkedHashSet<ScannedCell>()
        try {
            for (m in managers) (refresh(m)?.takeIf { it.isNotEmpty() } ?: m.allCellInfo).orEmpty().mapNotNullTo(out, ::parse)
        } catch (_: SecurityException) {
            fail("读取基站需要精确位置权限。")
        }
        return out.sortedWith(
            compareByDescending<ScannedCell> { it.registered }
                .thenByDescending { it.cid != null }
                .thenByDescending { it.dbm },
        )
    }

    /** Asks the modem for fresh cell info; null on timeout or error. */
    private fun refresh(m: TelephonyManager): List<CellInfo>? {
        if (Build.VERSION.SDK_INT < 29) return null
        val answer = AtomicReference<List<CellInfo>?>()
        val latch = CountDownLatch(1)
        try {
            m.requestCellInfoUpdate(Runnable::run, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(cells: MutableList<CellInfo>) { answer.set(cells); latch.countDown() }
                override fun onError(code: Int, detail: Throwable?) { latch.countDown() }
            })
            latch.await(2500, TimeUnit.MILLISECONDS)
        } catch (e: SecurityException) {
            throw e
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
        }
        return answer.get()
    }

    /** Passive GNSS reception observer started alongside real location acquisition. */
    class GnssProbe internal constructor(
        private val lm: LocationManager,
    ) : Closeable {
        private val startedAtMs = SystemClock.elapsedRealtime()
        private val lock = Object()
        private val closed = AtomicBoolean(false)
        private var callbacks = 0
        private var bestVisible = 0
        private var bestUsed = 0
        private var bestMeanCn0 = 0.0
        private var bestMaxCn0 = 0.0

        private val callback = object : GnssStatus.Callback() {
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
                val visible = maxOf(positiveCount, used)
                val mean = if (positiveCount > 0) cn0Sum / positiveCount else 0.0
                synchronized(lock) {
                    val better = callbacks == 0 ||
                        used > bestUsed ||
                        (used == bestUsed && visible > bestVisible) ||
                        (used == bestUsed && visible == bestVisible && mean > bestMeanCn0)
                    callbacks++
                    if (better) {
                        bestVisible = visible
                        bestUsed = used
                        bestMeanCn0 = mean
                        bestMaxCn0 = cn0Max
                    }
                    lock.notifyAll()
                }
            }
        }

        @SuppressLint("MissingPermission")
        internal fun start(): Boolean {
            return try {
                if (Build.VERSION.SDK_INT >= 30) {
                    lm.registerGnssStatusCallback(Runnable::run, callback)
                } else {
                    registerLegacy()
                }
                true
            } catch (_: SecurityException) {
                false
            } catch (_: Exception) {
                false
            }
        }

        @Suppress("DEPRECATION")
        @SuppressLint("MissingPermission")
        private fun registerLegacy() {
            lm.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
        }

        fun awaitResult(minWindowMs: Long = 2500L): GnssProfile? {
            val deadline = startedAtMs + minWindowMs.coerceAtLeast(0L)
            synchronized(lock) {
                while (!closed.get()) {
                    val now = SystemClock.elapsedRealtime()
                    if ((callbacks > 0 && bestUsed >= 8) || now >= deadline) break
                    val remaining = deadline - now
                    if (remaining <= 0L) break
                    try {
                        lock.wait(remaining)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
                if (callbacks == 0) return null
                return GnssProfile.fromObservation(bestVisible, bestUsed, bestMeanCn0, bestMaxCn0)
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching { lm.unregisterGnssStatusCallback(callback) }
                synchronized(lock) { lock.notifyAll() }
            }
        }
    }

    /** Starts observing real GNSS satellite reception when fine location and GPS provider are available. */
    fun startGnssProbe(): GnssProbe? {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        if (!runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) return null
        val probe = GnssProbe(lm)
        if (!probe.start()) {
            probe.close()
            return null
        }
        return probe
    }

    private fun Int.orNull() = takeIf { it != Int.MAX_VALUE }
    private fun Int.orDefaultDbm() = takeIf { it != Int.MAX_VALUE } ?: -85

    /** MCC / MNC as text (API 28+), or the old integer form on Android 8. */
    @Suppress("DEPRECATION")
    private inline fun code(text: () -> String?, old: () -> Int): String =
        if (Build.VERSION.SDK_INT >= 28) text().orEmpty() else old().orNull()?.toString().orEmpty()

    private fun parse(v: CellInfo): ScannedCell? = try {
        when (v) {
            is CellInfoLte -> v.cellIdentity.let { i ->
                ScannedCell("LTE", code({ i.mccString }) { i.mcc }, code({ i.mncString }) { i.mnc }, i.ci.orNull()?.toLong(), i.tac.orNull(),
                    i.pci.orNull(), i.earfcn.orNull(), v.cellSignalStrength.dbm.orDefaultDbm(), v.isRegistered)
            }
            is CellInfoGsm -> v.cellIdentity.let { i ->
                ScannedCell("GSM", code({ i.mccString }) { i.mcc }, code({ i.mncString }) { i.mnc }, i.cid.orNull()?.toLong(), i.lac.orNull(),
                    null, i.arfcn.orNull(), v.cellSignalStrength.dbm.orDefaultDbm(), v.isRegistered)
            }
            is CellInfoWcdma -> v.cellIdentity.let { i ->
                ScannedCell("WCDMA", code({ i.mccString }) { i.mcc }, code({ i.mncString }) { i.mnc }, i.cid.orNull()?.toLong(), i.lac.orNull(),
                    i.psc.orNull(), i.uarfcn.orNull(), v.cellSignalStrength.dbm.orDefaultDbm(), v.isRegistered)
            }
            is CellInfoCdma -> ScannedCell("CDMA", cid = v.cellIdentity.basestationId.orNull()?.toLong(),
                area = v.cellIdentity.networkId.orNull(), pci = v.cellIdentity.systemId.orNull(),
                dbm = v.cellSignalStrength.dbm.orDefaultDbm(), registered = v.isRegistered)
            else -> if (Build.VERSION.SDK_INT >= 29 && v is CellInfoNr) (v.cellIdentity as CellIdentityNr).let { i ->
                val nrSig = v.cellSignalStrength as CellSignalStrengthNr
                ScannedCell("NR", i.mccString.orEmpty(), i.mncString.orEmpty(), i.nci.takeIf { it != Long.MAX_VALUE }, i.tac.orNull(),
                    i.pci.orNull(), i.nrarfcn.orNull(), nrSig.ssRsrp.orNull() ?: nrSig.csiRsrp.orNull() ?: nrSig.dbm.orDefaultDbm(), v.isRegistered)
            } else null
        }
    } catch (_: Exception) {
        null
    }
}
