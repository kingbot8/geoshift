package app.geoshift.ui.mock

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geoshift.core.LatLon
import app.geoshift.ui.AppState
import app.geoshift.data.SpeedMode
import app.geoshift.data.Validate
import app.geoshift.data.buildDefaultEnvironmentName
import app.geoshift.data.formatKmh
import app.geoshift.data.formatStorageSize
import app.geoshift.data.stopToastMessage
import app.geoshift.ui.AppViewModel
import app.geoshift.ui.components.Segmented
import app.geoshift.ui.components.IosSwitch
import app.geoshift.ui.components.ConfirmDialog
import app.geoshift.ui.components.CoordinateRow
import app.geoshift.ui.components.InputDialog
import app.geoshift.ui.components.PageHeader
import app.geoshift.ui.components.PortalCard
import app.geoshift.ui.components.RowDivider
import app.geoshift.ui.components.SectionTitle
import app.geoshift.ui.components.SettingGroup
import app.geoshift.ui.components.SettingRow
import app.geoshift.ui.components.StatusPill
import app.geoshift.ui.components.StatusTone
import app.geoshift.ui.components.ToggleTile
import app.geoshift.ui.components.formatCoord
import app.geoshift.ui.components.formatDistance
import app.geoshift.ui.components.formatNumber
import app.geoshift.ui.components.formatTime
import app.geoshift.ui.theme.Danger
import app.geoshift.ui.theme.LiveEnd
import app.geoshift.ui.theme.LiveStart
import app.geoshift.ui.theme.Warning
import app.geoshift.ui.theme.palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import app.geoshift.core.Repeat
import kotlin.math.roundToInt

/** Problems that keep simulation from starting, each with a short fix description. */
fun readinessIssues(s: AppState): List<String> = buildList {
    if (!s.settings.privacyAccepted) add("尚未同意使用须知")
    if (!s.caps.preciseLocation) add("未授予精确位置权限")
    if (!s.caps.locationEnabled) add("系统定位已关闭")
    if (s.settings.xposed) {
        if (s.caps.framework == null) add("Xposed 框架中未启用 Geoshift")
        else if (!s.caps.hookActive) add("系统框架中未运行 Geoshift 模块")
    } else if (!s.caps.mockSelected) add("未将本应用设为模拟位置信息应用")
}

/**
 * The console: what is being simulated right now, one tile per signal, the route player and the
 * tools that are not tied to a map point.
 */
