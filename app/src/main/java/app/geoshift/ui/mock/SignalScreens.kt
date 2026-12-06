package app.geoshift.ui.mock

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geoshift.core.CellSpec
import app.geoshift.core.CellType
import app.geoshift.data.CellPreset
import app.geoshift.data.ConsistencyWarning
import app.geoshift.data.Geoshift
import app.geoshift.data.RecordKind
import app.geoshift.data.ScanRow
import app.geoshift.data.ScannedCell
import app.geoshift.data.ScannedWifi
import app.geoshift.data.WifiPreset
import app.geoshift.data.buildSimCells
import app.geoshift.data.buildSimWifiScan
import app.geoshift.data.cellCidLabel
import app.geoshift.data.cellPciLabel
import app.geoshift.data.formatCellMetrics
import app.geoshift.ui.AppState
import app.geoshift.ui.AppViewModel
import app.geoshift.ui.components.ConfirmDialog
import app.geoshift.ui.components.ConsistencyWarningDialog
import app.geoshift.ui.components.EmptyState
import app.geoshift.ui.components.IconBadge
import app.geoshift.ui.components.IosSwitch
import app.geoshift.ui.components.PortalCard
import app.geoshift.ui.components.RowDivider
import app.geoshift.ui.components.SectionTitle
import app.geoshift.ui.components.Segmented
import app.geoshift.ui.components.SettingGroup
import app.geoshift.ui.components.SettingRow
import app.geoshift.ui.components.StatusPill
import app.geoshift.ui.components.StatusTone
import app.geoshift.ui.theme.Success

