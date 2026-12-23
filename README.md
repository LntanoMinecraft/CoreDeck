# CoreDeck（核匣）

原生 Android 本地系统与模块维护工具，采用 Kotlin + Jetpack Compose + Material Design 3 Expressive 构建。

## 主要功能

- **概览**：自动探测运行时环境状态、活动 A/B 槽位、SELinux、当前用户 ID；按设备环境条件展示策略联动开关与系统更新快照合并状态；快捷电源菜单（二次确认）。
- **模块**：扫描本地模块列表与状态标记（启用/禁用/待卸载/待更新），支持切换开关、运行内置 `action.sh` 及通过系统 SAF 导入本地 `.zip` 模块安装。
- **权限**：双段切换管理应用授权策略（默认按最近安装/更新倒序、支持图标与标签懒加载）与按包名聚合折叠的排除列表（子进程逐项移除、多选批量操作、自动抓取运行中子进程）。
- **工具**：槽位与启动镜像维护（未激活槽位、当前槽位、SAF 本地 `.img` 处理、原厂镜像还原及独立临时目录回读校验）、OTA 护航清单、5 步安全缓存清理（Dry-Run / Apply、路径黑名单、`lsattr` 锁定占位跳过）。
- **流式终端面板**：支持 ANSI 色彩渲染、等宽数字、半屏/全屏切换、智能滚底、一键复制与 SAF 导出日志。

## 兼容性与构建

- `minSdk`: 29（Android 10）
- `compileSdk` / `targetSdk`: 36
- 工具链：Gradle 9.3.1 / AGP 9.1.0 / Kotlin 2.3.10 / Material 3 1.4.0

```bash
./gradlew testDebugUnitTest --no-configuration-cache
./gradlew assembleDebug --no-configuration-cache
./gradlew assembleRelease --no-configuration-cache
```

## 开源协议

本项目基于 [GPL-3.0](LICENSE) 许可证发布。
