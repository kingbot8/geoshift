package app.geoshift.data

import app.geoshift.core.CellSpec
import app.geoshift.core.CellType

/** High-level cellular generation used for pre-simulation consistency checks. */
enum class NetworkGeneration(val label: String) {
    G5("5G"),
    G4("4G"),
    G3("3G"),
    G2("2G"),
    UNKNOWN("未知"),
}

/** Snapshot of the device's real cellular generation and Wi-Fi power state. */
data class DeviceRadioState(
    val networkGen: NetworkGeneration,
    val cellularDetail: String,
    val wifiEnabled: Boolean,
)

enum class ConsistencyKind { NETWORK_GENERATION, WIFI_DISABLED }

/** Warning surfaced to the user before enabling simulated cell / Wi-Fi data. */
data class ConsistencyWarning(
    val kind: ConsistencyKind,
    val title: String,
    val detail: String,
    val suggestion: String,
)

fun cellTypeGeneration(type: CellType): NetworkGeneration = when (type) {
    CellType.NR -> NetworkGeneration.G5
    CellType.LTE -> NetworkGeneration.G4
    CellType.WCDMA -> NetworkGeneration.G3
    CellType.GSM, CellType.CDMA -> NetworkGeneration.G2
}

/** Maps Android TelephonyManager.NETWORK_TYPE_* integers to a cellular generation without needing framework stubs. */
fun networkTypeGeneration(networkType: Int): NetworkGeneration = when (networkType) {
    20 -> NetworkGeneration.G5 // NETWORK_TYPE_NR
    13, 18, 19 -> NetworkGeneration.G4 // LTE, IWLAN, LTE_CA
    3, 5, 6, 8, 9, 10, 12, 14, 15, 17 -> NetworkGeneration.G3 // UMTS..TD_SCDMA
    1, 2, 4, 7, 11, 16 -> NetworkGeneration.G2 // GPRS, EDGE, CDMA, 1xRTT, IDEN, GSM
    else -> NetworkGeneration.UNKNOWN
}

/**
 * Determines the device's current cellular generation, detecting 5G NSA EN-DC when [dataNetworkType]
 * still reports LTE while a registered [CellType.NR] cell is attached.
 */
fun resolveDeviceNetworkGen(
    dataNetworkType: Int,
    voiceNetworkType: Int,
    registeredCellTypes: List<CellType>,
): NetworkGeneration {
    val dataGen = networkTypeGeneration(dataNetworkType)
    if (CellType.NR in registeredCellTypes || dataGen == NetworkGeneration.G5) {
        return NetworkGeneration.G5
    }
    if (dataGen != NetworkGeneration.UNKNOWN) return dataGen
    registeredCellTypes.firstOrNull()?.let { return cellTypeGeneration(it) }
    return networkTypeGeneration(voiceNetworkType)
}

/** Determines the cellular generation represented by a list of simulated cells. */
fun environmentNetworkGen(cells: List<CellSpec>): NetworkGeneration {
    if (cells.isEmpty()) return NetworkGeneration.UNKNOWN
    val primary = cells.filter { it.registered }.ifEmpty { cells.take(1) }
    if (primary.any { it.type == CellType.NR }) return NetworkGeneration.G5
    return cellTypeGeneration(primary.first().type)
}

/** Checks for mismatches between simulated radio data (4G/5G cell type, Wi-Fi APs) and real phone radio state. */
fun checkEnvironmentConsistency(
    cells: List<CellSpec>,
    wifiCount: Int,
    device: DeviceRadioState,
): List<ConsistencyWarning> = buildList {
    val envGen = environmentNetworkGen(cells)
    if (envGen != NetworkGeneration.UNKNOWN && device.networkGen != NetworkGeneration.UNKNOWN && envGen != device.networkGen) {
        val detailSuffix = if (device.cellularDetail.isNotBlank()) "（${device.cellularDetail}）" else ""
        add(
            ConsistencyWarning(
                kind = ConsistencyKind.NETWORK_GENERATION,
                title = "网络制式不一致（环境 ${envGen.label} · 当前 ${device.networkGen.label}）",
                detail = "模拟数据为 ${envGen.label} 基站，但手机当前处于 ${device.networkGen.label} 网络$detailSuffix。部分应用可能通过网络制式与基站类型不符识别异常。",
                suggestion = "建议先在系统「移动网络」中切换为 ${envGen.label} 后再模拟，或确认后继续。",
            ),
        )
    }
    if (wifiCount > 0 && !device.wifiEnabled) {
        add(
            ConsistencyWarning(
                kind = ConsistencyKind.WIFI_DISABLED,
                title = "系统 Wi-Fi 已关闭",
                detail = "模拟数据包含 $wifiCount 个 Wi-Fi 热点，但手机当前系统 Wi-Fi 处于关闭状态。应用可能检测到系统 Wi-Fi 关闭却返回热点数据。",
                suggestion = "建议先开启系统 Wi-Fi（无需连接网络）后再模拟，或确认后继续。",
            ),
        )
    }
}
