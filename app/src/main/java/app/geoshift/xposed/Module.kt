package app.geoshift.xposed

import android.os.Build
import app.geoshift.BuildConfig
import app.geoshift.xposed.system.SystemSide
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam

/**
 * Module entry (META-INF/xposed/java_init.list). Scope: system_server ("system"), the phone process
 * and the Bluetooth process. Ordinary apps get no hooks: system_server covers them.
 */
class Module : XposedModule() {
    private var process = ""
    private var installed = false

    private fun deviceBanner(): String =
        "Geoshift ${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) · ${Build.MANUFACTURER} ${Build.MODEL} SDK ${Build.VERSION.SDK_INT} (${Build.DISPLAY})"

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        try {
            process = param.processName
            Log.xposed = this
            Diag.processName = process
            Diag.isSystemServer = param.isSystemServer
            if ((frameworkProperties and XposedInterface.PROP_CAP_REMOTE) == 0L)
                Log.w("framework has no remote preferences; Geoshift cannot receive its configuration")
            Sim.start(this)
        } catch (e: Throwable) {
            Log.e("onModuleLoaded failed in $process", e)
            Diag.recordHookError("lifecycle", null, e)
        }
    }

    override fun onSystemServerStarting(param: SystemServerStartingParam) {
        if (installed) return
        installed = true
        try {
            Log.i("system_server: ${frameworkName} ${frameworkVersion} API $apiVersion · ${deviceBanner()}")
            SystemSide(Hooker(this), param.classLoader).install()
        } catch (e: Throwable) {
            Log.e("onSystemServerStarting failed in $process", e)
            Diag.recordHookError("lifecycle", null, e)
        }
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (installed) return
        try {
            val hooks = Hooker(this)
            when {
                process == "com.android.phone" -> {
                    installed = true
                    Log.i("phone process: ${frameworkName} ${frameworkVersion} API $apiVersion · ${deviceBanner()}")
                    PhoneSide(hooks, param.classLoader).install()
                }
                process in BLUETOOTH -> {
                    installed = true
                    Log.i("bluetooth process ($process): ${frameworkName} ${frameworkVersion} API $apiVersion · ${deviceBanner()}")
                    BluetoothSide(hooks, param.classLoader).install()
                }
            }
        } catch (e: Throwable) {
            Log.e("onPackageReady failed in $process", e)
            Diag.recordHookError("lifecycle", null, e)
        }
    }

    private companion object {
        /** The Bluetooth stack: AOSP / most ROMs, and the Google build on Pixel and the emulator. */
        val BLUETOOTH = setOf("com.android.bluetooth", "com.google.android.bluetooth")
    }
}
