package app.geoshift.data

import android.content.Context
import android.util.AtomicFile
import app.geoshift.core.SimConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** Single background thread for ordered disk writes so main-thread callers never block on file IO. */
private val diskWriter = Executors.newSingleThreadExecutor { r -> Thread(r, "geoshift-store").apply { isDaemon = true } }

internal fun migrateLegacySettings(raw: String, decoded: Settings): Settings {
    val obj = runCatching { SimConfig.JSON.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return decoded
    return if ("autoAltitude" !in obj && decoded.altitude != 0.0) decoded.copy(autoAltitude = false) else decoded
}

private val SETTINGS_JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** A value kept as one JSON file, replaced atomically on every write. */
private class JsonFile<T>(
    dir: File,
    name: String,
    private val serializer: KSerializer<T>,
    private val json: Json = SimConfig.JSON,
    private val migrate: (String, T) -> T = { _, v -> v },
    private val default: () -> T,
) {
    val baseFile = File(dir, name)
    private val backupFile = File(dir, "$name.bak")
    private val file = AtomicFile(baseFile)

    fun exists(): Boolean = baseFile.exists() || backupFile.exists()

    fun read(): T = try {
        if (!exists()) default() else {
            val raw = String(file.readFully())
            migrate(raw, json.decodeFromString(serializer, raw))
        }
    } catch (_: Throwable) {
        // Unreadable: keep it aside (the next save would replace it) and start from the default.
        val source = if (baseFile.exists()) baseFile else backupFile
        if (source.exists()) runCatching { source.copyTo(File(baseFile.path + ".unreadable"), overwrite = true) }
        default()
    }

    @Synchronized fun write(value: T) {
        baseFile.parentFile?.mkdirs()
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(serializer, value).toByteArray())
            file.finishWrite(out)
        } catch (e: Throwable) {
            file.failWrite(out)
            throw e
        }
    }

    @Synchronized fun delete() {
        file.delete()
    }

    fun writeAsync(value: T) {
        diskWriter.execute { runCatching { write(value) } }
    }
}

/** Persistence strategy for a [RecordList]. All writes are ordered on [diskWriter]. */
internal interface RecordStorage<T : Record> {
    fun readAll(): List<T>
    fun writeAll(list: List<T>)
    fun writeOrder(list: List<T>) = writeAll(list)
    fun writeItem(list: List<T>, item: T) = writeAll(list)
    fun writeItems(list: List<T>, items: List<T>) = writeAll(list)
    fun removeItems(list: List<T>, removedIds: Set<String>) = writeAll(list)
}

private class SingleFileStorage<T : Record>(dir: File, name: String, serializer: KSerializer<T>) : RecordStorage<T> {
    private val file = JsonFile(dir, name, ListSerializer(serializer)) { emptyList() }
    override fun readAll(): List<T> = file.read()
    override fun writeAll(list: List<T>) = file.writeAsync(list)
}

@Serializable
private data class RouteMeta(
    val id: String,
    val name: String,
    val profile: RoadProfile = RoadProfile.STRAIGHT,
    val createdAt: Long = 0L,
)

/**
 * Splits routes into a tiny metadata index (`routes-meta.json`) plus one file per route
 * (`routes/<id>.json`). Reordering routes only rewrites the metadata index instead of
 * re-serialising megabytes of route coordinates; migrates legacy `routes.json` seamlessly.
 */
private class SplitRouteStorage(dir: File) : RecordStorage<SavedRoute> {
    private val legacyFile = JsonFile(dir, "routes.json", ListSerializer(SavedRoute.serializer())) { emptyList() }
    private val metaFile = JsonFile(dir, "routes-meta.json", ListSerializer(RouteMeta.serializer())) { emptyList() }
    private val routesDir = File(dir, "routes")

    private fun routeFile(id: String): JsonFile<SavedRoute?> {
        val safe = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return JsonFile(routesDir, "$safe.json", SavedRoute.serializer().nullable) { null }
    }

    private fun metaOf(list: List<SavedRoute>) = list.map { RouteMeta(it.id, it.name, it.profile, it.createdAt) }

