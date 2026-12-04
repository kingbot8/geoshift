package app.geoshift.core

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * NMEA sentences for the simulated fix and sky. A real GNSS chip keeps sending NMEA while apps
 * listen; dropping it all would leave "a GPS fix but no NMEA", which is easy to spot. Each real
 * sentence is swapped for the simulated sentence of the same talker and type, so the chip's rhythm
 * is kept. Proprietary, free-text and unknown sentences are dropped.
 */
object Nmea {
    /**
     * Simulated sentences for one real sentence: usually one, none to drop it, and more for the last
     * GSV part when the simulated sky needs more parts than the real chip sent.
     */
    fun replace(real: String?, fix: Fix, sky: List<Satellite>): List<String> {
        val line = real?.trim() ?: return emptyList()
        if (line.length < 7 || line[0] != '$' || line[1] == 'P') return emptyList()
        val talker = line.substring(1, 3)
        val type = line.substring(3, 6)
        val constellation = constellationOf(talker)
        val body = when (type) {
            "GGA" -> gga(talker, fix, sky)
            "RMC" -> rmc(talker, fix)
            "VTG" -> vtg(talker, fix)
            "GLL" -> gll(talker, fix)
            "GNS" -> gns(talker, fix, sky)
            "ZDA" -> zda(talker, fix)
            "GSA" -> if (constellation < 0) return emptyList() else gsa(talker, fix, sky, constellation)
            "GSV" -> return if (constellation < 0) emptyList() else gsv(talker, sky, line, constellation)
            else -> return emptyList()
        }
        return listOf(withChecksum(body))
    }

    fun withChecksum(body: String): String {
        var sum = 0
        for (i in 1 until body.length) sum = sum xor body[i].code
        return body + String.format(Locale.US, "*%02X", sum) + "\r\n"
    }

    /** Constellation of a talker id, 0 for combined (GN), or -1 for one the simulated sky lacks. */
    fun constellationOf(talker: String) = when (talker) {
        "GP" -> Constellation.GPS
        "GL" -> Constellation.GLONASS
        "GA" -> Constellation.GALILEO
        "BD", "GB" -> Constellation.BEIDOU
        "GN" -> 0
        else -> -1
    }

    /** Satellite number as NMEA writes it (GLONASS slots are 65–96). */
    private fun nmeaId(s: Satellite) = if (s.constellation == Constellation.GLONASS) 64 + s.svid else s.svid

