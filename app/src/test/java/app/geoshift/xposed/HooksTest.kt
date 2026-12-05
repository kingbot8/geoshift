package app.geoshift.xposed

import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.ParcelFileDescriptor
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Method

class HooksTest {

    @Suppress("unused")
    private class Target {
        fun voidMethod(value: String?) {}
        fun valueMethod(value: String?): String = "ret:$value"
    }

    private val voidMethod: Method = Target::class.java.getDeclaredMethod("voidMethod", String::class.java)
    private val valueMethod: Method = Target::class.java.getDeclaredMethod("valueMethod", String::class.java)

    private class FakeChain(
        private val exec: Executable,
        private val receiver: Any?,
        private val initialArgs: List<Any?>,
        private val impl: (Array<Any?>) -> Any?,
    ) : XposedInterface.Chain {
        var zeroArgProceedCount = 0
        var arrayArgProceedCount = 0
        val passedArgs = ArrayList<List<Any?>>()

        override fun getExecutable(): Executable = exec
        override fun getThisObject(): Any? = receiver
        override fun getArgs(): List<Any?> = initialArgs
        override fun getArg(index: Int): Any? = initialArgs[index]

        override fun proceed(): Any? {
            zeroArgProceedCount++
            val arr = initialArgs.toTypedArray()
            passedArgs.add(arr.toList())
            return impl(arr)
        }

        override fun proceed(args: Array<Any?>): Any? {
            arrayArgProceedCount++
            passedArgs.add(args.toList())
            return impl(args)
        }

        override fun proceedWith(thisObject: Any): Any? = proceed()
        override fun proceedWith(thisObject: Any, args: Array<Any?>): Any? = proceed(args)
    }

    private class FakeXposed : XposedInterface {
        var lastHooker: XposedInterface.Hooker? = null
        val logs = ArrayList<Triple<Int, String, Throwable?>>()

        override fun getFrameworkName(): String = "Fake"
        override fun getFrameworkVersion(): String = "1.0"
        override fun getFrameworkVersionCode(): Long = 1L
        override fun getFrameworkProperties(): Long = XposedInterface.PROP_CAP_SYSTEM or XposedInterface.PROP_CAP_REMOTE

        override fun hook(origin: Executable): XposedInterface.HookBuilder = object : XposedInterface.HookBuilder {
            override fun setPriority(priority: Int) = this
            override fun setExceptionMode(mode: XposedInterface.ExceptionMode) = this
            override fun setId(id: String?) = this
            override fun intercept(hooker: XposedInterface.Hooker): XposedInterface.HookHandle {
                lastHooker = hooker
                return object : XposedInterface.HookHandle {
                    override fun getExecutable(): Executable = origin
                    override fun unhook() {}
                    override fun getId(): String? = null
                    override fun replaceHook(hooker: XposedInterface.Hooker) = this
                }
            }
        }

        override fun hookClassInitializer(origin: Class<*>): XposedInterface.HookBuilder =
            throw UnsupportedOperationException()

        override fun deoptimize(executable: Executable): Boolean = true

        override fun getInvoker(method: Method): XposedInterface.Invoker<*, Method> =
            throw UnsupportedOperationException()

        override fun <T : Any?> getInvoker(constructor: Constructor<T>): XposedInterface.CtorInvoker<T> =
            throw UnsupportedOperationException()

        override fun log(priority: Int, tag: String?, msg: String) {
            logs.add(Triple(priority, "$tag: $msg", null))
        }

        override fun log(priority: Int, tag: String?, msg: String, tr: Throwable?) {
            logs.add(Triple(priority, "$tag: $msg", tr))
        }

        override fun getModuleApplicationInfo(): ApplicationInfo = ApplicationInfo()
        override fun getRemotePreferences(name: String): SharedPreferences = throw UnsupportedOperationException()
        override fun listRemoteFiles(): Array<String> = emptyArray()
        override fun openRemoteFile(name: String): ParcelFileDescriptor = throw UnsupportedOperationException()
    }

    private lateinit var xposed: FakeXposed
    private lateinit var hooker: Hooker

    @Before
    fun setUp() {
        xposed = FakeXposed()
        Log.xposed = xposed
        Diag.resetForTest()
        hooker = Hooker(xposed)
    }

    @After
    fun tearDown() {
        Log.xposed = null
        Diag.resetForTest()
    }

    @Test
    fun beforeAndAroundReadingArgsOnVoidMethodProceedExactlyOnce() {
        var beforeSawArgs = 0
        hooker.before(voidMethod) { call ->
            beforeSawArgs = call.args.size
        }
        val chain1 = FakeChain(voidMethod, Target(), listOf("orig")) { null }
        val res1 = xposed.lastHooker!!.intercept(chain1)
        assertNull(res1)
        assertEquals(1, beforeSawArgs)
        assertEquals(1, chain1.arrayArgProceedCount)
        assertEquals(0, chain1.zeroArgProceedCount)

        var aroundBeforeSaw = 0
        var aroundAfterSaw = false
        hooker.around(
            voidMethod,
            before = { call -> aroundBeforeSaw = call.args.size },
            after = { aroundAfterSaw = true },
        )
        val chain2 = FakeChain(voidMethod, Target(), listOf("orig")) { null }
        val res2 = xposed.lastHooker!!.intercept(chain2)
        assertNull(res2)
        assertEquals(1, aroundBeforeSaw)
        assertTrue(aroundAfterSaw)
        assertEquals(1, chain2.arrayArgProceedCount)
        assertEquals(0, chain2.zeroArgProceedCount)
    }

