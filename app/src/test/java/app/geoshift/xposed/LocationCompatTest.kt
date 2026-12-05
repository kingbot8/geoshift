package app.geoshift.xposed

import android.location.Location
import android.os.IBinder
import android.os.IInterface
import app.geoshift.core.SimConfig
import app.geoshift.xposed.system.LocationCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy

class LocationCompatTest {
    @Before
    fun clearMissing() {
        Reflect.missing.clear()
        Reflect.missingAt.clear()
        CallbackOwners.resetForTest()
    }

    @After
    fun tearDown() {
        CallbackOwners.resetForTest()
    }

    @Suppress("unused")
    private class FakeIdentity(private val mUid: Int, private val mPackageName: String) {
        fun getUid(): Int = mUid
        fun getPackageName(): String = mPackageName
    }

    @Suppress("unused")
    private class FieldOnlyIdentity(val mUid: Int, val mPackageName: String)

    @Suppress("unused")
    private open class BaseRegWithMethod(private val id: FakeIdentity) {
        protected fun getIdentity(): FakeIdentity = id
    }

    private class ChildRegWithMethod(id: FakeIdentity) : BaseRegWithMethod(id)

    @Suppress("unused")
    private open class BaseRegWithFieldOnly(protected val mIdentity: FieldOnlyIdentity)

    private class ChildRegWithFieldOnly(id: FieldOnlyIdentity) : BaseRegWithFieldOnly(id)

    @Suppress("unused")
    private class RegWithCallerIdentity(private val caller: FakeIdentity) {
        fun getCallerIdentity(): FakeIdentity = caller
    }

    @Suppress("unused")
    private class RegWithoutIdentity {
        val mOther = 42
    }

    @Suppress("unused")
    private class LpmAosp14 {
        fun getLastLocation(flags: Int): Location? = null
    }

    @Suppress("unused")
    private class LpmVariantUnsafe {
        fun getLastLocationUnsafe(userId: Int, permissionLevel: Int): Location? = null
    }

    @Suppress("unused")
    private class LpmMissingLast {
        fun getLastLocationMetadata(): String = ""
    }

    @Test
    fun resolvesGetIdentityFromSuperclassWithoutPollutingMissing() {
        val reg = ChildRegWithMethod(FakeIdentity(10123, "com.example.maps"))
        val info = LocationCompat.resolveIdentity(reg)
        assertNotNull(info)
        assertEquals(10123, info!!.uid)
        assertEquals("com.example.maps", info.packageName)
        assertEquals("method:getIdentity", info.resolvedBy)
        assertTrue(Reflect.missing.isEmpty())
    }

    @Test
    fun fallsBackToFieldIdentityWhenGetIdentityMethodRemoved() {
        val reg = ChildRegWithFieldOnly(FieldOnlyIdentity(10456, "com.example.run"))
        val info = LocationCompat.resolveIdentity(reg)
        assertNotNull(info)
        assertEquals(10456, info!!.uid)
        assertEquals("com.example.run", info.packageName)
        assertEquals("field:mIdentity", info.resolvedBy)
        assertTrue(Reflect.missing.isEmpty())
    }

    @Test
    fun fallsBackToGetCallerIdentity() {
        val reg = RegWithCallerIdentity(FakeIdentity(10789, "com.example.caller"))
        val info = LocationCompat.resolveIdentity(reg)
        assertNotNull(info)
        assertEquals(10789, info!!.uid)
        assertEquals("com.example.caller", info.packageName)
        assertEquals("method:getCallerIdentity", info.resolvedBy)
    }

    @Test
    fun returnsNullWhenIdentityCompletelyAbsentWithoutPollutingMissing() {
        val info = LocationCompat.resolveIdentity(RegWithoutIdentity())
        assertNull(info)
        assertTrue(Reflect.missing.isEmpty())
    }

    @Test
    fun discoversStandardAndUnsafeLastLocationVariants() {
        val standard = LocationCompat.discoverLastLocationMethods(LpmAosp14::class.java)
        assertEquals(listOf("getLastLocation"), standard.map { it.name })

        val unsafe = LocationCompat.discoverLastLocationMethods(LpmVariantUnsafe::class.java)
        assertEquals(listOf("getLastLocationUnsafe"), unsafe.map { it.name })

        val missing = LocationCompat.discoverLastLocationMethods(LpmMissingLast::class.java)
        assertTrue(missing.isEmpty())
        val desc = LocationCompat.describeLocationCandidates(LpmMissingLast::class.java)
        assertTrue("Expected candidate method signature in diagnostic: $desc", desc.contains("getLastLocationMetadata"))
    }

    @Test
    fun recognizesGeoshiftUidAcrossSecondaryUsers() {
        // Secondary user (e.g. Second Space userId=10, appId=10234 -> uid=1010234)
        assertTrue(
            app.geoshift.xposed.system.SystemSide.isSelfUid(
                uid = 1_010_234,
                packagesForUid = { if (it == 1_010_234) arrayOf(Bridge.SELF) else null },
                primarySelfUid = { null },
            ),
        )
        // Fallback by appId when PackageManager only answers User 0
        assertTrue(
            app.geoshift.xposed.system.SystemSide.isSelfUid(
                uid = 99_910_234,
                packagesForUid = { if (it == 10_234) arrayOf(Bridge.SELF) else null },
                primarySelfUid = { 10_234 },
            ),
        )
        // System UID or another app in secondary space must NOT match
        assertTrue(
            !app.geoshift.xposed.system.SystemSide.isSelfUid(
                uid = 1_001_000,
                packagesForUid = { arrayOf(Bridge.SELF) },
                primarySelfUid = { 10_234 },
            ),
        )
        assertTrue(
            !app.geoshift.xposed.system.SystemSide.isSelfUid(
                uid = 1_010_999,
                packagesForUid = { arrayOf("com.other.app") },
                primarySelfUid = { 10_234 },
            ),
        )
    }

