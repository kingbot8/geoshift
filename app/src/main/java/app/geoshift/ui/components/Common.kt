package app.geoshift.ui.components

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import app.geoshift.ui.theme.palette
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import app.geoshift.data.ConsistencyKind
import app.geoshift.data.ConsistencyWarning
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.geoshift.R
import app.geoshift.ui.theme.Danger
import app.geoshift.ui.theme.Success
import app.geoshift.ui.theme.Warning
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Composable
fun GeoshiftLogo(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_launcher_foreground),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier.clip(RoundedCornerShape(percent = 23))
            .background(colorResource(R.color.geoshift_icon_background))
            .scale(1.5f),
    )
}

/** Inset grouped card: rounded, subtle border, on the background. */
@Composable
fun PortalCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.large
    Surface(
        modifier = modifier.fillMaxWidth().clip(shape).let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = shape,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

/** Large title, as at the top of iOS system apps, with optional actions on the right. */
@Composable
fun PageHeader(title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
}

/** Section header above a grouped list. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 36.dp, end = 36.dp, top = 22.dp, bottom = 7.dp))
}

/** Footer text under a grouped list. */
@Composable
fun SectionFooter(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 36.dp, end = 36.dp, top = 7.dp))
}

/** Solid rounded-square icon tile with a white glyph, as in iOS Settings. */
@Composable
fun IconBadge(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.primary, size: Int = 30) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.24f).dp)).background(tint), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size((size * 0.62f).dp))
    }
}

/** Settings row colour for an icon, picked from the system palette by its position so groups look varied. */
@Composable
fun rowTint(icon: ImageVector?): Color {
    val p = palette
    return when (((icon?.name?.hashCode() ?: 0) and 0x7fffffff) % 9) {
        0 -> p.blue; 1 -> p.green; 2 -> p.orange; 3 -> p.indigo; 4 -> p.red
        5 -> p.teal; 6 -> p.purple; 7 -> p.pink; else -> p.gray
    }
}

/** iOS-style switch: green capsule track, white knob. */
@Composable
fun IosSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val p = palette
    val haptic = LocalHapticFeedback.current
    val track by animateColorAsState(if (checked) p.green else if (p.dark) Color(0xFF39393D) else Color(0xFFE3E3E8), label = "track")
    val offset by animateDpAsState(if (checked) 20.dp else 0.dp, label = "knob")
    Box(
        modifier.size(51.dp, 31.dp).clip(CircleShape).background(track)
            .let {
                if (onCheckedChange != null && enabled) {
                    it.toggleable(checked, onValueChange = { next ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCheckedChange(next)
                    })
                } else it
            }
            .alpha(if (enabled) 1f else 0.5f).padding(2.dp),
    ) {
        Box(Modifier.offset { IntOffset(offset.roundToPx(), 0) }.size(27.dp).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White))
    }
}

/** iOS segmented control: a capsule track with a raised pill segment (DESIGN.md §3). */
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val p = palette
    val haptic = LocalHapticFeedback.current
    val activeBg = if (p.dark) Color(0xFF636366) else Color.White
    Row(
        modifier.fillMaxWidth().height(34.dp).clip(CircleShape).background(p.fill).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            val bg by animateColorAsState(if (on) activeBg else Color.Transparent, label = "seg")
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .let { if (on) it.shadow(1.5.dp, CircleShape) else it }
                    .clip(CircleShape)
                    .background(bg)
                    .clickable {
                        if (i != selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(i)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/**
 * Solid floating surface for controls sitting on the map (DESIGN.md §4, Level 1): opaque fill,
 * a hairline rim and a short shadow. Page cards stay flat and never use this.
 */
fun Modifier.glass(shape: Shape, fill: Color, edge: Color, elevation: Dp = 4.dp): Modifier =
    this.shadow(elevation, shape, ambientColor = Color.Black.copy(alpha = 0.16f), spotColor = Color.Black.copy(alpha = 0.16f))
        .clip(shape).background(fill).border(0.6.dp, edge, shape)

@Composable
fun Modifier.glass(shape: Shape = CircleShape, elevation: Dp = 4.dp): Modifier {
    val p = palette
    return glass(shape, p.glass, p.glassEdge, elevation)
}

/** Settings-style row: icon tile, title, subtitle, and a trailing value / chevron / switch. */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    value: String? = null,
    checked: Boolean? = null,
    enabled: Boolean = true,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    tint: Color? = null,
) {
    val haptic = LocalHapticFeedback.current
    val click = onClick ?: if (checked != null && onCheckedChange != null) ({
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onCheckedChange(!checked)
    }) else null
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).let { if (click != null && enabled) it.clickable(onClick = click) else it }
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.alpha(if (enabled) 1f else 0.45f)) { IconBadge(icon, tint ?: rowTint(icon)) }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value != null) {
            Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).widthIn(max = 160.dp))
        }
        when {
            checked != null -> IosSwitch(checked, onCheckedChange, enabled, Modifier.padding(start = 10.dp))
            onClick != null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(start = 4.dp).size(22.dp))
        }
    }
}