    override fun readAll(): List<SavedRoute> {
        if (metaFile.exists()) {
            val metas = metaFile.read()
            return metas.mapNotNull { m -> routeFile(m.id).read() }
        }
        if (!legacyFile.exists()) return emptyList()
        val legacy = legacyFile.read()
        // Migrate legacy monolithic routes.json into split files on the same disk thread;
        // only delete the legacy file once all route files and metadata index are safely written.
        routesDir.mkdirs()
        var migratedAll = true
        for (r in legacy) runCatching { routeFile(r.id).write(r) }.onFailure { migratedAll = false }
        if (migratedAll && runCatching { metaFile.write(metaOf(legacy)) }.isSuccess) {
            runCatching { legacyFile.delete() }
        }
        return legacy
    }

    override fun writeAll(list: List<SavedRoute>) {
        val metas = metaOf(list)
        diskWriter.execute {
            runCatching {
                routesDir.mkdirs()
                val keepNames = HashSet<String>(list.size)
                for (r in list) {
                    val f = routeFile(r.id)
                    keepNames.add(f.baseFile.name)
                    f.write(r)
                }
                routesDir.listFiles()?.forEach { child ->
                    if (child.name !in keepNames) child.delete()
                }
                metaFile.write(metas)
            }
        }
    }

    override fun writeOrder(list: List<SavedRoute>) {
        metaFile.writeAsync(metaOf(list))
    }

    override fun writeItem(list: List<SavedRoute>, item: SavedRoute) {
        val metas = metaOf(list)
        diskWriter.execute {
            runCatching {
                routesDir.mkdirs()
                routeFile(item.id).write(item)
                metaFile.write(metas)
            }
        }
    }

    override fun writeItems(list: List<SavedRoute>, items: List<SavedRoute>) {
        val metas = metaOf(list)
        diskWriter.execute {
            runCatching {
                routesDir.mkdirs()
                for (item in items) routeFile(item.id).write(item)
                metaFile.write(metas)
            }
        }
    }

    override fun removeItems(list: List<SavedRoute>, removedIds: Set<String>) {
        val metas = metaOf(list)
        diskWriter.execute {
            runCatching {
                for (id in removedIds) routeFile(id).delete()
                if (list.isEmpty()) routesDir.listFiles()?.forEach { it.delete() }
                metaFile.write(metas)
            }
        }
    }
}