    @Test
    fun shouldAnswerMotionEnforcesAllSecurityAndSpeedGates() {
        assertTrue(app.geoshift.xposed.system.SystemSide.shouldAnswerMotion(
            active = true, footMotion = true, inScope = true, motionInstalled = true, speed = 1.4,
        ))
        assertTrue(!app.geoshift.xposed.system.SystemSide.shouldAnswerMotion(
            active = false, footMotion = true, inScope = true, motionInstalled = true, speed = 1.4,
        ))
        assertTrue(!app.geoshift.xposed.system.SystemSide.shouldAnswerMotion(
            active = true, footMotion = false, inScope = true, motionInstalled = true, speed = 1.4,
        ))
        assertTrue(!app.geoshift.xposed.system.SystemSide.shouldAnswerMotion(
            active = true, footMotion = true, inScope = false, motionInstalled = true, speed = 1.4,
        ))
        assertTrue(!app.geoshift.xposed.system.SystemSide.shouldAnswerMotion(
            active = true, footMotion = true, inScope = true, motionInstalled = false, speed = 1.4,
        ))
        assertTrue(!app.geoshift.xposed.system.SystemSide.shouldAnswerMotion(
            active = true, footMotion = true, inScope = true, motionInstalled = true, speed = 0.24,
        ))
    }

    @Test
    fun bridgeRouteFileRejectsTraversalIds() {
        assertEquals("route-abc_123-XYZ.json", Bridge.routeFile("abc_123-XYZ"))
        for (bad in listOf("", "../secret", "dir/file", "id with spaces")) {
            var threw = false
            try {
                Bridge.routeFile(bad)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException for id=$bad", threw)
        }
    }

    private fun fakeBinder(): IBinder = Proxy.newProxyInstance(
        IBinder::class.java.classLoader,
        arrayOf(IBinder::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "toString" -> "FakeBinder"
            "hashCode" -> 0
            "equals" -> false
            else -> null
        }
    } as IBinder

    private fun fakeIInterface(binder: IBinder): IInterface = Proxy.newProxyInstance(
        IInterface::class.java.classLoader,
        arrayOf(IInterface::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "asBinder" -> binder
            "toString" -> "FakeIInterface"
            else -> null
        }
    } as IInterface

    @Suppress("unused")
    private class RegWithGetKey(private val key: IBinder) {
        fun getKey(): IBinder = key
    }

    @Suppress("unused")
    private class RegWithFieldKey(val mKey: IBinder)

    @Suppress("unused")
    private class RegWithListenerField(val mListener: Any)

    @Suppress("unused")
    private class ProxyWithRemote(val mRemote: IBinder)

    @Test
    fun resolvesCallbackBinderFromRegistrationVariantsWithoutPollutingMissing() {
        val b1 = fakeBinder()
        assertSame(b1, LocationCompat.resolveCallbackBinder(RegWithGetKey(b1)))

        val b2 = fakeBinder()
        assertSame(b2, LocationCompat.resolveCallbackBinder(RegWithFieldKey(b2)))

        val b3 = fakeBinder()
        assertSame(b3, LocationCompat.resolveCallbackBinder(RegWithListenerField(fakeIInterface(b3))))

        val b4 = fakeBinder()
        assertSame(b4, LocationCompat.resolveCallbackBinder(RegWithListenerField(b4)))

        assertNull(LocationCompat.resolveCallbackBinder(RegWithoutIdentity()))
        assertNull(LocationCompat.resolveCallbackBinder(null))
        assertTrue(Reflect.missing.isEmpty())
    }

    @Test
    fun appScopeCoversMatchesPackageNameWhenUidUnknownInSelectedMode() {
        val config = SimConfig.OFF.copy(
            active = true,
            selectedOnly = true,
            packages = listOf("com.ss.android.ugc.aweme", "com.hihonor.lbs"),
        )
        assertTrue(AppScope.covers(config, -1, "com.ss.android.ugc.aweme"))
        assertTrue(AppScope.covers(config, -1, "com.hihonor.lbs"))
        assertFalse(AppScope.covers(config, -1, "com.other.app"))
        assertFalse(AppScope.covers(config, -1, null))
    }

    @Test
    fun callbackOwnersRecordsAndResolvesUidAndPackageViaInterfaceAndRemoteField() {
        val binder = fakeBinder()
        CallbackOwners.recordBinder(binder, 10234, "com.ss.android.ugc.aweme")

        val ifaceProxy = fakeIInterface(binder)
        assertEquals(10234, CallbackOwners.ownerOf(ifaceProxy))
        assertEquals("com.ss.android.ugc.aweme", CallbackOwners.packageOf(ifaceProxy))

        val remoteProxy = ProxyWithRemote(binder)
        assertEquals(10234, CallbackOwners.ownerOf(remoteProxy))
        assertEquals("com.ss.android.ugc.aweme", CallbackOwners.packageOf(remoteProxy))

        val unknownProxy = ProxyWithRemote(fakeBinder())
        assertEquals(-1, CallbackOwners.ownerOf(unknownProxy))
        assertNull(CallbackOwners.packageOf(unknownProxy))
    }
}
