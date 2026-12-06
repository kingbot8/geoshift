package app.geoshift.xposed

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.SimConfig
import app.geoshift.data.ScannedCell
import app.geoshift.data.buildSimCells
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CellConflictTest {

    @Test
    fun buildSimCellsDeduplicatesIdenticalTowerAcrossDualSimWithDifferentDbm() {
        val scanned = listOf(
            ScannedCell("LTE", "460", "00", 123456L, 1001, 42, 1850, dbm = -89, registered = true),
            ScannedCell("LTE", "460", "00", 123456L, 1001, 42, 1850, dbm = -91, registered = false),
            ScannedCell("LTE", "", "", null, null, 77, 1850, dbm = -97, registered = false),
        )
        val built = buildSimCells(scanned, sdkInt = 34)
        assertEquals(2, built.size)
        assertEquals(1, built.count { it.registered })
        assertEquals(123456L, built.first().cid)
        assertEquals(-89, built.first().dbm)
    }

    @Test
    fun buildSimCellsCollapsesConflictingDualSimServingCellsIntoSinglePrimary() {
        val sim1 = ScannedCell("LTE", "460", "00", 111111L, 1001, 12, 1850, dbm = -82, registered = true)
        val sim2SameCarrier = ScannedCell("LTE", "460", "00", 222222L, 1001, 18, 38400, dbm = -86, registered = true)
        val sim2OtherCarrier = ScannedCell("NR", "460", "01", 333333L, 2002, 30, 627264, dbm = -90, registered = true)

        val built = buildSimCells(listOf(sim1, sim2SameCarrier, sim2OtherCarrier), sdkInt = 34)
        assertEquals(3, built.size)
        val registered = built.filter { it.registered }
        // Same-carrier LTE cannot have two LTE primary serving cells, and cross-PLMN NR belongs to SIM2 -> demoted to neighbor.
        assertEquals(1, registered.size)
        assertEquals(111111L, registered.single().cid)
        assertFalse(built[1].registered)
        assertFalse(built[2].registered)
    }

    @Test
    fun buildSimCellsPreservesSamePlmnLteNrNsaPairAsRegistered() {
        val lteAnchor = ScannedCell("LTE", "460", "00", 111111L, 1001, 12, 1850, dbm = -82, registered = true)
        val nrScg = ScannedCell("NR", "460", "00", 999999L, 1001, 55, 633984, dbm = -85, registered = true)
        val built = buildSimCells(listOf(lteAnchor, nrScg), sdkInt = 34)
        assertEquals(2, built.size)
        assertTrue(built.all { it.registered })
    }

    @Test
    fun fakesNetworkTypeMatchesPrimarySimulatedCellGeneration() {
        assertNull(Fakes.networkTypeFor(SimConfig()))
        val nrCfg = SimConfig(cells = listOf(CellSpec(CellType.NR, "460", "00", 1L, 1, 1, 627264, -85, registered = true)))
        assertEquals(20, Fakes.networkTypeFor(nrCfg))

        val lteCfg = SimConfig(cells = listOf(CellSpec(CellType.LTE, "460", "00", 2L, 1, 1, 1850, -85, registered = true)))
        assertEquals(13, Fakes.networkTypeFor(lteCfg))

        val gsmCfg = SimConfig(cells = listOf(CellSpec(CellType.GSM, "460", "00", 3L, 1, 0, 50, -85, registered = true)))
        assertEquals(16, Fakes.networkTypeFor(gsmCfg))
    }
}
