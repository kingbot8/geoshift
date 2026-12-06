package app.geoshift.xposed

import android.app.PendingIntent
import android.os.Binder
import android.os.Bundle
import android.os.SystemClock
import app.geoshift.core.SimConfig
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Phone process (scope "电话服务"): answers direct cell queries from apps with the simulated cells, or
 * none, so no app scope is needed.
 */
class PhoneSide(private val hooks: Hooker, private val loader: ClassLoader) {
    private val classes = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val ownUidCache = ConcurrentHashMap<Int, Pair<Boolean, Long>>()

    private fun cells(): SimConfig? {
        Sim.pullFromSystemServerAsync()
        return Sim.config.takeIf { it.cellsOn }
    }
    private fun report(ok: Boolean, stage: String, detail: String, error: Throwable? = null) =
        Diag.report("phone", ok, stage, detail, error)

    /** Exempts Geoshift itself so scanning real nearby cells works even while cell simulation is enabled. */
    private fun isOwnUid(uid: Int): Boolean {
        if (uid < 10000 || uid % 100000 < 10000) return false
        val now = SystemClock.elapsedRealtime()
        ownUidCache[uid]?.let { (hit, at) -> if (now - at < 60_000L) return hit }
        val pm = Contexts.get()?.packageManager ?: return false
        val token = Binder.clearCallingIdentity()
        val matched = try {
            app.geoshift.xposed.system.SystemSide.isSelfUid(
                uid = uid,
                packagesForUid = { targetUid -> runCatching { pm.getPackagesForUid(targetUid) }.getOrNull() },
                primarySelfUid = { runCatching { pm.getApplicationInfo(Bridge.SELF, 0).uid }.getOrNull() },
            )
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        if (ownUidCache.size > 256) ownUidCache.clear()
        ownUidCache[uid] = matched to now
        return matched
    }

    fun install() {
        var n = 0
        for (name in listOf("com.android.phone.PhoneInterfaceManager", "com.android.phone.HwPhoneInterfaceManager"))
            n += hookClass(Reflect.classOrNull(name, loader))
        // OEM ROMs may publish a subclass that overrides these queries: hook the class of the object
        // actually registered as "phone", now or when it registers.
        try {
            val sm = Class.forName("android.os.ServiceManager")
            Reflect.callStatic(sm, "checkService", "phone")?.let { n += hookChain(it.javaClass) }
            hooks.declared(sm, "addService") { m ->
                hooks.after(m) { call ->
                    if (call.args.size > 1 && call.args[0] == "phone" && call.args[1] != null) {
                        val added = hookChain(call.args[1]!!.javaClass)
                        if (added > 0) report(true, "installed", "电话服务基站入口已安装（注册对象 $added 处）")
                    }
                }
            }
        } catch (e: Throwable) {
            Log.e("phone service lookup", e)
        }
        Log.i("phone cell hooks: $n")
        report(n > 0, if (n > 0) "installed" else "error", if (n > 0) "电话服务基站入口已安装（$n 处）" else "电话服务未找到基站查询入口")
        reportMissing()
        Sim.pullFromSystemServerAsync(0L)
    }

    private fun reportMissing() {
        if (Reflect.missing.isNotEmpty())
            Diag.report("missing_phone", false, "error", Reflect.missing.entries.joinToString("；") { "${it.key}（${it.value}）" })
    }

    /** Hooks every class from the published service up to (not including) the framework stub. */
    private fun hookChain(type: Class<*>): Int {
        var n = 0
        var c: Class<*>? = type
        while (c != null && c != Any::class.java && !c.name.startsWith("android.") && !c.name.startsWith("com.android.internal.")) {
            n += hookClass(c)
            c = c.superclass
        }
        return n
    }

    private fun hookClass(type: Class<*>?): Int {
        if (type == null || !classes.add(type)) return 0
        var n = 0
        for (name in listOf(
            "getAllCellInfo", "getCellLocation", "getNeighboringCellInfo",
            "getServiceStateForSlot", "getServiceStateForSubscriber",
            "getSignalStrength", "getTelephonyDisplayInfo",
            "getDataNetworkTypeForSubscriber", "getVoiceNetworkTypeForSubscriber",
            "getNetworkTypeForSubscriber", "getDataNetworkType", "getVoiceNetworkType", "getNetworkType",
        ))
            n += hooks.declared(type, name) { m ->
                hooks.after(m) { call -> answer(m, call) }
                hooks.deoptimize(m)
            }
        for (name in listOf("requestCellInfoUpdate", "requestCellInfoUpdateWithWorkSource"))
            n += hooks.declared(type, name) { m -> hooks.before(m, ::refresh) }
        return n
    }

    private fun answer(m: Method, call: Call) {
        val uid = Binder.getCallingUid()
        if (uid < 10000 || isOwnUid(uid)) return
        val c = cells() ?: return
        if (!AppScope.covers(c, uid)) return
        try {
            val type = m.returnType
            when {
                List::class.java.isAssignableFrom(type) -> {
                    val fake = if (m.name == "getAllCellInfo") Fakes.cellsOrEmpty(c) else ArrayList<Any>()
                    call.result = fake
                    report(true, "read", if (fake.isEmpty()) "电话服务已隐藏真实基站：${m.name}" else "电话服务已替换为模拟基站（${fake.size} 个小区）：${m.name}")
                    return
                }
                type == Bundle::class.java -> call.result = Bundle()
                type.name == "android.telephony.ServiceState" -> call.result = call.result?.let { Fakes.serviceState(it, c) } ?: return
                type.name == "android.telephony.SignalStrength" -> call.result = call.result?.let { Fakes.signalStrength(it, c) } ?: return
                type.name == "android.telephony.TelephonyDisplayInfo" -> call.result = call.result?.let { Fakes.displayInfo(it, c) } ?: return
                type == Integer.TYPE && m.name.contains("NetworkType") -> {
                    val netType = Fakes.networkTypeFor(c) ?: return
                    call.result = netType
                    return
                }
                m.name == "getCellLocation" -> call.result = Fakes.cellIdentityOrEmpty(c)
                else -> return
            }
            report(true, "read", "电话服务已替换基站查询：${m.name}")
        } catch (e: Throwable) {
            Log.e("phone ${m.name} failed", e)
            call.result = null
            report(false, "error", "电话服务基站查询替换失败，已阻止返回真实数据：${e.javaClass.simpleName}", e)
        }
    }

    /** An app asks the modem for fresh cells: answer its callback with the simulated ones, skip the modem. */
    private fun refresh(call: Call) {
        val uid = Binder.getCallingUid()
        if (uid < 10000 || isOwnUid(uid)) return
        val c = cells() ?: return
        if (!AppScope.covers(c, uid)) return
        val callback = call.args.firstOrNull { it != null && implements(it.javaClass, "android.telephony.ICellInfoCallback") } ?: return
        try {
            val fake = Fakes.cellsOrEmpty(c)
            Reflect.call(callback, "onCellInfo", fake)
            call.drop()
            report(true, "read", if (fake.isEmpty()) "电话服务已隐藏基站刷新回调" else "电话服务已替换基站刷新回调（${fake.size} 个小区）")
        } catch (e: Throwable) {
            Log.e("phone refresh callback failed", e)
            call.drop()
            report(false, "error", "基站刷新回调替换失败，已阻止真实请求：${e.javaClass.simpleName}", e)
        }
    }

    private fun implements(type: Class<*>, name: String): Boolean {
        var c: Class<*>? = type
        while (c != null) {
            if (c.interfaces.any { it.name == name }) return true
            c = c.superclass
        }
        return false
    }
}

/**
 * Bluetooth process (scope "蓝牙"): while the environment is hidden, apps receive no Bluetooth LE scan
 * results, because location SDKs look nearby beacons up to find the real position. Connected devices
 * keep working; classic discovery (pairing in Settings) is untouched.
 */
class BluetoothSide(private val hooks: Hooker, private val loader: ClassLoader) {
    private val drops = AtomicLong()
    private val unknown = AtomicLong()
    @Volatile private var lastDropReport = 0L

