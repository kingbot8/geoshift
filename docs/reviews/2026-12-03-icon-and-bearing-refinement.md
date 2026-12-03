# Geoshift 3.6.2 图标、设置写入与朝向微调

基于 `cdaff88` 开发，发布版本为 `v3.6.2`（versionCode 87）。

## 变更

- 桌面、应用内标识和通知栏改用简化的矢量定位针。官网图标和分享卡片由 [资源生成脚本](../../tools/render-site-art.py) 从同一 Android 矢量图形生成。
- 「控制台 → 工具 → 模拟朝向」新增逐度加减按钮，跨越正北时循环调整，保留滑条和四个方向快捷选项。
- 通用设置更新在 Store 的同一次加锁操作中读取、校验和保存设置，避免并发操作把其他字段写回旧值。

## 验证

- 61 项 JVM 单元测试通过，主应用和 Motion 模块的 Release Lint 均为 0 错误。
- Android 11 x86_64 模拟器上，标准 Android 模拟模式下测试了 0° 与 359° 互相切换。设为 271° 后，GPS 和网络定位的最近模拟值均为 271°。主动重启后模拟停止，271° 的设置保留。
- Android 11 完成开机后，用 3.6.2 原签名 APK 覆盖安装 3.6.1。设置的 270° 得以保留，点击 `+1°` 后两个定位提供器均上报 271°。覆盖安装和模拟期间 `system_server` 进程 ID 保持稳定。
- [系统定位主入口](../../app/src/main/java/app/geoshift/xposed/system/SystemSide.kt) 在 Android 12+ 才安装。Android 11 模拟器验证覆盖标准模拟。报告的整机重启尚未复现，原因待设备日志确认。
- 发布验证期间，测试机在完成开机前执行卸载操作时，Android 11 的 `ActivityManager` 在 `onForceStopPackage` 路径抛出空指针异常，随后 `system_server` 的进程 ID 从 504 变为 644。此时 Geoshift 尚未启动，用户设备的故障仍需单独核对。[AOSP 对应代码](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-11.0.0_r48/services/core/java/com/android/server/wm/ActivityTaskManagerService.java#L6324)

## 安装包

- `../releases/Geoshift-3.6.2.apk`，SHA-256 为 `4bc08a115a2c0a15a6107340d42ee45f2646ed40cb8a51a7fea1fa15bde859ec`。
- `../releases/Geoshift-3.6.2-emulator.apk`，SHA-256 为 `cc4146adaeb5ff42051b094f6b7c4f67eca6d3834c9be48ca884705de98423c2`。与 arm64 发布包的 DEX 文件逐字节一致。
