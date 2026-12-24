# CoreDeck（核匣）

原生 Android 本地系统与模块维护工具，采用 Kotlin + Jetpack Compose + Material Design 3 Expressive 构建。

## 与 Magisk 的关系

- **独立第三方工具**：CoreDeck（核匣）**并非 Magisk 官方管理器**，与 Magisk 官方项目无隶属、合作或背书关系。
- **设计初衷**：面向不希望在设备中常驻官方管理器 APK、并适配 **Magisk v31.1+ 预授权模式**（移除交互式弹窗）的高级用户，以原生 Jetpack Compose 与 MD3 Expressive 封装本地命令行能力，尽可能降低静态管理器特征。
- **运行机制与代码边界**：
  - 不内置任何 Magisk 二进制文件、修补脚本或第三方提权库（如 `libsu`）；
  - 不实现交互式 `su` 弹窗回调协议，不修改 `magisk.db` 中的 `requester` 字段；
  - 运行时直接调用设备本机已安装的底层命令行工具与 Android 系统命令。
- **能力矩阵**：
  - **跨方案通用（Magisk / KernelSU / APatch）**：概览环境探测、`/data/adb/modules` 扫描与开关/标记卸载、`action.sh` 执行、5 步安全缓存清理。
  - **Magisk 专属**：
    - 预授权策略库读写与 DenyList 排除列表按包聚合管理（非 Magisk 环境自动隐藏操作项并显示提示卡片）；
    - 本地 `.zip` 模块安装（非 Magisk 环境点击时拦截并弹出提示，不拉起文件选择器）；
    - A/B 槽位与启动镜像维护/还原及 OTA 护航清单（依赖 `/data/adb/magisk/` 下的镜像工具组件，非 Magisk 环境或组件缺失时自动隐藏并提示）。
  - **条件联动**：检测到对应组件时自动展示 Zygisk Next `denylist-policy` 联动卡与 Virtual A/B 快照合并状态卡。
- **环境识别说明**：底层方案按 `magisk` → `ksud` → `apd` 顺序探测。若设备由 Magisk 迁移至 KernelSU / APatch 且未清理旧的 `/data/adb/magisk/magisk` 可执行残留，可能被识别为 Magisk 环境，建议先清理旧残留目录。
- **非目标与使用前提**：本工具不替代官方管理器完成首次环境刷入或通过官方 APK 升级 Magisk 内核；首次使用前需在现有特权通道中为 `com.lntano.coredeck` 预授予执行权限。

## 主要功能

- **概览**：自动探测运行时环境状态、活动 A/B 槽位、SELinux、当前用户 ID；按设备环境条件展示策略联动开关与系统更新快照合并状态；顶栏快捷电源菜单（二次确认）。
- **模块**：扫描本地模块列表与状态标记（启用/禁用/待卸载/待更新），支持切换开关、运行内置 `action.sh` 及在 Magisk 环境下通过系统 SAF 导入本地 `.zip` 模块安装。
- **权限**：双段切换管理应用授权策略（默认按最近安装/更新倒序、支持图标与标签懒加载）与按包名聚合折叠的排除列表（子进程逐项移除、多选批量操作、自动抓取运行中子进程）。
- **工具**：槽位与启动镜像维护（未激活槽位、当前槽位、SAF 本地 `.img` 处理、原厂镜像还原及独立临时目录回读校验）、OTA 护航清单、5 步安全缓存清理（Dry-Run / Apply、路径黑名单、`lsattr` 锁定占位跳过）。
- **流式终端面板**：支持 ANSI 色彩渲染、等宽数字、半屏/全屏切换、智能滚底、一键复制与 SAF 导出日志。

## 兼容性与构建

- `minSdk`: 29（Android 10）
- `compileSdk` / `targetSdk`: 36（兼容 Android 10–17 与 16 KB 页对齐）
- 工具链：Gradle 9.3.1 / AGP 9.1.0 / Kotlin 2.3.10 / Material 3 1.4.0

```bash
./gradlew testDebugUnitTest --no-configuration-cache
./gradlew assembleDebug --no-configuration-cache
./gradlew assembleRelease --no-configuration-cache
```

## 开源协议

本项目基于 [GPL-3.0](LICENSE) 许可证发布。