@Composable
fun MockScreen(
    s: AppState,
    vm: AppViewModel,
    contentPadding: PaddingValues,
    onOpenSetup: () -> Unit,
    onOpenWifi: () -> Unit,
    onOpenCell: () -> Unit,
    onPickRoute: () -> Unit,
) {
    val r = s.runtime
    var gnssDialog by remember { mutableStateOf(false) }
    var bearingDialog by rememberSaveable { mutableStateOf(false) }
    var captureTime by remember { mutableStateOf<String?>(null) }
    var captureConfirm by remember { mutableStateOf<CaptureDraft?>(null) }
    var autoCaptureDialog by remember { mutableStateOf(false) }
    var originalPosition by remember { mutableStateOf<LatLon?>(null) }
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    var currentAddress by remember { mutableStateOf("") }
    val issues = readinessIssues(s)

    val showAddress = s.settings.privacyAccepted && !s.settings.lowPerformanceMode && (!r.enabled || !r.routeMode)
    LaunchedEffect(r.position, showAddress) {
        if (showAddress) {
            val target = r.position
            delay(500)
            val resolved = withContext(Dispatchers.IO) { vm.engine.reverseGeocodeSuspend(target) }
            if (vm.state.value?.runtime?.position == target) currentAddress = resolved
        } else {
            currentAddress = ""
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(bottom = contentPadding.calculateBottomPadding() + 20.dp),
    ) {
        PageHeader("控制台", if (s.settings.xposed) "Xposed 系统级模拟" else "标准 Android 模拟位置")

        StatusHero(s, currentAddress,
            onToggle = {
                if (r.enabled) vm.run(stopToastMessage(r)) { stop() }
                else vm.run("模拟定位已开启") { if (r.routeMode && s.currentRoute.size >= 2) startRoute() else startPoint() }
            },
            onPause = { vm.run(if (r.routeFinished) "路线重新开始" else if (r.paused) "路线模拟继续" else "路线模拟已暂停") { pauseRoute(!r.paused) } },
            onCopyCoord = { vm.toast("虚拟坐标已复制到剪贴板") },
        )

        if (issues.isNotEmpty()) {
            Spacer(Modifier.size(12.dp))
            Row(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(MaterialTheme.shapes.large)
                    .background(Warning.copy(alpha = 0.12f)).clickable(onClick = onOpenSetup).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.WarningAmber, null, tint = Warning)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("还需完成 ${issues.size} 项设置", style = MaterialTheme.typography.titleSmall)
                    Text(issues.joinToString("、"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        SectionTitle("模拟项目")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToggleTile(Icons.Rounded.LocationOn, "单点定位",
                    if (r.enabled && !r.routeMode) "固定在模拟位置" else "点击开启", r.enabled && !r.routeMode, Modifier.weight(1f),
                    accentColor = palette.blue) {
                    if (r.enabled && !r.routeMode) vm.run(stopToastMessage(r)) { stop() } else vm.run("模拟定位已开启") { startPoint() }
                }
                ToggleTile(Icons.Rounded.SportsEsports, "摇杆", if (r.joystick) "悬浮窗已显示（可拖动）" else "推杆移动 · 可自由拖动", r.joystick, Modifier.weight(1f),
                    accentColor = palette.pink) {
                    vm.run(if (r.joystick) "摇杆悬浮窗已关闭" else "摇杆服务已启动") { joystick(!r.joystick) }
                }
            }
            val wifiCount = r.wifiScan.size.coerceAtLeast(if (r.wifi != null) 1 else 0)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToggleTile(
                    Icons.Rounded.Wifi,
                    "Wi-Fi",
                    when {
                        r.wifiEnabled && wifiCount > 1 -> "$wifiCount 个热点"
                        r.wifiEnabled -> r.wifi?.ssid?.ifBlank { "隐藏网络" } ?: "已开启"
                        wifiCount > 0 -> "已关闭（$wifiCount 个）"
                        else -> "未设置"
                    },
                    r.wifiEnabled, Modifier.weight(1f), hasSubpage = true, accentColor = palette.teal, onClick = onOpenWifi,
                )
                ToggleTile(
                    Icons.Rounded.CellTower,
                    "基站",
                    when {
                        r.cellEnabled -> "${r.cells.size.coerceAtLeast(1)} 个小区"
                        r.cells.isNotEmpty() -> "已关闭（${r.cells.size} 个）"
                        else -> "未设置"
                    },
                    r.cellEnabled, Modifier.weight(1f), hasSubpage = true, accentColor = palette.purple, onClick = onOpenCell,
                )
            }
            val gnssProfile = r.gnssProfile.takeIf { r.enabled }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToggleTile(Icons.Rounded.SatelliteAlt, "卫星",
                    when {
                        !s.caps.gnssSimulation -> "需 Android 11+ 与 Xposed"
                        gnssProfile != null -> "环境 · ${gnssProfile.scene.label}"
                        s.settings.gnss -> "${s.settings.satellites} 颗卫星"
                        else -> "点击开启"
                    },
                    s.settings.gnss || gnssProfile != null, Modifier.weight(1f), enabled = s.caps.gnssSimulation, accentColor = palette.green) {
                    if (gnssProfile != null && !s.settings.gnss) {
                        vm.run("已取消环境卫星特征") { setGnss(false, s.settings.satellites) }
                    } else {
                        val on = !s.settings.gnss
                        vm.run(if (on) "卫星模拟已开启" else "卫星模拟已关闭") { setGnss(on, s.settings.satellites) }
                    }
                }
                ToggleTile(Icons.Rounded.Radar, "记录环境", "保存定位、基站、Wi-Fi 与卫星特征",
                    false, Modifier.weight(1f), accentColor = palette.orange) {
                    if (r.enabled || r.wifiEnabled || r.cellEnabled || s.settings.gnss || r.autoCapture) {
                        vm.toast("请先停止当前模拟或自动采集，再手动记录环境")
                    } else {
                        captureTime = formatTime(System.currentTimeMillis(), "MM-dd HH:mm")
                    }
                }
            }
        }

        SectionTitle("环境自动采集")
        SettingGroup {
            val autoSavedCount = s.environments.count { it.autoCaptured }
            val autoSubtitle = if (r.autoCapture) {
                val lastNote = if (r.autoCaptureLastAt > 0L) " · 上次 ${formatTime(r.autoCaptureLastAt, "HH:mm:ss")}" else ""
                "移动采集中 · 本次已录 ${r.autoCaptureCount} 条$lastNote"
            } else {
                "移动过程中自动记录位置、基站、Wi-Fi 与卫星特征（模拟时自动停止）"
            }
            SettingRow(
                title = "移动自动记录环境",
                subtitle = autoSubtitle,
                icon = Icons.Rounded.Radar,
                checked = r.autoCapture,
                onCheckedChange = { on -> vm.run(if (on) "已开启移动自动采集" else "已停止移动自动采集") { setAutoCapture(on) } },
            )
            RowDivider()
            SettingRow(
                title = "采集参数与存储空间",
                subtitle = "每 ${s.settings.autoCaptureIntervalSec} 秒 · 移动 ≥ ${s.settings.autoCaptureDistanceMeters} 米 · 已存 $autoSavedCount/${s.settings.autoCaptureMaxRecords} 条",
                icon = Icons.Rounded.Tune,
                value = "设置",
                onClick = { autoCaptureDialog = true },
            )
        }

        SectionTitle("路线")
        RouteCard(s, vm, onPickRoute)

        SectionTitle("工具")
        SettingGroup {
            SettingRow("模拟朝向", "手动调整导航车标方向", icon = Icons.Rounded.Navigation,
                value = s.settings.fixedBearing?.let { "${it}°" } ?: "自动", onClick = { bearingDialog = true })
            RowDivider()
            if (s.settings.gnss) {
                SettingRow("卫星数量", "4–32 颗，前 12 颗参与定位", icon = Icons.Rounded.Numbers,
                    value = "${s.settings.satellites}", onClick = { gnssDialog = true })
                RowDivider()
            }
            SettingRow("获取真实位置", originalPosition?.let { "真实 GPS：${formatCoord(it.lat, it.lon)}" }
                ?: "停止模拟后读取一次真实 GPS，需要等待卫星信号", icon = Icons.Rounded.MyLocation,
                onClick = { vm.run<LatLon>(onDone = { originalPosition = it }) { deviceLocation() } })
            RowDivider()
            SettingRow("一键清除模拟", "停止定位、摇杆、Wi-Fi、基站和卫星模拟", icon = Icons.Rounded.LocationOff,
                onClick = { originalPosition = null; vm.run("模拟已停止，请等待系统重新定位") { clearSimulation() } })
        }

        if (s.settings.xposed) {
            SectionTitle("系统诊断")
            // Sensors are delivered inside each app's own process, so Geoshift (system-side, no app
            // injection) cannot forge them. Warn when the simulated speed is clearly non-walking: a
            // stationary phone's accelerometer/step count then contradicts the moving location.
            if (s.runtime.enabled && s.runtime.speed >= 2.3) {
                Spacer(Modifier.size(12.dp))
                Row(
                    Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(MaterialTheme.shapes.large)
                        .background(Warning.copy(alpha = 0.12f)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.WarningAmber, null, tint = Warning)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("速度与传感器可能不一致", style = MaterialTheme.typography.titleSmall)
                        Text("当前模拟约 ${"%.0f".format(s.runtime.speed * 3.6)} km/h。若手机此刻静止，运动 / 考勤类应用可能用加速度计或计步核对出与定位不符——可按需安装配套模块 GeoshiftMotion 同步步频与步态，或改用静止模拟。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            val clipboard = LocalClipboardManager.current
            Diagnostics(
                s,
                diagnostics,
                onToggle = { diagnostics = !diagnostics },
                onOpenSetup = onOpenSetup,
                onCheckIp = { vm.run<String>(onDone = vm::toast) { checkExitIp() } },
                onCopyDiagnostics = {
                    val report = vm.engine.buildDiagnosticReport()
                    clipboard.setText(AnnotatedString(report))
                    vm.toast("完整诊断报告已复制到剪贴板")
                },
            )
        }
    }

    if (bearingDialog) {
        BearingDialog(s.settings.fixedBearing, onDismiss = { bearingDialog = false }) { bearing ->
            bearingDialog = false
            vm.run { setFixedBearing(bearing) }
        }
    }
    if (gnssDialog) {
        InputDialog("卫星数量", initial = s.settings.satellites.toString(), number = true, hint = "范围 4–32，前 12 颗参与定位解算",
            onDismiss = { gnssDialog = false }) { v ->
            val n = v.toIntOrNull()
            if (n == null) vm.toast("请输入整数") else vm.run("设置已应用") { setGnss(true, n) }
        }
    }
    captureTime?.let { stamp ->
        CaptureEnvironmentDialog(
            timeText = stamp,
            vm = vm,
            privacyAccepted = s.settings.privacyAccepted,
            onDismiss = { captureTime = null },
            onConfirm = { draft ->
                captureTime = null
                captureConfirm = draft
            },
        )
    }
    captureConfirm?.let { draft ->
        ConfirmDialog("记录位置环境",
            "将读取手机此刻的真实定位，并扫描周围的基站、Wi-Fi 与室内外卫星信号特征，一起保存。以后载入这条环境时，位置、基站、Wi-Fi 和卫星特征会一起生效、相互吻合。\n\n需要先停止模拟；室内获取定位最多约 15 秒。",
            onDismiss = { captureConfirm = null }) {
            vm.toast("正在获取真实位置并扫描基站、Wi-Fi 与卫星特征…")
            vm.run<String>(onDone = vm::toast) {
                captureEnvironment(draft.name, autoNameFromLocation = draft.autoName, timeText = draft.timeText)
            }
        }
    }
    if (autoCaptureDialog) {
        AutoCaptureConfigDialog(
            s = s,
            vm = vm,
            onDismiss = { autoCaptureDialog = false },
        )
    }
}

private data class CaptureDraft(val name: String, val timeText: String, val autoName: Boolean)

@Composable
private fun CaptureEnvironmentDialog(
    timeText: String,
    vm: AppViewModel,
    privacyAccepted: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (CaptureDraft) -> Unit,
) {
    val initialText = buildDefaultEnvironmentName("", timeText)
    var fieldValue by remember(timeText) {
        mutableStateOf(TextFieldValue(text = initialText, selection = TextRange(initialText.length)))
    }
    var userEdited by remember(timeText) { mutableStateOf(false) }
    var resolving by remember(timeText, privacyAccepted) { mutableStateOf(privacyAccepted) }
    var resolvedAddress by remember(timeText) { mutableStateOf("") }

    LaunchedEffect(timeText, privacyAccepted) {
        if (!privacyAccepted) {
            resolving = false
            return@LaunchedEffect
        }
        resolving = true
        try {
            val realPos = withContext(Dispatchers.IO) {
                vm.engine.refreshRealPosition()
                vm.engine.realPosition.value
            }
            if (realPos != null) {
                val addr = withContext(Dispatchers.IO) { vm.engine.reverseGeocodeSuspend(realPos) }
                if (addr.isNotBlank()) {
                    resolvedAddress = addr
                    if (!userEdited) {
                        val updated = buildDefaultEnvironmentName(addr, timeText)
                        fieldValue = TextFieldValue(text = updated, selection = TextRange(updated.length))
                    }
                }
            }
        } finally {
            resolving = false
        }
    }

    val submit = {
        val trimmed = fieldValue.text.trim()
        onConfirm(CaptureDraft(trimmed, timeText, autoName = !userEdited || trimmed.isEmpty()))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("为这次环境记录命名") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = fieldValue,
                    onValueChange = { next ->
                        userEdited = true
                        val clean = next.text.replace("\r", "").replace("\n", "")
                        fieldValue = next.copy(
                            text = clean,
                            selection = TextRange(
                                next.selection.start.coerceIn(0, clean.length),
                                next.selection.end.coerceIn(0, clean.length),
                            ),
                        )
                    },
                    label = { Text("名称") },
                    trailingIcon = {
                        if (fieldValue.text.isNotEmpty()) {
                            IconButton(onClick = {
                                userEdited = true
                                fieldValue = TextFieldValue("")
                            }) { Icon(Icons.Rounded.Close, "清空") }
                        }
                    },
                    singleLine = false,
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                val hint = when {
                    resolving -> "正在获取当前真实位置地址作为默认名称…"
                    resolvedAddress.isNotEmpty() -> "默认使用当前地址 + 时间，可直接修改"
                    else -> "留空或保持默认将在采集真实位置后自动填入地址 + 时间"
                }
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = submit) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun AutoCaptureConfigDialog(
    s: AppState,
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    val st = s.settings
    var intervalText by remember { mutableStateOf(st.autoCaptureIntervalSec.toString()) }
    var distanceText by remember { mutableStateOf(st.autoCaptureDistanceMeters.toString()) }
    var maxRecordsText by remember { mutableStateOf(st.autoCaptureMaxRecords.toString()) }
    var stats by remember(s.environments) {
        mutableStateOf(Triple(s.environments.size, s.environments.count { it.autoCaptured }, 0L))
    }
    var confirmClearAuto by remember { mutableStateOf(false) }

    LaunchedEffect(s.environments.size) {
        stats = withContext(Dispatchers.IO) { vm.engine.environmentStorageStats() }
    }

    val interval = intervalText.trim().toIntOrNull()
    val distance = distanceText.trim().toIntOrNull()
    val maxRecords = maxRecordsText.trim().toIntOrNull()
    val valid = interval != null && interval in 15..3600 &&
        distance != null && distance in 10..5000 &&
        maxRecords != null && maxRecords in 20..Validate.MAX_RECORDS

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自动采集与存储管理") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "同时满足时间间隔与最小移动距离时，后台自动保存位置、基站、Wi-Fi 和卫星特征到「自动采集」文件夹。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text("采集时间间隔（15–3600 秒）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60, 120, 300).forEach { v ->
                        FilterChip(
                            selected = interval == v,
                            shape = CircleShape,
                            onClick = { intervalText = v.toString() },
                            label = { Text("${v}s") },
                        )
                    }
                }
                OutlinedTextField(
                    value = intervalText,
                    onValueChange = { intervalText = it.filter(Char::isDigit) },
                    label = { Text("时间间隔（秒）") },
                    isError = intervalText.isNotBlank() && (interval == null || interval !in 15..3600),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("最小移动距离（10–5000 米）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(20, 50, 100, 200, 500).forEach { v ->
                        FilterChip(
                            selected = distance == v,
                            shape = CircleShape,
                            onClick = { distanceText = v.toString() },
                            label = { Text("${v}m") },
                        )
                    }
                }
                OutlinedTextField(
                    value = distanceText,
                    onValueChange = { distanceText = it.filter(Char::isDigit) },
                    label = { Text("移动距离阈值（米）") },
                    isError = distanceText.isNotBlank() && (distance == null || distance !in 10..5000),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("存储空间管理（20–${Validate.MAX_RECORDS} 条上限）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    "已保存 ${stats.first} 条环境（自动采集 ${stats.second} 条）· 占用 ${formatStorageSize(stats.third)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(50, 100, 200, 500).forEach { v ->
                        FilterChip(
                            selected = maxRecords == v,
                            shape = CircleShape,
                            onClick = { maxRecordsText = v.toString() },
                            label = { Text("${v} 条") },
                        )
                    }
                }
                OutlinedTextField(
                    value = maxRecordsText,
                    onValueChange = { maxRecordsText = it.filter(Char::isDigit) },
                    label = { Text("自动记录保留上限（超限自动覆盖最早自动记录）") },
                    isError = maxRecordsText.isNotBlank() && (maxRecords == null || maxRecords !in 20..Validate.MAX_RECORDS),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (stats.second > 0) {
                    TextButton(
                        onClick = { confirmClearAuto = true },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, null, tint = Danger, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("清空全部自动采集记录（保留手动记录）", color = Danger)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = valid,
                shape = CircleShape,
                onClick = {
                    val i = interval ?: return@Button
                    val d = distance ?: return@Button
                    val m = maxRecords ?: return@Button
                    onDismiss()
                    vm.run("自动采集参数已保存") {
                        updateSettings {
                            it.copy(
                                autoCaptureIntervalSec = i,
                                autoCaptureDistanceMeters = d,
                                autoCaptureMaxRecords = m,
                            )
                        }
                    }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
    if (confirmClearAuto) {
        ConfirmDialog(
            title = "清空自动采集记录",
            text = "将删除所有自动采集的环境记录（共 ${stats.second} 条），不会删除手动记录。",
            confirm = "清空",
            danger = true,
            onDismiss = { confirmClearAuto = false },
        ) {
            vm.run<Int>(onDone = { count -> vm.toast("已清空 $count 条自动采集记录") }) {
                clearAutoCapturedEnvironments()
            }
        }
    }
}

@Composable
private fun BearingDialog(current: Int?, onDismiss: () -> Unit, onApply: (Int?) -> Unit) {
    var degrees by rememberSaveable { mutableIntStateOf((current ?: 0).mod(360)) }
    val cardinalDirections = listOf("北", "东", "南", "西")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("模拟朝向") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("静止时也会发送所选角度。使用定位朝向的应用会据此显示车标。")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { degrees = (degrees - 1).mod(360) }) {
                        Icon(Icons.Rounded.Remove, contentDescription = "朝向减少 1 度")
                    }
                    Text("${degrees}° · ${bearingDirection(degrees.toDouble())}", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { degrees = (degrees + 1).mod(360) }) {
                        Icon(Icons.Rounded.Add, contentDescription = "朝向增加 1 度")
                    }
                }
                Slider(
                    value = degrees.toFloat(),
                    onValueChange = { degrees = it.roundToInt() },
                    valueRange = 0f..360f,
                    modifier = Modifier.semantics {
                        contentDescription = "模拟朝向"
                        stateDescription = "$degrees 度"
                    },
                )
                Segmented(cardinalDirections, if (degrees % 90 == 0) degrees.mod(360) / 90 else -1) { index ->
                    degrees = index * 90
                }
                if (current != null) {
                    TextButton(onClick = { onApply(null) }) { Text("恢复自动") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(degrees) }) { Text("设为固定朝向") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun bearingDirection(bearing: Double): String {
    val directions = listOf("正北", "东北", "正东", "东南", "正南", "西南", "正西", "西北")
    val octant = (bearing / 45.0).roundToInt().mod(directions.size)
    return directions[octant]
}

/** Big status panel: green gradient while simulating, a quiet card otherwise. */
@Composable
private fun StatusHero(s: AppState, address: String, onToggle: () -> Unit, onPause: () -> Unit, onCopyCoord: () -> Unit) {
    val r = s.runtime
    val on = r.enabled
    val haptic = LocalHapticFeedback.current
    val shape = MaterialTheme.shapes.large
    val background = if (on) Brush.linearGradient(listOf(LiveStart, LiveEnd))
    else Brush.linearGradient(listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surface))
    val fg = if (on) Color.White else MaterialTheme.colorScheme.onSurface
    val sub = if (on) Color.White.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(shape)
            .let { if (!on) it.border(BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)), shape) else it }
            .background(background).padding(20.dp),
    ) {
        val statusLabel = when {
            on && r.routeFinished -> "路线已走完"
            on && r.paused -> "路线已暂停"
            on && r.routeMode -> "路线模拟中"
            on -> "正在模拟位置"
            r.error.isNotEmpty() -> "模拟启动失败"
            else -> "未在模拟"
        }
        if (on) {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.20f))
                    .border(0.6.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
                Text(statusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        } else {
            StatusPill(
                text = statusLabel,
                tone = if (r.error.isNotEmpty()) StatusTone.Error else StatusTone.Muted,
            )
        }
        Spacer(Modifier.size(14.dp))
        Text("模拟位置", style = MaterialTheme.typography.labelMedium, color = sub)
        if (s.positionName.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bookmark, null, Modifier.size(20.dp), tint = fg)
                Spacer(Modifier.width(6.dp))
                Text(s.positionName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = fg,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        CoordinateRow(
            lat = r.position.lat,
            lon = r.position.lon,
            style = MaterialTheme.typography.titleLarge,
            color = fg,
            onCopied = onCopyCoord,
        )
        if (address.isNotEmpty() && address != s.positionName && (!on || !r.routeMode)) {
            Spacer(Modifier.size(2.dp))
            Text(address, style = MaterialTheme.typography.bodySmall, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val fixedBearing = s.settings.fixedBearing
        if (on && (fixedBearing != null || r.routeMode || r.speed > 0.05)) {
            val bearing = fixedBearing?.toDouble() ?: r.bearing
            Spacer(Modifier.size(2.dp))
            Text(String.format(Locale.ROOT, "%.1f km/h · 方向 %.0f°（%s）", r.speed * 3.6, bearing, bearingDirection(bearing)),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"), color = sub)
        }
        if (on) {
            Spacer(Modifier.size(2.dp))
            val altText = if (s.settings.autoAltitude) {
                "海拔 约 ${s.displayAltitudeMsl.roundToInt()} m（自动）"
            } else {
                "海拔 ${formatNumber(s.settings.altitude)} m（手动）"
            }
            Text(
                altText,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                color = sub,
            )
        }
        if (on && r.routeMode && s.currentRoute.size >= 2) {
            val totalLength = s.currentRouteLength
            val remainingMetres = (totalLength * (1.0 - r.progress)).coerceAtLeast(0.0)
            val currentSpeed = if (r.speed > 0.1) r.speed else s.settings.speed
            val remainingSec = if (currentSpeed > 0.05) (remainingMetres / currentSpeed).toLong() else 0L
            val etaStr = if (remainingSec > 3600) "${remainingSec / 3600}小时${(remainingSec % 3600) / 60}分"
                else "${(remainingSec / 60).coerceAtLeast(1)}分钟"

            Spacer(Modifier.size(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.routeName.ifEmpty { "未命名路线" }, style = MaterialTheme.typography.bodySmall, color = sub, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when (r.repeat.name.lowercase()) {
                    "loop" -> "循环中 · ${(r.progress * 100).toInt()}%"
                    "bounce" -> "往返中 · ${(r.progress * 100).toInt()}%"
                    else -> if (r.routeFinished) "已到达终点"
                        else "${(r.progress * 100).toInt()}% · 剩 ${formatDistance(remainingMetres)}（约 $etaStr）"
                }, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"), color = fg)
            }
            Spacer(Modifier.size(6.dp))
            LinearProgressIndicator(progress = { r.progress.toFloat() }, modifier = Modifier.fillMaxWidth().clip(CircleShape),
                color = Color.White, trackColor = Color.White.copy(alpha = 0.3f), drawStopIndicator = {})
        }
        if (r.error.isNotEmpty() && !on) {
            Spacer(Modifier.size(6.dp))
            Text(r.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.size(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (on && r.routeMode) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onPause()
                    },
                    modifier = Modifier.weight(1f), shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.22f), contentColor = Color.White),
                    contentPadding = PaddingValues(vertical = 13.dp),
                ) {
                    Icon(when { r.routeFinished -> Icons.Rounded.Replay; r.paused -> Icons.Rounded.PlayArrow; else -> Icons.Rounded.Pause }, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp)); Text(when { r.routeFinished -> "重新开始"; r.paused -> "继续"; else -> "暂停" })
                }
            }
            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggle()
                },
                modifier = Modifier.weight(1f), shape = CircleShape,
                colors = if (on) ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Danger) else ButtonDefaults.buttonColors(),
                contentPadding = PaddingValues(vertical = 13.dp),
            ) {
                Icon(if (on) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (on) "停止模拟" else "开始模拟")
            }
        }
    }
}

@Composable
private fun RouteCard(s: AppState, vm: AppViewModel, onPickRoute: () -> Unit) {
    val r = s.runtime
    val hasRoute = s.currentRoute.size >= 2
    val routeRunning = r.enabled && r.routeMode
    PortalCard(Modifier.padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Route, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (hasRoute) r.routeName.ifEmpty { "未命名路线" } else "未选择路线", style = MaterialTheme.typography.titleSmall)
                Text(if (hasRoute) "${s.currentRoute.size} 个点 · ${formatDistance(s.currentRouteLength)}" else "在收藏中选择，或在地图上绘制",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (hasRoute) {
                TextButton(onClick = { vm.run("已清除当前路线") { clearRoute() } }) { Text("清除") }
            }
            TextButton(onClick = onPickRoute) { Text(if (hasRoute) "更换" else "选择") }
        }
        Spacer(Modifier.size(12.dp))
        val st = s.settings
        var editSpeed by remember { mutableStateOf(false) }
        Segmented(SpeedMode.entries.map { it.label }, if (st.customSpeed) -1 else st.speedMode.ordinal) { i ->
            val mode = SpeedMode.entries[i]
            if (st.speedMode != mode || st.customSpeed) vm.run { updateSettings { it.copy(speedMode = mode, customSpeedKmh = 0.0) } }
        }
        Spacer(Modifier.size(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("速度", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("${formatKmh(st.speed * 3.6)} km/h" + if (st.customSpeed) "（自定义）" else "",
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { editSpeed = true }) { Text("设定") }
        }
        if (editSpeed) InputDialog(
            title = "设定速度", initial = formatKmh(st.speed * 3.6), label = "km/h", number = true,
            hint = "参考：步行 5、跑步 11、骑行 15–20、市区驾车 30–50、高速 100–120。留空或 0 恢复按模式。",
            onDismiss = { editSpeed = false },
        ) { text ->
            val kmh = if (text.isEmpty()) 0.0 else text.replace("，", ".").toDoubleOrNull()
            if (kmh == null || kmh < 0 || kmh > 3600) vm.toast("请输入 0–3,600 之间的数字")
            else vm.run { updateSettings { it.copy(customSpeedKmh = kmh) } }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("路口与红绿灯", style = MaterialTheme.typography.bodyMedium)
                Text("路口随机减速，部分遇红灯停 10–60 秒", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IosSwitch(st.trafficLights, { on -> vm.run { updateSettings { it.copy(trafficLights = on) } } })
        }
        Spacer(Modifier.size(8.dp))
        Text("走到终点后", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(4.dp))
        val repeats = listOf(Repeat.ONCE to "停在终点", Repeat.LOOP to "循环", Repeat.BOUNCE to "往返")
        Segmented(repeats.map { it.second }, repeats.indexOfFirst { it.first == r.repeat }) { i ->
            val key = repeats[i].first
            if (r.repeat != key) vm.run { setRepeat(key) }
        }
        Spacer(Modifier.size(6.dp))
        Text((if (st.customSpeed) "" else "倍率 ×${formatNumber(st.speedMultiplier)}，") +
            "速度自然波动 ±20%，起步、转弯和到站时减速" + if (st.trafficLights && st.speed <= 40) "，路口随机减速或停车等灯" else "",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!routeRunning) {
            Spacer(Modifier.size(12.dp))
            Button(onClick = { vm.run("路线模拟开始") { startRoute() } }, enabled = hasRoute, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("沿路线出发")
            }
        }
    }
}

private val DIAGNOSTICS = listOf(
    "config_system" to "配置同步（系统框架）", "config_phone" to "配置同步（电话服务）", "config_bluetooth" to "配置同步（蓝牙）",
    "location_system" to "系统定位入口", "location_pump" to "持续位置推送",
    "location_delivery" to "定位交付改写", "callbacks" to "应用回调与卫星/基站", "callback_owners" to "回调归属追踪", "wifi" to "Wi-Fi 伪装",
    "phone" to "电话服务基站", "bluetooth" to "蓝牙扫描", "motion" to "步频联动（GeoshiftMotion）",
    "hook_errors" to "Hook 运行异常",
    "missing" to "缺失入口（系统框架）", "missing_phone" to "缺失入口（电话服务）",
)

/** One status line per system entry; folded to a summary by default. */
@Composable
private fun Diagnostics(
    s: AppState,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenSetup: () -> Unit,
    onCheckIp: () -> Unit,
    onCopyDiagnostics: () -> Unit,
) {
    var inspected by remember { mutableStateOf<DiagnosticRowData?>(null) }
    // Recomputed only when diagnostic reports or simulation state change, not on every route coordinate tick.
    val rows = remember(s.reports, s.runtime.enabled, s.settings.hideEnvironment, s.runtime.wifiEnabled, s.runtime.cellEnabled, s.settings.gnss, s.runtime.gnssProfile, s.sessionStartedAt) {
        val nowMs = System.currentTimeMillis()
        val gnssActive = s.settings.gnss || (s.runtime.enabled && s.runtime.gnssProfile != null)
        DIAGNOSTICS.map { (key, title) ->
            val report = s.reports[key]
            val classified = app.geoshift.data.Diagnostics.classify(
                key = key,
                report = report,
                simActive = s.runtime.enabled,
                hideEnvironment = s.settings.hideEnvironment,
                wifiEnabled = s.runtime.wifiEnabled,
                sessionStartedAt = s.sessionStartedAt,
                nowMs = nowMs,
                cellEnabled = s.runtime.cellEnabled,
                gnssEnabled = gnssActive,
            )
            val details = if (report == null) when (key) {
                "wifi" -> "开始模拟后，等待应用读取 Wi-Fi 时报告。"
                "phone" -> "需勾选「电话服务」并重启；应用查询基站时报告。"
                "motion" -> "可选配套模块；安装并在目标应用启用 GeoshiftMotion 后自动联动。"
                "hook_errors" -> "未捕获到 Hook 运行异常。"
                "missing", "missing_phone" -> "所有按名称查找的系统入口都已找到。"
                "config_system", "config_phone", "config_bluetooth" -> "该进程尚未收到 App 写入的配置。"
                "location_delivery" -> if (s.runtime.enabled) "等待应用接收定位后显示改写次数。" else "未启动模拟；开始模拟且有应用接收定位后显示改写次数。"
                "bluetooth" -> "需勾选「蓝牙」并重启；应用扫描蓝牙时报告。"
                "location_pump" -> if (s.runtime.enabled) "等待定位泵上报提供器推送计数。" else "未启动模拟；开始模拟后显示提供器及推送计数。"
                else -> "尚无系统报告；入口安装与目标应用实际接收需分别验证。"
            } else listOf(report.detail, report.process, formatTime(report.time, "HH:mm:ss"))
                .filter { it.isNotEmpty() }.joinToString(" · ")
            DiagnosticRowData(title, classified, details, report?.stack.orEmpty())
        }
    }
    val errors = rows.count { it.status.isError }
    val working = rows.count { it.status.isHealthy }
    SettingGroup {
        SettingRow("系统定位诊断",
            if (errors > 0) "$errors 项出现错误" else "$working / ${rows.size} 项已安装或命中",
            icon = Icons.Rounded.MonitorHeart, value = if (expanded) "收起" else "展开", onClick = onToggle)
        AnimatedVisibility(expanded) {
            Column {
                rows.forEach { row ->
                    RowDivider()
                    Row(
                        Modifier.fillMaxWidth()
                            .let { if (row.stack.isNotEmpty() || row.details.length > 60) it.clickable { inspected = row } else it }
                            .padding(start = 54.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(row.title, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.size(2.dp))
                            Text(
                                row.details,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (row.stack.isNotEmpty()) {
                                Spacer(Modifier.size(4.dp))
                                Text(
                                    row.stack,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 6,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(
                            text = row.status.label,
                            tone = when (row.status.tone) {
                                app.geoshift.data.DiagnosticTone.ERROR -> StatusTone.Error
                                app.geoshift.data.DiagnosticTone.LIVE -> StatusTone.Live
                                app.geoshift.data.DiagnosticTone.INFO -> StatusTone.Info
                                app.geoshift.data.DiagnosticTone.WARN -> StatusTone.Warn
                                app.geoshift.data.DiagnosticTone.MUTED -> StatusTone.Muted
                            },
                        )
                    }
                }
                RowDivider()
                SettingRow("复制完整诊断报告", "包含设备型号、系统版本、各项状态与完整堆栈（便于反馈适配）",
                    icon = Icons.Rounded.ContentCopy, value = "复制", onClick = onCopyDiagnostics)
                RowDivider()
                SettingRow("出口 IP 校验", "手动检查公网 IP 定位是否与模拟点一致（IP 无法在模块内伪装，差异大时需代理/VPN）",
                    value = "检查", onClick = onCheckIp)
                RowDivider()
                SettingRow("检查权限与模块", "在 Xposed 框架中启用 Geoshift 后重启手机", onClick = onOpenSetup)
            }
        }
    }
    inspected?.let { row ->
        AlertDialog(
            onDismissRequest = { inspected = null },
            title = { Text(row.title) },
            text = {
                SelectionContainer {
                    Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                        Text(
                            row.details,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                        )
                        if (row.stack.isNotEmpty()) {
                            Spacer(Modifier.size(10.dp))
                            Text(
                                row.stack,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { onCopyDiagnostics(); inspected = null }) { Text("复制全部报告") }
                    TextButton(onClick = { inspected = null }) { Text("关闭") }
                }
            },
        )
    }
}

private data class DiagnosticRowData(
    val title: String,
    val status: app.geoshift.data.DiagnosticStatus,
    val details: String,
    val stack: String,
)
