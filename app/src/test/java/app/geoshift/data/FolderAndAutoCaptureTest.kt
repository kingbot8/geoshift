package app.geoshift.data

import app.geoshift.core.Geo
import app.geoshift.core.LatLon
import app.geoshift.core.SimConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FolderAndAutoCaptureTest {

    @Test
    fun validateFolderNameRejectsReservedBlankAndOversizedNames() {
        assertEquals("公司", Validate.folderName(" 公司 "))
        assertEquals(AUTO_CAPTURE_FOLDER, Validate.folderName(AUTO_CAPTURE_FOLDER))
        for (bad in listOf("", "   ", "全部", "未分组", "a".repeat(41))) {
            try {
                Validate.folderName(bad)
                fail("Expected UserError for folder='$bad'")
            } catch (_: UserError) {
            }
        }
    }

    @Test
    fun shouldAutoCaptureEnforcesInitialTimeAndDistanceThresholds() {
        val origin = LatLon(39.9042, 116.4074)
        // First fix triggers immediate initial capture.
        assertTrue(shouldAutoCapture(10_000L, 0L, null, origin, intervalSec = 60, minDistanceMeters = 100))

        val moved150m = Geo.move(origin, 150.0, 90.0)
        val moved40m = Geo.move(origin, 40.0, 90.0)

        // Enough distance, not enough elapsed time -> false.
        assertFalse(shouldAutoCapture(30_000L, 10_000L, origin, moved150m, intervalSec = 60, minDistanceMeters = 100))
        // Enough time, not enough distance -> false.
        assertFalse(shouldAutoCapture(80_000L, 10_000L, origin, moved40m, intervalSec = 60, minDistanceMeters = 100))
        // Both interval and distance satisfied -> true.
        assertTrue(shouldAutoCapture(70_000L, 10_000L, origin, moved150m, intervalSec = 60, minDistanceMeters = 100))
        // Invalid coordinate -> false.
        assertFalse(shouldAutoCapture(70_000L, 10_000L, origin, LatLon(999.0, 0.0), intervalSec = 60, minDistanceMeters = 100))
    }

    @Test
    fun pruningDropsOnlyOldestAutoCapturedRecordsWhileProtectingManualOnes() {
        val pos = LatLon(39.9042, 116.4074)
        val records = listOf(
            EnvironmentRecord("m1", "手动1", pos, createdAt = 100L, autoCaptured = false),
            EnvironmentRecord("a1", "自动1", pos, createdAt = 200L, folder = AUTO_CAPTURE_FOLDER, autoCaptured = true),
            EnvironmentRecord("a2", "自动2", pos, createdAt = 300L, folder = AUTO_CAPTURE_FOLDER, autoCaptured = true),
            EnvironmentRecord("a3", "自动3", pos, createdAt = 400L, folder = AUTO_CAPTURE_FOLDER, autoCaptured = true),
            EnvironmentRecord("m2", "手动2", pos, createdAt = 500L, autoCaptured = false),
        )
        // Cap = 2 auto records; inserting 1 more auto record requires dropping 2 oldest auto records (a1, a2).
        val pruned = selectPrunedAutoCaptureIds(records, maxAutoRecords = 2, totalLimit = 1000)
        assertEquals(setOf("a1", "a2"), pruned)
        assertFalse("m1" in pruned || "m2" in pruned)

        // Total cap = 5 with 5 existing records -> drops oldest auto record a1.
        val totalPruned = selectPrunedAutoCaptureIds(records, maxAutoRecords = 100, totalLimit = 5)
        assertEquals(setOf("a1"), totalPruned)
    }

    @Test
    fun savingWithPruningWritesOnlyTheFinalSnapshot() {
        val pos = LatLon(39.9, 116.4)
        val old = EnvironmentRecord("old", "旧采集", pos, createdAt = 1L, autoCaptured = true)
        val manual = EnvironmentRecord("manual", "手动", pos)
        val fresh = EnvironmentRecord("fresh", "新采集", pos, createdAt = 2L, autoCaptured = true)
        val writes = mutableListOf<List<EnvironmentRecord>>()
        val storage = object : RecordStorage<EnvironmentRecord> {
            override fun readAll() = listOf(old, manual)
            override fun writeAll(list: List<EnvironmentRecord>) {
                writes.add(list)
            }
        }
        val records = RecordList(storage)
        records.loadFromDisk()

        records.putPruning(fresh) { selectPrunedAutoCaptureIds(it, maxAutoRecords = 1) }

        assertEquals(listOf(fresh, manual), records.items.value)
        assertEquals(listOf(listOf(fresh, manual)), writes)
    }

    @Test
    fun legacyEnvironmentJsonDecodesWithEmptyFolderAndFalseAutoCaptured() {
        val raw = """{"id":"e1","name":"旧环境","position":{"lat":39.9,"lon":116.4},"createdAt":1000}"""
        val decoded = SimConfig.JSON.decodeFromString(EnvironmentRecord.serializer(), raw)
        assertEquals("", decoded.folder)
        assertFalse(decoded.autoCaptured)

        val autoEnv = decoded.copy(folder = AUTO_CAPTURE_FOLDER, autoCaptured = true)
        val roundTrip = SimConfig.JSON.decodeFromString(
            EnvironmentRecord.serializer(),
            SimConfig.JSON.encodeToString(EnvironmentRecord.serializer(), autoEnv),
        )
        assertEquals(AUTO_CAPTURE_FOLDER, roundTrip.folder)
        assertTrue(roundTrip.autoCaptured)
        assertEquals("512 B", formatStorageSize(512))
        assertEquals("2.0 KB", formatStorageSize(2048))
    }
}
