# Token Monitor Android

[Token Monitor](https://github.com/Javis603/token-monitor) 的独立安卓客户端，支持 Android 8.0（API 26）及以上。使用 Kotlin、Jetpack Compose、WorkManager 和 Android AppWidget 编写。手机可连接原有 Hub、直接查询服务商额度，也可同时启用两种数据源。无需修改电脑端或部署额外中转服务。

**[下载通用版 APK · 1.0.0](https://github.com/ZC-TigerRoot/token-monitor-android/raw/refs/heads/downloads/v1.0.0/TokenMonitor-1.0.0.apk)**　·　[图文入门](https://github.com/ZC-TigerRoot/token-monitor-android/blob/downloads/v1.0.0/TokenMonitor-Quickstart.pdf)　·　[全部版本与校验文件](https://github.com/ZC-TigerRoot/token-monitor-android/releases)　·　[测试报告](https://github.com/ZC-TigerRoot/token-monitor-android/blob/downloads/v1.0.0/TEST_REPORT.md)

小米、Redmi 和 POCO 手机也建议先安装通用版，使用桌面的安卓小组件入口。通用版和小米实验版均尚未在澎湃 OS 真机上验证。如果手机没有自动开始下载，可打开 [APK 文件页](https://github.com/ZC-TigerRoot/token-monitor-android/blob/downloads/v1.0.0/TokenMonitor-1.0.0.apk) 选择「Download raw file」。

**[安装、连接与澎湃 OS 桌面使用说明](USER_GUIDE.md)**　·　[接口与数据口径](docs/INTERFACES.md)　·　[构建与验证](docs/BUILD.md)

| 概览 | 用量趋势 | 额度 |
| --- | --- | --- |
| ![概览，离线示例](docs/images/overview.png) | ![趋势，离线示例](docs/images/history.png) | ![额度，离线示例](docs/images/quotas.png) |

上图为应用内置的示例，演示数据与真实连接隔离。

## 功能

- 读取 Hub 的今日、本月、累计 Token 和估算费用。按工具、模型或设备查看明细。
- 每日趋势支持 7 天或 30 天分页、Token 与费用切换和单日详情。保留可用的历史记录及缺价标记。
- 展示 Hub 已同步的多账户额度和余额。20 种手机直查配置覆盖 Codex、Claude、DeepSeek、OpenRouter、Kimi Code、GLM、GLM Team、Devin 等服务及第三方站点。
- 为具有稳定标识的账户保留近 14 天每天最后一次有效额度记录。记录与服务商报告的实际消费分开显示。
- 支持 2×2 额度、4×2 用量与额度小组件、浅色与深色模式、单独选择各组件的账户及窗口。
- 支持离线缓存、手动刷新和可选的后台刷新。连接、缓存及小组件摘要由 Android Keystore 管理的密钥在本机加密。

## 桌面小组件

通过应用设置或启动器的小组件列表添加。点击卡片上的服务名称，为这张卡片单独选择账户和额度窗口。下图为安卓模拟器连接测试 Hub 后的实际桌面，使用合成数据。不同桌面会根据网格分配空间。

<img src="docs/images/desktop.png" width="300" alt="两张卡片分别显示 Codex 和 Claude 的测试额度">

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `app/src/main/java/io/github/tokenmonitor/mobile/network` | Hub 读取、服务商请求与字段解析 |
| `app/src/main/java/io/github/tokenmonitor/mobile/data` | 原子文件、Keystore、数据源和并发控制 |
| `app/src/main/java/io/github/tokenmonitor/mobile/model` | 用量、额度、每日记录、显示与离线示例 |
| `app/src/main/java/io/github/tokenmonitor/mobile/ui` | 中文界面、连接编辑、趋势和组件管理 |
| `app/src/main/java/io/github/tokenmonitor/mobile/widget` | 组件显示摘要、RemoteViews、刷新和交互 |
| `app/src/standard`、`app/src/xiaomi` | 两种桌面组件注册方式和宽度适配 |
| `app/src/test`、`app/src/androidTest`、`tools` | 自动化用例和上游联调工具 |

## 快速构建

使用 JDK 17 和 Android SDK 36，在项目根目录运行以下命令。Windows 将 `./gradlew` 换成 `gradlew.bat`。

```sh
./gradlew assembleStandardDebug
```

生成的测试包位于 `app/build/outputs/apk/standard/debug/app-standard-debug.apk`。正式使用请选通用版本 `standardRelease`，并妥善管理签名文件。小米组件中心相关实验代码在 `xiaomi` 变体内。

## 来源与许可

协议和直查逻辑参考上游 [3b2f86c](https://github.com/Javis603/token-monitor/tree/3b2f86ce0143827fde93683bbb5ed8d81727efe7)。部分工具图标沿用上游资源。本项目为独立配套客户端，未获得上游、服务商或小米的官方认证。

项目保留 MIT 许可，详见 [LICENSE](LICENSE)、[上游版权声明](licenses/TokenMonitor-MIT.txt)、[Manrope 字体许可](licenses/Manrope-OFL.txt) 和 [第三方说明](licenses/NOTICE.txt)。
