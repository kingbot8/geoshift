package app.geoshift.ui.map

import android.animation.ValueAnimator
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.animation.LinearInterpolator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.geoshift.core.Geo
import app.geoshift.core.LatLon
import app.geoshift.data.EnvironmentRecord
import app.geoshift.data.net.AmapSdk
import app.geoshift.map.MapSource
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.TextureMapView
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.CustomMapStyleOptions
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import kotlinx.coroutines.delay

private fun LatLon.amap(): LatLng = MapSource.AMAP.toDisplay(this).let { LatLng(it.lat, it.lon) }
private fun LatLng.stored(): LatLon = MapSource.AMAP.toWgs(LatLon(latitude, longitude))

/**
 * The official AMap map (vector, rotatable, 3D buildings). Only created once the user saved an
 * Android key; [onFailure] reports a map that cannot be created (the caller falls back to tiles),
 * [onSlow] one that shows no map data after a while (usually a key that does not authenticate).
 */
@Composable
fun AmapMap(
    modifier: Modifier,
    sdk: AmapSdk,
    keyRevision: Any,
    virtual: LatLon?,
    simulating: Boolean,
    real: LatLon?,
    selected: LatLon?,
    route: List<LatLon>,
    routeEditing: Boolean,
    anchors: List<LatLon>,
    environments: List<EnvironmentRecord> = emptyList(),
    selectedEnvironmentId: String? = null,
    dark: Boolean,
    styleId: String,
    camera: MapCamera,
    center: CenterRequest?,
    logoBottomMargin: Int,
    visible: Boolean = true,
    lowPerformanceMode: Boolean = false,
    onBearingChanged: (Double) -> Unit,
    onTap: (LatLon) -> Unit,
    onLongPress: (LatLon) -> Unit,
    onSelectEnvironment: (String) -> Unit = {},
    onFailure: (String) -> Unit,
    onSlow: () -> Unit,
) {
    val context = LocalContext.current
    val tap = rememberUpdatedState(onTap)
    val longPress = rememberUpdatedState(onLongPress)
    val bearingChanged = rememberUpdatedState(onBearingChanged)
    val selectEnv = rememberUpdatedState(onSelectEnvironment)
    val result = remember(keyRevision) {
        var created: TextureMapView? = null
        runCatching {
            check(sdk.mapSupported) { "此设备的处理器架构不受高德地图 SDK 支持" }
            check(sdk.configure()) { "未设置高德 Key" }
            MapsInitializer.initialize(context.applicationContext)
            val view = TextureMapView(context).also { created = it }.apply { onCreate(null) }
            NativeLayers(context, view, camera, onBearingChanged = { bearingChanged.value(it) }).apply {
                map.setOnMapClickListener { tap.value(it.stored()) }
                map.setOnMapLongClickListener { longPress.value(it.stored()) }
                map.setOnPOIClickListener { tap.value(it.coordinate.stored()) }
                map.setOnMarkerClickListener { marker ->
                    if (isRouteEditing) {
                        tap.value(marker.position.stored())
                    } else {
                        val envId = marker.`object` as? String
                        if (!envId.isNullOrEmpty()) selectEnv.value(envId)
                    }
                    true
                }
                map.setOnMapLoadedListener { if (!isReleased) { onMapReady(); markLoaded() } }
            }
        }.onFailure { runCatching { created?.onDestroy() } }
    }
    val layers = result.getOrNull()
    if (layers == null) {
        LaunchedEffect(result) { onFailure(result.exceptionOrNull()?.message ?: "高德地图加载失败") }
        return
    }
    val view = layers.view
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isVisible = rememberUpdatedState(visible)
    val resumed = remember(view) { booleanArrayOf(false) }
    fun syncLifecycle() {
        val shouldResume = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && isVisible.value
        if (shouldResume && !resumed[0]) { view.onResume(); resumed[0] = true }
        else if (!shouldResume && resumed[0]) {
            layers.pauseAnimations()
            view.onPause()
            resumed[0] = false
        }
    }
    LaunchedEffect(visible) { syncLifecycle() }
    LaunchedEffect(layers, lowPerformanceMode) {
        if (!layers.isReleased) runCatching {
            layers.map.showBuildings(!lowPerformanceMode)
            layers.map.setRenderFps(if (lowPerformanceMode) 30 else 60)
        }
    }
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
            layers.release()
            appCtx.unregisterComponentCallbacks(memCallbacks)
            lifecycle.removeObserver(observer)
            if (resumed[0]) { view.onPause(); resumed[0] = false }
            view.onDestroy()
        }
    }
    LaunchedEffect(layers) {
        // Only a hint: the key itself is checked separately, and a slow network is no reason to
        // take the official map away (time spent in the background does not count).
        var waited = 0
        while (waited < 20_000 && !layers.dataLoaded) {
            delay(500)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) waited += 500
        }
        if (!layers.dataLoaded) onSlow()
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
    LaunchedEffect(route, routeEditing, anchors, layers) { layers.route(route, routeEditing, anchors) }
    LaunchedEffect(environments, selectedEnvironmentId, layers) { layers.environments(environments, selectedEnvironmentId) }
    AndroidView(factory = { view }, modifier = modifier) {
        layers.map.uiSettings.setLogoBottomMargin(logoBottomMargin)
        layers.applyStyle(styleId, dark)
        layers.markers(virtual, simulating, real, selected, animate = !lowPerformanceMode)
    }
}