/** Inset grouped list of [SettingRow]s. */
@Composable
fun SettingGroup(content: @Composable ColumnScope.() -> Unit) {
    val shape = MaterialTheme.shapes.large
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = shape,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(content = content)
    }
}

/** Hairline between rows of a grouped list, starting where the row text starts. */
@Composable
fun RowDivider(icon: Boolean = true) =
    HorizontalDivider(Modifier.padding(start = if (icon) 60.dp else 16.dp), thickness = 0.5.dp, color = palette.separator)

/**
 * Control Center-style tile: icon, title and state. When on, the icon disc fills with the tint.
 */
@Composable
fun ToggleTile(
    icon: ImageVector,
    title: String,
    state: String,
    on: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hasSubpage: Boolean = false,
    accentColor: Color? = null,
    onClick: () -> Unit,
) {
    val accent = accentColor ?: palette.green
    val shape = MaterialTheme.shapes.large
    val haptic = LocalHapticFeedback.current
    Surface(
        modifier = modifier.clip(shape).clickable(enabled = enabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = shape,
        border = BorderStroke(0.6.dp, if (on) accent.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(if (on) accent else palette.fill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(21.dp),
                    tint = when {
                        on -> Color.White
                        enabled -> accentColor ?: MaterialTheme.colorScheme.onSurface
                        else -> MaterialTheme.colorScheme.outline
                    })
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(state, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (on) accent else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (hasSubpage) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(20.dp))
        }
    }
}

/** Semantic tones for [StatusPill] (Supabase-inspired compact status badges, DESIGN.md §6). */
enum class StatusTone { Live, Info, Warn, Error, Muted }

/** Compact capsule status badge with a leading indicator dot and subtle hairline border. */
@Composable
fun StatusPill(
    text: String,
    tone: StatusTone = StatusTone.Muted,
    modifier: Modifier = Modifier,
    dot: Boolean = true,
) {
    val p = palette
    val accent = when (tone) {
        StatusTone.Live -> p.green
        StatusTone.Info -> p.blue
        StatusTone.Warn -> p.orange
        StatusTone.Error -> p.red
        StatusTone.Muted -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val bgAlpha = if (tone == StatusTone.Muted) 0.10f else if (p.dark) 0.18f else 0.12f
    val borderAlpha = if (tone == StatusTone.Muted) 0.22f else 0.34f
    Row(
        modifier
            .clip(CircleShape)
            .background(accent.copy(alpha = bgAlpha))
            .border(0.6.dp, accent.copy(alpha = borderAlpha), CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (dot) Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = accent,
            maxLines = 1,
        )
    }
}

/** Clickable coordinate row with monospace telemetry digits, haptic feedback and tap-to-copy. */
@Composable
fun CoordinateRow(
    lat: Double,
    lon: Double,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = Color.Unspecified,
    onCopied: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val text = formatCoord(lat, lon)
    Row(
        modifier = modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .clickable {
                clipboard.setText(AnnotatedString(text))
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCopied?.invoke()
            }
            .padding(vertical = 1.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, style = style.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"), color = color)
        Icon(
            Icons.Rounded.ContentCopy,
            contentDescription = "复制坐标",
            tint = if (color != Color.Unspecified) color.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 56.dp, horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(64.dp))
        Spacer(Modifier.size(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.size(6.dp))
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = "确认", danger: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirm, color = if (danger) Danger else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Single text / number input dialog with end-of-text cursor init, multi-line wrapping for long names, and optional hint. */
@Composable
fun InputDialog(
    title: String,
    initial: String,
    label: String = "",
    hint: String? = null,
    number: Boolean = false,
    singleLine: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var fieldValue by remember(initial) {
        mutableStateOf(TextFieldValue(text = initial, selection = TextRange(initial.length)))
    }
    val submit = { onConfirm(fieldValue.text.trim()); onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = fieldValue,
                    onValueChange = { next ->
                        fieldValue = if (singleLine) {
                            val clean = next.text.replace("\r", "").replace("\n", "")
                            next.copy(
                                text = clean,
                                selection = TextRange(
                                    next.selection.start.coerceIn(0, clean.length),
                                    next.selection.end.coerceIn(0, clean.length),
                                ),
                            )
                        } else {
                            next
                        }
                    },
                    label = { if (label.isNotEmpty()) Text(label) },
                    trailingIcon = {
                        if (fieldValue.text.isNotEmpty()) {
                            IconButton(onClick = { fieldValue = TextFieldValue("") }) {
                                Icon(Icons.Rounded.Close, "清空")
                            }
                        }
                    },
                    singleLine = singleLine,
                    minLines = if (singleLine) 1 else 3,
                    maxLines = if (singleLine) 1 else 6,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text,
                        imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (singleLine) submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = submit) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Pre-simulation warning dialog alerting the user when 4G/5G cellular RAT or Wi-Fi power state mismatches simulated data. */
@Composable
fun ConsistencyWarningDialog(
    warnings: List<ConsistencyWarning>,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
) {
    val context = LocalContext.current
    fun openAction(action: String, fallback: String? = null) {
        val started = runCatching {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!started && fallback != null) {
            runCatching {
                context.startActivity(Intent(fallback).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.WarningAmber, null, tint = Warning) },
        title = { Text("环境状态一致性提示") },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                warnings.forEach { w ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(Warning.copy(alpha = 0.12f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(w.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(w.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        Text(w.suggestion, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        when (w.kind) {
                            ConsistencyKind.WIFI_DISABLED -> TextButton(
                                onClick = { openAction(AndroidSettings.ACTION_WIFI_SETTINGS) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            ) { Text("打开系统 Wi-Fi 设置") }
                            ConsistencyKind.NETWORK_GENERATION -> TextButton(
                                onClick = {
                                    openAction(
                                        AndroidSettings.ACTION_NETWORK_OPERATOR_SETTINGS,
                                        AndroidSettings.ACTION_WIRELESS_SETTINGS,
                                    )
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            ) { Text("打开移动网络设置") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onContinue, shape = CircleShape) { Text("仍要继续模拟") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private val timeFormatters = ConcurrentHashMap<String, DateTimeFormatter>()

fun formatTime(time: Long, pattern: String = "yyyy-MM-dd HH:mm"): String {
    if (time <= 0) return ""
    val fmt = timeFormatters.getOrPut(pattern) { DateTimeFormatter.ofPattern(pattern, Locale.CHINA) }
    return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(fmt)
}

fun formatCoord(lat: Double, lon: Double) = String.format(Locale.ROOT, "%.6f, %.6f", lat, lon)

fun formatDistance(metres: Double): String =
    if (metres < 1000) String.format(Locale.ROOT, "%.0f 米", metres) else String.format(Locale.ROOT, "%.2f 公里", metres / 1000)

fun formatNumber(n: Double): String = if (n == Math.floor(n) && !n.isInfinite()) n.toLong().toString() else n.toString()

/** Formats a readable monospace summary of an [app.geoshift.data.EnvironmentRecord] for detail dialogs. */
fun formatEnvironmentDetails(e: app.geoshift.data.EnvironmentRecord): String = buildString {
    appendLine(e.name)
    if (e.folder.isNotBlank()) appendLine("文件夹：${e.folder}${if (e.autoCaptured) "（自动采集）" else ""}")
    else if (e.autoCaptured) appendLine("来源：自动采集")
    appendLine("坐标 ${formatCoord(e.position.lat, e.position.lon)}")
    e.deviceDistance?.let { appendLine("采集时设备距此 ${formatDistance(it)}") }
    if (e.note.isNotEmpty()) appendLine(e.note)
    appendLine()
    appendLine("卫星特征")
    appendLine("· ${e.gnss?.let { app.geoshift.data.formatGnssSummary(it) } ?: "未采集"}")
    appendLine()
    appendLine("基站 ${e.cells.size} 个")
    e.cells.forEach { c ->
        val metrics = app.geoshift.data.formatCellMetrics(c.type, c.mcc, c.mnc, c.area, c.cid, c.pci, c.channel, c.dbm)
        appendLine("· ${c.type} · $metrics${if (c.registered) " · 已注册" else " · 邻区"}")
    }
    appendLine()
    appendLine("Wi-Fi ${e.wifi.size} 个")
    e.wifi.forEach { w -> appendLine("· ${w.ssid.ifEmpty { "隐藏网络" }} ${w.bssid} ${w.rssi} dBm ${w.frequency} MHz") }
}
