package app.geoshift.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class NmeaTest {
    private val config = SimConfig(active = true, position = LatLon(22.5431, 114.0579), satellites = 16, noiseSeed = 7)
    private val clock = TestClock()
    private val fix = FixBuilder.build(config, "gps", 0, clock, null)
    private val sky = Sky.at(config, clock.elapsed)

    private fun valid(sentence: String): Boolean {
        val body = sentence.trimEnd().substringBefore('*')
        val sum = body.drop(1).fold(0) { a, c -> a xor c.code }
        return sentence.trimEnd().substringAfter('*') == String.format("%02X", sum)
    }

    @Test fun replacesPositionSentencesWithSameType() {
        for (type in listOf("GGA", "RMC", "VTG", "GLL", "GNS", "ZDA")) {
            val out = Nmea.replace("\$GP$type,real,data*00", fix, sky)
            assertEquals(1, out.size)
            assertTrue(out[0].startsWith("\$GP$type,"))
            assertTrue(valid(out[0]))
        }
        val gga = Nmea.replace("\$GNGGA,x*00", fix, sky).single()
        assertTrue(gga.contains("2232.5") && gga.contains(",N,") && gga.contains(",E,"))
    }

    @Test fun dropsProprietaryTextAndUnknown() {
        for (line in listOf("\$PGLOR,1*00", "\$GPTXT,01,01,02,ANTSTATUS=OK*00", "\$GQGSV,1,1,00*00", "garbage", null))
            assertTrue(Nmea.replace(line, fix, sky).isEmpty())
    }

    @Test fun gsvPartCountMatchesWhatArrives() {
        val gps = sky.filter { it.constellation == Constellation.GPS }
        val parts = maxOf(1, (gps.size + 3) / 4)
        // The real chip says it sends one part; the simulated sky needs [parts]: all follow the first.
        val out = Nmea.replace("\$GPGSV,1,1,03,01,40,083,46*00", fix, sky)
        assertEquals(parts, out.size)
        out.forEachIndexed { i, s ->
            assertTrue(s.startsWith("\$GPGSV,$parts,${i + 1},"))
            assertTrue(valid(s))
        }
        // A part the simulated sky does not have is dropped.
        assertTrue(Nmea.replace("\$GPGSV,9,9,40*00", fix, sky).isEmpty())
    }

    @Test fun gsaListsOnlyUsedSatellites() {
        val gsa = Nmea.replace("\$GNGSA,A,3*00", fix, sky).single()
        val ids = gsa.split(',').drop(3).take(12).filter { it.isNotEmpty() }
        assertEquals(minOf(12, sky.count { it.used }), ids.size)
    }

    @Test fun skyIsDeterministicAndAgreesWithSummary() {
        assertEquals(sky, Sky.at(config, clock.elapsed))
        assertEquals(Sky.usedCount(16), sky.count { it.used })
        assertTrue(sky.all { it.elevation in 5.0..89.9 && it.cn0 in 15.0..48.0 })
    }

    @Test fun gnsModeMatchesConstellationsAndGeoidIsRealistic() {
        val gpsOnlySky = sky.filter { it.constellation == Constellation.GPS }.map { it.copy(used = true) }
        val gns = Nmea.replace("\$GNGNS,x*00", fix, gpsOnlySky).single()
        val fields = gns.substringBefore('*').split(',')
        assertEquals("ANNN", fields[6])
        assertTrue(valid(gns))

        val gga = Nmea.replace("\$GNGGA,x*00", fix, sky).single()
        val ggaFields = gga.substringBefore('*').split(',')
        val geoid = ggaFields[11].toDouble()
        assertTrue("geoid undulation should be realistic (-40..40m), got $geoid", geoid in -40.0..40.0 && geoid != 0.0)
    }

    @Test fun latLonAndCourseCarryCleanlyWithoutSixtyMinutesOr360() {
        val edge = Fix(
            provider = "gps",
            point = LatLon(39.999999999, 116.999999999),
            accuracy = 5f,
            wallTime = clock.wallMs(),
            elapsedNanos = clock.elapsedNanos(),
            altitude = 50.0,
            bearing = 359.99f,
        )
        val rmc = Nmea.replace("\$GPRMC,x*00", edge, sky).single()
        assertTrue("RMC must carry 60 minutes to 4000.00000: $rmc", rmc.contains(",4000.00000,N,11700.00000,E,"))
        assertTrue("RMC must wrap 359.99 -> 0.0 instead of 360.0: $rmc", !rmc.contains(",360.0,") && rmc.contains(",0.0,"))
        assertTrue(valid(rmc))
    }

    @Test fun ggaGnsEmitOrthometricMslAltitudeAndGsaComputesPythagoreanPdopAndNoFixMode() {
        val geoid = Nmea.geoidUndulation(fix.point)
        val expectedMsl = String.format(java.util.Locale.US, "%.1f", (fix.altitude ?: 0.0) - geoid)
        val ggaFields = Nmea.replace("\$GNGGA,x*00", fix, sky).single().substringBefore('*').split(',')
        assertEquals(expectedMsl, ggaFields[9])
        assertEquals(String.format(java.util.Locale.US, "%.1f", geoid), ggaFields[11])

        val gnsFields = Nmea.replace("\$GNGNS,x*00", fix, sky).single().substringBefore('*').split(',')
        assertEquals(expectedMsl, gnsFields[9])
        assertEquals(String.format(java.util.Locale.US, "%.1f", geoid), gnsFields[10])

        val gsaFields = Nmea.replace("\$GNGSA,x*00", fix, sky).single().substringBefore('*').split(',')
        assertEquals("3", gsaFields[2])
        val pdop = gsaFields[15].toDouble()
        val hdop = gsaFields[16].toDouble()
        val vdop = gsaFields[17].toDouble()
        assertEquals(hypot(hdop, vdop), pdop, 0.15)

        val noFixSky = sky.map { it.copy(used = false) }
        val noFixGsa = Nmea.replace("\$GNGSA,x*00", fix, noFixSky).single()
        assertTrue("Expected GSA mode 1 when no satellites used: $noFixGsa", noFixGsa.startsWith("\$GNGSA,A,1,"))
        assertTrue(valid(noFixGsa))
    }
}