/** Shared page skeleton for the Wi-Fi and cell simulation screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SignalPage(
    title: String,
    onBack: () -> Unit,
    onScan: () -> Unit,
    addLabel: String,
    onAdd: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            // iOS navigation bar: blue back button with the previous page's name, centred title, text action.
            Box(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(horizontal = 4.dp)) {
                TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart), contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, "返回", Modifier.size(20.dp)); Text("控制台", style = MaterialTheme.typography.bodyLarge)
                }
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.Center))
                TextButton(onClick = onScan, modifier = Modifier.align(Alignment.CenterEnd)) { Text("扫描", style = MaterialTheme.typography.bodyLarge) }
            }
        },
        floatingActionButton = {
            androidx.compose.material3.Surface(
                onClick = onAdd,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(addLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 96.dp), content = content)
    }
}

@Composable
private fun SwitchCard(title: String, description: String, checked: Boolean, current: String?, status: String?, statusOk: Boolean, onToggle: (Boolean) -> Unit) {
    PortalCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            IosSwitch(checked, onToggle)
        }
        if (current != null) {
            Spacer(Modifier.size(10.dp))
            Text(
                "当前配置：$current",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.size(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(
                text = when {
                    status == null -> "待触发"
                    statusOk -> "系统已替换"
                    else -> "出现错误"
                },
                tone = when {
                    status == null -> StatusTone.Muted
                    statusOk -> StatusTone.Live
                    else -> StatusTone.Error
                },
            )
            Text(
                status ?: "配置保存不等于目标已收到，不改变实际无线网络。",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = if (status != null) FontFamily.Monospace else FontFamily.Default,
                    fontFeatureSettings = "tnum",
                ),
                color = if (status != null && !statusOk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PresetItem(icon: ImageVector, title: String, subtitle: String, active: Boolean, onApply: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = { if (active) IconBadge(Icons.Rounded.CheckCircle, tint = Success) else IconBadge(icon) },
        trailingContent = {
            Row {
                IconButton(onClick = onEdit) { Icon(Icons.Rounded.Edit, "编辑") }
                IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, "删除") }
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).clip(MaterialTheme.shapes.large).clickable(onClick = onApply),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ScanSheet(
    title: String,
    rows: List<ScanRow<T>>,
    icon: ImageVector,
    applyAllLabel: String? = null,
    onApplyAll: (() -> Unit)? = null,
    onPick: (ScanRow<T>) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 24.dp))
        Text("点击单条可保存为预设；或直接模拟本次扫描到的全部结果。刷新频率受系统限制。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        if (applyAllLabel != null && onApplyAll != null && rows.isNotEmpty()) {
            Button(
                onClick = onApplyAll,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            ) {
                Text(applyAllLabel)
            }
        }
        LazyColumn(Modifier.heightIn(max = 480.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(rows, key = { index, it -> "$index|${it.title}|${it.subtitle}" }) { _, row ->
                ListItem(
                    headlineContent = { Text(row.title) },
                    supportingContent = {
                        Text(
                            row.subtitle,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                        )
                    },
                    leadingContent = { IconBadge(icon, size = 36) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    modifier = Modifier.clickable { onPick(row) },
                )
            }
        }
    }
}

// ---- Wi-Fi --------------------------------------------------------------------------------------

@Composable
fun WifiScreen(s: AppState, vm: AppViewModel, onBack: () -> Unit) {
    val r = s.runtime
    var editing by remember { mutableStateOf<WifiPreset?>(null) }
    var creating by remember { mutableStateOf<WifiDraft?>(null) }
    var deleting by remember { mutableStateOf<WifiPreset?>(null) }
    var scan by remember { mutableStateOf<List<ScanRow<ScannedWifi>>?>(null) }
    var showWifiList by remember { mutableStateOf(false) }
    var pendingWifiAction by remember { mutableStateOf<Pair<List<ConsistencyWarning>, () -> Unit>?>(null) }
    val status = s.reports["wifi"]
    val wifiList = r.wifiScan.ifEmpty { listOfNotNull(r.wifi) }
    val primary = r.wifi ?: wifiList.firstOrNull()

    fun runWithWifiCheck(wifiCount: Int, action: () -> Unit) {
        vm.run<List<ConsistencyWarning>>(onDone = { warnings ->
            if (warnings.isEmpty()) action() else pendingWifiAction = warnings to action
        }) { checkWifiConsistency(wifiCount) }
    }

    SignalPage("Wi-Fi 模拟", onBack, onScan = {
        vm.toast("扫描Wi-Fi网络中...")
        vm.run<List<ScanRow<ScannedWifi>>>(onDone = { if (it.isEmpty()) vm.toast("未发现Wi-Fi网络或者未开启WIFI") else scan = it }) { scanWifi() }
    }, addLabel = "添加Wi-Fi", onAdd = { creating = WifiDraft() }) {
        item {
            SwitchCard(
                "Wi-Fi 模拟", "同时伪装当前连接的 Wi-Fi 与附近扫描热点列表，不改变实际无线网络。",
                checked = r.wifiEnabled,
                current = primary?.let {
                    val ssidText = it.ssid.ifBlank { "隐藏网络" }
                    if (wifiList.size > 1) "$ssidText · ${it.bssid} 等 ${wifiList.size} 个热点"
                    else "$ssidText · ${it.bssid}"
                },
                status = status?.let { "${if (it.ok) "系统已替换" else "出现错误"} · ${it.detail}" },
                statusOk = status?.ok ?: true,
            ) { on ->
                if (on) runWithWifiCheck(wifiList.size.coerceAtLeast(1)) {
                    vm.run("模拟已开启") { setWifiEnabled(true) }
                } else {
                    vm.run("模拟已关闭") { setWifiEnabled(false) }
                }
            }
        }
        if (wifiList.size > 1) {
            item {
                Spacer(Modifier.size(6.dp))
                SettingGroup {
                    SettingRow(
                        title = "当前模拟热点列表",
                        subtitle = "应用扫描 Wi-Fi 时将返回以下全部热点",
                        icon = Icons.Rounded.Wifi,
                        value = "${wifiList.size} 个 · ${if (showWifiList) "收起" else "展开"}",
                        onClick = { showWifiList = !showWifiList },
                    )
                    AnimatedVisibility(showWifiList) {
                        Column {
                            wifiList.forEach { w ->
                                RowDivider()
                                Column(Modifier.fillMaxWidth().padding(start = 60.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                                    Text(w.ssid.ifBlank { "隐藏网络" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${w.bssid} · ${w.rssi} dBm · ${w.frequency} MHz",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item { SectionTitle("预设 · 点击应用") }
        if (s.wifiPresets.isEmpty()) item { EmptyState(Icons.Rounded.Wifi, "没有Wi-Fi预设", "点击「扫描」添加或一键模拟附近全部网络，也可手动创建") }
        items(s.wifiPresets, key = { it.id }) { p ->
            PresetItem(Icons.Rounded.Wifi, p.name, "${p.ssid} · ${p.bssid}",
                active = r.wifiEnabled && (r.wifiPresetId == p.id || (r.wifiPresetId.isEmpty() && wifiList.size <= 1 && r.wifi?.bssid.equals(p.bssid, true) && r.wifi?.ssid == p.ssid)),
                onApply = { runWithWifiCheck(1) { vm.run("${p.name} 的Wi-Fi设置已应用") { applyWifiPreset(p.id) } } },
                onEdit = { editing = p }, onDelete = { deleting = p })
        }
    }

    val form = editing?.let { WifiDraft(it.name, it.ssid, it.bssid) } ?: creating
    if (form != null) {
        WifiDialog(form, title = if (editing != null) "编辑Wi-Fi" else "添加Wi-Fi", onDismiss = { editing = null; creating = null }) { name, ssid, bssid ->
            val id = editing?.id
            vm.run(if (id != null) "预设已更新" else "预设已添加") { saveWifiPreset(name, ssid, bssid, id) }
        }
    }
    deleting?.let { p ->
        ConfirmDialog("删除预设", "确定要删除「${p.name}」的Wi-Fi设置吗？", confirm = "删除", danger = true, onDismiss = { deleting = null }) {
            vm.run("预设已删除") { delete(RecordKind.WIFI, setOf(p.id)) }
        }
    }
    scan?.let { rows ->
        ScanSheet(
            title = "扫描到的Wi-Fi网络",
            rows = rows,
            icon = Icons.Rounded.Wifi,
            applyAllLabel = "模拟全部 ${rows.size} 个热点",
            onApplyAll = {
                val scanned = rows.map { it.value }
                scan = null
                runWithWifiCheck(buildSimWifiScan(scanned).size.coerceAtLeast(1)) {
                    vm.run<String>(onDone = vm::toast) { applyScannedWifi(scanned) }
                }
            },
            onPick = { row ->
                scan = null
                creating = WifiDraft(row.title, row.value.ssid, row.value.bssid)
            },
            onDismiss = { scan = null },
        )
    }
    pendingWifiAction?.let { (warnings, proceed) ->
        ConsistencyWarningDialog(
            warnings = warnings,
            onDismiss = { pendingWifiAction = null },
            onContinue = {
                pendingWifiAction = null
                proceed()
            },
        )
    }
}

@Composable
private fun WifiDialog(initial: WifiDraft, title: String, onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var ssid by remember { mutableStateOf(initial.ssid) }
    var bssid by remember { mutableStateOf(initial.bssid) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(ssid, { ssid = it }, label = { Text("SSID") }, placeholder = { Text("输入Wi-Fi名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(bssid, { bssid = it }, label = { Text("BSSID") }, placeholder = { Text("例如 aa:bb:cc:dd:ee:ff") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(name.ifBlank { ssid.ifBlank { "未命名网络" } }, ssid, bssid); onDismiss()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ---- Cell ---------------------------------------------------------------------------------------

@Composable
fun CellScreen(s: AppState, vm: AppViewModel, onBack: () -> Unit) {
    val r = s.runtime
    var editing by remember { mutableStateOf<CellPreset?>(null) }
    var creating by remember { mutableStateOf<CellDraft?>(null) }
    var deleting by remember { mutableStateOf<CellPreset?>(null) }
    var scan by remember { mutableStateOf<List<ScanRow<ScannedCell>>?>(null) }
    var showCellList by remember { mutableStateOf(false) }
    var pendingCellAction by remember { mutableStateOf<Pair<List<ConsistencyWarning>, () -> Unit>?>(null) }
    val status = s.reports["phone"] ?: s.reports["callbacks"]

    fun runWithCellCheck(cells: List<CellSpec>, action: () -> Unit) {
        vm.run<List<ConsistencyWarning>>(onDone = { warnings ->
            if (warnings.isEmpty()) action() else pendingCellAction = warnings to action
        }) { checkCellConsistency(cells) }
    }

    SignalPage("基站模拟", onBack, onScan = {
        vm.toast("扫描基站信息中...")
        vm.run<List<ScanRow<ScannedCell>>>(onDone = { if (it.isEmpty()) vm.toast("没有找到基站") else scan = it }) { scanCells() }
    }, addLabel = "添加基站", onAdd = { creating = CellDraft() }) {
        item {
            val cell = r.cells.firstOrNull { it.registered } ?: r.cells.firstOrNull()
            SwitchCard(
                "基站模拟", "为目标应用提供主小区与邻区列表（支持 GSM / LTE / NR / WCDMA / CDMA）；不改变手机真实的网络注册。",
                checked = r.cellEnabled,
                current = cell?.let {
                    formatCellSummary(it) + if (r.cells.size > 1) " 等 ${r.cells.size} 个小区" else ""
                },
                status = status?.let { "${if (it.ok) "系统已替换" else "出现错误"} · ${it.detail}" },
                statusOk = status?.ok ?: true,
            ) { on ->
                if (on) runWithCellCheck(r.cells) {
                    vm.run("基站模拟已开启") { setCellEnabled(true) }
                } else {
                    vm.run("基站模拟已关闭") { setCellEnabled(false) }
                }
            }
        }
        if (r.cells.size > 1) {
            item {
                Spacer(Modifier.size(6.dp))
                SettingGroup {
                    SettingRow(
                        title = "当前模拟小区列表",
                        subtitle = "应用读取基站列表时将返回以下全部小区",
                        icon = Icons.Rounded.CellTower,
                        value = "${r.cells.size} 个 · ${if (showCellList) "收起" else "展开"}",
                        onClick = { showCellList = !showCellList },
                    )
                    AnimatedVisibility(showCellList) {
                        Column {
                            r.cells.forEach { c ->
                                RowDivider()
                                Column(Modifier.fillMaxWidth().padding(start = 60.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                                    Text(
                                        "${c.type} · ${if (c.registered) "已注册" else "邻区"}",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        formatCellDetail(c),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item { SectionTitle("基站预设 · 点击应用") }
        if (s.cellPresets.isEmpty()) item { EmptyState(Icons.Rounded.CellTower, "没有基站预设", "点击「扫描」可添加或一键模拟全部基站小区，也可手动添加基站预设") }
        items(s.cellPresets, key = { it.id }) { p ->
            PresetItem(Icons.Rounded.CellTower, p.name,
                "${p.cell.type} · ${Geoshift.carrier(p.cell.mcc, p.cell.mnc)} · ${if (p.cell.type == CellType.GSM) "LAC" else "TAC"} ${p.cell.area} · CID ${p.cell.cid}",
                active = r.cellEnabled && r.cellPresetId == p.id,
                onApply = { runWithCellCheck(listOf(p.cell)) { vm.run("${p.name} 的基站设置已应用") { applyCellPreset(p.id) } } },
                onEdit = { editing = p }, onDelete = { deleting = p })
        }
    }

    val form = editing?.let { CellDraft.of(it.name, it.cell) } ?: creating
    if (form != null) {
        val id = editing?.id
        CellDialog(form, title = if (editing != null) "编辑基站" else "添加基站", onDismiss = { editing = null; creating = null }) { name, cell ->
            vm.run(if (id != null) "基站预设已更新" else "基站预设已添加", onDone = { editing = null; creating = null }) { saveCellPreset(name, cell, id) }
        }
    }
    deleting?.let { p ->
        ConfirmDialog("删除预设", "确定要删除「${p.name}」的基站设置吗？", confirm = "删除", danger = true, onDismiss = { deleting = null }) {
            vm.run("基站预设已删除") { delete(RecordKind.CELLS, setOf(p.id)) }
        }
    }
    scan?.let { rows ->
        ScanSheet(
            title = "扫描到的基站",
            rows = rows,
            icon = Icons.Rounded.CellTower,
            applyAllLabel = "模拟全部 ${rows.size} 个小区",
            onApplyAll = {
                val scanned = rows.map { it.value }
                scan = null
                runWithCellCheck(buildSimCells(scanned, Build.VERSION.SDK_INT)) {
                    vm.run<String>(onDone = vm::toast) { applyScannedCells(scanned) }
                }
            },
            onPick = { row ->
                scan = null
                creating = CellDraft.scanned(row.title, row.value)
            },
            onDismiss = { scan = null },
        )
    }
    pendingCellAction?.let { (warnings, proceed) ->
        ConsistencyWarningDialog(
            warnings = warnings,
            onDismiss = { pendingCellAction = null },
            onContinue = {
                pendingCellAction = null
                proceed()
            },
        )
    }
}

private fun formatCellSummary(c: CellSpec): String = buildList {
    add(c.type.name)
    if (c.mcc.isNotBlank() && c.mnc.isNotBlank()) add(Geoshift.carrier(c.mcc, c.mnc))
    if (c.cid >= 0) {
        add("${cellCidLabel(c.type.name)} ${c.cid}")
    } else if (c.pci >= 0 && c.type != CellType.GSM) {
        add("${cellPciLabel(c.type.name)} ${c.pci}")
    } else if (c.channel >= 0) {
        add("CH ${c.channel}")
    }
}.joinToString(" · ")

private fun formatCellDetail(c: CellSpec): String =
    formatCellMetrics(c.type.name, c.mcc, c.mnc, c.area, c.cid, c.pci, c.channel, c.dbm)

private val CELL_FIELDS = listOf(
    Triple("mcc", "移动国家代码 MCC", "中国为460"),
    Triple("mnc", "移动网络代码 MNC", "移动 00 · 联通 01 · 电信 11"),
    Triple("area", "位置区域码 TAC/LAC", "0–65535"),
    Triple("cid", "小区识别码 CID", "LTE 0–268435455，GSM 0–65535"),
    Triple("pci", "物理小区 PCI", "LTE 0–503"),
    Triple("channel", "频点 EARFCN/ARFCN", "可选"),
    Triple("rssi", "信号强度 dBm", "-160 ~ -20"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CellDialog(initial: CellDraft, title: String, onDismiss: () -> Unit, onSave: (String, CellSpec) -> Unit) {
    var type by remember { mutableStateOf(if (initial.type in listOf("GSM", "NR")) initial.type else "LTE") }
    var name by remember { mutableStateOf(initial.name) }
    val values = remember {
        androidx.compose.runtime.mutableStateMapOf(
            "mcc" to initial.mcc, "mnc" to initial.mnc, "area" to initial.area, "cid" to initial.cid,
            "pci" to initial.pci, "channel" to initial.channel, "rssi" to initial.dbm,
        )
    }
    val unsupported = initial.type !in listOf("LTE", "GSM", "NR")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (unsupported) Text("手动预设仅支持 LTE / GSM / NR，已按下方类型保存；若需直接模拟包括 ${initial.type} 在内的所有扫描基站，请使用扫描面板的「模拟全部」。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (type == "NR" && Build.VERSION.SDK_INT < 29) Text("5G NR 基站模拟需要 Android 10 或更高版本。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(name, { name = it }, label = { Text("名称") }, placeholder = { Text("未命名基站") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Segmented(listOf("LTE", "GSM", "NR"), listOf("LTE", "GSM", "NR").indexOf(type)) { type = listOf("LTE", "GSM", "NR")[it] }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Geoshift.CARRIERS.forEach { (label, mcc, mnc) ->
                        FilterChip(selected = values["mcc"] == mcc && values["mnc"] == mnc,
                            onClick = { values["mcc"] = mcc; values["mnc"] = mnc }, label = { Text(label) })
                    }
                }
                CELL_FIELDS.filter { type != "GSM" || it.first != "pci" }.forEach { (key, label, hint) ->
                    val support = when (type) {
                        "NR" -> when (key) {
                            "area" -> "NR TAC 0–16777215"
                            "cid" -> "NR NCI 0–68719476735"
                            "pci" -> "NR PCI 0–1007"
                            "channel" -> "NR-ARFCN 0–3279165"
                            "rssi" -> "NR -156 ~ -31 dBm"
                            else -> hint
                        }
                        "GSM" -> when (key) {
                            "area" -> "LAC 0–65535"
                            "cid" -> "CID 0–65535"
                            "channel" -> "ARFCN 0–1023"
                            else -> hint
                        }
                        else -> if (key == "channel") "EARFCN 0–262143" else hint
                    }
                    OutlinedTextField(
                        value = values[key].orEmpty(), onValueChange = { values[key] = it },
                        label = { Text(label) }, supportingText = { Text(support) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val gsm = type == "GSM"
                onSave(name.ifBlank { "未命名基站" }, CellSpec(
                    type = CellType.valueOf(type),
                    mcc = values["mcc"]!!.trim(), mnc = values["mnc"]!!.trim(),
                    cid = values["cid"]!!.trim().toLongOrNull() ?: -1,
                    area = values["area"]!!.trim().toIntOrNull() ?: -1,
                    pci = if (gsm) 0 else values["pci"]!!.trim().toIntOrNull() ?: -1,
                    channel = values["channel"]!!.trim().let { if (it.isEmpty()) 0 else it.toIntOrNull() ?: -1 },
                    dbm = values["rssi"]!!.trim().let { if (it.isEmpty()) -85 else it.toIntOrNull() ?: 0 },
                    registered = initial.registered,
                ))
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Editor contents for a Wi-Fi preset. */
private data class WifiDraft(val name: String = "", val ssid: String = "", val bssid: String = "")

/** Editor contents for a cell preset, as text fields. */
private data class CellDraft(
    val name: String = "", val type: String = "LTE", val mcc: String = "460", val mnc: String = "00", val area: String = "",
    val cid: String = "", val pci: String = "0", val channel: String = "0", val dbm: String = "-85", val registered: Boolean = true,
) {
    companion object {
        fun of(name: String, c: CellSpec) = CellDraft(name, c.type.name, c.mcc, c.mnc, c.area.toString(), c.cid.toString(),
            c.pci.toString(), c.channel.toString(), c.dbm.toString(), c.registered)

        fun scanned(name: String, c: ScannedCell) = CellDraft(name, c.type, c.mcc.ifEmpty { "460" }, c.mnc.ifEmpty { "00" },
            c.area?.toString().orEmpty(), c.cid?.toString().orEmpty(), (c.pci ?: 0).toString(), (c.channel ?: 0).toString(),
            c.dbm.toString(), c.registered)
    }
}
