# 构建、签名与验证

## 环境

本工程独立于电脑端。在 Android Studio 中打开解压后的 `token-monitor-android` 目录即可。命令行使用 JDK 17、Android SDK Platform 36、Build Tools 35.0.0 和 Platform Tools。最低运行版本为 Android 8.0，编译和目标 API 均为 36。

仓库包含 Gradle 8.11.1 Wrapper 和发行包 SHA-256，使用 Android Gradle Plugin 8.10.1、Kotlin 2.1.21、Compose BOM 2025.05.01。首次构建和 Robolectric 首次运行需要下载依赖。设置 `ANDROID_HOME` 指向本机 SDK，或在本地 `local.properties` 配置 `sdk.dir`。以下为 Bash 示例。

```sh
sdkmanager "platform-tools" "platforms;android-36" "build-tools;35.0.0"
./gradlew --version
./gradlew assembleStandardDebug
adb install -r app/build/outputs/apk/standard/debug/app-standard-debug.apk
```

Windows 用户可用 `gradlew.bat`。如果解压工具丢失可执行权限，先执行 `chmod +x gradlew`。调试版带有 `.debug` 包名后缀，可与正式版共存。

## 通用版和小米实验版

| 变体 | 桌面接入 | 手动刷新 |
| --- | --- | --- |
| `standard` | Android AppWidget，非导出组件接收器 | 点击后通过应用内广播提交一次 WorkManager 任务 |
| `xiaomi` | 保留上述两张原生卡片，另外注册两张小米专属卡片，使用独立 `:widgetProvider` 进程 | 原生卡片走应用内广播，小米卡片打开应用刷新，曝光广播只重绘对应小米卡片的本地摘要 |

应用内固定始终使用原生的 `QuotaWidget` 与 `UsageWidget`，保留已有卡片的编号关联。仅小米实验版增加 `XiaomiQuotaWidget` 和 `XiaomiUsageWidget`，使用单独的 XML、名称和曝光刷新标记。2.0.0 的卡片支持按自定义阈值预警、自动选择紧张额度和隐藏金额，`miuiWidgetVersion` 从 1.3.0 的 5 升为 6。原生 4×2 最小宽度为 250 dp，小米专属 4×2 为 300 dp。发布前请分别核对两个 APK 的 Android 小组件注册数为 2 和 4，且只有后两张带小米标记。

4×2 卡片可用区域达到 420 × 190 dp 时显示展开布局。Android 12 及以上由桌面在两套 `RemoteViews` 之间选择。旧系统根据横屏和竖屏的宽高组合分别判断。测试覆盖临界尺寸、缩放切换、四套主题、角色头像的显示与恢复、深色模式、大字体、缺少费用或第二个额度窗口，以及账户选择和刷新操作。

自 1.1.0 起，两个正式变体共用 `io.github.tokenmonitor.mobile.standalone` 和同一份新的签名，二者选装其一。正式版可以与 1.0.0 的 `io.github.tokenmonitor.mobile` 及调试版 `io.github.tokenmonitor.mobile.debug` 共存。不同包名的本机数据彼此隔离。后续更新须沿用 1.1.0 的包名和签名。源码命名空间仍为 `io.github.tokenmonitor.mobile`。

小米实验版不具备厂商审核资格凭证。新增的导出接收器只按系统查询到的组件编号读本地显示摘要，忽略外部输入的编号、地址和鉴权信息。网络查询和凭据处理仅在主进程执行。

通用版优先满足 Android 原生桌面的使用需求。Android 12 起提供目标网格尺寸和预览布局。旧系统使用最小尺寸与预览图，实际大小由启动器决定。厂商要求可查阅[小米接入说明](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1588)和[技术规范](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1584)。

## 运行自动化检查

```sh
./gradlew testStandardDebugUnitTest testXiaomiDebugUnitTest
./gradlew lintStandardRelease lintXiaomiRelease
./gradlew connectedStandardDebugAndroidTest
```

