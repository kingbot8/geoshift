package app.geoshift.ui.map

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.geoshift.core.LatLon
import app.geoshift.data.EnvironmentRecord
import app.geoshift.map.MapSource
import app.geoshift.ui.components.formatCoord
import app.geoshift.ui.theme.palette
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** A request to move the camera; a new [token] re-triggers the same target. */
data class CenterRequest(val target: LatLon, val zoom: Double? = null, val bearing: Double? = null, val token: Long = System.nanoTime())

class MapCamera(var target: LatLon, var zoom: Double = 15.0, var handledToken: Long? = null)

/** Vector tiles from OpenFreeMap: crisp labels, smooth zoom and rotation, no key. WGS-84 like OSM. */
private const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK_STYLE = "https://tiles.openfreemap.org/styles/dark"
/** Shown before online maps are allowed: no network requests at all. */
private const val OFFLINE_STYLE = """{"version":8,"sources":{},"layers":[{"id":"bg","type":"background","paint":{"background-color":"#E9ECF2"}}]}"""

private fun amapUrls(query: String) = (1..4).joinToString(",") {
    "\"https://wprd0$it.is.autonavi.com/appmaptile?lang=zh_cn&$query&x={x}&y={y}&z={z}\""
}

/** Inverts a light raster map for dark mode while keeping its hues (as the osmdroid layer does). */
private fun darkRaster(dark: Boolean) = if (!dark) "{}" else
    """{"raster-brightness-min":0.92,"raster-brightness-max":0.08,"raster-hue-rotate":180,"raster-saturation":-0.6,"raster-contrast":-0.1}"""

/**
 * AMap road map, sharp on dense screens: tiles of the next zoom level drawn at 128 dp (what AMap's
 * own web map does on high-density screens), instead of 256-pixel tiles stretched 2-3x. GCJ-02.
 */
private fun amapStyle(dark: Boolean) = """{"version":8,
  "sources":{"amap":{"type":"raster","tiles":[${amapUrls("size=1&scl=1&style=7")}],"tileSize":128,"minzoom":3,"maxzoom":19}},
  "layers":[
    {"id":"bg","type":"background","paint":{"background-color":"${if (dark) "#1B1E27" else "#F5F3EE"}"}},
    {"id":"amap","type":"raster","source":"amap","paint":${darkRaster(dark)}}]}"""

/** Standard OpenStreetMap raster tiles rendered through MapLibre (rotatable, hardware-accelerated). */
private fun osmStyle(dark: Boolean) = """{"version":8,
  "sources":{"osm":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],"tileSize":256,"minzoom":2,"maxzoom":19}},
  "layers":[
    {"id":"bg","type":"background","paint":{"background-color":"${if (dark) "#1B1E27" else "#F2EFE9"}"}},
    {"id":"osm","type":"raster","source":"osm","paint":${darkRaster(dark)}}]}"""

/** Esri World Imagery, next zoom level drawn at 128 dp: twice the detail of plain 256-pixel tiles. */
private const val SATELLITE_STYLE = """{"version":8,
  "sources":{"esri":{"type":"raster","tiles":["https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"],"tileSize":128,"minzoom":3,"maxzoom":19}},
  "layers":[{"id":"bg","type":"background","paint":{"background-color":"#1B1E27"}},{"id":"esri","type":"raster","source":"esri"}]}"""

// MapLibre zoom counts 512-pixel tiles, osmdroid 256-pixel tiles: one level apart for the same scale.
private fun toVectorZoom(zoom: Double) = zoom - 1
private fun fromVectorZoom(zoom: Double) = zoom + 1

