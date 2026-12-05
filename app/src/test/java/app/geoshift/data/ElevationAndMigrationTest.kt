package app.geoshift.data

import app.geoshift.core.SimConfig
import app.geoshift.data.net.ElevationLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevationAndMigrationTest {
    @Test
    fun parseElevationsAcceptsSingleBatchAndDeadSeaRejectsBadPayloads() {
        assertEquals(listOf(47.0), ElevationLookup.parseElevations("""{"elevation":[47.0]}"""))
        assertEquals(listOf(47.0, 5.0, 3660.0), ElevationLookup.parseElevations("""{"elevation":[47.0,5.0,3660.0]}"""))
        assertEquals(listOf(-427.0), ElevationLookup.parseElevations("""{"elevation":[-427.0]}"""))

        assertNull(ElevationLookup.parseElevations("""{"elevation":[]}"""))
        assertNull(ElevationLookup.parseElevations("""{"elevation":[47.0,null]}"""))
        assertNull(ElevationLookup.parseElevations("""{"elevation":[9500.0]}"""))
        assertNull(ElevationLookup.parseElevations("""{"elevation":[-600.0]}"""))
        assertNull(ElevationLookup.parseElevations("""not json"""))
    }

    @Test
    fun migrateLegacySettingsPreservesManualNonZeroAndEnablesAutoForLegacyZero() {
        fun decode(raw: String): Settings = migrateLegacySettings(raw, SimConfig.JSON.decodeFromString(Settings.serializer(), raw))

        val fresh = decode("{}")
        assertTrue(fresh.autoAltitude)

        val legacyDefault = decode("""{"altitude":0.0}""")
        assertTrue(legacyDefault.autoAltitude)

        val legacyManual = decode("""{"altitude":120.0}""")
        assertFalse(legacyManual.autoAltitude)
        assertEquals(120.0, legacyManual.altitude, 1e-6)

        val modernAutoAfterManual = decode("""{"altitude":120.0,"autoAltitude":true}""")
        assertTrue(modernAutoAfterManual.autoAltitude)
        assertEquals(120.0, modernAutoAfterManual.altitude, 1e-6)

        val modernManualZero = decode("""{"autoAltitude":false}""")
        assertFalse(modernManualZero.autoAltitude)
        assertEquals(0.0, modernManualZero.altitude, 1e-6)
    }
}
