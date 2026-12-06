package app.geoshift.xposed.system

import android.os.Binder
import android.os.SystemClock
import app.geoshift.core.SimConfig
import app.geoshift.xposed.AppScope
import app.geoshift.xposed.Diag
import app.geoshift.xposed.Fakes
import app.geoshift.xposed.Hooker
import app.geoshift.xposed.Log
import app.geoshift.xposed.Reflect
import app.geoshift.xposed.Sim
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Rewrites Wi-Fi replies to apps: scans show only the simulated access point (or nothing), the
 * connection names the simulated one or a hidden BSSID. Covers WifiManager and the Wi-Fi details apps
 * read from ConnectivityManager network capabilities. The radio is untouched.
 */
class WifiHooks(private val hooks: Hooker, private val loader: ClassLoader, private val isOwnUid: (Int) -> Boolean) {
    private val implementation = "com.android.server.wifi.WifiServiceImpl"
    // Android 14+ repackages ConnectivityService inside the Tethering module.
    private val connectivity = listOf("android.net.connectivity.com.android.server.ConnectivityService", "com.android.server.ConnectivityService")
    private val installed = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    @Volatile private var wifiFound = false
    private val classLoading = AtomicReference<XposedInterface.HookHandle?>(null)

    private fun unhookClassLoading() {
        classLoading.getAndSet(null)?.let { runCatching { it.unhook() } }
    }

    private fun report(ok: Boolean, stage: String, detail: String, error: Throwable? = null) =
        Diag.report("wifi", ok, stage, detail, error)

    /** The config when this app should see simulated Wi-Fi. */
    private fun activeFor(uid: Int): SimConfig? {
        if (uid < 10000 || isOwnUid(uid)) return null
        val c = Sim.config
        if (!c.wifiOn || !AppScope.covers(c, uid)) return null
        return c
    }

    fun install() {
        // Wi-Fi lives in an APEX loaded after system_server starts; watching class loads stays only until it is found
        // (or at most 60 s after install, so an unusual ROM never pays a permanent loadClass hook cost).
        val deadline = SystemClock.elapsedRealtime() + 60_000L
        val loadClass = ClassLoader::class.java.getDeclaredMethod("loadClass", String::class.java, java.lang.Boolean.TYPE)
        val handle = hooks.after(loadClass) { call ->
            if (call.arg(0) == implementation) {
                (call.result as? Class<*>)?.let { installService(it) }
            } else if (SystemClock.elapsedRealtime() > deadline) {
                unhookClassLoading()
            }
        }
        classLoading.set(handle)
        if (wifiFound) unhookClassLoading()
        Reflect.classOrNull("com.android.server.SystemServiceManager", loader)?.let { manager ->
            hooks.declared(manager, "startService") { m ->
                if (m.parameterTypes.firstOrNull() == Class::class.java) hooks.before(m) { call ->
                    val service = call.arg(0) as? Class<*> ?: return@before
                    if (service.name.startsWith("com.android.server.wifi.") || service.name.startsWith("com.android.server.ConnectivityServiceInitializer"))
                        discover(service.classLoader)
                }
            }
        }
        // The object actually published as "wifi" may be an OEM subclass overriding the AOSP methods.
        Reflect.classOrNull("android.os.ServiceManager", loader)?.let { sm ->
            runCatching { Reflect.callStatic(sm, "checkService", "wifi") }.getOrNull()?.let { installPublished(it.javaClass) }
            hooks.declared(sm, "addService") { m ->
                hooks.after(m) { call ->
                    if (call.argCount > 1 && call.arg(0) == "wifi" && call.arg(1) != null) installPublished(call.arg(1)!!.javaClass)
                }
            }
        }
        discover(loader)
        if (!wifiFound) report(true, "waiting", "等待系统 Wi-Fi 服务加载")
    }

    private fun discover(cl: ClassLoader?) {
        Reflect.classOrNull(implementation, cl)?.let { installService(it) }
        for (name in connectivity) Reflect.classOrNull(name, cl)?.let { installConnectivity(it) }
    }

    private fun installPublished(type: Class<*>) {
        var c: Class<*>? = type
        while (c != null && c != Any::class.java && !c.name.startsWith("android.os.")) {
            if (c.declaredMethods.any { it.name == "getScanResults" || it.name == "getConnectionInfo" || it.name == "getMatchingScanResults" }) {
                installService(c)
            }
            c = c.superclass
        }
    }