@Composable
fun VectorMap(
    modifier: Modifier,
    virtual: LatLon?,
    simulating: Boolean,
    real: LatLon?,
    selected: LatLon?,
    route: List<LatLon>,
    routeEditing: Boolean,
    anchors: List<LatLon>,
    environments: List<EnvironmentRecord> = emptyList(),
    selectedEnvironmentId: String? = null,
    online: Boolean,
    dark: Boolean,
    source: MapSource,
    camera: MapCamera,
    center: CenterRequest?,
    visible: Boolean = true,
    lowPerformanceMode: Boolean = false,
    onBearingChanged: (Double) -> Unit = {},
    onTap: (LatLon) -> Unit,
    onLongPress: (LatLon) -> Unit,
    onSelectEnvironment: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val tap = rememberUpdatedState(onTap)
    val longPress = rememberUpdatedState(onLongPress)
    val bearingChanged = rememberUpdatedState(onBearingChanged)
    val selectEnv = rememberUpdatedState(onSelectEnvironment)
    val layers = remember {
        MapLibre.getInstance(context.applicationContext)
        val options = MapLibreMapOptions.createFromAttributes(context).textureMode(true)
        VectorLayers(context, MapView(context, options).apply { onCreate(null) }, camera,
            onBearingChanged = { bearingChanged.value(it) },
            onTap = { tap.value(it) }, onLongPress = { longPress.value(it) },
            onSelectEnvironment = { selectEnv.value(it) })
    }
    val view = layers.view
    LaunchedEffect(view, lowPerformanceMode) {
        // MapLibre ignores zero; Int.MAX_VALUE restores effectively uncapped rendering.
        view.setMaximumFps(if (lowPerformanceMode) 30 else Int.MAX_VALUE)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isVisible = rememberUpdatedState(visible)
    val activeState = remember(view) { booleanArrayOf(false, false) } // [started, resumed]
    fun syncLifecycle() {
        val state = lifecycle.currentState
        val shouldStart = state.isAtLeast(Lifecycle.State.STARTED) && isVisible.value
        val shouldResume = state.isAtLeast(Lifecycle.State.RESUMED) && isVisible.value
        if (shouldStart && !activeState[0]) { view.onStart(); activeState[0] = true }
        if (shouldResume && !activeState[1]) { view.onResume(); activeState[1] = true }
        if (!shouldResume && activeState[1]) { view.onPause(); activeState[1] = false }
        if (!shouldStart && activeState[0]) { view.onStop(); activeState[0] = false }
    }
    LaunchedEffect(visible) { syncLifecycle() }
    DisposableEffect(view, lifecycle, context) {
        val observer = LifecycleEventObserver { _, _ -> syncLifecycle() }
        val appCtx = context.applicationContext
        val memCallbacks = object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) runCatching { view.onLowMemory() }
            }
            override fun onConfigurationChanged(newConfig: Configuration) {}
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() { runCatching { view.onLowMemory() } }
        }
        appCtx.registerComponentCallbacks(memCallbacks)
        lifecycle.addObserver(observer)
        syncLifecycle()
        onDispose {
            layers.destroyed = true
            appCtx.unregisterComponentCallbacks(memCallbacks)
            lifecycle.removeObserver(observer)
            if (activeState[1]) { view.onPause(); activeState[1] = false }
            if (activeState[0]) { view.onStop(); activeState[0] = false }
            view.onDestroy()
        }
    }
    LaunchedEffect(center, layers) {
        val request = center ?: return@LaunchedEffect
        if (camera.handledToken == request.token) return@LaunchedEffect
        camera.handledToken = request.token
        val zoom = request.zoom ?: maxOf(camera.zoom, 15.0)
        camera.target = request.target
        camera.zoom = zoom
        layers.centerOn(request.target, zoom, request.bearing, animate = !lowPerformanceMode)
    }
    LaunchedEffect(online, dark, source, layers) {
        MapLibre.setConnected(online)
        layers.style(styleSpecFor(online, dark, source), if (online) source else MapSource.VECTOR)
    }
    LaunchedEffect(route, routeEditing, anchors, layers) { layers.route(route, routeEditing, anchors) }
    LaunchedEffect(environments, selectedEnvironmentId, layers) { layers.environments(environments, selectedEnvironmentId) }
    AndroidView(factory = { view }, modifier = modifier) {
        layers.markers(virtual, simulating, real, selected)
    }
}

private fun styleSpecFor(online: Boolean, dark: Boolean, source: MapSource): StyleSpec = when {
    !online -> StyleSpec(null, OFFLINE_STYLE)
    source == MapSource.OSM -> StyleSpec(null, osmStyle(dark))
    source == MapSource.AMAP -> StyleSpec(null, amapStyle(dark))
    source == MapSource.SATELLITE -> StyleSpec(null, SATELLITE_STYLE)
    else -> StyleSpec(if (dark) DARK_STYLE else LIGHT_STYLE, null)
}

