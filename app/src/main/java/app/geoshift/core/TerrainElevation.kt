package app.geoshift.core

import kotlin.math.floor

/**
 * Location-aware ground elevation estimation (MSL, metres) and per-session altitude randomisation.
 *
 * Online elevation lookups (Open-Meteo Elevation API / Copernicus DEM GLO-90) are fused smoothly
 * with built-in offline terrain grids ([TerrainDemData]) so system_server works offline and while
 * playing routes even when the app process is frozen.
 */
object TerrainElevation {
    private const val ONLINE_EXACT_RADIUS_M = 50.0
    private const val ONLINE_FULL_WEIGHT_M = 2_000.0
    private const val ONLINE_DECAY_RADIUS_M = 20_000.0
    private const val CHINA_BLEND_DEGREES = 1.0

    /** Coarse offline MSL ground elevation estimate (metres) at [p]. */
    fun estimateMsl(p: LatLon): Double {
        if (!p.valid) return 0.0
        val global = TerrainDemData.global
        if (global.isEmpty()) return 0.0
        val lon = normalizeLon(p.lon)
        val g = bilinear(
            grid = global,
            latMin = TerrainDemData.GLOBAL_LAT_MIN,
            latStep = TerrainDemData.GLOBAL_LAT_STEP,
            rows = TerrainDemData.GLOBAL_ROWS,
            lonMin = TerrainDemData.GLOBAL_LON_MIN,
            lonStep = TerrainDemData.GLOBAL_LON_STEP,
            cols = TerrainDemData.GLOBAL_COLS,
            wrapLon = true,
            lat = p.lat,
            lon = lon,
        )
        if (p.lat in TerrainDemData.CHINA_LAT_MIN..TerrainDemData.CHINA_LAT_MAX &&
            lon in TerrainDemData.CHINA_LON_MIN..TerrainDemData.CHINA_LON_MAX
        ) {
            val china = TerrainDemData.china
            if (china.isEmpty()) return g
            val c = bilinear(
                grid = china,
                latMin = TerrainDemData.CHINA_LAT_MIN,
                latStep = TerrainDemData.CHINA_LAT_STEP,
                rows = TerrainDemData.CHINA_ROWS,
                lonMin = TerrainDemData.CHINA_LON_MIN,
                lonStep = TerrainDemData.CHINA_LON_STEP,
                cols = TerrainDemData.CHINA_COLS,
                wrapLon = false,
                lat = p.lat,
                lon = lon,
            )
            val edge = minOf(
                p.lat - TerrainDemData.CHINA_LAT_MIN,
                TerrainDemData.CHINA_LAT_MAX - p.lat,
                lon - TerrainDemData.CHINA_LON_MIN,
                TerrainDemData.CHINA_LON_MAX - lon,
            )
            val weight = (edge / CHINA_BLEND_DEGREES).coerceIn(0.0, 1.0)
            return g + (c - g) * weight
        }
        return g
    }

    /** Deterministic non-negative per-session offset above ground in [1.5, 16.5) metres. */
    fun sessionOffsetMeters(seed: Long): Double = 1.5 + 15.0 * Noise.unit(seed, 37L)

    /** Uniformly sampled points along [plan]'s open track for batch elevation lookup. */
    fun sampleRoutePoints(plan: RoutePlan, maxSamples: Int = 32): List<LatLon> {
        if (plan.points.isEmpty()) return emptyList()
        if (plan.total < 1.0 || plan.points.size == 1) return listOf(plan.points.first())
        val count = minOf(maxSamples.coerceAtLeast(2), maxOf(2, (plan.total / 250.0).toInt() + 1))
        return List(count) { i ->
            val d = plan.total * i / (count - 1).toDouble()
            plan.open.point(d).at
        }
    }