    private fun installService(type: Class<*>) {
        if (!installed.add(type)) return
        val scans = hooks.declared(type, "getScanResults") { m ->
            hooks.after(m) { call ->
                val c = activeFor(Binder.getCallingUid()) ?: return@after
                if (call.result == null) return@after
                try {
                    val results = Fakes.scanResults(c)
                    call.result = listReply(m, results)
                    report(true, "read", if (results.isEmpty()) "扫描结果已隐藏真实 Wi-Fi" else "扫描结果已替换为模拟 Wi-Fi（${results.size} 个热点）")
                } catch (e: Throwable) {
                    Log.e("wifi getScanResults failed", e)
                    call.result = runCatching { listReply(m, emptyList<Any>()) }.getOrNull()
                    report(false, "error", "扫描替换失败，已阻止返回真实结果：${e.javaClass.simpleName}", e)
                }
            }
            hooks.deoptimize(m)
        }
        hooks.declared(type, "getConnectionInfo") { m ->
            hooks.after(m) { call ->
                val c = activeFor(Binder.getCallingUid()) ?: return@after
                val original = call.result ?: return@after
                try {
                    call.result = Fakes.disguiseWifiInfo(original, c.wifi, c.noiseSeed)
                    report(true, "read", if (c.wifi == null) "连接身份已隐藏" else "连接信息已替换为模拟 Wi-Fi")
                } catch (e: Throwable) {
                    Log.e("wifi getConnectionInfo failed", e)
                    // Apps rarely null-check getConnectionInfo(); an empty WifiInfo hides the AP without crashing them.
                    call.result = runCatching { Fakes.blankWifiInfo(original) }.getOrNull()
                    report(false, "error", "连接信息替换失败，已阻止返回真实结果：${e.javaClass.simpleName}", e)
                }
            }
            hooks.deoptimize(m)
        }
        hooks.declared(type, "getMatchingScanResults") { m ->
            hooks.after(m) { call ->
                activeFor(Binder.getCallingUid()) ?: return@after
                if (call.result == null) return@after
                try {
                    call.result = if (Map::class.java.isAssignableFrom(m.returnType)) HashMap<Any, Any>() else listReply(m, emptyList())
                } catch (e: Throwable) {
                    Log.e("wifi getMatchingScanResults failed", e)
                    call.result = null
                }
            }
            hooks.deoptimize(m)
        }
        if (scans > 0) {
            wifiFound = true
            unhookClassLoading()
            report(true, "installed", "系统 Wi-Fi 入口已安装，等待应用读取")
        } else if (type.name == implementation) {
            Reflect.recordMissing("WifiServiceImpl.getScanResults", "Wi-Fi")
        }
    }

    /**
     * ConnectivityService decides per app whether network capabilities keep Wi-Fi details. The uid is
     * an argument there because callbacks go out from a service thread, not a Binder call.
     */
    private fun installConnectivity(type: Class<*>) {
        if (!installed.add(type)) return
        val n = hooks.declared(type, "createWithLocationInfoSanitizedIfNecessaryWhenParceled") { m ->
            hooks.after(m) { call ->
                val nc = call.result ?: return@after
                var uid = -1
                for (i in 0 until call.argCount) {
                    val v = call.arg(i) as? Int ?: continue
                    if (v >= 10000) uid = v
                }
                if (uid < 10000) uid = Binder.getCallingUid()
                val c = activeFor(uid) ?: return@after
                try {
                    val info = Reflect.call(nc, "getTransportInfo") ?: return@after
                    if (info.javaClass.name != "android.net.wifi.WifiInfo") return@after
                    val copy = Reflect.newInstance(nc.javaClass, nc)
                    Reflect.call(copy, "setTransportInfo", null)
                    call.result = copy
                    Reflect.call(copy, "setTransportInfo", Fakes.disguiseWifiInfo(info, c.wifi, c.noiseSeed))
                    report(true, "read", "网络连接信息中的 Wi-Fi 已替换")
                } catch (e: Throwable) {
                    Log.e("connectivity wifi sanitize failed", e)
                    if (call.result === nc) call.result = null
                    report(false, "error", "网络连接信息替换失败，已阻止返回真实 Wi-Fi：${e.javaClass.simpleName}", e)
                }
            }
        }
        if (n == 0) Log.w("ConnectivityService sanitize entry not found in ${type.name}")
    }

    /** Wraps [items] in the declared reply type: a List, or an Android 15+ slice class with a List constructor. */
    @Suppress("UNCHECKED_CAST")
    private fun listReply(m: Method, items: List<Any>): Any {
        val type = m.returnType
        if (List::class.java.isAssignableFrom(type)) {
            if (type.isInstance(items)) return items
            return (type.getDeclaredConstructor().newInstance() as MutableList<Any>).apply { addAll(items) }
        }
        val ctor = type.getDeclaredConstructor(List::class.java)
        ctor.isAccessible = true
        return ctor.newInstance(items)
    }
}