前两条可在没有手机时执行。单元测试覆盖服务商请求与解析、ChatGPT 设备码流程及令牌轮换、CodingPass 插件协议、Hub 实时推送及回退、任务时效、历史、每日额度记录和并发刷新。Robolectric 在 Android 15 的框架环境下渲染手机、平板、横屏显示器和 AppWidget，截图写入 `app/build/reports/screens/`。最后一条需有在线的测试设备或模拟器，覆盖真实 Android Keystore、任务不落盘、离线保留、空闲连接断开后的刷新、清除配置及两种 RemoteViews 的加载。

### DeepSeek 工具行回归检查

发布前除了模型明细，还要核对 **概览 → 用量分布 → 工具**。用同一份非敏感用量数据比较升级前后的签名包：Dsh 名称和 Token 数对应的行必须直接显示参考价，不能只断言总卡或模型页出现同一金额。检查已有费用和 Hub 合计不变。联调时仅保留所需的统计字段，不将账户、设备、会话、连接配置或真实用量截图放入仓库和发布附件。

### GPT 重置预测

`CodexResetsTest` 使用模拟公开响应检查请求地址，确认请求不含认证头，并验证排期优先级、预测过期和上次重置的解析。`QuotaScreenTest` 检查离线演示、摘要展示、手动刷新和关闭面板。常规测试无需访问 Codex Resets。

