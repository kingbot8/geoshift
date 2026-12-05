package app.geoshift.ui.settings

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private data class AppEntry(
    val label: String,
    val pkg: String,
    val labelLower: String,
    val pkgLower: String,
    val isSystem: Boolean = false,
)

private val KNOWN_LOCATION_PACKAGES = listOf(
    "com.google.android.gms",
    "com.hihonor.lbs",
    "com.hihonor.location",
    "com.hihonor.hwid",
    "com.huawei.lbs",
    "com.huawei.hwid",
    "com.xiaomi.metoknlp",
    "com.amap.android.location",
    "com.baidu.map.location",
    "com.tencent.android.location",
    "com.oplus.location",
    "com.oplus.locationgeofence",
    "com.heytap.location",
    "com.vivo.nlp",
    "com.qualcomm.location",
)

private fun ApplicationInfo.isSystemApp(): Boolean =
    (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

private fun ApplicationInfo.toEntry(pm: PackageManager): AppEntry {
    val label = runCatching { loadLabel(pm).toString() }.getOrDefault(packageName).ifBlank { packageName }
    return AppEntry(
        label = label,
        pkg = packageName,
        labelLower = label.lowercase(Locale.ROOT),
        pkgLower = packageName.lowercase(Locale.ROOT),
        isSystem = isSystemApp(),
    )
}

/**
 * Chooses which apps see the simulation. "All apps" is the default; "only chosen apps" leaves every
 * other app on its real location, Wi-Fi, cells and satellites.
 */
@Composable
fun AppScopeDialog(scope: String, chosen: List<String>, onDismiss: () -> Unit, onSave: (String, List<String>) -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(scope) }
    val picked = remember { mutableStateOf(chosen.toSet()) }
    var query by remember { mutableStateOf("") }
    var onlySelected by remember { mutableStateOf(false) }
    var showSystem by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var systemApps by remember { mutableStateOf<List<AppEntry>?>(null) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val chosenSet = chosen.toHashSet()
            val pm = context.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val special = (KNOWN_LOCATION_PACKAGES + chosen).distinct().mapNotNull { pkg ->
                runCatching { pm.getApplicationInfo(pkg, 0).toEntry(pm) }.getOrNull()
            }
            val launchableApps = pm.queryIntentActivities(launcher, 0)
                .map {
                    val label = it.loadLabel(pm).toString()
                    val pkg = it.activityInfo.packageName
                    val sys = it.activityInfo.applicationInfo?.isSystemApp() == true
                    AppEntry(label, pkg, label.lowercase(Locale.ROOT), pkg.lowercase(Locale.ROOT), isSystem = sys)
                }
            (special + launchableApps)
                .filter { it.pkg != context.packageName }
                .distinctBy { it.pkg }
                .sortedWith(compareBy({ it.pkg !in chosenSet }, { it.labelLower }))
        }
    }

    LaunchedEffect(showSystem) {
        if (!showSystem || systemApps != null) return@LaunchedEffect
        systemApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.getInstalledApplications(0)
                .asSequence()
                .filter { it.packageName != context.packageName }
                .map { it.toEntry(pm) }
                .toList()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)) {
                Text("模拟范围", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                ScopeOption("所有应用", "所有应用都看到模拟的位置、Wi-Fi、基站和卫星", mode == "all") { mode = "all" }
                ScopeOption("仅选中的应用", "只有下面选中的应用看到模拟数据，其他应用（如导航）保持真实位置", mode == "selected") { mode = "selected" }
                Text(
                    "使用融合或网络定位的应用，其位置可能经由「Google Play 服务」或系统定位服务（如荣耀/华为/高德/OPPO/vivo/小米网络定位）获取；若单独勾选目标应用无效，可开启「显示系统应用」搜定位组件一并选中。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("搜索应用名或包名（已选 ${picked.value.size} 个）") },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "清除") }
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
                val baseList = apps
                val extraList = systemApps
                val loading = baseList == null || (showSystem && extraList == null)
                if (loading) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().padding(top = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                        Text(
                            if (showSystem && baseList != null) "正在读取全部系统应用…" else "正在读取应用列表…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val chosenSet = remember(chosen) { chosen.toHashSet() }
                    val activeList = remember(baseList, extraList, showSystem, chosenSet) {
                        val extra = extraList
                        if (!showSystem || extra == null) baseList
                        else (baseList + extra)
                            .distinctBy { it.pkg }
                            .sortedWith(compareBy({ it.pkg !in chosenSet }, { it.labelLower }))
                    }
                    val pickedSet = picked.value
                    val filtered = remember(activeList, query, onlySelected, pickedSet) {
                        val q = query.trim().lowercase(Locale.ROOT)
                        activeList.filter {
                            (q.isEmpty() || q in it.labelLower || q in it.pkgLower) &&
                                (!onlySelected || it.pkg in pickedSet)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = onlySelected,
                            onClick = { onlySelected = !onlySelected },
                            shape = CircleShape,
                            label = { Text("仅看已选 (${pickedSet.size})") },
                        )
                        FilterChip(
                            selected = showSystem,
                            onClick = { showSystem = !showSystem },
                            shape = CircleShape,
                            label = { Text("显示系统应用") },
                        )
                        TextButton(onClick = {
                            picked.value = pickedSet + filtered.map { it.pkg }
                        }) { Text("全选当前") }
                        TextButton(onClick = { picked.value = emptySet() }) { Text("清空") }
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        items(filtered, key = { it.pkg }) { app ->
                            val on = app.pkg in pickedSet
                            Row(
                                Modifier.fillMaxWidth().clickable { picked.value = if (on) pickedSet - app.pkg else pickedSet + app.pkg }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(on, onCheckedChange = { picked.value = if (it) pickedSet + app.pkg else pickedSet - app.pkg })
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        if (app.isSystem) "${app.pkg} · 系统" else app.pkg,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum"),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(
                        onClick = { onSave(mode, picked.value.toList()) },
                        enabled = mode == "all" || picked.value.isNotEmpty(),
                    ) { Text("保存") }
                }
            }
        }
    }
}

@Composable
private fun ScopeOption(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = onClick)
        Column {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