/** A list of records with ordered async persistence. */
class RecordList<T : Record> internal constructor(
    private val storage: RecordStorage<T>,
    private val awaitReady: () -> Unit = {},
) {
    internal constructor(dir: File, name: String, serializer: KSerializer<T>, awaitReady: () -> Unit = {}) :
        this(SingleFileStorage(dir, name, serializer), awaitReady)

    private val flow = MutableStateFlow<List<T>>(emptyList())
    val items: StateFlow<List<T>> = flow.asStateFlow()

    @Synchronized internal fun loadFromDisk() {
        flow.value = storage.readAll()
    }

    fun find(id: String): T = flow.value.firstOrNull { it.id == id } ?: fail("记录不存在，可能已经删除。")

    /** Adds or replaces (same id) a record at the top. */
    fun put(item: T) = putPruning(item) { emptySet() }

    /** Selects removals from the same snapshot used to insert the new record. */
    internal fun putPruning(item: T, removals: (List<T>) -> Set<String>) {
        awaitReady()
        synchronized(this) {
            val current = flow.value
            val removed = removals(current)
            val next = listOf(item) + current.filter { it.id != item.id && it.id !in removed }
            if (next.size > Validate.MAX_RECORDS) fail("记录已达 ${Validate.MAX_RECORDS} 条，请先导出并清理。")
            flow.value = next
            if (removed.isEmpty()) storage.writeItem(next, item) else storage.writeAll(next)
        }
    }

    /** Replaces an existing record in place so custom ordering is preserved; prepends if absent. */
    fun replaceInPlace(item: T) {
        awaitReady()
        synchronized(this) {
            val current = flow.value
            val index = current.indexOfFirst { it.id == item.id }
            val next = if (index >= 0) current.toMutableList().apply { set(index, item) }
            else {
                if (current.size + 1 > Validate.MAX_RECORDS) fail("记录已达 ${Validate.MAX_RECORDS} 条，请先导出并清理。")
                listOf(item) + current
            }
            flow.value = next
            storage.writeItem(next, item)
        }
    }

    /** Moves the record with [id] to the top (index 0). */
    fun moveToTop(id: String) {
        awaitReady()
        synchronized(this) {
            val current = flow.value
            val index = current.indexOfFirst { it.id == id }
            if (index <= 0) return
            val next = current.toMutableList()
            val item = next.removeAt(index)
            next.add(0, item)
            flow.value = next
            storage.writeOrder(next)
        }
    }

    /** Moves the record with [id] by [delta] positions (-1 up, +1 down). */
    fun moveBy(id: String, delta: Int) {
        awaitReady()
        synchronized(this) {
            val current = flow.value
            val index = current.indexOfFirst { it.id == id }
            if (index < 0) return
            val target = (index + delta).coerceIn(0, current.lastIndex)
            if (target == index) return
            val next = current.toMutableList()
            val item = next.removeAt(index)
            next.add(target, item)
            flow.value = next
            storage.writeOrder(next)
        }
    }

    /** Room left before [Validate.MAX_RECORDS] once [items] replace the records sharing their ids. */
    fun fits(items: List<T>): Boolean {
        val ids = items.mapTo(HashSet()) { it.id }
        return ids.size + flow.value.count { it.id !in ids } <= Validate.MAX_RECORDS
    }

    /** Adds or replaces many records with one write; [items] end up on top in the given order. */
    fun putAll(items: List<T>) {
        if (items.isEmpty()) return
        awaitReady()
        synchronized(this) {
            if (!fits(items)) fail("记录已达 ${Validate.MAX_RECORDS} 条，请先导出并清理。")
            val unique = items.distinctBy { it.id }
            val ids = unique.mapTo(HashSet()) { it.id }
            val next = unique + flow.value.filter { it.id !in ids }
            flow.value = next
            storage.writeItems(next, unique)
        }
    }

    fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        awaitReady()
        synchronized(this) {
            val next = flow.value.filter { it.id !in ids }
            flow.value = next
            storage.removeItems(next, ids)
        }
    }

    /** Atomically transforms existing records in place (writes once when at least one entry changed). */
    fun updateAll(transform: (T) -> T) {
        awaitReady()
        synchronized(this) {
            val current = flow.value
            val next = current.map(transform)
            if (next != current) {
                flow.value = next
                storage.writeAll(next)
            }
        }
    }

    fun clear() {
        awaitReady()
        synchronized(this) {
            val removed = flow.value.mapTo(HashSet()) { it.id }
            flow.value = emptyList()
            storage.removeItems(emptyList(), removed)
        }
    }
}

/**
 * All of the app's own state. Records and settings live in JSON files under filesDir; the runtime is
 * kept in memory and saved only on important changes (a playing route changes it every second).
 */
class Store(context: Context) {
    private val dir = File(context.filesDir, "store")

    private val settingsFile = JsonFile(dir, "settings.json", Settings.serializer(), SETTINGS_JSON, ::migrateLegacySettings) { Settings() }
    private val runtimeFile = JsonFile(dir, "runtime.json", Runtime.serializer()) { Runtime() }
    private val logFile = JsonFile(dir, "log.json", ListSerializer(LogEntry.serializer())) { emptyList() }

    /** AMap Android (SDK) key: official map, search and routes. Kept apart from settings so it never ends up in an export. */
    private val sdkKeyFile = JsonFile(dir, "amap-sdk-key.json", kotlinx.serialization.serializer<String>()) { "" }

    /** Optional custom-map-style id made in the AMap console; applied to the official map when set. */
    private val sdkStyleIdFile = JsonFile(dir, "amap-style-id.json", kotlinx.serialization.serializer<String>()) { "" }
    private val envFoldersFile = JsonFile(dir, "env-folders.json", ListSerializer(kotlinx.serialization.serializer<String>())) { emptyList() }

    private val initLatch = CountDownLatch(1)
    private val _ready = MutableStateFlow(false)
    /** Becomes true once initial disk files have finished loading off the main thread. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** Blocks until initial disk load completes (must be called OUTSIDE synchronized(this) to avoid deadlocking init). */
    fun awaitReady() {
        if (!_ready.value) initLatch.await()
    }

    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    // Nothing keeps running across a process restart; presets stay selected but switched off.
    private val _runtime = MutableStateFlow(Runtime())
    val runtime: StateFlow<Runtime> = _runtime.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _sdkKey = MutableStateFlow("")
    val sdkKey: StateFlow<String> = _sdkKey.asStateFlow()

