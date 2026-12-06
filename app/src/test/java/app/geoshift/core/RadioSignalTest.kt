package app.geoshift.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RadioSignalTest {
    private val lteCell = CellSpec(
        type = CellType.LTE,
        mcc = "460",
        mnc = "00",
        cid = 12345678L,
        area = 1024,
        pci = 120,
        channel = 1850,
        dbm = -88,
        registered = true,
    )

    private val nrCell = CellSpec(
        type = CellType.NR,
        mcc = "460",
        mnc = "00",
        cid = 9876543210L,
        area = 2048,
        pci = 333,
        channel = 627264,
        dbm = -92,
        registered = true,
    )

    private val gsmCell = CellSpec(type = CellType.GSM, mcc = "460", mnc = "00", cid = 1001L, area = 200, pci = -1, channel = 45, dbm = -79)
    private val wcdmaCell = CellSpec(type = CellType.WCDMA, mcc = "460", mnc = "01", cid = 2002L, area = 300, pci = 88, channel = 10713, dbm = -85)
    private val cdmaCell = CellSpec(type = CellType.CDMA, cid = 3003L, area = 400, pci = 12, channel = -1, dbm = -82)

    private val primaryAp = WifiSpec("Office-5G", "aa:bb:cc:dd:ee:01", rssi = -52, frequency = 5180)
    private val neighborAp = WifiSpec("Office-Guest", "aa:bb:cc:dd:ee:02", rssi = -52, frequency = 5180)

    @Test
    fun identicalInputsProduceDeterministicMetricsAcrossProcesses() {
        val sampleA = RadioSignal.cellSample(lteCell, seed = 42L, atMs = 15_500L)
        val sampleB = RadioSignal.cellSample(lteCell, seed = 42L, atMs = 15_500L)
        assertEquals(sampleA, sampleB)

        val rssiA = RadioSignal.wifiRssi(primaryAp, seed = 42L, atMs = 15_500L)
        val rssiB = RadioSignal.wifiRssi(primaryAp, seed = 42L, atMs = 15_500L)
        assertEquals(rssiA, rssiB)
    }

    @Test
    fun cellMetricsFluctuateSmoothlyWithinValidRangesForAllTechnologies() {
        for (seed in listOf(0L, 987654321L)) {
            val lteSamples = (0L..60_000L step 1_000L).map { RadioSignal.cellSample(lteCell, seed, it) }
            assertTrue("LTE RSRP must fluctuate (seed=$seed)", lteSamples.map { it.dbm }.distinct().size > 2)
            assertTrue("LTE RSSI must fluctuate (seed=$seed)", lteSamples.map { it.rssi }.distinct().size > 2)
            assertTrue("LTE RSRQ must fluctuate (seed=$seed)", lteSamples.map { it.rsrq }.distinct().size > 2)
            assertTrue("LTE SINR must fluctuate (seed=$seed)", lteSamples.map { it.sinr }.distinct().size > 2)
            assertTrue("LTE CQI must fluctuate (seed=$seed)", lteSamples.map { it.cqi }.distinct().size > 1)
            for (i in lteSamples.indices) {
                val s = lteSamples[i]
                assertTrue("LTE RSRP out of range: ${s.dbm}", s.dbm in -140..-44)
                assertTrue("LTE RSSI out of range: ${s.rssi}", s.rssi in -113..-51)
                assertTrue("LTE RSRQ out of range: ${s.rsrq}", s.rsrq in -20..-3)
                assertTrue("LTE SINR out of range: ${s.sinr}", s.sinr in -5..30)
                assertTrue("LTE CQI out of range: ${s.cqi}", s.cqi in 1..15)
                assertEquals(RadioSignal.cellLevel(CellType.LTE, s.dbm), s.level)
                if (i > 0) {
                    val prev = lteSamples[i - 1]
                    assertTrue("1s dBm jump too large: ${prev.dbm} -> ${s.dbm}", abs(s.dbm - prev.dbm) <= 4)
                    assertTrue("1s RSRQ jump too large: ${prev.rsrq} -> ${s.rsrq}", abs(s.rsrq - prev.rsrq) <= 4)
                    assertTrue("1s SINR jump too large: ${prev.sinr} -> ${s.sinr}", abs(s.sinr - prev.sinr) <= 5)
                }
            }

            val nrSamples = (0L..60_000L step 1_000L).map { RadioSignal.cellSample(nrCell, seed, it) }
            assertTrue("NR SS-RSRP must fluctuate (seed=$seed)", nrSamples.map { it.dbm }.distinct().size > 2)
            assertTrue("NR SS-RSRQ must fluctuate (seed=$seed)", nrSamples.map { it.rsrq }.distinct().size > 2)
            assertTrue("NR SS-SINR must fluctuate (seed=$seed)", nrSamples.map { it.sinr }.distinct().size > 2)
            nrSamples.forEach { s ->
                assertTrue(s.dbm in -140..-44)
                assertTrue(s.rsrq in -20..-3)
                assertTrue(s.sinr in -5..30)
                assertEquals(RadioSignal.cellLevel(CellType.NR, s.dbm), s.level)
            }

            val gsmSamples = (0L..30_000L step 1_000L).map { RadioSignal.cellSample(gsmCell, seed, it) }
            assertTrue("GSM RSSI must fluctuate (seed=$seed)", gsmSamples.map { it.dbm }.distinct().size > 2)
            gsmSamples.forEach { assertTrue(it.dbm in -113..-51) }

            val wcdmaSamples = (0L..30_000L step 1_000L).map { RadioSignal.cellSample(wcdmaCell, seed, it) }
            assertTrue("WCDMA RSCP must fluctuate (seed=$seed)", wcdmaSamples.map { it.dbm }.distinct().size > 2)
            wcdmaSamples.forEach { assertTrue(it.dbm in -120..-24) }

            val cdmaSamples = (0L..30_000L step 1_000L).map { RadioSignal.cellSample(cdmaCell, seed, it) }
            assertTrue("CDMA dBm must fluctuate (seed=$seed)", cdmaSamples.map { it.dbm }.distinct().size > 2)
            cdmaSamples.forEach { assertTrue(it.dbm in -120..-1) }
        }
    }

    @Test
    fun wifiRssiFluctuatesSmoothlyWithinRange() {
        for (seed in listOf(0L, -1234567L)) {
            val values = (0L..60_000L step 1_000L).map { RadioSignal.wifiRssi(primaryAp, seed, it) }
            assertTrue("Wi-Fi RSSI must fluctuate (seed=$seed)", values.distinct().size > 2)
            for (i in values.indices) {
                assertTrue("Wi-Fi RSSI out of range: ${values[i]}", values[i] in -100..-20)
                if (i > 0) {
                    assertTrue("1s Wi-Fi RSSI jump too large: ${values[i - 1]} -> ${values[i]}", abs(values[i] - values[i - 1]) <= 4)
                }
            }
        }
    }

    @Test
    fun distinctCellsAndAccessPointsFluctuateIndependently() {
        val neighborCell = lteCell.copy(pci = 205, cid = 12345679L)
        val cellTraceA = (0L..30_000L step 2_000L).map { RadioSignal.cellSample(lteCell, seed = 77L, it) }
        val cellTraceB = (0L..30_000L step 2_000L).map { RadioSignal.cellSample(neighborCell, seed = 77L, it) }
        assertNotEquals(cellTraceA, cellTraceB)

        val wifiTraceA = (0L..30_000L step 2_000L).map { RadioSignal.wifiRssi(primaryAp, seed = 77L, it) }
        val wifiTraceB = (0L..30_000L step 2_000L).map { RadioSignal.wifiRssi(neighborAp, seed = 77L, it) }
        assertNotEquals(wifiTraceA, wifiTraceB)
    }

    @Test
    fun edgeHighManualDbmDoesNotGetPulledOutOfRange() {
        val veryStrong = lteCell.copy(dbm = -30)
        val sample = RadioSignal.cellSample(veryStrong, seed = 1L, atMs = 5_000L)
        assertTrue(sample.dbm in -140..-30)

        val strongWifi = primaryAp.copy(rssi = -15)
        val wifiRssi = RadioSignal.wifiRssi(strongWifi, seed = 1L, atMs = 5_000L)
        assertTrue(wifiRssi in -100..-15)
    }
}
