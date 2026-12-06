package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.LatLon
import app.geoshift.core.WifiSpec
import java.util.Locale

/** Input checks shared by the editors, import and the simulation. Failures are [UserError]s. */
object Validate {
    const val MAX_RECORDS = 1000
    const val MAX_FOLDERS = 100
    const val MAX_ROUTE_POINTS = 10_000
    const val MAX_CELLS = 128
    const val MAX_WIFI = 256
    private val ID = Regex("[A-Za-z0-9_-]{1,64}")
    private val PACKAGE = Regex("[a-zA-Z_][a-zA-Z0-9_]*(\\.[a-zA-Z_][a-zA-Z0-9_]*)+")
    private val BSSID = Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")
    private val MCC = Regex("[0-9]{3}")
    private val MNC = Regex("[0-9]{2,3}")
    private val MAP_KEY = Regex("[A-Za-z0-9]{16,128}")

    internal fun isValidMcc(s: String) = s.matches(MCC)
    internal fun isValidMnc(s: String) = s.matches(MNC)

    internal fun maxCid(type: CellType): Long = when (type) {
        CellType.LTE -> 268435455L
        CellType.GSM -> 65535L
        CellType.NR -> 68719476735L
        CellType.WCDMA -> 268435455L
        CellType.CDMA -> 65535L
    }

    internal fun maxArea(type: CellType): Int = if (type == CellType.NR) 16777215 else 65535

    internal fun maxPci(type: CellType): Int = when (type) {
        CellType.NR -> 1007
        CellType.LTE -> 503
        CellType.WCDMA -> 511
        CellType.CDMA -> 32767
        CellType.GSM -> 0
    }

    internal fun maxChannel(type: CellType): Int = when (type) {
        CellType.NR -> 3279165
        CellType.LTE -> 262143
        CellType.WCDMA -> 16383
        CellType.GSM -> 1023
        CellType.CDMA -> 65535
    }

    internal fun dbmRange(type: CellType): IntRange = if (type == CellType.NR) -156..-31 else -160..-20

    fun id(id: String) { if (!id.matches(ID)) fail("记录 ID 无效。") }

    fun coordinate(p: LatLon) { if (!p.valid) fail("经纬度无效。") }

    fun name(name: String): String {
        val n = name.trim()
        if (n.isEmpty() || n.length > 120) fail("名称需要 1–120 字。")
        return n
    }

    fun folderName(name: String): String {
        val n = name.trim()
        if (n.isEmpty() || n.length > 40) fail("文件夹名称需要 1–40 字。")
        if (n == "全部" || n == "未分组") fail("不能使用保留名称「$n」。")
        return n
    }

    fun route(points: List<LatLon>) {
        if (points.size < 2 || points.size > MAX_ROUTE_POINTS) fail("路线需要 2–10,000 个点。")
        points.forEach(::coordinate)
    }

    fun wifi(ssid: String, bssid: String) {
        if (ssid.isBlank() || ssid.trim().toByteArray().size > 32) fail("SSID 不能为空，且不能超过 32 字节。")
        if (!bssid.trim().matches(BSSID)) fail("BSSID 格式不正确，应为 xx:xx:xx:xx:xx:xx。")
    }

    /** Converts a scanned Wi-Fi AP (including hidden-SSID APs with blank SSID) into a [WifiSpec]. */
    fun wifiScanSpec(ssid: String, bssid: String, rssi: Int, frequency: Int): WifiSpec? {
        val cleanBssid = bssid.trim()
        if (!cleanBssid.matches(BSSID)) return null
        val cleanSsid = ssid.trim()
        if (cleanSsid.toByteArray().size > 32) return null
        return WifiSpec(
            ssid = cleanSsid,
            bssid = cleanBssid.lowercase(Locale.ROOT),
            rssi = if (rssi in -127..0) rssi else -70,
            frequency = if (frequency in 2400..7125) frequency else 2437,
        )
    }

    fun cell(c: CellSpec) {
        if (c.type != CellType.CDMA && (!isValidMcc(c.mcc) || !isValidMnc(c.mnc)))
            fail("MCC 应为 3 位数字（中国为 460），MNC 应为 2–3 位数字。")
        val maxCid = maxCid(c.type)
        val maxArea = maxArea(c.type)
        if (c.cid !in 0..maxCid) fail("小区识别码超出 ${c.type} 范围（0–$maxCid）。")
        if (c.area !in 0..maxArea) fail("TAC/LAC 应为 0–$maxArea。")
        if (c.type != CellType.GSM && c.pci !in 0..maxPci(c.type)) fail("PCI 超出 ${c.type} 范围。")
        when (c.type) {
            CellType.NR -> if (c.channel !in 0..maxChannel(c.type)) fail("NR-ARFCN 应为 0–3279165。")
            CellType.LTE -> if (c.channel !in 0..maxChannel(c.type)) fail("EARFCN 应为 0–262143。")
            CellType.GSM -> if (c.channel !in 0..maxChannel(c.type)) fail("ARFCN 应为 0–1023。")
            CellType.WCDMA -> if (c.channel !in 0..maxChannel(c.type)) fail("UARFCN 应为 0–16383。")
            CellType.CDMA -> if (c.channel !in -1..maxChannel(c.type)) fail("频点超出 CDMA 范围。")
        }
        if (c.dbm !in dbmRange(c.type)) fail("信号强度超出 ${c.type} 范围。")
    }

    fun cellOk(c: CellSpec) = runCatching { cell(c) }.isSuccess

    /** Accepts both full serving cells and partial neighbor cells (where MCC/MNC/CID/TAC may be absent). */
    fun cellSimOk(c: CellSpec): Boolean {
        if ((c.mcc.isNotEmpty() || c.mnc.isNotEmpty()) && (!isValidMcc(c.mcc) || !isValidMnc(c.mnc))) return false
        if (c.cid != -1L && c.cid !in 0..maxCid(c.type)) return false
        if (c.area != -1 && c.area !in 0..maxArea(c.type)) return false
        val pciOk = if (c.type == CellType.GSM) (c.pci == -1 || c.pci == 0) else (c.pci == -1 || c.pci in 0..maxPci(c.type))
        if (!pciOk) return false
        if (c.channel != -1 && c.channel !in 0..maxChannel(c.type)) return false
        if (c.dbm !in dbmRange(c.type)) return false
        return c.cid >= 0 || c.area >= 0 || (c.type != CellType.GSM && c.pci >= 0) || c.channel >= 0
    }

    fun packages(list: List<String>) {
        if (list.joinToString(",").length > 4000) fail("包名列表过长。")
        for (p in list) if (!p.matches(PACKAGE)) fail("包名无效：$p")
    }

    fun mapKey(key: String) {
        if (key.isNotEmpty() && !key.matches(MAP_KEY)) fail("地图 Key 格式无效。")
    }

    fun inRange(value: Double, min: Double, max: Double, message: String): Double {
        if (!value.isFinite() || value < min || value > max) fail(message)
        return value
    }
}
