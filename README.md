# Geoshift 3

**主页与下载：<https://languang666.github.io/geoshift/>**（国内可选加速下载）

原生 Kotlin + Jetpack Compose 编写的虚拟定位工具，使用流程参照 PortalDev。3.0 全部代码用 Kotlin 重写，Xposed 部分改用新版 libxposed API；界面改为 iOS 26 风格（悬浮毛玻璃标签栏、圆角分组列表、大标题、iOS 开关与分段控件，深浅色）。

底部四个标签：地图、控制台、收藏、设置。地图负责选点、搜索（地名或「纬度, 经度」）、画路线和开始/停止；控制台集中显示模拟状态和各项模拟开关（定位、摇杆、Wi-Fi、基站、卫星）、路线播放与系统诊断；Wi-Fi 模拟、基站模拟、权限与模块引导是二级页面。

- 如果底栏滑动或地图移动时掉帧，可在「设置 → 地图与外观 → 底栏玻璃效果」切换为纯色底栏。
- 「设置 → 地图与外观 → 低性能模式」会使用纯色底栏，减少界面和地图动画，暂停罗盘传感器、震动和状态卡片的自动地址查询。MapLibre 与高德地图限制在 30 FPS（高德同时关闭 3D 楼块），打开地图时只读取缓存中的真实位置。可随时手动获取真实位置，模拟定位的上报间隔与路线播放照常。
- 「控制台 → 工具 → 模拟朝向」可在 0°–360° 内固定定位朝向，也可用加减按钮逐度微调。静止时也会发送所选角度。0° 和 360° 都是北，90° 是东，180° 是南，270° 是西。恢复自动后，路线和摇杆按移动方向上报。导航车标是否采用该角度取决于应用使用的是定位朝向还是手机罗盘等方向来源。
- 包名 `app.geoshift`，可从 2.x 覆盖安装，但 **3.0 不沿用 2.x 的数据**：升级前在 2.x「设置 → 导出备份」，升级后「导入备份」（兼容 2.x 备份）。
- **框架要求变化**：3.0 是新版 Xposed API（libxposed API 101+）模块，需要支持新 API 的框架：**LSPosed 2.2 及以上**（[lsposed.zip](https://lsposed.zip)）或 **Vector**。LSPosed 1.x 只支持旧 API，**不再支持**。Root 方案 Magisk 或 KernelSU（KernelSU 需配合 Zygisk Next）均可。
- **全部功能无需任何 Key**。3.1.0 起可选填写用户自己申请的高德 Android Key（「设置 → 高德 Key」有五步申请引导，包名和本安装包签名 SHA1 可一键复制）：填写后「高德地图」图层改用高德官方地图 SDK（矢量、可旋转倾斜、3D 楼块），搜索、地址和沿道路路线改用高德数据。高德 SDK 随应用安装，但只在填写 Key 并同意其隐私说明后初始化，不启用其定位功能；Key 无法鉴权或官方地图迟迟不加载时自动退回高德瓦片地图并提示原因。3.2.0 起不再支持旧的高德 Web 服务 Key（升级时自动删除）。3.2.1 起获取真实位置同时使用 GPS、融合定位和网络定位，室内也能取到。3.2.2 起「记录环境」会同时记下手机的真实定位，载入时位置、基站和 Wi-Fi 一起生效。3.2.3 起模拟收藏位置时，地图、控制台和通知栏显示收藏名。
- 地图图层（默认高德地图；地图右侧图层按钮或「设置 → 地图图层」切换，选择会保存，切换时保留中心和缩放。地图显示不出来时，搜索栏下方有可关闭的小提示，可一键换图层或打开高德 Key 引导页）：
  - 默认地图：OpenStreetMap 瓦片（由 MapLibre 渲染，支持平滑旋转），深色模式对瓦片反色。OSM 官方瓦片没有高清版，需要清晰显示时请用矢量地图。
  - 矢量地图：MapLibre Native + OpenFreeMap 矢量瓦片，文字清晰、可旋转倾斜，深色模式使用深色样式；地名优先显示中文（name:zh-Hans / name:zh）。路线画在文字下方，不遮挡路名。
  - 高德地图：在线道路瓦片，由 MapLibre 以「下一级瓦片按 128 dp 显示」的方式绘制（与高德网页版在高清屏上的做法相同），高分辨率屏上文字和道路清晰，可旋转；深色模式反色显示。标记、路线和相机转换为 GCJ-02 显示，点击选点转换回 WGS-84。
  - 全球卫星影像：Esri World Imagery（Esri、Maxar、Earthstar Geographics 及 GIS 用户社区），同样取下一级影像显示，清晰度约为普通瓦片的两倍；覆盖和分辨率因地区而异，不随深色模式反色。
  - 存储和模拟定位始终使用 WGS-84。
- 地点搜索 / 地址显示：未填 Key 时用 Photon（搜索，按当前地图中心就近排序）和 Nominatim（地址，限速每秒 1 次），均为 OpenStreetMap 数据；填了高德 Key 时经官方 SDK 改用高德，坐标按 GCJ-02 ↔ WGS-84 换算。Key 只保存在应用私有存储，不进入导出的备份或系统定位配置。
- 纯手选路线：路线编辑选「手选」，点哪走哪，相邻点之间直线连接，不调用任何道路服务。
- 沿道路路线：路线编辑时可选「手选 / 步行 / 骑行 / 驾车」，支持直接在顶部搜索地名或坐标添加途经点，也可与点击地图混用（远距离选点无需手动拖动地图）。选道路方式后，相邻两个途经点之间按真实道路连接：填了高德 Key 时用高德路径规划，否则用 FOSSGIS 提供的公共 OSRM 服务（OpenStreetMap 数据）。保存的路线含完整道路折线（最多 10,000 点），播放时沿道路移动、不再联网；同时记录途经点和出行方式。
- 不包含：原版的许可证服务、Root 检测、"网络降级到 2G"（会改动手机真实网络）、广告和统计 SDK。

## 系统定位

Xposed 系统定位要求 **Android 12 或更新版本**，以及支持 libxposed API 101+ 的框架（LSPosed 2.2+ 或 Vector）。Android 11 可在应用里选择「标准 Android 模拟位置」。模块使用**静态作用域**，固定为「系统框架」「电话服务」和「蓝牙」，在框架里启用模块后重启手机即可，不需要也不能勾选其他应用（与原版 PortalDev 的做法一致）。模拟期间所有改写都在系统侧完成：

- 定位：system_server 按上报间隔主动向 gps / network / fused 推送模拟位置，真实上报直接丢弃（替换真实上报会让监听被动位置的融合定位服务反复回环）；发给每个应用的定位回调、单次定位、PendingIntent 和缓存位置都是模拟位置，不带模拟标记。
- 定位数据：每次开始模拟生成一个随机种子，静止时位置在几米内平滑随机漂移，精度、海拔和静止速度随时间轻微波动；随机过程可按时间重放，gps / network / fused 和 NMEA 共用同一份结果。可选的额外抖动不超过 1 米，并在时间上平滑变化，避免逐秒跳点。网络定位精度为 20 米左右，且不带海拔和速度。这是有限的合成误差模型，不等同真实接收机的全部特征。
- 不受 App 休眠影响：配置保存在框架的远程配置中，App 熄屏、休眠、被冻结甚至被结束，系统侧都继续模拟（路线也继续前进），直到在 App 里停止，或重启手机（重启后旧配置自动失效，恢复真实位置）。
- 路线由系统侧播放：路线点只发送一次，系统侧按时间自己计算当前位置，App 被冻结时路线照样前进。速度可按模式选择，也可在「控制台 → 路线 → 速度 → 设定」直接输入 km/h；实际速度在设定值的 80%–120% 之间平滑波动，起步、转弯、到站时减速。开启「路口与红绿灯」后（默认开，飞行速度不适用），转角和每隔约 250–750 米的路段视为路口：约 40% 减速通过，约 35% 遇红灯刹停 10–60 秒再起步，哪些路口亮红灯在每次开始时随机决定。App 界面与系统侧用同一公式和种子，位置一致。
- 应用开始监听定位时，系统侧立即推送一次模拟位置，不必等下一个上报间隔。
- 停止模拟后立即恢复：系统各定位来源缓存里残留的模拟位置不会再发给应用（返回该来源最近一次真实定位，没有则为空），直到真实定位到来。
- 批量回调（运动类应用常用）里的每个位置按各自时间计算，系统末端交付保留完整批次与历史时间戳，路线上的批量点是连续移动的。
- 卫星：应用收到的 GNSS 状态为模拟卫星（GPS、北斗、Galileo、GLONASS，各用自己的载波频率，位置随时间缓慢移动，信号强度随仰角变化）；NMEA 语句逐条替换为同类型的模拟语句（GGA、RMC、GSA、GSV 等，坐标和卫星与模拟数据一致，保留芯片原有节奏）；GNSS 原始测量和导航电文（足以反算真实位置）不再下发。
- Wi-Fi：扫描结果只含 Wi-Fi 预设（未设置则为空），连接信息从空对象构建，未设置预设时同时隐藏 SSID/BSSID，不沿用真实连接的 Passpoint、MLO 等身份字段。设置预设时，扫描结果与连接信息使用相同的 SSID、BSSID、频率和 RSSI；旧预设没有频率/RSSI 时使用 2437 MHz / -48 dBm。通过 ConnectivityManager 网络回调读到的 Wi-Fi 信息同样替换。
- 小米 HyperOS / MIUI：系统自带的「模糊定位」服务（MiuiBlurLocationManager）返回的位置与基站同样替换为模拟值，并忽略其 GPS 刷新。
- 蓝牙：模拟期间应用扫描不到蓝牙 LE 设备（回调和 PendingIntent 两种方式），防止定位 SDK 用附近信标反查位置；已连接的设备不受影响，系统设置里配对新设备（经典蓝牙发现）不受影响。需勾选「蓝牙」作用域。
- Google Play 服务融合定位（FusedLocationProviderClient）：其输入来自上述系统数据，模拟期间返回模拟位置，已用探针验证。
- 无法伪装：公网 IP（定位 SDK 可据此判断城市，需要代理 / VPN）、运营商代码。「控制台 → 系统诊断」新增「出口 IP 校验」，手动比对当前公网 IP 定位与模拟点，差异大时提醒改用对应地区的代理 / VPN；仅在点击时联网，需先同意隐私说明。
- 不伪造传感器：加速度计、陀螺仪、计步由系统 native 直接送入各 App 自己的进程，系统侧无法改写；要改写必须注入目标 App 进程，会丧失「零注入」隐蔽性，因此不做。运动 / 考勤类应用可能用传感器核对——手机静止但定位在移动即为不一致。建议：静止打卡用静止模拟（速度≈0，与放桌上的手机一致）；需要轨迹时让手机实际随身移动或降到步行速度，车速级静止模拟有被识别风险。模拟速度达车速级时「控制台 → 系统诊断」会给出提醒。
- 基站：电话服务返回 GSM、LTE 或 NR 基站预设（未设置则为空；NR 需要 Android 10 及以上），包括 getAllCellInfo、getCellLocation、requestCellInfoUpdate、getServiceState 和基站 / 网络状态变化回调。运营商代码（getNetworkOperator）来自系统属性，在系统侧无法修改，仍是真实 SIM 卡的值。

以上环境伪装由「设置 → 隐藏真实信号」控制，默认开启；不改变真实网络连接和硬件。

已确认属于模拟范围的系统定位、Wi-Fi 和电话服务主路径，替换失败时返回空结果或跳过该次回调，并记录诊断，避免错误时退回真实数据。Wi-Fi 网络回调尽量保留网络能力，只移除无法构建的 Wi-Fi 详情。「仅选中的应用」模式下无法识别归属的回调会记录警告，仍不扩大模拟范围，因此未知归属入口不代表已受保护。Wi-Fi RTT 等独立测距入口尚未覆盖。

配置传递：App 把模拟配置写入框架的远程配置，框架推送给电话和蓝牙进程；Vector 不向 system_server 推送远程配置变更，所以 App 同时经命令通道把同一份配置直接交给 system_server。各进程只在配置变化时更新，不再轮询。配置带「开机时刻」，重启后的旧配置一律忽略。按名称查找的系统入口找不到时，会在「系统诊断 → 缺失入口」里列出名称。更新模块后需重启手机。

模拟范围（「设置 → 模拟范围」）：默认所有应用；可改为「仅选中的应用」，其他应用（如导航）继续拿到真实位置、Wi-Fi、基站和卫星。系统侧按每个回调所属的应用分别处理；使用融合/网络定位的应用需同时选中「Google Play 服务」或本机厂商定位服务（列表已内置常见厂商定位组件，也可打开「显示系统应用」手动查找）。

隐蔽性：App 与系统侧的命令通道只对 Geoshift 自己和系统进程开放；其他任何应用（包括选中的应用）调用时得到的是原生系统的行为，无法据此发现 Geoshift。与 PortalDev 一样，不在普通应用进程内注入代码，作用域里不要勾选普通应用。

「控制台 → 系统诊断」显示真实上报拦截数、推送成功／失败、应用回调替换计数、Hook 运行异常、Wi-Fi 与电话服务报告；「设置 → 诊断日志」可查看错误详情、近期未捕获崩溃并一键复制完整诊断报告。

3.0.0 已在 Android 15 模拟器上分别用 Magisk 31.1 + LSPosed 2.2.1、Magisk 31.1 + Vector v2.2、KernelSU v3.3.1（LKM）+ Zygisk Next 1.5.3 + Vector v2.2 验证：模块按新 API 在三个进程加载，探针结果全部为模拟值，路线播放、停止恢复、重启后失效、摇杆均正常。2.5.1 起用独立探针应用（tests/probe）验证的范围：定位 8 种读取方式、Google 融合定位 4 种读取方式、卫星、NMEA、GNSS 原始测量、Wi-Fi 3 种读取方式、基站 6 种读取方式在未设预设和设了预设时均为模拟值，停止后恢复真实值。蓝牙伪装入口已在蓝牙进程安装，但模拟器周围没有蓝牙设备，拦截效果需在真机验证；小米模糊定位服务只存在于小米 ROM，模拟器无法验证；尚未在 Redmi K70 实机验证。实现参考见 [开源项目对照](tests/OPEN_SOURCE_REVIEW.md)。

## 构建与验证

需要 JDK 17+、Android SDK（platform 37、build-tools 37.0.0）。构建工具链：Gradle 9.8.2、AGP 9.4.1（内置 Kotlin 2.4.21）、Compose BOM 2026.09.00、libxposed api / service 102、kotlinx-serialization。

本地工作区布局（仓库只是其中的 `source/`）：

```
geoshift/
  source/      本仓库
  releases/    构建产物 Geoshift-<版本>.apk、GeoProbe.apk
  android/     sdk/（Android SDK）、avd/（测试模拟器 portaltest）
  signing/     签名私钥（仅 root 可读，不入库）
```

```
./build-release.sh              # 产出 ../releases/Geoshift-<版本>.apk（仅 64 位 ARM，约 30 MB，其中高德地图 SDK 约 13 MB），用 ../signing 中的私钥签名（可用 PORTAL_KEYS 指定）
EMULATOR=1 ./build-release.sh   # 额外打包 x86_64 原生库，产出 -emulator.apk，仅用于模拟器测试
```

SDK 默认取 `../android/sdk`（可用 ANDROID_HOME 覆盖）。

只编译不签名：`./gradlew assembleRelease`。

## 开发记录

检查与优化记录统一存放在 [docs/](docs/README.md)。3.0 的分层与配置通道设计见 [3.0 重写设计](docs/rewrite-3.0.md)。

## 目录

```
app/src/main/java/app/geoshift/
  core/        纯 Kotlin：坐标、噪声、模拟定位点、卫星天空、NMEA、路线回放、配置模型（JVM 可测）
  xposed/      模块入口 Module、Hook DSL、反射登记、配置读取、诊断；system/（system_server）、
               Processes.kt（电话服务 / 蓝牙）
  data/        Store（JSON 文件 + StateFlow）、Geoshift（全部业务操作与校验）、FrameworkBridge、
               Backup（导入导出，兼容 2.x）、net/（高德官方 SDK、OSM 搜索与地址、道路路线、出口 IP）、DeviceScanner
  service/     SimulationService（模拟时钟 / 测试提供器）、JoystickService（悬浮摇杆）
  map/         MapSource
  ui/          GeoshiftApp（导航与标签栏）、AppViewModel、map/ mock/ history/ settings/ setup/、theme/、components/
app/src/test/  core 单元测试
tests/run-checks.sh   运行单元测试
tests/probe/          探针应用 GeoProbe：以普通应用身份读取全部定位线索，logcat 标签 GEOPROBE
```

单元测试（无需真机或网络）：`bash tests/run-checks.sh`。系统侧效果需在装有 Xposed 框架的设备或模拟器上用 GeoProbe 验证。

Android 静态检查：`./gradlew lintRelease`。请与发布构建串行执行，避免共享编译目录发生冲突。

## 许可

本项目代码以 Apache License 2.0 发布，见 [LICENSE](LICENSE)。

osmdroid、AndroidX、Kotlin、kotlinx-serialization、libxposed api（仅编译期）/ service 均为 Apache License 2.0；地图数据 © OpenStreetMap contributors（ODbL）。
MapLibre Native 为 BSD 2-Clause License；矢量瓦片 © OpenFreeMap © OpenMapTiles。搜索、地址和道路路线分别使用 Photon（Komoot）、Nominatim 和 FOSSGIS OSRM 公共服务，请遵守其使用政策。
界面流程参照 fuqiuluo/Portal（Apache License 2.0）与 PortalDev；代码为本工程独立实现，未复制原版 bundle、DEX 或原生库。