    @Test
    fun mutatingCallArgsOnVoidMethodProceedsOnceWithModifiedArgsOnly() {
        hooker.before(voidMethod) { call ->
            call.args[0] = "fake"
        }
        val chain = FakeChain(voidMethod, Target(), listOf("real")) { null }
        xposed.lastHooker!!.intercept(chain)
        assertEquals(1, chain.arrayArgProceedCount)
        assertEquals(0, chain.zeroArgProceedCount)
        assertEquals(listOf(listOf<Any?>("fake")), chain.passedArgs)
    }

    @Test
    fun beforeAndAfterUsingOnlyCallArgProceedWithZeroArgExactlyOnce() {
        var readArg: Any? = null
        hooker.before(voidMethod) { call ->
            readArg = call.arg(0)
        }
        val chain1 = FakeChain(voidMethod, Target(), listOf("hello")) { null }
        xposed.lastHooker!!.intercept(chain1)
        assertEquals("hello", readArg)
        assertEquals(1, chain1.zeroArgProceedCount)
        assertEquals(0, chain1.arrayArgProceedCount)

        var afterArg: Any? = null
        hooker.after(valueMethod) { call ->
            afterArg = call.arg(0)
            call.result = "override"
        }
        val chain2 = FakeChain(valueMethod, Target(), listOf("hello")) { "orig" }
        val res = xposed.lastHooker!!.intercept(chain2)
        assertEquals("hello", afterArg)
        assertEquals("override", res)
        assertEquals(1, chain2.zeroArgProceedCount)
        assertEquals(0, chain2.arrayArgProceedCount)
    }

    @Test
    fun settingCallArgToNullDoesNotFallBackToOriginalChainArg() {
        var readBack: Any? = "sentinel"
        hooker.before(voidMethod) { call ->
            call.args[0] = null
            readBack = call.arg(0)
        }
        val chain = FakeChain(voidMethod, Target(), listOf("real")) { null }
        xposed.lastHooker!!.intercept(chain)
        assertNull(readBack)
        assertEquals(listOf(listOf<Any?>(null)), chain.passedArgs)
    }

    @Test
    fun hookCallbackExceptionsAreLoggedAndSafelyRecovered() {
        hooker.before(valueMethod) {
            throw IllegalStateException("before boom")
        }
        val chainBefore = FakeChain(valueMethod, Target(), listOf("real")) { args -> "ok:${args[0]}" }
        assertEquals("ok:real", xposed.lastHooker!!.intercept(chainBefore))
        assertEquals(1, chainBefore.zeroArgProceedCount)
        assertEquals(1L, Diag.hookErrorCount.get())
        assertTrue(Diag.lastHookError.contains("before"))
        assertTrue(Diag.lastHookError.contains("IllegalStateException"))

        hooker.after(valueMethod) {
            throw IllegalArgumentException("after boom")
        }
        val chainAfter = FakeChain(valueMethod, Target(), listOf("real")) { args -> "ok:${args[0]}" }
        assertEquals("ok:real", xposed.lastHooker!!.intercept(chainAfter))
        assertEquals(1, chainAfter.zeroArgProceedCount)
        assertEquals(2L, Diag.hookErrorCount.get())
        assertTrue(Diag.lastHookError.contains("after"))

        hooker.around(
            valueMethod,
            before = { throw UnsupportedOperationException("around-before boom") },
            after = { },
        )
        val chainAroundBefore = FakeChain(valueMethod, Target(), listOf("real")) { args -> "ok:${args[0]}" }
        assertEquals("ok:real", xposed.lastHooker!!.intercept(chainAroundBefore))
        assertEquals(1, chainAroundBefore.zeroArgProceedCount)
        assertEquals(3L, Diag.hookErrorCount.get())

        hooker.around(
            valueMethod,
            before = { },
            after = { throw IllegalStateException("around-after boom") },
        )
        val chainAroundAfter = FakeChain(valueMethod, Target(), listOf("real")) { args -> "ok:${args[0]}" }
        assertEquals("ok:real", xposed.lastHooker!!.intercept(chainAroundAfter))
        assertEquals(1, chainAroundAfter.zeroArgProceedCount)
        assertEquals(4L, Diag.hookErrorCount.get())
        assertTrue(xposed.logs.any { it.first == android.util.Log.ERROR })
    }

    @Test
    fun originalMethodExceptionsPropagateWithoutRecordingHookError() {
        val originalFailure = IllegalStateException("original service error")

        hooker.before(valueMethod) { call -> call.arg(0) }
        val c1 = FakeChain(valueMethod, Target(), listOf("x")) { throw originalFailure }
        var caught1: Throwable? = null
        try {
            xposed.lastHooker!!.intercept(c1)
        } catch (t: Throwable) {
            caught1 = t
        }
        assertTrue(caught1 === originalFailure)
        assertEquals(0L, Diag.hookErrorCount.get())

        hooker.after(valueMethod) { call -> call.result = "should-not-run" }
        val c2 = FakeChain(valueMethod, Target(), listOf("x")) { throw originalFailure }
        var caught2: Throwable? = null
        try {
            xposed.lastHooker!!.intercept(c2)
        } catch (t: Throwable) {
            caught2 = t
        }
        assertTrue(caught2 === originalFailure)
        assertEquals(0L, Diag.hookErrorCount.get())

        hooker.around(valueMethod, before = { call -> call.args }, after = { })
        val c3 = FakeChain(valueMethod, Target(), listOf("x")) { throw originalFailure }
        var caught3: Throwable? = null
        try {
            xposed.lastHooker!!.intercept(c3)
        } catch (t: Throwable) {
            caught3 = t
        }
        assertTrue(caught3 === originalFailure)
        assertEquals(0L, Diag.hookErrorCount.get())
    }
}
