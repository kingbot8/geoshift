package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.Geo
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
        val stopped = stopRuntime(running)
        assertFalse(stopped.enabled)
        assertFalse(stopped.paused)
        assertEquals(0.0, stopped.speed, 1e-9)
        assertEquals(null, stopped.anchor)
        assertFalse(stopped.wifiEnabled)
        assertFalse(stopped.cellEnabled)
        assertEquals(wifi, stopped.wifi)
        assertEquals(listOf(wifi), stopped.wifiScan)
        assertEquals(listOf(cell), stopped.cells)
        assertEquals("w1", stopped.wifiPresetId)
        assertEquals("c1", stopped.cellPresetId)

        assertEquals("已关闭定位、Wi-Fi 和基站模拟", stopToastMessage(running))
        assertEquals("已关闭定位和 Wi-Fi 模拟", stopToastMessage(running.copy(cellEnabled = false)))
        assertEquals("已关闭定位和基站模拟", stopToastMessage(running.copy(wifiEnabled = false)))
        assertEquals("模拟定位已关闭", stopToastMessage(stopped))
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
}
