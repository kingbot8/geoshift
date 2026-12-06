package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsistencyCheckTest {

    private fun cell(type: CellType, registered: Boolean = true) =
        CellSpec(type = type, mcc = "460", mnc = "00", cid = 12345L, area = 100, pci = 10, channel = 1850, dbm = -85, registered = registered)

    @Test
    fun flags4gCellOn5gDeviceAnd5gCellOn4gDevice() {
        val lteVs5g = checkEnvironmentConsistency(
            cells = listOf(cell(CellType.LTE, registered = true)),
            wifiCount = 0,
            device = DeviceRadioState(NetworkGeneration.G5, "5G NR", wifiEnabled = true),
        )
        assertEquals(1, lteVs5g.size)
        assertEquals(ConsistencyKind.NETWORK_GENERATION, lteVs5g.single().kind)
        assertTrue(lteVs5g.single().title.contains("4G"))
        assertTrue(lteVs5g.single().title.contains("5G"))

        val nrVs4g = checkEnvironmentConsistency(
            cells = listOf(cell(CellType.NR, registered = true)),
            wifiCount = 0,
            device = DeviceRadioState(NetworkGeneration.G4, "4G LTE", wifiEnabled = true),
        )
        assertEquals(1, nrVs4g.size)
        assertEquals(ConsistencyKind.NETWORK_GENERATION, nrVs4g.single().kind)
    }

    @Test
    fun allowsMatchingGenerationsAndTreatsNsaPairAs5g() {
        val lteMatched = checkEnvironmentConsistency(
            cells = listOf(cell(CellType.LTE, registered = true)),
            wifiCount = 2,
            device = DeviceRadioState(NetworkGeneration.G4, "4G LTE", wifiEnabled = true),
        )
        assertTrue(lteMatched.isEmpty())

        // 5G NSA captured environment carries both registered LTE anchor and registered NR cell.
        val nsaCells = listOf(cell(CellType.LTE, registered = true), cell(CellType.NR, registered = true))
        assertEquals(NetworkGeneration.G5, environmentNetworkGen(nsaCells))
        val nsaMatched = checkEnvironmentConsistency(
            cells = nsaCells,
            wifiCount = 0,
            device = DeviceRadioState(NetworkGeneration.G5, "5G NSA", wifiEnabled = false),
        )
        assertTrue(nsaMatched.isEmpty())
    }

    @Test
    fun flagsWifiDisabledOnlyWhenSimulatedWifiPresent() {
        val warnings = checkEnvironmentConsistency(
            cells = emptyList(),
            wifiCount = 3,
            device = DeviceRadioState(NetworkGeneration.G4, "4G LTE", wifiEnabled = false),
        )
        assertEquals(1, warnings.size)
        assertEquals(ConsistencyKind.WIFI_DISABLED, warnings.single().kind)
        assertTrue(warnings.single().detail.contains("3"))

        val noWifiData = checkEnvironmentConsistency(
            cells = emptyList(),
            wifiCount = 0,
            device = DeviceRadioState(NetworkGeneration.G4, "4G LTE", wifiEnabled = false),
        )
        assertTrue(noWifiData.isEmpty())
    }

    @Test
    fun reportsBothMismatchesTogetherAndResolvesNsaDeviceState() {
        // Telephony dataNetworkType=13 (LTE) + registered NR cell => 5G NSA.
        assertEquals(
            NetworkGeneration.G5,
            resolveDeviceNetworkGen(dataNetworkType = 13, voiceNetworkType = 13, registeredCellTypes = listOf(CellType.LTE, CellType.NR)),
        )
        assertEquals(
            NetworkGeneration.G4,
            resolveDeviceNetworkGen(dataNetworkType = 13, voiceNetworkType = 0, registeredCellTypes = listOf(CellType.LTE)),
        )
        assertEquals(
            NetworkGeneration.G3,
            resolveDeviceNetworkGen(dataNetworkType = 0, voiceNetworkType = 3, registeredCellTypes = emptyList()),
        )

        val both = checkEnvironmentConsistency(
            cells = listOf(cell(CellType.LTE, registered = true)),
            wifiCount = 4,
            device = DeviceRadioState(NetworkGeneration.G5, "5G NR", wifiEnabled = false),
        )
        assertEquals(setOf(ConsistencyKind.NETWORK_GENERATION, ConsistencyKind.WIFI_DISABLED), both.map { it.kind }.toSet())
    }
}