    private fun report(ok: Boolean, stage: String, detail: String) = Diag.report("bluetooth", ok, stage, detail)

    fun install() {
        var n = 0
        Reflect.classOrNull("android.bluetooth.le.IScannerCallback\$Stub\$Proxy", loader)?.let { proxy ->
            for (name in listOf("onScanResult", "onBatchScanResults", "onFoundOrLost"))
                n += hooks.declared(proxy, name) { m -> hooks.before(m) { drop(it, CallbackOwners.ownerOf(it.thisObject)) } }
        }
        // PendingIntent scans; the class holding them moved between versions. The same classes
        // register scan callbacks, which tells whose callback each proxy is.
        for (name in listOf("com.android.bluetooth.le_scan.TransitionalScanHelper", "com.android.bluetooth.le_scan.ScanController",
            "com.android.bluetooth.gatt.GattService")) {
            val type = Reflect.classOrNull(name, loader) ?: continue
            n += hooks.declared(type, "sendResultsByPendingIntent") { m -> hooks.before(m) { drop(it, pendingOwner(it.args)) } }
            CallbackOwners.watch(hooks, type)
            runCatching { type.declaredClasses.forEach { CallbackOwners.watch(hooks, it) } }
        }
        Log.i("bluetooth scan hooks: $n")
        report(n > 0, if (n > 0) "installed" else "error", if (n > 0) "蓝牙扫描入口已安装（$n 处）" else "蓝牙进程未找到扫描结果入口")
    }

    private fun drop(call: Call, uid: Int) {
        Sim.pullFromSystemServerAsync()
        val c = Sim.config.takeIf { it.environmentHidden } ?: return
        if (uid < 0 && c.selectedOnly) {
            val n = unknown.incrementAndGet()
            if (n == 1L || (n and (n - 1)) == 0L) report(false, "error", "蓝牙扫描归属未知 $n 次；无法确认是否为选中应用")
        }
        if (!AppScope.covers(c, uid)) return
        call.drop()
        val n = drops.incrementAndGet()
        val now = SystemClock.elapsedRealtime()
        if (now - lastDropReport < 3000) return
        lastDropReport = now
        report(true, "read", "已拦截蓝牙扫描结果 $n 次")
    }

    private fun pendingOwner(args: Array<Any?>): Int {
        for (a in args) {
            if (a == null) continue
            val pi = a as? PendingIntent ?: Reflect.getOrNull(a, "intent") as? PendingIntent ?: continue
            return pi.creatorUid
        }
        return -1
    }
}
