package app.geoshift.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TerrainElevationTest {
    @Test
    fun offlineGridEstimatesRealisticElevationsWorldwide() {
        val beijing = TerrainElevation.estimateMsl(LatLon(39.9042, 116.4074))
        val shanghai = TerrainElevation.estimateMsl(LatLon(31.2304, 121.4737))
        val chengdu = TerrainElevation.estimateMsl(LatLon(30.6586, 104.0648))
        val kunming = TerrainElevation.estimateMsl(LatLon(25.0428, 102.7097))
        val lhasa = TerrainElevation.estimateMsl(LatLon(29.6525, 91.1721))
        val urumqi = TerrainElevation.estimateMsl(LatLon(43.8256, 87.6168))
        val guangzhou = TerrainElevation.estimateMsl(LatLon(23.1291, 113.2644))
        val newYork = TerrainElevation.estimateMsl(LatLon(40.7128, -74.0060))
        val pacific = TerrainElevation.estimateMsl(LatLon(20.0, 140.0))

        assertTrue("Beijing expected 0..300m, got $beijing", beijing in 0.0..300.0)
        assertTrue("Shanghai expected 0..60m, got $shanghai", shanghai in 0.0..60.0)
        assertTrue("Chengdu expected 300..800m, got $chengdu", chengdu in 300.0..800.0)
        assertTrue("Kunming expected 1600..2600m, got $kunming", kunming in 1600.0..2600.0)
        assertTrue("Lhasa expected 3400..5200m, got $lhasa", lhasa in 3400.0..5200.0)
        assertTrue("Urumqi expected 400..1500m, got $urumqi", urumqi in 400.0..1500.0)
        assertTrue("Guangzhou expected 0..120m, got $guangzhou", guangzhou in 0.0..120.0)
        assertTrue("NewYork expected 0..500m, got $newYork", newYork in 0.0..500.0)
        assertEquals(0.0, pacific, 1e-6)
        assertTrue("Lhasa should be far above Chengdu, Chengdu above Shanghai", lhasa > kunming && kunming > chengdu && chengdu > shanghai)
    }

    @Test
    fun antimeridianChinaBoundaryAndInvalidCoordinatesAreSafe() {
        val west = TerrainElevation.estimateMsl(LatLon(65.0, 179.99))
        val east = TerrainElevation.estimateMsl(LatLon(65.0, -179.99))
        assertTrue("Antimeridian continuity failed: $west vs $east", abs(west - east) < 20.0)

        for ((outer, inner) in listOf(
            LatLon(17.99, 105.0) to LatLon(18.01, 105.0),
            LatLon(54.01, 105.0) to LatLon(53.99, 105.0),
            LatLon(35.0, 72.99) to LatLon(35.0, 73.01),
            LatLon(35.0, 136.01) to LatLon(35.0, 135.99),
        )) {
            val diff = abs(TerrainElevation.estimateMsl(outer) - TerrainElevation.estimateMsl(inner))
            assertTrue("CHINA boundary jump $diff at $outer/$inner", diff < 25.0)
        }

        assertEquals(0.0, TerrainElevation.estimateMsl(LatLon(95.0, 0.0)), 1e-6)
        assertEquals(0.0, TerrainElevation.estimateMsl(LatLon(Double.NaN, 116.0)), 1e-6)
    }

    @Test
    fun manualAltitudeTakesStrictPriorityOverAutoRandom() {
        val lhasa = LatLon(29.6525, 91.1721)
        val clock = TestClock(elapsed = 120_000L)
        val config = SimConfig(
            active = true,
            position = lhasa,
            noiseSeed = 77L,
            altitude = 123.0,
            autoAltitude = false,
            resolvedElevation = 3660.0,
            resolvedElevationPoint = lhasa,
            routeElevations = listOf(3600, 3800),
        )
        for (provider in listOf("gps", "fused")) {
            val fix = FixBuilder.build(config, provider, 0, clock, null)
            assertTrue("Manual altitude should stay near 123m even at Lhasa, got ${fix.altitude}", fix.altitude!! in 121.0..125.0)
        }
    }

    @Test
    fun autoAltitudeRandomizesPerSeedMatchesAcrossProvidersAndMatchesGeoid() {
        val shanghai = LatLon(31.2304, 121.4737)
        val lhasa = LatLon(29.6525, 91.1721)
        val clock = TestClock(elapsed = 200_000L)

        val shConfig = SimConfig(active = true, position = shanghai, noiseSeed = 11L, autoAltitude = true, altitude = 999.0)
        val lhasaConfig = SimConfig(active = true, position = lhasa, noiseSeed = 11L, autoAltitude = true, altitude = 0.0)

        val shGps = FixBuilder.build(shConfig, "gps", 0, clock, null)
        val shFused = FixBuilder.build(shConfig, "fused", 0, clock, null)
        val lhGps = FixBuilder.build(lhasaConfig, "gps", 0, clock, null)

        assertEquals(shGps.altitude!!, shFused.altitude!!, 1e-6)
        assertTrue("Auto altitude at Lhasa (${lhGps.altitude}) must far exceed Shanghai (${shGps.altitude})", lhGps.altitude!! > shGps.altitude!! + 2500.0)

        val offsets = (1L..50L).map { TerrainElevation.sessionOffsetMeters(it) }
        assertTrue(offsets.all { it >= 1.5 && it < 16.5 })
        assertTrue(offsets.distinct().size > 40)

        val shExpectedMsl = TerrainElevation.resolveAutoMsl(shConfig, shGps.point)
        val shRecoveredMsl = shGps.altitude!! - Nmea.geoidUndulation(shGps.point)
        assertTrue("Recovered MSL $shRecoveredMsl should be within ±1.6m of $shExpectedMsl", abs(shRecoveredMsl - shExpectedMsl) <= 1.6)
    }

    @Test
    fun hybridOnlineAndOfflineBlendingTransitionsSmoothly() {
        val center = LatLon(39.9042, 116.4074)
        val config = SimConfig(
            active = true,
            position = center,
            autoAltitude = true,
            resolvedElevation = 47.0,
            resolvedElevationPoint = center,
        )
        assertEquals(47.0, TerrainElevation.resolveGroundMsl(config, center), 1e-6)
        assertEquals(47.0, TerrainElevation.resolveGroundMsl(config, Geo.move(center, 30.0, 90.0)), 1e-6)

        val at1km = Geo.move(center, 1_000.0, 90.0)
        val expected1km = TerrainElevation.estimateMsl(at1km) + (47.0 - TerrainElevation.estimateMsl(center))
        assertEquals(expected1km, TerrainElevation.resolveGroundMsl(config, at1km), 1e-6)

        val at11km = Geo.move(center, 11_000.0, 90.0)
        val blended = TerrainElevation.resolveGroundMsl(config, at11km)
        val pureOffline11km = TerrainElevation.estimateMsl(at11km)
        val fullBias11km = pureOffline11km + (47.0 - TerrainElevation.estimateMsl(center))
        assertTrue(blended in minOf(pureOffline11km, fullBias11km)..maxOf(pureOffline11km, fullBias11km))

        val at25km = Geo.move(center, 25_000.0, 90.0)
        assertEquals(TerrainElevation.estimateMsl(at25km), TerrainElevation.resolveGroundMsl(config, at25km), 1e-6)
    }

    @Test
    fun routeElevationsInterpolateAcrossOnceBounceAndLoop() {
        val a = LatLon(39.9, 116.4)
        val b = Geo.move(a, 1000.0, 90.0)
        val c = Geo.move(b, 1000.0, 0.0)
        val plan = RoutePlan("elev-route", listOf(a, b, c))
        val elevs = listOf(100, 200, 300)

        assertEquals(100.0, TerrainElevation.interpolateRouteElevation(elevs, plan, 0.0), 1e-6)
        assertEquals(200.0, TerrainElevation.interpolateRouteElevation(elevs, plan, plan.total * 0.5), 1e-3)
        assertEquals(300.0, TerrainElevation.interpolateRouteElevation(elevs, plan, plan.total), 1e-6)

        // Closing leg of Repeat.LOOP: halfway back from end (300) to start (100) should be 200m.
        val loopTotal = plan.track(Repeat.LOOP).length
        val halfReturn = (plan.total + loopTotal) / 2.0
        assertEquals(200.0, TerrainElevation.interpolateRouteElevation(elevs, plan, halfReturn), 1e-3)

        val clock = TestClock(elapsed = 1_000_000L)
        val routeConfig = SimConfig(
            active = true,
            position = a,
            autoAltitude = true,
            noiseSeed = 5L,
            route = RouteAnchor("elev-route", 0.0, clock.elapsed, 10.0, Repeat.BOUNCE),
            routeElevations = elevs,
        )
        val startFix = FixBuilder.build(routeConfig, "gps", 0, clock, plan)
        clock.advance(100_000)
        val midFix = FixBuilder.build(routeConfig, "gps", 0, clock, plan)
        val startMsl = startFix.altitude!! - Nmea.geoidUndulation(startFix.point)
        val midMsl = midFix.altitude!! - Nmea.geoidUndulation(midFix.point)
        assertTrue("Route climbs from 100m toward 300m: start=$startMsl mid=$midMsl", midMsl > startMsl + 30.0)
    }
}
