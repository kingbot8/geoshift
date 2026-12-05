package app.geoshift.xposed

import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import android.os.SystemClock
import app.geoshift.core.SimConfig
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Which apps the simulation applies to: every app, or only the chosen packages. System uids (below
 * 10000) are never "chosen". Works in any hooked process with a Context for the package manager.
 */
object AppScope {
    private class Cache(val packages: List<String>, val set: Set<String>, val at: Long) {
        val uids = ConcurrentHashMap<Int, Boolean>()
    }

    @Volatile private var cache = Cache(emptyList(), emptySet(), 0L)
    /** Uids are reused after an uninstall, so answers are refreshed now and then. */
    private const val CACHE_MS = 60_000L

    private fun current(c: SimConfig): Cache {
        val now = SystemClock.elapsedRealtime()
        val cur = cache
        if (cur.packages === c.packages && now - cur.at <= CACHE_MS) return cur
        return Cache(c.packages, c.packages.toHashSet(), now).also { cache = it }
    }

    /** Whether the simulation applies to [uid]. An unknown owner (uid < 0) is not chosen. */
    fun covers(c: SimConfig, uid: Int): Boolean = !c.selectedOnly || (uid >= 0 && listed(c, uid))

    /** Whether [uid] or [packageName] belongs to the selected scope. */
    fun covers(c: SimConfig, uid: Int, packageName: String?): Boolean =
        !c.selectedOnly || (uid >= 0 && listed(c, uid)) || listed(c, packageName)

    fun listed(c: SimConfig, packageName: String?) = packageName != null && packageName in current(c).set

    fun listed(c: SimConfig, uid: Int): Boolean {
        if (uid < 10000 || c.packages.isEmpty()) return false
        val cur = current(c)
        cur.uids[uid]?.let { return it }
        val ctx = Contexts.get() ?: return false // Unknown yet: do not cache.
        val token = Binder.clearCallingIdentity()
        val result = try {
            val pm = ctx.packageManager
            val names = pm.getPackagesForUid(uid)?.takeIf { it.isNotEmpty() }
                ?: if (uid >= 100_000) pm.getPackagesForUid(uid % 100_000) else null
            names?.any { it in cur.set } == true
        } catch (e: Throwable) {
            Log.w("AppScope.listed($uid) failed", e)
            return false
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        cur.uids[uid] = result
        return result
    }
}

/**
 * Remembers which app registered each callback Binder, so a hook on a callback proxy (where the
 * receiving app is otherwise unknown) can tell whose callback it is. Filled by hooking the service
 * methods apps call to register callbacks, where the Binder caller is the app.
 */
object CallbackOwners {
    private val owners = Collections.synchronizedMap(WeakHashMap<IBinder, Int>())
    private val ownerPackages = Collections.synchronizedMap(WeakHashMap<IBinder, String>())
    private val remoteFields = ConcurrentHashMap<Class<*>, Field>()

    /** Hooks every method of [service] that takes a callback interface; [registered] runs after each. Returns the count. */
    fun watch(hooks: Hooker, service: Class<*>?, registered: ((Method, Int) -> Unit)? = null): Int {
        if (service == null) return 0
        var count = 0
        for (m in service.declaredMethods) {
            if (Modifier.isAbstract(m.modifiers) || m.parameterTypes.none { IInterface::class.java.isAssignableFrom(it) }) continue
            try {
                hooks.around(m, before = { call ->
                    val uid = callerUid(call.args)
                    val pkg = callerPackage(call.args)
                    for (a in call.args) if (a is IInterface) record(a, uid, pkg)
                }, after = { call ->
                    registered?.invoke(m, callerUid(call.args))
                })
                count++
            } catch (e: Throwable) {
                Log.w("owner hook ${m.name}", e)
            }
        }
        return count
    }

    /** The app behind a call: an AttributionSource / CallerIdentity argument if present, else the Binder caller. */
    private fun callerUid(args: Array<Any?>): Int {
        for (a in args) {
            if (a == null) continue
            val cls = a.javaClass.name
            if (cls == "android.content.AttributionSource" || cls.endsWith("CallerIdentity")) {
                (Reflect.callOrNull(a, "getUid") as? Int)?.let { return it }
            }
        }
        return Binder.getCallingUid()
    }

    private fun callerPackage(args: Array<Any?>): String? {
        for (a in args) {
            if (a == null) continue
            val cls = a.javaClass.name
            if (cls == "android.content.AttributionSource" || cls.endsWith("CallerIdentity")) {
                val pkg = (Reflect.callOrNull(a, "getPackageName") as? String)
                    ?: (Reflect.getOrNull(a, "mPackageName") as? String)
                if (!pkg.isNullOrEmpty()) return pkg
            }
        }
        return null
    }

    private fun binderOf(proxy: Any?): IBinder? {
        if (proxy == null) return null
        if (proxy is IBinder) return proxy
        var binder: IBinder? = null
        if (proxy is IInterface) binder = runCatching { proxy.asBinder() }.getOrNull()
        if (binder == null) {
            val f = remoteFields.getOrPut(proxy.javaClass) {
                Reflect.field(proxy.javaClass, "mRemote") ?: return null
            }
            binder = runCatching { f.get(proxy) as? IBinder }.getOrNull()
        }
        return binder
    }

    fun recordBinder(binder: IBinder?, uid: Int, packageName: String? = null) {
        if (binder == null) return
        if (uid >= 0) owners[binder] = uid
        if (!packageName.isNullOrEmpty()) ownerPackages[binder] = packageName
    }

    fun record(callback: IInterface, uid: Int, packageName: String? = null) {
        recordBinder(runCatching { callback.asBinder() }.getOrNull(), uid, packageName)
    }

    /** Owner uid of a callback proxy (IXxx$Stub$Proxy or any IInterface), or -1 when unknown. */
    fun ownerOf(proxy: Any?): Int = binderOf(proxy)?.let { owners[it] } ?: -1

    /** Owner package name of a callback proxy when recorded, or null. */
    fun packageOf(proxy: Any?): String? = binderOf(proxy)?.let { ownerPackages[it] }

    internal fun resetForTest() {
        owners.clear()
        ownerPackages.clear()
        remoteFields.clear()
    }
}
