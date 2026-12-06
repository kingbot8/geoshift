package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.Geo
import app.geoshift.core.GnssProfile
import app.geoshift.core.GnssScene
import app.geoshift.core.LatLon
import app.geoshift.core.RouteAnchor
import app.geoshift.core.SimConfig
import app.geoshift.core.WifiSpec
import app.geoshift.data.net.RoadRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GpxAndModelsTest {
    @Test
    fun lowPerformanceModeTemporarilyOverridesSavedAppearancePreferences() {
        val json = SimConfig.JSON
        val serializer = Settings.serializer()
        val previous = json.decodeFromString(serializer, """{"haptics":false}""")
        assertFalse(previous.lowPerformanceMode)
        assertTrue(previous.tabBarGlassEnabled)
        assertFalse(previous.hapticsEnabled)

        val reduced = previous.copy(lowPerformanceMode = true)
        val restored = json.decodeFromString(serializer, json.encodeToString(serializer, reduced))
        assertTrue(restored.lowPerformanceMode)
        assertFalse(restored.tabBarGlassEnabled)
        assertFalse(Settings(lowPerformanceMode = true).hapticsEnabled)
        assertEquals(previous, restored.copy(lowPerformanceMode = false))
    }

    @Test
    fun gpxExportAndParseRoundTrip() {
        val pts = listOf(
            LatLon(39.9042, 116.4074),
            LatLon(39.9142, 116.4174),
            LatLon(39.9242, 116.4274),
        )
        val xml = Gpx.export("朝阳公园 & 跑步 <5km>", pts)
        val parsed = Gpx.parse(xml)
        assertEquals("朝阳公园 & 跑步 <5km>", parsed.name)
        assertEquals(pts.size, parsed.points.size)
        for (i in pts.indices) {
            assertEquals(pts[i].lat, parsed.points[i].lat, 1e-6)
            assertEquals(pts[i].lon, parsed.points[i].lon, 1e-6)
        }
    }

    @Test
    fun gpxSupportsRoutePointsAndSkipsInvalidCoordinates() {
        val xml = """
            <gpx version="1.1">
              <rte>
                <name>通勤路线</name>
                <rtept lat="31.2304" lon="121.4737"/>
                <rtept lat="999.0" lon="121.48"/>
                <rtept lon="121.4837" lat="31.2404"/>
              </rte>
            </gpx>
        """.trimIndent()
        val parsed = Gpx.parse(xml)
        assertEquals("通勤路线", parsed.name)
        assertEquals(2, parsed.points.size)
        assertEquals(31.2404, parsed.points[1].lat, 1e-6)
    }

    @Test(expected = UserError::class)
    fun gpxRejectsNonGpxContent() {
        Gpx.parse("""{"not":"gpx"}""")
    }

    @Test
    fun positionNameUsesBoundingBoxAndPicksClosestPlace() {
        val base = LatLon(39.9042, 116.4074)
        val near = Geo.move(base, 10.0, 90.0)
        val closer = Geo.move(base, 4.0, 180.0)
        val far = Geo.move(base, 150.0, 0.0)
        val places = listOf(
            SavedPlace("1", "远处", far),
            SavedPlace("2", "较近", near),
            SavedPlace("3", "最近", closer),
        )
        assertEquals("最近", positionName(Runtime(position = base), places, emptyList()))
        assertEquals("", positionName(Runtime(position = base, mode = SimMode.ROUTE), places, emptyList()))
        assertEquals("", positionName(Runtime(position = LatLon(31.23, 121.47)), places, emptyList()))
    }

    @Test
    fun diagnosticsClassifiesOptionalMotionChannel() {
        val unlinked = Diagnostics.classify(
            key = "motion", report = null, simActive = true,
            hideEnvironment = true, wifiEnabled = false, sessionStartedAt = 1000L, nowMs = 2000L,
        )
        assertEquals("未联动", unlinked.label)
        assertEquals(DiagnosticTone.MUTED, unlinked.tone)

        val linked = Diagnostics.classify(
            key = "motion",
            report = Report(ok = true, time = 1500L, stage = "read", detail = "ok", process = "system_server"),
            simActive = true, hideEnvironment = true, wifiEnabled = false, sessionStartedAt = 1000L, nowMs = 2000L,
        )
        assertEquals("已命中", linked.label)
        assertTrue(linked.isHealthy)
    }

    @Test
    fun gpxPrioritizesTrackNameOverAuthorAndWaypointAndBlocksXxe() {
        val xml = """
            <gpx version="1.1">
              <metadata>
                <name>ExportHeader</name>
                <author><name>Alice</name></author>
              </metadata>
              <wpt lat="39.9000" lon="116.4000"><name>StopOne</name></wpt>
              <trk>
                <name>Morning Track</name>
                <trkseg>
                  <trkpt lat="39.9100" lon="116.4100"/>
                  <trkpt lat="39.9200" lon="116.4200"/>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()
        val parsed = Gpx.parse(xml)
        assertEquals("Morning Track", parsed.name)
        assertEquals(2, parsed.points.size)

        val xxeXml = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/hosts"> ]>
            <gpx version="1.1"><trk><name>&xxe;</name><trkseg>
              <trkpt lat="39.91" lon="116.41"/><trkpt lat="39.92" lon="116.42"/>
            </trkseg></trk></gpx>
        """.trimIndent()
        try {
            val out = Gpx.parse(xxeXml)
            assertFalse("XXE entity must not expand", out.name.contains("localhost"))
        } catch (_: UserError) {
            // Expected when DOCTYPE is rejected by SAX feature.
        }
    }

    @Test
    fun validateIdRejectsTraversalAndCellEnforcesLteGsmChannels() {
        Validate.id("abc_123-XYZ")
        for (bad in listOf("", "../etc/passwd", "a/b", "id with space")) {
            try {
                Validate.id(bad)
                fail("Expected UserError for id=$bad")
            } catch (_: UserError) {}
        }

        Validate.cell(CellSpec(CellType.LTE, "460", "00", 123L, 456, 1, 1850, -85))
        try {
            Validate.cell(CellSpec(CellType.LTE, "460", "00", 123L, 456, 1, 262144, -85))
            fail("Expected out-of-range LTE EARFCN failure")
        } catch (_: UserError) {}

        Validate.cell(CellSpec(CellType.GSM, "460", "00", 123L, 456, 0, 37, -85))
        try {
            Validate.cell(CellSpec(CellType.GSM, "460", "00", 123L, 456, 0, 1024, -85))
            fail("Expected out-of-range GSM ARFCN failure")
        } catch (_: UserError) {}
    }

    @Test
    fun osrmWaypointsChunkIntoOverlappingSlicesOfFifty() {
        val pts = (0 until 120).map { LatLon(39.9 + it * 0.001, 116.4 + it * 0.001) }
        val chunks = RoadRouter.chunkWaypoints(pts, maxPoints = 50)
        assertEquals(listOf(50, 50, 22), chunks.map { it.size })
        assertEquals(chunks[0].last(), chunks[1].first())
        assertEquals(chunks[1].last(), chunks[2].first())
        assertEquals(pts, RoadRouter.join(chunks))
    }

    @Test
    fun stopRuntimeDisablesLocationWifiAndCellsTogetherWhileKeepingPresets() {
        val wifi = WifiSpec("Office", "aa:bb:cc:dd:ee:01")
        val cell = CellSpec(CellType.LTE, "460", "00", 123L, 456, 1, 1850, -85)
        val running = Runtime(
            enabled = true,
            paused = true,
            speed = 4.5,
            anchor = RouteAnchor("route-1", 10.0, 100L, 4.5),
            wifiEnabled = true,
            wifi = wifi,
            wifiScan = listOf(wifi),
            wifiPresetId = "w1",
            cellEnabled = true,
            cells = listOf(cell),
            cellPresetId = "c1",
        )
        val stopInput = stopRuntime(
            running.copy(gnssProfile = GnssProfile(GnssScene.INDOOR, 5, 2, 18.0, 22.0)),
        )
        assertFalse(stopInput.enabled)
        assertFalse(stopInput.paused)
        assertEquals(0.0, stopInput.speed, 1e-9)
        assertEquals(null, stopInput.anchor)
        assertFalse(stopInput.wifiEnabled)
        assertFalse(stopInput.cellEnabled)
        assertEquals(null, stopInput.gnssProfile)
        assertEquals(wifi, stopInput.wifi)
        assertEquals(listOf(wifi), stopInput.wifiScan)
        assertEquals(listOf(cell), stopInput.cells)
        assertEquals("w1", stopInput.wifiPresetId)
        assertEquals("c1", stopInput.cellPresetId)

        assertEquals("已关闭定位、Wi-Fi 和基站模拟", stopToastMessage(running))
        assertEquals("已关闭定位和 Wi-Fi 模拟", stopToastMessage(running.copy(cellEnabled = false)))
        assertEquals("已关闭定位和基站模拟", stopToastMessage(running.copy(wifiEnabled = false)))
        assertEquals("模拟定位已关闭", stopToastMessage(stopInput))
    }

    @Test
    fun buildDefaultEnvironmentNameUsesAddressAndTimeWithFallbackAndLengthLimit() {
        assertEquals(
            "北京市朝阳区望京街道 12-06 06:30",
            buildDefaultEnvironmentName("北京市朝阳区望京街道", "12-06 06:30"),
        )
        assertEquals(
            "上海市 浦东新区 陆家嘴 12-06 06:30",
            buildDefaultEnvironmentName(" 上海市\n浦东新区  陆家嘴 ", "12-06 06:30"),
        )
        assertEquals(
            "位置环境 12-06 06:30",
            buildDefaultEnvironmentName("   ", "12-06 06:30"),
        )

        val longName = buildDefaultEnvironmentName("省市区街道社区".repeat(30), "12-06 06:30")
        assertTrue(longName.length <= 120)
        assertTrue(longName.endsWith(" 12-06 06:30"))
        assertTrue(longName.contains("…"))
        assertEquals(longName, Validate.name(longName))
    }

    @Test
    fun applyEnvironmentRuntimeStartsLocationWifiAndCellsAtomicallyAndClearsRoute() {
        val prevWifi = WifiSpec("Old", "11:22:33:44:55:66")
        val initial = Runtime(
            enabled = false,
            paused = true,
            mode = SimMode.ROUTE,
            position = LatLon(29.65, 91.11),
            anchor = RouteAnchor("r1", 50.0, 100L, 5.0),
            speed = 5.0,
            progress = 0.5,
            routeIndex = 4,
            error = "上次启动失败",
            wifiEnabled = true,
            wifi = prevWifi,
            wifiScan = listOf(prevWifi),
            wifiPresetId = "wp-1",
            cellPresetId = "cp-1",
        )
        val envPos = LatLon(39.9042, 116.4074)
        val envGnss = GnssProfile(GnssScene.INDOOR, 5, 2, 18.6, 24.0)
        val env = EnvironmentRecord("env-1", "北京市朝阳区 12-06 14:00", envPos, gnss = envGnss)
        val envCell = CellSpec(CellType.LTE, "460", "00", 12345L, 456, 12, 1850, -86)
        val envWifi = WifiSpec("BJ-Office", "aa:bb:cc:dd:ee:01", -55, 5180)

        val applied = applyEnvironmentRuntime(
            current = initial,
            env = env,
            cells = listOf(envCell),
            wifi = envWifi,
            wifiScan = listOf(envWifi),
            noiseSeed = 999L,
        )
        assertTrue(applied.enabled)
        assertFalse(applied.paused)
        assertEquals("", applied.error)
        assertEquals(SimMode.POINT, applied.mode)
        assertEquals(envPos, applied.position)
        assertTrue(applied.positionSet)
        assertEquals(null, applied.anchor)
        assertEquals(0.0, applied.speed, 1e-9)
        assertEquals(0.0, applied.progress, 1e-9)
        assertEquals(0, applied.routeIndex)
        assertEquals(999L, applied.noiseSeed)
        assertTrue(applied.cellEnabled)
        assertEquals(listOf(envCell), applied.cells)
        assertEquals("", applied.cellPresetId)
        assertTrue(applied.wifiEnabled)
        assertEquals(envWifi, applied.wifi)
        assertEquals(listOf(envWifi), applied.wifiScan)
        assertEquals("", applied.wifiPresetId)
        assertEquals(env.name, applied.environmentName)
        assertEquals(envGnss, applied.gnssProfile)

        val noRadioApplied = applyEnvironmentRuntime(
            current = applied,
            env = env.copy(gnss = null),
            cells = emptyList(),
            wifi = null,
            wifiScan = emptyList(),
            noiseSeed = 1000L,
        )
        assertTrue(noRadioApplied.enabled)
        assertFalse(noRadioApplied.cellEnabled)
        assertFalse(noRadioApplied.wifiEnabled)
        assertTrue(noRadioApplied.cells.isEmpty())
        assertTrue(noRadioApplied.wifiScan.isEmpty())
        assertEquals(null, noRadioApplied.wifi)
        assertEquals(null, noRadioApplied.gnssProfile)

        assertEquals(
            "室内弱信号 · 0 颗可见",
            formatGnssSummary(GnssProfile(GnssScene.INDOOR, 0, 0, 0.0, 0.0)),
        )
        assertEquals(
            "室内弱信号 · 5 颗可见（用 2）· 均值 18.6 dB-Hz",
            formatGnssSummary(envGnss),
        )
    }

    @Test
    fun checkServiceReadinessToleratesPendingFrameworkWhenHooksActiveAndRejectsMissingHooks() {
        val xposedSettings = Settings(backend = Backend.XPOSED, privacyAccepted = true)
        val fw = Framework("LSPosed", "1.9", 101, listOf("system"), remote = true)
        val baseCaps = Capabilities(preciseLocation = true, locationEnabled = true, hookActive = true, framework = fw)

        assertEquals(ServiceReadiness.READY, checkServiceReadiness(xposedSettings, baseCaps))
        assertEquals(
            ServiceReadiness.READY_PENDING_FRAMEWORK,
            checkServiceReadiness(xposedSettings, baseCaps.copy(framework = null)),
        )

        for (inactiveCaps in listOf(baseCaps.copy(hookActive = false), baseCaps.copy(hookActive = false, framework = null))) {
            try {
                checkServiceReadiness(xposedSettings, inactiveCaps)
                fail("Expected UserError when hookActive is false")
            } catch (_: UserError) {}
        }

        try {
            checkServiceReadiness(xposedSettings.copy(privacyAccepted = false), baseCaps)
            fail("Expected UserError when privacyAccepted is false")
        } catch (_: UserError) {}

        try {
            checkServiceReadiness(xposedSettings, baseCaps.copy(preciseLocation = false))
            fail("Expected UserError when preciseLocation is false")
        } catch (_: UserError) {}

        try {
            checkServiceReadiness(xposedSettings, baseCaps.copy(locationEnabled = false))
            fail("Expected UserError when locationEnabled is false")
        } catch (_: UserError) {}

        val mockSettings = Settings(backend = Backend.MOCK, privacyAccepted = true)
        assertEquals(
            ServiceReadiness.READY,
            checkServiceReadiness(mockSettings, baseCaps.copy(mockSelected = true)),
        )
        try {
            checkServiceReadiness(mockSettings, baseCaps.copy(mockSelected = false))
            fail("Expected UserError when mockSelected is false")
        } catch (_: UserError) {}
    }
}
