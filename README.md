# Token Monitor Android

[Token Monitor](https://github.com/Javis603/token-monitor) 的独立安卓客户端，支持 Android 8.0（API 26）及以上。使用 Kotlin、Jetpack Compose、WorkManager 和 Android AppWidget 编写。手机可连接原有 Hub、直接查询服务商额度，也可同时启用两种数据源。无需修改电脑端或部署额外中转服务。

**[下载通用版 APK · 1.1.1](https://github.com/ZC-TigerRoot/token-monitor-android/releases/download/v1.1.1/TokenMonitor-1.1.1.apk)**　·　[小米实验版 APK](https://github.com/ZC-TigerRoot/token-monitor-android/releases/download/v1.1.1/TokenMonitor-1.1.1-xiaomi-experimental.apk)　·　[版本说明和全部附件](https://github.com/ZC-TigerRoot/token-monitor-android/releases/tag/v1.1.1)　·　[SHA-256 校验文件](https://github.com/ZC-TigerRoot/token-monitor-android/releases/download/v1.1.1/SHA256SUMS.txt)

**1.1.0 可直接覆盖升级，无需卸载。** 两款 1.1.1 都保留安卓原生 2×2 和 4×2 小组件，小米实验版另行注册两张小米专属卡片。若小米桌面搜索不到，请在应用内点 **设置 → 桌面小组件** 添加原生卡片。小米、Redmi 和 POCO 也推荐通用版。尚未在澎湃 OS 真机验证。

1.0.0 的包名和签名与 1.1 系列不同。可保留旧版，在「Token Monitor Android」中重新连接账户和 Hub 并添加小组件。旧版数据不会自动迁移。

**[安装、连接与澎湃 OS 桌面使用说明](USER_GUIDE.md)**　·　[接口与数据口径](docs/INTERFACES.md)　·　[构建与验证](docs/BUILD.md)

![横屏显示器模式，使用离线演示数据](docs/images/monitor.png)

| 概览 | 用量趋势 | 额度 |
| --- | --- | --- |
| ![概览，离线示例](docs/images/overview.png) | ![趋势，离线示例](docs/images/history.png) | ![额度，离线示例](docs/images/quotas.png) |

上图为应用内置的示例，演示数据与真实连接隔离。

## 功能

- 读取 Hub 的今日、本月、累计 Token 和估算费用。按工具、模型或设备查看明细。
- 每日趋势支持 7 天或 30 天分页、Token 与费用切换和单日详情。保留可用的历史记录及缺价标记。
- 展示 Hub 已同步的多账户额度和余额。21 种直查配置包括 ChatGPT / Codex 设备码 OAuth、CodingPass 套餐与按量钱包、Claude、DeepSeek、OpenRouter、GLM Team 等。
- 私有 Hub 支持实时推送，分别标示运行中、等待输入和最近活跃的会话。会话标题只留在内存中，公开统计不显示任务。
- 概览右上角可进入横屏显示器模式，保持屏幕常亮，切换统计周期和额度。平板按可用宽度显示侧边导航、双栏和账户网格。
- 为具有稳定标识的账户保留近 14 天每天最后一次有效额度记录。记录与服务商报告的实际消费分开显示。
- 2×2 同时显示额度、今日和累计 Token。4×2 还可查看估算费用。支持浅色与深色模式、单独选择各组件的账户及窗口。
- 支持离线缓存、手动刷新，分别设置 Hub 和直查的前台刷新间隔，另可设置后台刷新。连接、缓存及小组件摘要由 Android Keystore 管理的密钥在本机加密。

![平板双栏概览](docs/images/tablet.png)

## 桌面小组件

通过应用设置或启动器的小组件列表添加。点击卡片上的服务名称，为这张卡片单独选择账户和额度窗口。下图为示例数据的 RemoteViews 渲染，实际尺寸由启动器分配。

<img src="docs/images/widget-2x2.png" width="160" alt="2×2 额度与用量"> <img src="docs/images/widget-4x2.png" width="344" alt="4×2 今日用量、估算费用和额度">

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `app/src/main/java/io/github/tokenmonitor/mobile/network` | Hub 读取、服务商请求与字段解析 |
| `app/src/main/java/io/github/tokenmonitor/mobile/data` | 原子文件、Keystore、数据源和并发控制 |
| `app/src/main/java/io/github/tokenmonitor/mobile/model` | 用量、额度、每日记录、显示与离线示例 |
| `app/src/main/java/io/github/tokenmonitor/mobile/ui` | 中文界面、连接编辑、趋势和组件管理 |
| `app/src/main/java/io/github/tokenmonitor/mobile/widget` | 组件显示摘要、RemoteViews、刷新和交互 |
| `app/src/standard`、`app/src/xiaomi` | 变体专属组件清单。原生组件在 `main` 中共用，小米组件独立注册 |
| `app/src/test`、`app/src/androidTest`、`tools` | 自动化用例和上游联调工具 |

## 快速构建

使用 JDK 17 和 Android SDK 36，在项目根目录运行以下命令。Windows 将 `./gradlew` 换成 `gradlew.bat`。

```sh
./gradlew assembleStandardDebug
```

生成的测试包位于 `app/build/outputs/apk/standard/debug/app-standard-debug.apk`。正式使用请选通用版本 `standardRelease`，并妥善管理签名文件。小米组件中心相关实验代码在 `xiaomi` 变体内。

## 来源与许可

协议和直查逻辑参考上游 [3b2f86c](https://github.com/Javis603/token-monitor/tree/3b2f86ce0143827fde93683bbb5ed8d81727efe7)。部分工具图标沿用上游资源。本项目为独立配套客户端，未获得上游、服务商或小米的官方认证。

CodingPass 查询与图标适配自 ZC-TigerRoot 的 CodingPass 0.1.0 插件。设备码流程参考 [Codex 登录实现](https://github.com/openai/codex/blob/main/codex-rs/login/src/device_code_auth.rs)，服务端可用性取决于账号和工作区设置。

项目保留 MIT 许可，详见 [LICENSE](LICENSE)、[上游版权声明](licenses/TokenMonitor-MIT.txt)、[CodingPass 许可](licenses/CodingPass-MIT.txt)、[Manrope 字体许可](licenses/Manrope-OFL.txt) 和 [第三方说明](licenses/NOTICE.txt)。
