package app.geoshift.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimConfigTest {
    @Test fun roundTrip() {
        val c = SimConfig(bootAt = 7, writtenAt = 99, active = true, route = RouteAnchor("r", 1.0, 2, 3.0, Repeat.BOUNCE),
            wifi = WifiSpec("Cafe", "aa:bb:cc:dd:ee:ff"), cells = listOf(CellSpec(CellType.GSM, "460", "00", 1234, 22)),
            selectedOnly = true, packages = listOf("com.example"))
        assertEquals(c, SimConfig.decode(c.encode()))
    }

    @Test fun nrRoundTripPreserves36BitIdentity() {
        val cell = CellSpec(CellType.NR, "460", "00", 68719476735L, 16777215, 1007, 3279165, -85)
        val config = SimConfig(cells = listOf(cell))
        assertEquals(config, SimConfig.decode(config.encode()))
        assertTrue(app.geoshift.data.Validate.cellOk(cell))
        assertFalse(app.geoshift.data.Validate.cellOk(cell.copy(cid = 68719476736L)))
        assertFalse(app.geoshift.data.Validate.cellOk(cell.copy(pci = 1008)))
    }

    @Test fun scannedCellWithoutSignalKeepsIdentity() {
        val scanned = app.geoshift.data.ScannedCell("NR", "460", "01", 45678912345L, 12345, 500, 627264, Int.MAX_VALUE)
        assertEquals(CellSpec(CellType.NR, "460", "01", 45678912345L, 12345, 500, 627264, -85, registered = false), scanned.toSpec())
        val neighbor = scanned.copy(cid = null, area = null, mcc = "", mnc = "")
        assertEquals(CellSpec(CellType.NR, "", "", -1L, -1, 500, 627264, -85, registered = false), neighbor.toSpec())
        assertEquals(null, neighbor.copy(pci = null, channel = null).toSpec())
    }

    @Test fun neighborCellsAcrossAllTypesConvertAndRoundTrip() {
        val scanned = listOf(
            app.geoshift.data.ScannedCell("LTE", "", "", null, null, 312, 1850, -96, false),
            app.geoshift.data.ScannedCell("WCDMA", "460", "01", null, null, 120, 10713, -91, false),
            app.geoshift.data.ScannedCell("CDMA", "", "", 1234L, 56, 14122, null, -82, true),
            app.geoshift.data.ScannedCell("GSM", "460", "00", 2233L, 4455, null, 55, -88, false),
        )
        val specs = scanned.mapNotNull { it.toSpec() }
        assertEquals(4, specs.size)
        assertEquals(CellSpec(CellType.LTE, "", "", -1L, -1, 312, 1850, -96, false), specs[0])
        assertEquals(CellSpec(CellType.WCDMA, "460", "01", -1L, -1, 120, 10713, -91, false), specs[1])
        assertEquals(CellSpec(CellType.CDMA, "", "", 1234L, 56, 14122, -1, -82, true), specs[2])
        assertEquals(CellSpec(CellType.GSM, "460", "00", 2233L, 4455, -1, 55, -88, false), specs[3])

        val cfg = SimConfig(cells = specs)
        assertEquals(cfg, SimConfig.decode(cfg.encode()))

        // Legacy CellSpec JSON without pci/channel keeps default 0 rather than -1.
        val legacy = SimConfig.decode("""{"cells":[{"mcc":"460","mnc":"00","cid":100,"area":200}]}""")
        assertEquals(0, legacy.cells.single().pci)
        assertEquals(0, legacy.cells.single().channel)
    }

    @Test fun buildSimCellsKeepsAllScannedServingAndNeighborCellsBeyondThirtyTwo() {
        val neighbors = (1..39).map { i ->
            val type = if (i % 5 == 0) "NR" else "LTE"
            app.geoshift.data.ScannedCell(type, "", "", null, null, i, 1800 + i, -90 - (i % 15), registered = false)
        }
        val serving = app.geoshift.data.ScannedCell("LTE", "460", "00", 1234567L, 4321, 99, 1850, -78, registered = true)
        val all = neighbors + serving

        val api34 = app.geoshift.data.buildSimCells(all, sdkInt = 34)
        assertEquals(40, api34.size)
        assertTrue(api34.first().registered)
        assertEquals(1234567L, api34.first().cid)

        val api28 = app.geoshift.data.buildSimCells(all, sdkInt = 28)
        assertTrue(api28.none { it.type == CellType.NR })
        assertEquals(40 - neighbors.count { it.type == "NR" }, api28.size)
    }

    @Test fun buildSimWifiScanKeepsMoreThanSixteenApsIncludingHiddenSsids() {
        val scanned = buildList {
            add(app.geoshift.data.ScannedWifi("", "aa:bb:cc:dd:ee:00", -40, 5180))
            for (i in 1..28) {
                add(app.geoshift.data.ScannedWifi("AP-$i", String.format("AA:BB:CC:DD:EE:%02X", i), -50 - i, 2437))
            }
            add(app.geoshift.data.ScannedWifi("AP-1-dup", "aa:bb:cc:dd:ee:01", -88, 2437))
            add(app.geoshift.data.ScannedWifi("BadBssid", "not-a-mac", -45, 2437))
            add(app.geoshift.data.ScannedWifi("x".repeat(33), "aa:bb:cc:dd:ee:ff", -45, 2437))
        }
        val scan = app.geoshift.data.buildSimWifiScan(scanned)
        assertEquals(29, scan.size)
        assertEquals("", scan.first().ssid)
        assertEquals("aa:bb:cc:dd:ee:00", scan.first().bssid)
        assertEquals("AP-1", scan.first { it.bssid == "aa:bb:cc:dd:ee:01" }.ssid)
        assertEquals("AP-1", app.geoshift.data.primaryWifi(scan)?.ssid)
    }

    @Test fun unknownFieldsAreIgnored() {
        assertEquals(SimConfig(bootAt = 3), SimConfig.decode("""{"bootAt":3,"future":true}"""))
    }

    @Test fun sameBootOnlyWithinTolerance() {
        val boot = SimConfig.bootMoment(wallMs = 1_700_000_100_000, elapsedMs = 100_000)
        val c = SimConfig(bootAt = boot, active = true)
        // Same boot, read later: both clocks advanced together.
        assertTrue(c.sameBoot(SimConfig.bootMoment(1_700_003_700_000, 3_700_000)))
        // After a reboot the boot moment moves by the whole previous uptime plus the restart.
        assertFalse(c.sameBoot(SimConfig.bootMoment(1_700_003_760_000, 20_000)))
        // A config that never recorded its boot is never applied.
        assertFalse(SimConfig(active = true).sameBoot(boot))
    }

    @Test fun derivedSwitches() {
        val off = SimConfig()
        assertFalse(off.locationOn || off.gnssOn || off.cellsOn || off.wifiOn)
        val hidden = SimConfig(active = true)
        assertTrue(hidden.environmentHidden && hidden.gnssOn && hidden.cellsOn && hidden.wifiOn)
        val shown = hidden.copy(hideEnvironment = false)
        assertFalse(shown.gnssOn || shown.cellsOn || shown.wifiOn)
        val scanOnly = SimConfig(wifiScan = listOf(WifiSpec("AP1", "aa:bb:cc:dd:ee:01")))
        assertTrue(scanOnly.wifiOn)
    }

    @Test fun bootCountSurvivesNtpClockJumpAndRejectsReboot() {
        val boot = SimConfig.bootMoment(wallMs = 1_700_000_100_000, elapsedMs = 100_000)
        val c = SimConfig(bootAt = boot, bootCount = 12, active = true)
        // NTP shifted wall clock by 5 minutes (> 60s tolerance), still same bootCount -> valid.
        val shifted = SimConfig.bootMoment(wallMs = 1_700_000_400_000, elapsedMs = 100_000)
        assertTrue(c.sameBoot(shifted, currentBootCount = 12))
        // After reboot bootCount increments -> rejected even if bootAt were close.
        assertFalse(c.sameBoot(boot, currentBootCount = 13))
    }

    @Test fun multiApWifiScanAndRouteContentHashRoundTrip() {
        val aps = listOf(
            WifiSpec("Office-5G", "aa:bb:cc:dd:ee:01", -52, 5180),
            WifiSpec("Guest", "aa:bb:cc:dd:ee:02", -68, 2437),
        )
        val c = SimConfig(
            bootAt = 10, bootCount = 5, active = true,
            wifi = aps.first(), wifiScan = aps,
            route = RouteAnchor("route-1", 12.5, 5000L, 3.0, Repeat.LOOP, traffic = 99L, contentHash = "2-abc123"),
        )
        val decoded = SimConfig.decode(c.encode())
        assertEquals(c, decoded)
        assertEquals("2-abc123", decoded.route?.contentHash)
        assertEquals(2, decoded.wifiScan.size)
    }

    @Test fun altitudeFieldsRoundTripAndKeepEmptyDefaults() {
        val empty = SimConfig.decode("{}")
        assertFalse(empty.autoAltitude)
        assertEquals(null, empty.resolvedElevation)
        assertEquals(null, empty.resolvedElevationPoint)
        assertTrue(empty.routeElevations.isEmpty())

        val c = SimConfig(
            active = true,
            altitude = 120.0,
            autoAltitude = true,
            resolvedElevation = 47.5,
            resolvedElevationPoint = LatLon(39.9042, 116.4074),
            routeElevations = listOf(45, 48, 52),
        )
        assertEquals(c, SimConfig.decode(c.encode()))
    }
}