手动联调时从欢迎页、概览和额度页打开 **GPT 重置预测**。点刷新，把 [公开接口](https://codex-resets.com/api/v1/status) 返回的时间换算到手机时区，核对下次排期或预测、上次重置时间及类型。确认面板不加载网页、没有原帖跳转，断网刷新时不会把过期预测当作新排期。不要用真实凭据做这项检查。

### 2.0.0 的验证重点

| 检查 | 覆盖范围 |
| --- | --- |
| `MonitorRulesTest` | 新旧数据兼容、通知去重、重置与充值、日月预算、余额规则、服务商币种、过期与断档、任务结束、跨来源补充窗口、固定项优先 |
| `ReportTest` | 缺价、缺天、闰月和当月同期对比，CSV 与 JSON 字段范围，隐私模式下的展示、桌面及导出 |
| `MonitorScreenTest` | 提醒权限和渠道、预算表单、账户合并、预测、首页排列、隐私开关、月报预览与 PNG 编码 |
| `InDeviceTest` | 在 Android 系统中读取只读内容 URI，启动限时监控，退出界面后接收本地 SSE 的等待输入事件，从常驻通知停止监控 |

设备用例使用独立的测试环境，避免在正在使用的设备上安装或卸载同包名应用。后台服务用例要求测试应用没有已配置的连接，系统已允许通知。Android 13 以上需在测试环境中预先允许通知，否则该项会标记为跳过。除了 Gradle 退出码，还应检查 XML 中的 `skipped`、`failures` 与 `errors`。

手动检查可从离线演示进入 **额度 → 可用性**，核对同时有短时和每周额度的账户。切到 **设置 → 提醒与预算** 输入每日预算 5 并保存，返回概览查看已达到预算提示。点 **设置 → 导出与月报**，预览关闭费用和排名后的图片。演示不会发送系统提醒。

### 与上游 Hub 联调

默认的 Gradle 测试会跳过三项依赖本地服务的用例。完整联调用 Node.js 运行上游 `createHub` 和 Worker 的 `HubDO`，Worker 采用内存存储适配器。覆盖私有统计、实时 SSE 快照、任务状态、Worker 公开预览、设备历史、分页项目、分时会话、订阅账本和共享设置。测试脚本只在本机的临时 Hub 和内存 Worker 中写入合成数据，不需要真实账户或外部部署。安卓客户端只读。

使用 Node.js 24，保证测试端口 `127.0.0.1:17329` 和 `127.0.0.1:17330` 空闲。从安卓工程根目录执行以下命令。如果已有对应上游版本，可以跳过克隆并调整最后一个参数。

```sh
git clone https://github.com/Javis603/token-monitor.git ../token-monitor
git -C ../token-monitor checkout 3b2f86ce0143827fde93683bbb5ed8d81727efe7
TZ=UTC VERIFY_ANDROID=1 node tools/fixture-hub.cjs ../token-monitor
```

该命令会启动两个回环服务，执行两个变体的单元测试，结束后关闭服务。只启动测试服务时去掉 `VERIFY_ANDROID=1`，并在另一个终端使用 `RUN_HUB_TEST=1 ./gradlew testStandardDebugUnitTest`。

若需要在测试机上查看联调效果，可在服务运行时使用 `adb reverse tcp:17329 tcp:17329`，再在测试机上填写 `http://127.0.0.1:17329`，勾选内网 HTTP，使用测试脚本内置的虚构密钥 `local-test-only`。完成后执行 `adb reverse --remove tcp:17329` 并停止测试服务。不要将这个虚构密钥用于生产环境。

## GitHub 更新发布约定

从 2.1.0 起，应用读取本仓库的 [GitHub 最新正式版链接](https://docs.github.com/en/repositories/releasing-projects-on-github/linking-to-releases)。发布时请同时递增 `versionCode` 和三段数字的 `versionName`，使用对应的 `vX.Y.Z` 标签，正式版保持原包名和签名。通用版与小米实验版共用签名，客户端还会检查小米变体的 `miuiWidgetVersion` 标记。

先在草稿中上传两个已签名安装包和 `SHA256SUMS.txt`，核对文件名和摘要后再发布为 Latest。以下以 2.1.0 为例，在发布文件目录执行。

```sh
VERSION=2.1.0
sha256sum "TokenMonitor-$VERSION.apk" "TokenMonitor-$VERSION-xiaomi-experimental.apk" > SHA256SUMS.txt
```

校验文件使用 UTF-8，每个文件恰好一行，可同时列出其他附件。每次生成时使用最终签名后的 APK。更新客户端不会自动切换变体或安装预发布版。只推送 Git 标签无法触发更新。更换分发仓库时，需要同步修改 `GitHubReleases.kt` 中的仓库常量并向旧版用户提供首次升级途径。

单元测试和 Compose 测试通过本地响应覆盖检查、下载、取消、错误、限频和设置。设备测试 `UpdatePackageDeviceTest` 使用 Android 包管理器读取实际签名与标记，并检查安装器的内容 URI。设备用例不会安装更新或更改系统安装权限。

## 发布与签名

```sh
./gradlew clean assembleStandardRelease assembleXiaomiRelease
```

产出在 `app/build/outputs/apk/<变体>/release/`。Release 使用 R8 压缩，默认生成未签名 APK。可用 Android Studio 的 Generate Signed Bundle / APK，也可用本地 SDK 签名。以下示例仅首次需要执行 `keytool` 生成自己的证书。请用交互式提示输入密码，将证书保存在工程目录之外并安全备份。

```sh
keytool -genkeypair -keystore "$HOME/token-monitor.p12" -storetype PKCS12 \
  -alias mobile -keyalg RSA -keysize 3072 -validity 10000
TOOLS="$ANDROID_HOME/build-tools/35.0.0"
FLAVOR=standard
mkdir -p build
INPUT="app/build/outputs/apk/$FLAVOR/release/app-$FLAVOR-release-unsigned.apk"
"$TOOLS/zipalign" -P 16 -f 4 "$INPUT" "build/$FLAVOR-aligned.apk"
"$TOOLS/apksigner" sign --ks "$HOME/token-monitor.p12" --ks-key-alias mobile \
  --out "build/$FLAVOR.apk" "build/$FLAVOR-aligned.apk"
"$TOOLS/apksigner" verify --verbose --print-certs "build/$FLAVOR.apk"
"$TOOLS/zipalign" -c -P 16 4 "build/$FLAVOR.apk"
```

本地生成的签名与随交付提供的独立签名不同。若计划持续自行构建正式版，请从第一次安装起使用自己的签名。后续分发时保留原包名和证书，并递增 `versionCode`。切换为其他签名通常需要先卸载，卸载会删除本地数据。源码包不含签名私钥、正式凭据、用户数据和开发机 SDK 路径。