private class NativeLayers(
    context: Context,
    val view: TextureMapView,
    private val camera: MapCamera,
    private val onBearingChanged: (Double) -> Unit,
) {
    val map: AMap = view.map
    private val density = context.resources.displayMetrics.density
    private val idleIcon = BitmapDescriptorFactory.fromBitmap(simMarker(context, false).bitmap)
    private val activeIcon = BitmapDescriptorFactory.fromBitmap(simMarker(context, true).bitmap)
    private val realIcon = BitmapDescriptorFactory.fromBitmap(realMarker(context).bitmap)
    private val pinIcon = BitmapDescriptorFactory.fromBitmap(pinDrawable(context).bitmap)
    private val vertexIcon = BitmapDescriptorFactory.fromBitmap(circle(10, 0xFFFFFFFF.toInt(), 0xFF5266E8.toInt()))
    private val startIcon = BitmapDescriptorFactory.fromBitmap(circle(12, 0xFF1FA971.toInt(), 0xFFFFFFFF.toInt()))
    private val endIcon = BitmapDescriptorFactory.fromBitmap(circle(12, 0xFFE5484D.toInt(), 0xFFFFFFFF.toInt()))
    private val envManualIcon = BitmapDescriptorFactory.fromBitmap(envMarker(context, autoCaptured = false, selected = false).bitmap)
    private val envAutoIcon = BitmapDescriptorFactory.fromBitmap(envMarker(context, autoCaptured = true, selected = false).bitmap)
    private val envManualSelIcon = BitmapDescriptorFactory.fromBitmap(envMarker(context, autoCaptured = false, selected = true).bitmap)
    private val envAutoSelIcon = BitmapDescriptorFactory.fromBitmap(envMarker(context, autoCaptured = true, selected = true).bitmap)
    private val virtual: Marker
    private val real: Marker
    private val selected: Marker
    private val casing: Polyline = map.addPolyline(PolylineOptions().color(0xFFFFFFFF.toInt()).width(8 * density).zIndex(1f))
    private val line: Polyline = map.addPolyline(PolylineOptions().color(0xFF5266E8.toInt()).width(5 * density).zIndex(2f))
    private val vertices = mutableListOf<Marker>()
    private data class EnvironmentMarker(val marker: Marker, val position: LatLon, val auto: Boolean, val selected: Boolean)
    private val envMarkers = mutableMapOf<String, EnvironmentMarker>()
    private var ready = false
    @Volatile var dataLoaded = false
        private set

    /** The map finished its first load (cached data may never pass the tile callback). */
    fun markLoaded() { dataLoaded = true }
    private var lastRoute: List<LatLon> = emptyList()
    private var lastEditing = false
    val isRouteEditing get() = lastEditing
    private var lastAnchors: List<LatLon> = emptyList()
    private var lastVirtual: LatLon? = null
    private var virtualInitialized = false
    private var lastSimulating: Boolean? = null
    private var lastSelected: LatLon? = null
    private var lastReal: LatLon? = null
    private var lastStyleId: String? = null
    private var lastDark: Boolean? = null
    private var styleApplied = false
    private var virtualAnimator: ValueAnimator? = null

    init {
        map.isMyLocationEnabled = false
        map.showIndoorMap(false)
        map.setMinZoomLevel(3f)
        map.setMaxZoomLevel(20f)
        map.uiSettings.apply {
            isZoomControlsEnabled = false
            isMyLocationButtonEnabled = false
            isCompassEnabled = false // the map screen has its own compass
            isScaleControlsEnabled = true
            isRotateGesturesEnabled = true
            isTiltGesturesEnabled = true
        }
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(camera.target.amap(), camera.zoom.toFloat()))
        map.setOnCameraChangeListener(object : AMap.OnCameraChangeListener {
            override fun onCameraChange(position: CameraPosition) {
                if (!ready) return
                camera.target = position.target.stored()
                camera.zoom = position.zoom.toDouble()
                onBearingChanged(position.bearing.toDouble())
            }
            override fun onCameraChangeFinish(position: CameraPosition) = onCameraChange(position)
        })
        map.setTileLoadCallback { success, _, _ -> if (success && !dataLoaded) dataLoaded = true }
        virtual = map.addMarker(MarkerOptions().position(camera.target.amap()).icon(idleIcon)
            .anchor(0.5f, 0.5f).infoWindowEnable(false).zIndex(20f))
        real = map.addMarker(MarkerOptions().position(camera.target.amap()).icon(realIcon)
            .anchor(0.5f, 0.5f).infoWindowEnable(false).zIndex(15f).visible(false))
        selected = map.addMarker(MarkerOptions().position(camera.target.amap()).icon(pinIcon)
            .anchor(0.5f, 1f).infoWindowEnable(false).zIndex(30f).visible(false))
    }

    private fun circle(sizeDp: Int, fill: Int, stroke: Int): Bitmap {
        val size = (sizeDp * density).toInt().coerceAtLeast(4)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bitmap)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val r = size / 2f
        p.color = stroke
        c.drawCircle(r, r, r, p)
        p.color = fill
        c.drawCircle(r, r, r - 2.2f * density, p)
        return bitmap
    }

    @Volatile private var released = false
    val isReleased get() = released

    fun onMapReady() {
        if (released) return
        ready = true
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(camera.target.amap(), camera.zoom.toFloat()))
        Handler(Looper.getMainLooper()).post { if (!released) route(lastRoute, lastEditing, lastAnchors) }
    }

    fun pauseAnimations() {
        virtualAnimator?.cancel()
    }

    fun centerOn(target: LatLon, zoom: Double, bearing: Double?, animate: Boolean) {
        val current = map.cameraPosition
        val pos = CameraPosition(target.amap(), zoom.toFloat(), current?.tilt ?: 0f, bearing?.toFloat() ?: current?.bearing ?: 0f)
        val update = CameraUpdateFactory.newCameraPosition(pos)
        if (animate) map.animateCamera(update, 500L, null) else map.moveCamera(update)
    }

    fun markers(virtual: LatLon?, simulating: Boolean, real: LatLon?, selected: LatLon?, animate: Boolean) {
        if (real != lastReal) {
            this.real.isVisible = real != null
            real?.let { this.real.position = it.amap() }
            lastReal = real
        }
        if (!virtualInitialized || virtual != lastVirtual || (!animate && virtualAnimator?.isRunning == true)) {
            val from = lastVirtual
            virtualInitialized = true
            this.virtual.isVisible = virtual != null
            if (virtual != null) {
                // While simulating, glide the marker between consecutive fixes instead of teleporting;
                // a large jump (a manual move, a joystick snap) is applied at once.
                if (animate && simulating && from != null &&
                    Geo.distance(from, virtual) in 0.2..300.0) {
                    animateVirtual(from, virtual)
                } else {
                    virtualAnimator?.cancel()
                    this.virtual.position = virtual.amap()
                }
            } else {
                virtualAnimator?.cancel()
            }
            lastVirtual = virtual
        }
        if (simulating != lastSimulating) {
            this.virtual.setIcon(if (simulating) activeIcon else idleIcon)
            if (!simulating) virtualAnimator?.cancel()
            lastSimulating = simulating
        }
        if (selected != lastSelected) {
            this.selected.isVisible = selected != null
            selected?.let { this.selected.position = it.amap() }
            lastSelected = selected
        }
    }

    private fun animateVirtual(from: LatLon, to: LatLon) {
        virtualAnimator?.cancel()
        val a = from.amap()
        val b = to.amap()
        virtualAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                virtual.position = com.amap.api.maps.model.LatLng(
                    a.latitude + (b.latitude - a.latitude) * t,
                    a.longitude + (b.longitude - a.longitude) * t,
                )
            }
            start()
        }
    }

    /** A custom style id (made in the AMap console) overrides day/night; empty restores the preset. */
    fun applyStyle(styleId: String, dark: Boolean) {
        if (styleId == lastStyleId && dark == lastDark) return
        lastStyleId = styleId
        lastDark = dark
        if (styleId.isNotEmpty()) {
            if (map.mapType != AMap.MAP_TYPE_NORMAL) map.mapType = AMap.MAP_TYPE_NORMAL
            map.setCustomMapStyle(CustomMapStyleOptions().setEnable(true).setStyleId(styleId))
            styleApplied = true
        } else {
            if (styleApplied) {
                map.setCustomMapStyle(CustomMapStyleOptions().setEnable(false))
                styleApplied = false
            }
            val type = if (dark) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL
            if (map.mapType != type) map.mapType = type
        }
    }

    fun release() {
        released = true
        virtualAnimator?.cancel()
        virtualAnimator = null
    }

    fun route(points: List<LatLon>, editing: Boolean, anchors: List<LatLon>) {
        lastRoute = points
        lastEditing = editing
        lastAnchors = anchors
        vertices.forEach { it.remove() }
        vertices.clear()
        val shown = points.map { it.amap() }
        line.points = shown
        casing.points = shown
        line.isVisible = points.size >= 2
        casing.isVisible = points.size >= 2
        val middle = when {
            anchors.isNotEmpty() -> anchors.drop(1).dropLast(1)
            editing || points.size <= 60 -> points.drop(1).dropLast(1)
            else -> emptyList()
        }
        for (p in middle) vertices.add(map.addMarker(MarkerOptions().position(p.amap()).icon(vertexIcon)
            .anchor(0.5f, 0.5f).infoWindowEnable(false).zIndex(5f)))
        points.firstOrNull()?.let { vertices.add(map.addMarker(MarkerOptions().position(it.amap()).icon(startIcon)
            .anchor(0.5f, 0.5f).infoWindowEnable(false).zIndex(6f))) }
        if (points.size > 1) vertices.add(map.addMarker(MarkerOptions().position(points.last().amap()).icon(endIcon)
            .anchor(0.5f, 0.5f).infoWindowEnable(false).zIndex(6f)))
    }

    fun environments(list: List<EnvironmentRecord>, selectedId: String?) {
        val ids = list.mapTo(HashSet()) { it.id }
        val existing = envMarkers.entries.iterator()
        while (existing.hasNext()) {
            val entry = existing.next()
            if (entry.key !in ids) {
                entry.value.marker.remove()
                existing.remove()
            }
        }
        for (env in list) {
            val sel = env.id == selectedId
            val previous = envMarkers[env.id]
            if (previous != null && previous.position == env.position &&
                previous.auto == env.autoCaptured && previous.selected == sel
            ) continue
            val icon = when {
                env.autoCaptured && sel -> envAutoSelIcon
                env.autoCaptured -> envAutoIcon
                sel -> envManualSelIcon
                else -> envManualIcon
            }
            val zIndex = if (sel) 14f else 10f
            val marker = previous?.marker?.apply {
                if (previous.position != env.position) position = env.position.amap()
                if (previous.selected != sel || previous.auto != env.autoCaptured) setIcon(icon)
                this.zIndex = zIndex
            } ?: map.addMarker(
                MarkerOptions()
                    .position(env.position.amap())
                    .icon(icon)
                    .anchor(0.5f, 0.5f)
                    .infoWindowEnable(false)
                    .zIndex(zIndex),
            ).apply { `object` = env.id }
            envMarkers[env.id] = EnvironmentMarker(marker, env.position, env.autoCaptured, sel)
        }
    }
}