    private val _sdkStyleId = MutableStateFlow("")
    val sdkStyleId: StateFlow<String> = _sdkStyleId.asStateFlow()

    private val _environmentFolders = MutableStateFlow<List<String>>(emptyList())
    val environmentFolders: StateFlow<List<String>> = _environmentFolders.asStateFlow()

    val places = RecordList(dir, "places.json", SavedPlace.serializer(), ::awaitReady)
    val routes = RecordList(SplitRouteStorage(dir), ::awaitReady)
    val wifiPresets = RecordList(dir, "wifi.json", WifiPreset.serializer(), ::awaitReady)
    val cellPresets = RecordList(dir, "cells.json", CellPreset.serializer(), ::awaitReady)
    val environments = RecordList(dir, "environments.json", EnvironmentRecord.serializer(), ::awaitReady)

    init {
        // Load all store files on the single ordered disk thread so Application.onCreate never blocks on IO.
        diskWriter.execute {
            try {
                dir.mkdirs()
                // The AMap Web service key (3.1.0 and earlier) is no longer used.
                File(dir, "map-key.json").delete()
                synchronized(this) {
                    _settings.value = settingsFile.read()
                    _runtime.value = runtimeFile.read().copy(
                        enabled = false, paused = false, joystick = false,
                        wifiEnabled = false, cellEnabled = false, gnssProfile = null, error = "", speed = 0.0, anchor = null,
                        autoElevation = null, autoElevationPoint = null, routeElevations = emptyList(), routeElevationHash = "",
                        autoCapture = false, autoCaptureCount = 0, autoCaptureLastAt = 0L,
                    )
                    _logs.value = logFile.read()
                    _sdkKey.value = sdkKeyFile.read()
                    _sdkStyleId.value = sdkStyleIdFile.read()
                    _environmentFolders.value = envFoldersFile.read().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                }
                places.loadFromDisk()
                routes.loadFromDisk()
                wifiPresets.loadFromDisk()
                cellPresets.loadFromDisk()
                environments.loadFromDisk()
            } finally {
                _ready.value = true
                initLatch.countDown()
            }
        }
    }

    fun updateSettings(change: (Settings) -> Settings): Settings {
        awaitReady()
        synchronized(this) {
            val previous = _settings.value
            val next = change(previous)
            if (next != previous) {
                _settings.value = next
                settingsFile.writeAsync(next)
                if (next.lowPerformanceMode != previous.lowPerformanceMode) {
                    log(if (next.lowPerformanceMode) "低性能模式已开启" else "低性能模式已关闭")
                }
            }
            return next
        }
    }

    /** [persist]: also save to disk (selection, presets, errors); moving positions are not saved every step. */
    fun updateRuntime(persist: Boolean = true, change: (Runtime) -> Runtime): Runtime {
        awaitReady()
        synchronized(this) {
            val next = change(_runtime.value)
            _runtime.value = next
            if (persist) runtimeFile.writeAsync(next)
            return next
        }
    }

    fun setSdkKey(key: String) {
        awaitReady()
        synchronized(this) {
            _sdkKey.value = key
            sdkKeyFile.writeAsync(key)
        }
    }

    fun setSdkStyleId(id: String) {
        awaitReady()
        synchronized(this) {
            val trimmed = id.trim()
            _sdkStyleId.value = trimmed
            sdkStyleIdFile.writeAsync(trimmed)
        }
    }

    fun log(message: String) {
        awaitReady()
        synchronized(this) {
            val next = (listOf(LogEntry(System.currentTimeMillis(), message)) + _logs.value).take(100)
            _logs.value = next
            logFile.writeAsync(next)
        }
    }

    fun clearLogs() {
        awaitReady()
        synchronized(this) {
            _logs.value = emptyList()
            logFile.writeAsync(emptyList())
        }
    }

    fun updateEnvironmentFolders(change: (List<String>) -> List<String>): List<String> {
        awaitReady()
        synchronized(this) {
            val prev = _environmentFolders.value
            val next = change(prev)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(Validate.MAX_FOLDERS)
            if (next != prev) {
                _environmentFolders.value = next
                envFoldersFile.writeAsync(next)
            }
            return next
        }
    }

    fun environmentsStorageBytes(): Long =
        File(dir, "environments.json").takeIf { it.exists() }?.length() ?: 0L
}
