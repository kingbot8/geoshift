package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.core.LatLon
import app.geoshift.core.SimConfig
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Export / import of records. 3.x writes version 3; 2.x backups (version 1) can still be imported. */
object Backup {
    @Serializable
    private data class V3(
        val format: String = "geoshift",
        val version: Int = 3,
        val createdAt: Long = System.currentTimeMillis(),
        val places: List<SavedPlace> = emptyList(),
        val routes: List<SavedRoute> = emptyList(),
        val wifiPresets: List<WifiPreset> = emptyList(),
        val cellPresets: List<CellPreset> = emptyList(),
        val environments: List<EnvironmentRecord> = emptyList(),
        val environmentFolders: List<String> = emptyList(),
    )

    private val pretty = kotlinx.serialization.json.Json { prettyPrint = true; encodeDefaults = true }

    fun export(store: Store): String = pretty.encodeToString(V3.serializer(), V3(
        places = store.places.items.value, routes = store.routes.items.value, wifiPresets = store.wifiPresets.items.value,
        cellPresets = store.cellPresets.items.value, environments = store.environments.items.value,
        environmentFolders = store.environmentFolders.value))

    /** Validates everything first, so a bad file imports nothing. Returns the number of records. */
    fun import(store: Store, text: String): Int {
        val head = runCatching { JSONObject(text) }.getOrElse { fail("文件不是有效的 JSON。") }
        val data = when {
            head.optString("format") == "geoshift" && head.optInt("version") == 3 ->
                runCatching { SimConfig.JSON.decodeFromString(V3.serializer(), text) }.getOrElse { fail("备份内容无法识别：${it.message}") }
            head.optString("format") in listOf("geoshift", "portal-rebuild") && head.optInt("version") == 1 -> fromV1(head)
            else -> fail("文件不是受支持的 Geoshift 备份。")
        }
        val total = data.places.size + data.routes.size + data.wifiPresets.size + data.cellPresets.size + data.environments.size
        if (listOf(data.places, data.routes, data.wifiPresets, data.cellPresets, data.environments).any { it.size > Validate.MAX_RECORDS }) fail("记录数量过多。")
        data.places.forEach { Validate.id(it.id); Validate.name(it.name); Validate.coordinate(it.position) }
        data.routes.forEach { Validate.id(it.id); Validate.name(it.name); Validate.route(it.points); it.waypoints.forEach(Validate::coordinate) }
        data.wifiPresets.forEach { Validate.id(it.id); Validate.name(it.name); Validate.wifi(it.ssid, it.bssid) }
        data.cellPresets.forEach { Validate.id(it.id); Validate.name(it.name); Validate.cell(it.cell) }
        data.environments.forEach { Validate.id(it.id); Validate.name(it.name); Validate.coordinate(it.position) }
        if (data.environmentFolders.size > Validate.MAX_FOLDERS) fail("文件夹数量过多。")
        val incomingEnvironments = data.environments.map { record ->
            val folder = record.folder.trim().takeIf(String::isNotEmpty)?.let(Validate::folderName).orEmpty()
            record.copy(folder = folder)
        }
        val incomingIds = incomingEnvironments.mapTo(HashSet()) { it.id }
        val mergedFolders = store.environmentFolders.value + data.environmentFolders.map(Validate::folderName) +
            store.environments.items.value.filter { it.id !in incomingIds }.map { it.folder.trim() } +
            incomingEnvironments.map { it.folder }
        val folders = mergedFolders.filter { it.isNotEmpty() }.distinct()
        if (folders.size > Validate.MAX_FOLDERS) {
            fail("导入后环境文件夹会超过 ${Validate.MAX_FOLDERS} 个，请先整理文件夹。")
        }
        // Room is checked for every list before anything is written, and each list is written once.
        if (!store.places.fits(data.places) || !store.routes.fits(data.routes) || !store.wifiPresets.fits(data.wifiPresets) ||
            !store.cellPresets.fits(data.cellPresets) || !store.environments.fits(incomingEnvironments))
            fail("导入后记录会超过 ${Validate.MAX_RECORDS} 条，请先导出并清理。")
        store.places.putAll(data.places)
        store.routes.putAll(data.routes)
        store.wifiPresets.putAll(data.wifiPresets)
        store.cellPresets.putAll(data.cellPresets)
        store.environments.putAll(incomingEnvironments)
        if (folders.isNotEmpty()) {
            store.updateEnvironmentFolders { existing -> (existing + folders).distinct() }
        }
        return total
    }