/** OpenMapTiles carry names in many languages; show the Chinese one where it exists. */
private fun chineseLabels(style: Style) {
    val name = Expression.toString(
        Expression.coalesce(
            Expression.get("name:zh-Hans"),
            Expression.get("name:zh"),
            Expression.get("name:nonlatin"),
            Expression.get("name"),
            Expression.literal(""),
        ),
    )
    for (layer in style.layers) {
        if (layer !is SymbolLayer) continue
        val field = runCatching { layer.textField.expression?.toString() }.getOrNull() ?: continue
        if ("name" in field) layer.setProperties(PropertyFactory.textField(name))
    }
}

/** Lightweight non-scrollable map thumbnail card used in Environment bottom sheets. */
@Composable
fun EnvironmentMapPreview(
    position: LatLon,
    online: Boolean,
    dark: Boolean,
    source: MapSource,
    modifier: Modifier = Modifier,
    onOpenFullMap: () -> Unit,
) {
    val context = LocalContext.current
    val activeSource = if (online) source else MapSource.VECTOR
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(164.dp)
            .clip(MaterialTheme.shapes.large)
            .border(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (online) {
            val openClick = rememberUpdatedState(onOpenFullMap)
            val holder = remember {
                MapLibre.getInstance(context.applicationContext)
                val options = MapLibreMapOptions.createFromAttributes(context).textureMode(true)
                val mv = MapView(context, options).apply { onCreate(null) }
                mv to pinDrawable(context).bitmap
            }
            val mv = holder.first
            val pinBitmap = holder.second
            val mapRef = remember(mv) { arrayOfNulls<MapLibreMap>(1) }
            val destroyedRef = remember(mv) { booleanArrayOf(false) }
            val lifecycle = LocalLifecycleOwner.current.lifecycle

            LaunchedEffect(mv, position, dark, source) {
                MapLibre.setConnected(true)
                val spec = styleSpecFor(true, dark, source)
                val applyCameraAndStyle: (MapLibreMap) -> Unit = { m ->
                    val disp = activeSource.toDisplay(position)
                    m.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder().target(LatLng(disp.lat, disp.lon)).zoom(toVectorZoom(15.5)).build(),
                        ),
                    )
                    val builder = if (spec.url != null) Style.Builder().fromUri(spec.url) else Style.Builder().fromJson(spec.json!!)
                    m.setStyle(builder) { style ->
                        if (destroyedRef[0]) return@setStyle
                        chineseLabels(style)
                        style.addImage("gs-preview-pin", pinBitmap)
                        style.addSource(
                            GeoJsonSource(
                                "gs-preview-src",
                                FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(Point.fromLngLat(disp.lon, disp.lat)))),
                            ),
                        )
                        style.addLayer(
                            SymbolLayer("gs-preview-layer", "gs-preview-src").withProperties(
                                PropertyFactory.iconImage("gs-preview-pin"),
                                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                                PropertyFactory.iconAllowOverlap(true),
                            ),
                        )
                    }
                }
                val existing = mapRef[0]
                if (existing != null) {
                    applyCameraAndStyle(existing)
                } else {
                    mv.getMapAsync { m ->
                        if (destroyedRef[0]) return@getMapAsync
                        mapRef[0] = m
                        m.uiSettings.apply {
                            isLogoEnabled = false
                            isAttributionEnabled = false
                            isCompassEnabled = false
                            setAllGesturesEnabled(false)
                        }
                        m.addOnMapClickListener { openClick.value(); true }
                        applyCameraAndStyle(m)
                    }
                }
            }

            DisposableEffect(mv, lifecycle) {
                var started = false
                var resumed = false
                fun sync() {
                    val st = lifecycle.currentState
                    if (st.isAtLeast(Lifecycle.State.STARTED) && !started) { mv.onStart(); started = true }
                    if (st.isAtLeast(Lifecycle.State.RESUMED) && !resumed) { mv.onResume(); resumed = true }
                    if (!st.isAtLeast(Lifecycle.State.RESUMED) && resumed) { mv.onPause(); resumed = false }
                    if (!st.isAtLeast(Lifecycle.State.STARTED) && started) { mv.onStop(); started = false }
                }
                val obs = LifecycleEventObserver { _, _ -> sync() }
                lifecycle.addObserver(obs)
                sync()
                onDispose {
                    destroyedRef[0] = true
                    lifecycle.removeObserver(obs)
                    if (resumed) mv.onPause()
                    if (started) mv.onStop()
                    mv.onDestroy()
                }
            }

            AndroidView(factory = { mv }, modifier = Modifier.fillMaxSize())
            // Transparent clickable scrim ensures reliable single-tap handoff even inside bottom sheet.
            Box(Modifier.fillMaxSize().clickable(onClick = onOpenFullMap))
        } else {
            Column(
                Modifier.fillMaxSize().clickable(onClick = onOpenFullMap).padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Rounded.Map, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                Spacer(Modifier.size(6.dp))
                Text(
                    formatCoord(position.lat, position.lon),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                )
                Text("点击在地图中定位查看", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Surface(
            onClick = onOpenFullMap,
            shape = CircleShape,
            color = palette.glass.copy(alpha = 0.92f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
        ) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.OpenInFull, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Text("在地图定位", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** A style given by URL or by inline JSON. */
private data class StyleSpec(val url: String?, val json: String?)

private class VectorLayers(
    context: Context,
    val view: MapView,
    private val camera: MapCamera,
    private val onBearingChanged: (Double) -> Unit,
    private val onTap: (LatLon) -> Unit,
    private val onLongPress: (LatLon) -> Unit,
    private val onSelectEnvironment: (String) -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private val idleIcon = simMarker(context, false).bitmap
    private val activeIcon = simMarker(context, true).bitmap
    private val realIcon = realMarker(context).bitmap
    private val pinIcon = pinDrawable(context).bitmap
    private val envManualIcon = envMarker(context, autoCaptured = false, selected = false).bitmap
    private val envAutoIcon = envMarker(context, autoCaptured = true, selected = false).bitmap
    private val envManualSelIcon = envMarker(context, autoCaptured = false, selected = true).bitmap
    private val envAutoSelIcon = envMarker(context, autoCaptured = true, selected = true).bitmap
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var spec: StyleSpec? = null
    private var pendingSource = MapSource.VECTOR
    @Volatile var destroyed = false
    /** Coordinate system of the current style: GCJ-02 for AMap, WGS-84 otherwise. Stored data stays WGS-84. */
    private var source = MapSource.VECTOR

    private fun LatLon.latLng() = source.toDisplay(this).let { LatLng(it.lat, it.lon) }
    private fun LatLon.point(): Point = source.toDisplay(this).let { Point.fromLngLat(it.lon, it.lat) }
    private fun LatLng.stored(): LatLon = source.toWgs(LatLon(latitude, longitude))

    // Latest data, re-applied whenever a style finishes loading.
    private var virtual: LatLon? = camera.target
    private var simulating = false
    private var real: LatLon? = null
    private var selected: LatLon? = null
    private var routePoints: List<LatLon> = emptyList()
    private var editing = false
    private var anchors: List<LatLon> = emptyList()
    private var envList: List<EnvironmentRecord> = emptyList()
    private var selectedEnvId: String? = null

    init {
        view.getMapAsync { m ->
            if (destroyed) return@getMapAsync
            map = m
            m.setMinZoomPreference(2.0)
            m.setMaxZoomPreference(19.0)
            m.uiSettings.apply {
                isLogoEnabled = false
                isAttributionEnabled = false // credited by the text overlay of the map screen
                isCompassEnabled = false // handled by native Compose compass button in MapScreen
                isRotateGesturesEnabled = true
                isTiltGesturesEnabled = true
            }
            m.cameraPosition = CameraPosition.Builder().target(camera.target.latLng()).zoom(toVectorZoom(camera.zoom)).build()
            m.addOnCameraMoveListener {
                if (switching) return@addOnCameraMoveListener
                val p = m.cameraPosition
                p.target?.let { camera.target = it.stored() }
                camera.zoom = fromVectorZoom(p.zoom)
                onBearingChanged(p.bearing)
            }
            m.addOnMapClickListener { latLng ->
                if (!editing && envList.isNotEmpty()) {
                    val pt = m.projection.toScreenLocation(latLng)
                    val hitPad = 20f * density
                    val hitBox = RectF(pt.x - hitPad, pt.y - hitPad, pt.x + hitPad, pt.y + hitPad)
                    val hitId = runCatching {
                        m.queryRenderedFeatures(hitBox, LAYER_ENVS).firstOrNull()?.getStringProperty("id")
                    }.getOrNull()
                    if (!hitId.isNullOrEmpty()) {
                        onSelectEnvironment(hitId)
                        return@addOnMapClickListener true
                    }
                }
                onTap(latLng.stored())
                true
            }
            m.addOnMapLongClickListener { onLongPress(it.stored()); true }
            val pending = spec
            spec = null
            if (pending != null) style(pending, pendingSource)
        }
    }

    private var switching = false

    fun style(next: StyleSpec, nextSource: MapSource) {
        if (destroyed || next == spec) return
        spec = next
        pendingSource = nextSource
        val m = map ?: return
        style = null
        if (nextSource != source) {
            // Same place on the ground, expressed in the new style's coordinate system.
            source = nextSource
            switching = true
            m.moveCamera(CameraUpdateFactory.newLatLng(camera.target.latLng()))
            switching = false
        }
        val builder = if (next.url != null) Style.Builder().fromUri(next.url) else Style.Builder().fromJson(next.json!!)
        m.setStyle(builder) { loaded ->
            if (destroyed || spec != next) return@setStyle
            chineseLabels(loaded)
            addOverlay(loaded)
            style = loaded
            pushRoute()
            pushEnvironments()
            pushMarkers()
        }
    }

    fun centerOn(target: LatLon, zoom: Double, bearing: Double?, animate: Boolean) {
        val m = map ?: return
        val currentBearing = m.cameraPosition.bearing
        val pos = CameraPosition.Builder().target(target.latLng()).zoom(toVectorZoom(zoom)).bearing(bearing ?: currentBearing).build()
        val update = CameraUpdateFactory.newCameraPosition(pos)
        if (animate) m.animateCamera(update, 500) else m.moveCamera(update)
    }

    fun route(points: List<LatLon>, editing: Boolean, anchors: List<LatLon>) {
        routePoints = points
        this.editing = editing
        this.anchors = anchors
        pushRoute()
    }

    fun environments(list: List<EnvironmentRecord>, selectedId: String?) {
        envList = list
        selectedEnvId = selectedId
        pushEnvironments()
    }

    fun markers(virtual: LatLon?, simulating: Boolean, real: LatLon?, selected: LatLon?) {
        if (virtual == this.virtual && simulating == this.simulating && real == this.real && selected == this.selected && style != null) return
        this.virtual = virtual
        this.simulating = simulating
        this.real = real
        this.selected = selected
        pushMarkers()
    }

    private fun addOverlay(style: Style) {
        style.addImage(IMG_IDLE, idleIcon)
        style.addImage(IMG_ACTIVE, activeIcon)
        style.addImage(IMG_PIN, pinIcon)
        style.addImage(IMG_REAL, realIcon)
        style.addImage(IMG_ENV_MANUAL, envManualIcon)
        style.addImage(IMG_ENV_AUTO, envAutoIcon)
        style.addImage(IMG_ENV_MANUAL_SEL, envManualSelIcon)
        style.addImage(IMG_ENV_AUTO_SEL, envAutoSelIcon)
        for (id in listOf(SRC_ROUTE, SRC_VERTICES, SRC_ENDS, SRC_ENVS, SRC_REAL, SRC_VIRTUAL, SRC_SELECTED)) style.addSource(GeoJsonSource(id))
        // The route line goes under the map's labels so street names stay readable; markers go on top.
        val firstLabel = style.layers.firstOrNull { it is SymbolLayer }?.id
        fun addLine(layer: LineLayer) = if (firstLabel != null) style.addLayerBelow(layer, firstLabel) else style.addLayer(layer)
        addLine(LineLayer("gs-route-casing", SRC_ROUTE).withProperties(
            PropertyFactory.lineColor("#FFFFFF"), PropertyFactory.lineWidth(8f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
        addLine(LineLayer("gs-route", SRC_ROUTE).withProperties(
            PropertyFactory.lineColor("#5266E8"), PropertyFactory.lineWidth(5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)))
        style.addLayer(CircleLayer("gs-vertices", SRC_VERTICES).withProperties(
            PropertyFactory.circleRadius(4.5f), PropertyFactory.circleColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(2.5f), PropertyFactory.circleStrokeColor("#5266E8")))
        style.addLayer(CircleLayer("gs-ends", SRC_ENDS).withProperties(
            PropertyFactory.circleRadius(5f), PropertyFactory.circleStrokeWidth(2f), PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleColor(Expression.match(Expression.get("kind"), Expression.literal("#E5484D"),
                Expression.stop("start", Expression.literal("#1FA971"))))))
        style.addLayer(SymbolLayer(LAYER_ENVS, SRC_ENVS).withProperties(
            PropertyFactory.iconImage(Expression.get("icon")),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ))
        style.addLayer(SymbolLayer("gs-real", SRC_REAL).withProperties(
            PropertyFactory.iconImage(IMG_REAL), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true)))
        style.addLayer(SymbolLayer("gs-virtual", SRC_VIRTUAL).withProperties(
            PropertyFactory.iconImage(IMG_IDLE), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true)))
        style.addLayer(SymbolLayer("gs-selected", SRC_SELECTED).withProperties(
            PropertyFactory.iconImage(IMG_PIN), PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true)))
    }

    private fun pushEnvironments() {
        val features = envList.take(300).map { env ->
            val sel = env.id == selectedEnvId
            val icon = when {
                env.autoCaptured && sel -> IMG_ENV_AUTO_SEL
                env.autoCaptured -> IMG_ENV_AUTO
                sel -> IMG_ENV_MANUAL_SEL
                else -> IMG_ENV_MANUAL
            }
            Feature.fromGeometry(env.position.point()).apply {
                addStringProperty("id", env.id)
                addStringProperty("icon", icon)
            }
        }
        source(SRC_ENVS)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun source(id: String): GeoJsonSource? = style?.getSourceAs(id)

    private fun pushRoute() {
        val points = routePoints
        source(SRC_ROUTE)?.setGeoJson(FeatureCollection.fromFeatures(
            if (points.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(points.map { it.point() }))) else emptyList()))
        val vertices = when {
            anchors.isNotEmpty() -> anchors
            editing || points.size <= 60 -> points
            else -> emptyList()
        }
        source(SRC_VERTICES)?.setGeoJson(FeatureCollection.fromFeatures(vertices.map { Feature.fromGeometry(it.point()) }))
        val ends = buildList {
            points.firstOrNull()?.let { add(Feature.fromGeometry(it.point()).apply { addStringProperty("kind", "start") }) }
            if (points.size > 1) add(Feature.fromGeometry(points.last().point()).apply { addStringProperty("kind", "end") })
        }
        source(SRC_ENDS)?.setGeoJson(FeatureCollection.fromFeatures(ends))
    }

    private fun pushMarkers() {
        val s = style ?: return
        source(SRC_VIRTUAL)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(virtual?.let { Feature.fromGeometry(it.point()) })))
        s.getLayerAs<SymbolLayer>("gs-virtual")?.setProperties(PropertyFactory.iconImage(if (simulating) IMG_ACTIVE else IMG_IDLE))
        source(SRC_SELECTED)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(selected?.let { Feature.fromGeometry(it.point()) })))
        source(SRC_REAL)?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(real?.let { Feature.fromGeometry(it.point()) })))
    }

    companion object {
        private const val SRC_ROUTE = "gs-route-src"
        private const val SRC_VERTICES = "gs-vertices-src"
        private const val SRC_ENDS = "gs-ends-src"
        private const val SRC_ENVS = "gs-envs-src"
        private const val SRC_VIRTUAL = "gs-virtual-src"
        private const val SRC_SELECTED = "gs-selected-src"
        private const val SRC_REAL = "gs-real-src"
        private const val LAYER_ENVS = "gs-envs"
        private const val IMG_REAL = "gs-real"
        private const val IMG_IDLE = "gs-dot-idle"
        private const val IMG_ACTIVE = "gs-dot-active"
        private const val IMG_PIN = "gs-pin"
        private const val IMG_ENV_MANUAL = "gs-env-manual"
        private const val IMG_ENV_AUTO = "gs-env-auto"
        private const val IMG_ENV_MANUAL_SEL = "gs-env-manual-sel"
        private const val IMG_ENV_AUTO_SEL = "gs-env-auto-sel"
    }
}
