package app.geoshift.core

import java.util.Locale
import kotlin.math.roundToInt

/** Live radio metrics derived for one simulated cell at a specific timestamp. */
data class CellSignalSample(
    val dbm: Int,
    val rssi: Int,
    val rsrq: Int,
    val sinr: Int,
    val cqi: Int,
    val level: Int,
)

/**
 * Deterministic smooth signal fluctuations for simulated cell towers and Wi-Fi APs.
 * Every process evaluates the same function from `(seed, atMs)`, so phone / system_server
 * queries and scan/connection reports stay mutually consistent while naturally varying over time.
 */
object RadioSignal {
    private const val K1 = -0x61c8864680b583ebL
    private const val K2 = 0x517cc1b727220a95L
    private const val K3 = -0x382a34b6713f1c73L
    private const val K4 = 0x2545f4914f6cdd1dL
    private const val K5 = -0x4b7c9e8d3f12a7b1L
    private const val K6 = 0x6c8e9cf570932bd5L
    private const val K7 = -0x219f8d7c6b5a4e39L
    private const val FALLBACK_CHANNEL = 0x4f1bbcdcbfa53e0bL

    private fun mix(acc: Long, value: Long): Long {
        var z = (acc xor value) * -7046029254386353131L + K1
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    private fun mixString(acc: Long, value: String): Long {
        var h = mix(acc, value.length.toLong())
        for (ch in value) {
            h = mix(h, ch.code.toLong())
        }
        return h
    }

    private fun cellChannel(spec: CellSpec): Long {
        var h = mix(0x13579bdf2468ace1L, spec.type.ordinal.toLong())
        h = mixString(h, spec.mcc)
        h = mixString(h, spec.mnc)
        h = mix(h, spec.cid)
        h = mix(h, spec.area.toLong())
        h = mix(h, spec.pci.toLong())
        h = mix(h, spec.channel.toLong())
        return if (h == 0L) FALLBACK_CHANNEL else h
    }

    private fun wifiChannel(spec: WifiSpec): Long {
        var h = mixString(0x2468ace113579bdfL, spec.bssid.lowercase(Locale.ROOT))
        h = mix(h, spec.safeFrequency.toLong())
        return if (h == 0L) FALLBACK_CHANNEL else h
    }

    /** Signal bars 0–4 from the AOSP default carrier thresholds. */
    fun cellLevel(type: CellType, dbm: Int): Int {
        val thresholds = when (type) {
            CellType.NR -> intArrayOf(-110, -90, -80, -65)
            CellType.LTE -> intArrayOf(-115, -105, -95, -85)
            CellType.GSM -> intArrayOf(-107, -103, -97, -89)
            CellType.WCDMA -> intArrayOf(-115, -105, -95, -85)
            CellType.CDMA -> intArrayOf(-100, -95, -85, -75)
        }
        return thresholds.count { dbm >= it }
    }

    fun cellSample(spec: CellSpec, seed: Long, atMs: Long): CellSignalSample {
        val t = atMs / 1000.0
        val ch = cellChannel(spec)
        val dbmDelta = 2.2 * Noise.smooth(t, 4.3, seed, ch) +
            1.8 * Noise.smooth(t, 23.7, seed, ch xor K1)
        val dbmRange = when (spec.type) {
            CellType.NR, CellType.LTE -> minOf(-140, spec.dbm)..maxOf(-44, spec.dbm)
            CellType.GSM -> minOf(-113, spec.dbm)..maxOf(-51, spec.dbm)
            CellType.WCDMA -> minOf(-120, spec.dbm)..maxOf(-24, spec.dbm)
            CellType.CDMA -> minOf(-120, spec.dbm)..maxOf(-1, spec.dbm)
        }
        val liveDbm = (spec.dbm + dbmDelta).roundToInt().coerceIn(dbmRange.first, dbmRange.last)
        val effectiveDelta = liveDbm - spec.dbm

        val baseRsrq = -10 + ((spec.dbm + 100) / 10).coerceIn(-4, 3)
        val rsrq = (
            baseRsrq +
                0.35 * effectiveDelta +
                1.6 * Noise.smooth(t, 5.1, seed, ch xor K2) +
                0.9 * Noise.smooth(t, 29.3, seed, ch xor K3)
            ).roundToInt().coerceIn(-20, -3)

        val baseSinr = if (spec.type == CellType.NR) {
            14 + ((spec.dbm + 95) / 3).coerceIn(-8, 12)
        } else {
            12 + ((spec.dbm + 95) / 3).coerceIn(-6, 12)
        }
        val sinr = (
            baseSinr +
                0.6 * effectiveDelta +
                2.4 * Noise.smooth(t, 3.7, seed, ch xor K4) +
                1.5 * Noise.smooth(t, 19.1, seed, ch xor K5)
            ).roundToInt().coerceIn(-5, 30)

        val baseCqi = 10 + ((liveDbm + 95) / 5).coerceIn(-4, 4)
        val cqi = (
            baseCqi +
                0.25 * (sinr - baseSinr) +
                1.0 * Noise.smooth(t, 6.1, seed, ch xor K6)
            ).roundToInt().coerceIn(1, 15)

        val lteRssi = (
            liveDbm + 27 + 1.5 * Noise.smooth(t, 4.7, seed, ch xor K7)
            ).roundToInt().coerceIn(-113, -51)

        return CellSignalSample(
            dbm = liveDbm,
            rssi = lteRssi,
            rsrq = rsrq,
            sinr = sinr,
            cqi = cqi,
            level = cellLevel(spec.type, liveDbm),
        )
    }

    fun wifiRssi(spec: WifiSpec, seed: Long, atMs: Long): Int {
        val t = atMs / 1000.0
        val ch = wifiChannel(spec)
        val base = spec.safeRssi
        val delta = 2.0 * Noise.smooth(t, 4.9, seed, ch) +
            1.5 * Noise.smooth(t, 27.1, seed, ch xor K1)
        val apMin = minOf(-100, base)
        val apMax = maxOf(-20, base)
        return (base + delta).roundToInt().coerceIn(apMin, apMax).coerceIn(-127, 0)
    }
}
