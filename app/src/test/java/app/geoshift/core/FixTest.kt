package app.geoshift.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FixTest {
    private val config = SimConfig(bootAt = 3, active = true, position = LatLon(31.2304, 121.4737), noiseSeed = 42, accuracy = 5.0)

    @Test fun sameMomentSameFix() {
        val clock = TestClock()
        val a = FixBuilder.build(config, "gps", 0, clock, null)
        val b = FixBuilder.build(config, "fused", 0, clock, null)
        // Every provider reports the same point, so apps mixing them see one position.
        assertEquals(a.point, b.point)
        assertTrue(Geo.distance(a.point, config.position) <= 3.0)
    }

    @Test fun networkIsCoarseAndHasNoMotion() {
        val f = FixBuilder.build(config, "network", 0, TestClock(), null)
        assertTrue(f.accuracy >= 18f)
        assertNull(f.altitude)
        assertNull(f.speed)
        assertNull(f.gps)
    }

    @Test fun gpsCarriesSatelliteSummaryMatchingTheSky() {
        val clock = TestClock()
        val f = FixBuilder.build(config, "gps", 0, clock, null)
        val sky = Sky.at(config, clock.elapsed)
        assertNotNull(f.gps)
        assertEquals(sky.count { it.used }, f.gps!!.satellites)
        // Standing still: a few cm/s, no bearing.
        assertTrue(f.speed!! < 0.5f)
        assertNull(f.bearing)
    }

    @Test fun fixedBearingReportsWhileStationaryOnAllProviders() {
        val clock = TestClock()
        for (provider in listOf("gps", "fused", "network")) {
            val auto = FixBuilder.build(config, provider, 0, clock, null)
            val west = FixBuilder.build(config.copy(fixedBearing = 270), provider, 0, clock, null)
            assertNull(auto.bearing)
            assertEquals(270f, west.bearing)
            assertNotNull(west.bearingAccuracy)
            assertEquals(auto, west.copy(bearing = null, bearingAccuracy = null))
            val north = FixBuilder.build(config.copy(fixedBearing = 360), provider, 0, clock, null)
            assertEquals(0f, north.bearing)
        }
    }

    @Test fun historicalFixesKeepTheirMoment() {
        val clock = TestClock()
        val past = clock.elapsed - 4000
        val f = FixBuilder.replacing(config, "gps", past * 1_000_000L, clock, null)
        assertEquals(past * 1_000_000L, f.elapsedNanos)
        assertEquals(clock.wall - 4000, f.wallTime)
        // A fix older than ten minutes would make the simulated one equally stale: use now.
        val stale = FixBuilder.replacing(config, "gps", (clock.elapsed - 11 * 60_000) * 1_000_000L, clock, null)
        assertEquals(clock.elapsedNanos(), stale.elapsedNanos)
        assertEquals("fused", FixBuilder.replacing(config, "passive", 0, clock, null).provider)
    }

    @Test fun routeMovesTheFix() {
        val a = LatLon(39.9, 116.4)
        val b = Geo.move(a, 2000.0, 45.0)
        val plan = RoutePlan("r", listOf(a, b))
        val clock = TestClock(elapsed = 1_000_000L)
        val c = config.copy(route = RouteAnchor("r", 0.0, clock.elapsed, 10.0))
        val first = FixBuilder.build(c, "gps", 0, clock, plan)
        clock.advance(60_000)
        val later = FixBuilder.build(c, "gps", 0, clock, plan)
        assertTrue(Geo.distance(first.point, later.point) > 300)
        assertNotNull(later.bearing)
        assertEquals(45.0, later.bearing!!.toDouble(), 2.0)
        val west = FixBuilder.build(c.copy(fixedBearing = 270), "gps", 0, clock, plan)
        assertEquals(later.copy(bearing = 270f), west)
        // A route the process does not hold falls back to the set position.
        val unknown = FixBuilder.build(c, "gps", 0, clock, null)
        assertTrue(Geo.distance(unknown.point, c.position) <= 3.0)
    }

    @Test fun configRoundTripsAndIgnoresUnknownKeys() {
        val c = config.copy(wifi = WifiSpec("Cafe", "02:11:22:33:44:55"), cells = listOf(CellSpec(mcc = "460", mnc = "00", cid = 1234, area = 5)),
            selectedOnly = true, packages = listOf("com.example"), route = RouteAnchor("x", 1.0, 2, 3.0, Repeat.LOOP),
            fixedBearing = 270)
        assertEquals(c, SimConfig.decode(c.encode()))
        val withExtra = c.encode().dropLast(1) + ",\"future\":1}"
        assertEquals(c, SimConfig.decode(withExtra))
        assertNull(SimConfig.decode("{}").fixedBearing)
        assertTrue(c.cellsOn && c.wifiOn && c.environmentHidden)
        assertTrue(!SimConfig.OFF.locationOn && !SimConfig.OFF.cellsOn)
    }

    @Test fun networkHasIndependentDriftAndBearingAccuracyVaries() {
        val clock = TestClock(elapsed = 200_000L)
        val gps = FixBuilder.build(config, "gps", 0, clock, null)
        val net = FixBuilder.build(config, "network", 0, clock, null)
        val sep = Geo.distance(gps.point, net.point)
        assertTrue("network fix should stay reasonably near gps (< 20m), got $sep", sep < 20.0)

        val moving = config.copy(speed = 5.0, bearing = 90.0)
        val b1 = FixBuilder.build(moving, "gps", 0, clock, null).bearingAccuracy!!
        clock.advance(12_000)
        val b2 = FixBuilder.build(moving, "gps", 0, clock, null).bearingAccuracy!!
        assertTrue(b1 in 4f..20f && b2 in 4f..20f)
        assertTrue("bearingAccuracy should vary smoothly over time", b1 != b2)
    }

    @Test fun noiseDoesNotCollapseWhenBucketXorSeedIsZero() {
        val d7 = Noise.drift(0.3, 0L, 7L)
        val d29 = Noise.drift(0.3, 0L, 29L)
        val d13 = Noise.drift(0.3, 0L, 13L)
        assertNotEquals("drift channels must not collapse when bucket xor seed == 0", d7, d29, 1e-12)
        assertNotEquals(d7, d13, 1e-12)
        val s71 = Noise.smooth(0.4, 3.7, 0L, 71L)
        val s97 = Noise.smooth(0.4, 4.9, 0L, 97L)
        assertNotEquals(s71, s97, 1e-12)
    }

    @Test fun bearingNeverRoundsTo360InFloat() {
        val a = LatLon(39.9, 116.4)
        val b = LatLon(40.9, 116.4 - 1e-9)
        val rawCourse = Geo.bearing(a, b)
        assertEquals(360.0f, rawCourse.toFloat())
        val clock = TestClock(elapsed = 100_000L)
        val f = FixBuilder.build(config.copy(position = a, speed = 5.0, bearing = rawCourse), "gps", 0, clock, null)
        val reported = f.bearing!!
        assertTrue("bearing must stay in [0f, 360f), got $reported", reported >= 0f && reported < 360f)
    }

    @Test fun gnssProfileClassifiesIndoorSemiAndOutdoorAndSanitizesInputs() {
        val zero = GnssProfile.fromObservation(0, 0, 0.0, 0.0)
        assertEquals(GnssScene.INDOOR, zero.scene)
        assertEquals(0, zero.visibleSatellites)
        assertEquals(0, zero.usedSatellites)

        val indoor = GnssProfile.fromObservation(5, 2, 18.26, 23.44)
        assertEquals(GnssScene.INDOOR, indoor.scene)
        assertEquals(18.3, indoor.meanCn0, 1e-6)
        assertEquals(23.4, indoor.maxCn0, 1e-6)

        val semi = GnssProfile.fromObservation(9, 5, 25.0, 31.2)
        assertEquals(GnssScene.SEMI_INDOOR, semi.scene)

        val outdoor = GnssProfile.fromObservation(22, 16, 36.4, 44.1)
        assertEquals(GnssScene.OUTDOOR, outdoor.scene)

        val dirty = GnssProfile.fromObservation(100, 999, Double.NaN, Double.POSITIVE_INFINITY)
        assertEquals(64, dirty.visibleSatellites)
        assertEquals(64, dirty.usedSatellites)
        assertEquals(0.0, dirty.meanCn0, 1e-6)
        assertEquals(0.0, dirty.maxCn0, 1e-6)
    }

    @Test fun skyReflectsGnssProfileCountsAndCn0WhileContinuingToOrbit() {
        val indoorProfile = GnssProfile.fromObservation(0, 0, 0.0, 0.0)
        val outdoorProfile = GnssProfile.fromObservation(22, 16, 36.0, 44.0)
        val indoorCfg = config.copy(gnssProfile = indoorProfile, hideEnvironment = false)
        val outdoorCfg = config.copy(gnssProfile = outdoorProfile, hideEnvironment = false)
        assertTrue(indoorCfg.gnssOn && outdoorCfg.gnssOn)

        val t0 = 60_000L
        val t1 = 180_000L
        val indoorSky0 = Sky.at(indoorCfg, t0)
        val indoorSky1 = Sky.at(indoorCfg, t1)
        assertEquals(4, indoorSky0.size)
        assertEquals(4, indoorSky0.count { it.used })
        assertTrue(indoorSky0.all { it.cn0 in 12.0..26.0 })
        assertNotEquals(indoorSky0.map { it.azimuth }, indoorSky1.map { it.azimuth })

        val outdoorSky = Sky.at(outdoorCfg, t0)
        assertEquals(22, outdoorSky.size)
        assertEquals(16, outdoorSky.count { it.used })
        assertTrue(outdoorSky.map { it.cn0 }.average() > indoorSky0.map { it.cn0 }.average() + 8.0)

        val fixIndoor = FixBuilder.build(indoorCfg, "gps", t0, TestClock(elapsed = t0), null)
        assertEquals(4, fixIndoor.gps!!.satellites)
        val nmea = Nmea.replace("\$GNGSA,A,3*00", fixIndoor, indoorSky0).single()
        assertTrue(nmea.startsWith("\$GNGSA,A,3,"))
    }

    @Test fun simConfigRoundTripsGnssProfileAndKeepsBackwardCompat() {
        val profile = GnssProfile(GnssScene.SEMI_INDOOR, 10, 6, 25.4, 33.8)
        val withProfile = config.copy(gnssProfile = profile)
        val decoded = SimConfig.decode(withProfile.encode())
        assertEquals(profile, decoded.gnssProfile)
        assertEquals(withProfile, decoded)

        val legacy = SimConfig.decode("""{"active":true,"satellites":14}""")
        assertNull(legacy.gnssProfile)
        assertEquals(14, legacy.satellites)
    }
}
