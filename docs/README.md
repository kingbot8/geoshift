# 项目文档索引

运行与构建说明见 [项目 README](../README.md)。本文档目录保存可追溯的检查、修改和参考资料。

| 目录 | 用途 |
| --- | --- |
| `reviews/` | 按日期记录问题、实现、验证结果和未解决项 |
| `references/` | 外部源码或安装包的对照证据，区分事实与推断 |

## 当前记录

- [2026-12-07：Geoshift 3.8.1 采集、摇杆、收藏与发布验证](reviews/2026-12-07-geoshift-3.8.1-stability.md)
- [2026-12-06：Geoshift 3.8.0 一致性检查、真实信号隔离、环境文件夹与自动采集、摇杆锁定与路线联动](reviews/2026-12-06-geoshift-3.8.0-env-folders-autocapture-joystick.md)
- [2026-12-06：Geoshift 3.7.4 信号动态波动、环境同步启停、重开接续修复与室内外卫星特征](reviews/2026-12-06-geoshift-3.7.4-signal-jitter-sync-and-gnss-profile.md)
- [2026-12-06：Geoshift 3.7.3 停止模拟联动、全量多热点/多小区模拟与环境地址命名](reviews/2026-12-06-geoshift-3.7.3-env-multi-signal-and-stop.md)
- [2026-12-05：Geoshift 3.7.2 按位置自动随机海拔与手动优先](reviews/2026-12-05-geoshift-3.7.2-auto-altitude.md)
- [2026-12-05：Geoshift 3.7.1 紧急修复（3.7.0 `Hooks.kt` 二次 `proceed()` 崩溃回归、全链路日志增强与 Issue #4 仅选中模式加固）](reviews/2026-12-05-geoshift-3.7.1-hotfix.md)
- [2026-12-04：Geoshift 3.7.0 与 Motion 1.1.1 全链路优化与双端验证记录](reviews/2026-12-04-geoshift-3.7.0-optimization.md)
- [2026-12-04 Geoshift 低性能模式与底栏玻璃效果](reviews/2026-12-04-low-performance-mode.md)
- [2026-12-03：Geoshift 3.6.2 图标、设置写入与朝向微调](reviews/2026-12-03-icon-and-bearing-refinement.md)
- [2026-12-03：Geoshift 3.6.1 模拟朝向](reviews/2026-12-03-fixed-bearing.md)
- [2026-11-26：全栈稳定性、防风控仿真度、性能与交互全面优化](reviews/2026-11-26-comprehensive-optimization.md)
- [2026-11-24：系统定位诊断异常排查、兼容性修复、堆栈记录与多用户兼容](reviews/2026-11-24-location-diagnostics-compat-and-multiuser.md)
- [2026-11-23：收藏排序、摇杆停路线、路线重编辑与运动方式修复](reviews/2026-11-23-favorites-sort-joystick-stop-route-edit-motion-fixes.md)
- [2026-11-12：NR 基站模拟与预设保存](reviews/2026-11-12-nr-cell-simulation.md)

- [2026-11-11：传感器交叉校验——已知局限 + 速度提醒（不伪造）](reviews/2026-11-11-sensor-consistency.md)
- [2026-11-11：出口 IP 校验（提示性，非伪装）](reviews/2026-11-11-exit-ip-check.md)
- [2026-11-11：系统进程内 getter 的反内联加固（deoptimize）](reviews/2026-11-11-anti-inline-deoptimize.md)
- [2026-11-11：检测方对照（达达骑士 / 钉钉 + 两款开源模块）](references/detection-review-2026-11-11.md)
- [2026-11-09：UI 与交互优化（罗盘指南针、路线规划、参数滑块与预设、多选批量管理、触觉与动效）](reviews/2026-11-09-ui-interaction-review.md)
- [2026-11-09：定位与隐私优化](reviews/2026-11-09-location-privacy.md)
- [PortalDev 2.0.6：安装包静态对照](references/portaldev-2.0.6-static-review.md)
- [2026-10-30：开源实现历史对照](references/open-source-review-2026-10-30.md)

## 维护约定

1. 检查记录命名为 `YYYY-MM-DD-topic.md`，注明代码版本、工作区状态、范围和日期。
2. 每项结论标明依据：源码检查、静态包证据、替身回归、构建检查或真机结果；不能互相替代。
3. 修改记录包含问题、对应文件、最终行为、验证方式和剩余限制。
4. 测试数量与构建结果是记录当时的快照；后续修改需更新记录或新增日期记录。
5. 安装包注明版本、路径和摘要；路径以仓库为基准。私钥、口令、用户真实坐标和未脱敏日志不写入文档。
6. 外部资料记录来源与分析限制；不把类名、字符串或推断写成已验证的运行行为。
7. 新记录加入本索引。迁移文档时保留旧入口，避免已有链接失效。