    /** Linearly interpolates pre-sampled route ground elevations (including LOOP closing leg). */
    fun interpolateRouteElevation(elevations: List<Int>, plan: RoutePlan, along: Double): Double {
        if (elevations.isEmpty()) return 0.0
        if (elevations.size == 1 || plan.total < 0.01) return elevations.first().toDouble()
        val openLen = plan.total
        if (along <= openLen) {
            val t = (along / openLen).coerceIn(0.0, 1.0) * (elevations.size - 1)
            val i = minOf(elevations.lastIndex - 1, floor(t).toInt().coerceAtLeast(0))
            val frac = t - i
            return elevations[i] + (elevations[i + 1] - elevations[i]) * frac
        }
        val loopLen = plan.track(Repeat.LOOP).length
        val span = loopLen - openLen
        if (span > 0.01) {
            val frac = ((along - openLen) / span).coerceIn(0.0, 1.0)
            return elevations.last() + (elevations.first() - elevations.last()) * frac
        }
        return elevations.last().toDouble()
    }

    /** Best available ground MSL elevation (metres) for [point] given current [config] and [routePos]. */
    fun resolveGroundMsl(
        config: SimConfig,
        point: LatLon,
        plan: RoutePlan? = null,
        routePos: RoutePlan.Position? = null,
    ): Double {
        if (routePos != null && plan != null && config.route != null && config.routeElevations.size >= 2) {
            return interpolateRouteElevation(config.routeElevations, plan, routePos.along)
        }
        val resolved = config.resolvedElevation
        val resolvedAt = config.resolvedElevationPoint
        if (resolved != null && resolvedAt != null && resolved.isFinite() && resolvedAt.valid) {
            val d = Geo.distance(point, resolvedAt)
            if (d <= ONLINE_EXACT_RADIUS_M) return resolved
            if (d < ONLINE_DECAY_RADIUS_M) {
                val offlineHere = estimateMsl(point)
                val offlineThere = estimateMsl(resolvedAt)
                val weight = if (d <= ONLINE_FULL_WEIGHT_M) {
                    1.0
                } else {
                    1.0 - (d - ONLINE_FULL_WEIGHT_M) / (ONLINE_DECAY_RADIUS_M - ONLINE_FULL_WEIGHT_M)
                }
                return offlineHere + (resolved - offlineThere) * weight.coerceIn(0.0, 1.0)
            }
        }
        return estimateMsl(point)
    }

    /** Target MSL altitude (metres) for auto mode: resolved ground MSL + per-session random offset. */
    fun resolveAutoMsl(
        config: SimConfig,
        point: LatLon,
        plan: RoutePlan? = null,
        routePos: RoutePlan.Position? = null,
    ): Double = resolveGroundMsl(config, point, plan, routePos) + sessionOffsetMeters(config.noiseSeed)

    private fun normalizeLon(lon: Double): Double = (((lon + 180.0) % 360.0) + 360.0) % 360.0 - 180.0

    private fun bilinear(
        grid: ShortArray,
        latMin: Double,
        latStep: Double,
        rows: Int,
        lonMin: Double,
        lonStep: Double,
        cols: Int,
        wrapLon: Boolean,
        lat: Double,
        lon: Double,
    ): Double {
        val fr = ((lat - latMin) / latStep).coerceIn(0.0, (rows - 1).toDouble())
        val r0 = minOf(rows - 2, floor(fr).toInt()).coerceAtLeast(0)
        val r1 = minOf(rows - 1, r0 + 1)
        val tr = fr - r0

        val c0: Int
        val c1: Int
        val tc: Double
        if (wrapLon) {
            val fc = ((((lon - lonMin) / lonStep) % cols) + cols) % cols
            c0 = floor(fc).toInt() % cols
            c1 = (c0 + 1) % cols
            tc = fc - floor(fc)
        } else {
            val fc = ((lon - lonMin) / lonStep).coerceIn(0.0, (cols - 1).toDouble())
            c0 = minOf(cols - 2, floor(fc).toInt()).coerceAtLeast(0)
            c1 = minOf(cols - 1, c0 + 1)
            tc = fc - c0
        }

        val v00 = grid[r0 * cols + c0].toDouble()
        val v01 = grid[r0 * cols + c1].toDouble()
        val v10 = grid[r1 * cols + c0].toDouble()
        val v11 = grid[r1 * cols + c1].toDouble()
        val a = v00 + (v01 - v00) * tc
        val b = v10 + (v11 - v10) * tc
        return a + (b - a) * tr
    }
}