    private fun utc(f: Fix) = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).apply { timeInMillis = f.wallTime }

    private fun time(f: Fix): String {
        val c = utc(f)
        return String.format(Locale.US, "%02d%02d%02d.%02d", c[Calendar.HOUR_OF_DAY], c[Calendar.MINUTE], c[Calendar.SECOND], c[Calendar.MILLISECOND] / 10)
    }

    private fun date(f: Fix): String {
        val c = utc(f)
        return String.format(Locale.US, "%02d%02d%02d", c[Calendar.DAY_OF_MONTH], c[Calendar.MONTH] + 1, c[Calendar.YEAR] % 100)
    }

    private fun lat(v: Double): String {
        val total = (abs(v) * 6_000_000.0).roundToLong()
        val deg = total / 6_000_000L
        val rem = total % 6_000_000L
        return String.format(Locale.US, "%02d%02d.%05d,%s", deg, rem / 100_000L, rem % 100_000L, if (v >= 0) "N" else "S")
    }

    private fun lon(v: Double): String {
        val total = (abs(v) * 6_000_000.0).roundToLong()
        val deg = total / 6_000_000L
        val rem = total % 6_000_000L
        return String.format(Locale.US, "%03d%02d.%05d,%s", deg, rem / 100_000L, rem % 100_000L, if (v >= 0) "E" else "W")
    }

    private fun hdop(f: Fix) = min(5.0, max(0.6, f.accuracy / 5.0))
    private fun used(sky: List<Satellite>) = sky.count { it.used }
    private fun knots(f: Fix) = (f.speed ?: 0f) * 1.943844
    private fun course(f: Fix) = f.bearing?.let {
        val tenths = ((((it % 360.0) + 360.0) % 360.0) * 10.0).roundToLong() % 3600L
        String.format(Locale.US, "%.1f", tenths / 10.0)
    } ?: ""
    private fun altitude(f: Fix) = f.altitude ?: 0.0

    /** Approximate smooth geoid undulation (metres) so GGA/GNS never emit a suspicious flat 0.0 everywhere. */
    internal fun geoidUndulation(p: LatLon): Double {
        val lat = Math.toRadians(p.lat)
        val lon = Math.toRadians(p.lon)
        return -12.0 * kotlin.math.sin(lat * 2.0 + lon * 0.5) + 18.0 * kotlin.math.cos(lon - 1.4) * kotlin.math.cos(lat)
    }

    /** Four-character GNS mode indicator (GPS, GLONASS, Galileo, BeiDou): 'A' when used, 'N' otherwise. */
    private fun gnsMode(sky: List<Satellite>): String {
        val usedConstellations = sky.filter { it.used }.mapTo(HashSet()) { it.constellation }
        if (usedConstellations.isEmpty()) return "AAAA"
        val order = intArrayOf(Constellation.GPS, Constellation.GLONASS, Constellation.GALILEO, Constellation.BEIDOU)
        return buildString(4) {
            for (c in order) append(if (c in usedConstellations) 'A' else 'N')
        }
    }

    private fun gga(t: String, f: Fix, sky: List<Satellite>): String {
        val geoid = geoidUndulation(f.point)
        val msl = altitude(f) - geoid
        return String.format(Locale.US, "$%sGGA,%s,%s,%s,1,%02d,%.1f,%.1f,M,%.1f,M,,",
            t, time(f), lat(f.point.lat), lon(f.point.lon), used(sky), hdop(f), msl, geoid)
    }

    private fun rmc(t: String, f: Fix) = String.format(Locale.US, "$%sRMC,%s,A,%s,%s,%.3f,%s,%s,,,A",
        t, time(f), lat(f.point.lat), lon(f.point.lon), knots(f), course(f), date(f))

    private fun vtg(t: String, f: Fix) = String.format(Locale.US, "$%sVTG,%s,T,,M,%.3f,N,%.3f,K,A", t, course(f), knots(f), knots(f) * 1.852)

    private fun gll(t: String, f: Fix) = String.format(Locale.US, "$%sGLL,%s,%s,%s,A,A", t, lat(f.point.lat), lon(f.point.lon), time(f))

    private fun gns(t: String, f: Fix, sky: List<Satellite>): String {
        val geoid = geoidUndulation(f.point)
        val msl = altitude(f) - geoid
        return String.format(Locale.US, "$%sGNS,%s,%s,%s,%s,%02d,%.1f,%.1f,%.1f,,,V",
            t, time(f), lat(f.point.lat), lon(f.point.lon), gnsMode(sky), used(sky), hdop(f), msl, geoid)
    }

    private fun zda(t: String, f: Fix): String {
        val c = utc(f)
        return String.format(Locale.US, "$%sZDA,%s,%02d,%02d,%04d,00,00", t, time(f), c[Calendar.DAY_OF_MONTH], c[Calendar.MONTH] + 1, c[Calendar.YEAR])
    }

    private fun gsa(t: String, f: Fix, sky: List<Satellite>, constellation: Int): String {
        val ids = StringBuilder()
        var n = 0
        for (s in sky) {
            if (!s.used || (constellation != 0 && s.constellation != constellation) || n == 12) continue
            ids.append(',').append(String.format(Locale.US, "%02d", nmeaId(s)))
            n++
        }
        val mode = if (n == 0) 1 else 3
        while (n < 12) { ids.append(','); n++ }
        val h = hdop(f)
        val v = h * 1.1
        val p = hypot(h, v)
        return StringBuilder("$").append(t).append("GSA,A,").append(mode).append(ids)
            .append(String.format(Locale.US, ",%.1f,%.1f,%.1f", p, h, v)).toString()
    }

    /**
     * The simulated GSV part with the same number as the real one (none when the simulated sky has
     * fewer parts). On the real chip's last part, the parts it never sent follow, so the part count in
     * the header always matches the parts that arrive.
     */
    private fun gsv(t: String, sky: List<Satellite>, real: String, constellation: Int): List<String> {
        val view = sky.filter { constellation == 0 || it.constellation == constellation }
        val f = real.split(',', '*')
        val realParts = f.getOrNull(1)?.toIntOrNull() ?: return emptyList()
        val part = f.getOrNull(2)?.toIntOrNull() ?: return emptyList()
        val parts = max(1, (view.size + 3) / 4)
        if (part < 1 || part > parts) return emptyList()
        val last = if (part == realParts) parts else part
        return (part..last).map { n ->
            val b = StringBuilder(String.format(Locale.US, "$%sGSV,%d,%d,%02d", t, parts, n, view.size))
            for (i in (n - 1) * 4 until min(view.size, n * 4)) {
                val s = view[i]
                b.append(String.format(Locale.US, ",%02d,%02d,%03d,%02d", nmeaId(s), s.elevation.roundToLong(),
                    s.azimuth.roundToLong() % 360, s.cn0.roundToLong()))
            }
            withChecksum(b.toString())
        }
    }
}