    // ---- 2.x (version 1) ------------------------------------------------------------------------

    private val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
    private val UNSAFE_ID = Regex("[^A-Za-z0-9_-]")

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key)
    private fun JSONObject.intOrNull(vararg keys: String): Int? {
        for (k in keys) {
            if (!has(k) || isNull(k)) continue
            when (val v = opt(k)) {
                is Number -> return v.toInt()
                is String -> v.toIntOrNull()?.let { return it }
            }
        }
        return null
    }
    private fun JSONObject.id(): String {
        val raw = text("id").trim()
        if (raw.matches(SAFE_ID)) return raw
        val cleaned = raw.replace(UNSAFE_ID, "_").take(64)
        return if (cleaned.matches(SAFE_ID)) cleaned else UUID.randomUUID().toString()
    }
    private fun JSONObject.time(vararg keys: String) = keys.firstNotNullOfOrNull { k -> if (isNull(k)) null else optLong(k).takeIf { it > 0 } } ?: System.currentTimeMillis()
    private fun JSONObject.point() = LatLon(optDouble("lat"), optDouble("lon"))
    private fun JSONArray?.points() = objects().map { it.point() }

    private fun cellOf(o: JSONObject): CellSpec? {
        val type = when (o.text("networkType").ifEmpty { "LTE" }.uppercase()) { "LTE" -> CellType.LTE; "GSM" -> CellType.GSM; else -> return null }
        val lte = type == CellType.LTE
        return CellSpec(type, o.text("mcc"), o.text("mnc"), if (o.isNull("cid")) -1L else o.optLong("cid", -1),
            o.intOrNull(if (lte) "tac" else "lac") ?: -1, o.optInt("pci", 0), o.intOrNull(if (lte) "earfcn" else "arfcn") ?: 0,
            o.optInt("rssi", -85), o.optBoolean("registered", true))
    }

    private fun scannedCell(o: JSONObject) = ScannedCell(
        type = o.text("networkType"), mcc = o.text("mcc"), mnc = o.text("mnc"),
        cid = if (o.has("cid") && !o.isNull("cid")) o.optLong("cid") else o.text("nci").toLongOrNull(),
        area = o.intOrNull("tac", "lac"),
        pci = o.intOrNull("pci"), channel = o.intOrNull("earfcn", "arfcn"),
        dbm = o.optInt("rssi", -85), registered = o.optBoolean("registered"))

    private fun fromV1(o: JSONObject) = V3(
        places = o.optJSONArray("locations").objects().map { SavedPlace(it.id(), it.text("name"), it.point(), it.text("address"), it.time("createdAt")) },
        routes = o.optJSONArray("routes").objects().map {
            SavedRoute(it.id(), it.text("name"), it.optJSONArray("points").points(), it.optJSONArray("waypoints").points(),
                RoadProfile.entries.firstOrNull { p -> p.name.equals(it.text("profile"), true) } ?: RoadProfile.STRAIGHT, it.time("createdAt"))
        },
        wifiPresets = o.optJSONArray("wifiPresets").objects().map { WifiPreset(it.id(), it.text("name"), it.text("ssid"), it.text("bssid").lowercase(), it.time("createdAt")) },
        cellPresets = o.optJSONArray("cellPresets").objects().mapNotNull { row -> cellOf(row)?.let { CellPreset(row.id(), row.text("name"), it, row.time("createdAt")) } },
        environments = o.optJSONArray("environments").objects().map {
            EnvironmentRecord(it.id(), it.text("name"), it.point(), it.time("capturedAt", "createdAt"),
                cells = it.optJSONObject("cells")?.optJSONArray("results").objects().map(::scannedCell),
                wifi = it.optJSONObject("wifi")?.optJSONArray("results").objects().map { w ->
                    ScannedWifi(w.text("ssid"), w.text("bssid"), w.optInt("rssi"), w.optInt("frequency"))
                },
                deviceDistance = if (it.isNull("selectedDistanceFromDeviceMeters")) null else it.optDouble("selectedDistanceFromDeviceMeters").takeIf { d -> d.isFinite() },
                note = it.text("locationWarning"), simulatedAtCapture = it.optBoolean("simulationActiveAtCapture"))
        },
    )
}
