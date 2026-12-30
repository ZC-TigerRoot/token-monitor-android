# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

Token Monitor 的独立安卓客户端，对上游 [Javis603/token-monitor](https://github.com/Javis603/token-monitor) 的 Hub 只读。单模块 `:app`，Kotlin + Compose + WorkManager + AppWidget，不使用 DI 框架、数据库或 Navigation 库。

动手前按需查阅：`docs/INTERFACES.md`（每个接口的路径、统计口径、隐私边界，改网络或统计逻辑前必读）、`docs/BUILD.md`（变体、联调、签名、发布）、`USER_GUIDE.md`（面向用户的行为说明）。

## 命令

需要 JDK 17（`jvmToolchain(17)`，未配置自动下载）和 Android SDK 36，用 `ANDROID_HOME` 或 `local.properties` 指定 SDK。Windows 的 cmd / PowerShell 中改用 `gradlew.bat`。

```sh
./gradlew assembleStandardDebug
./gradlew testStandardDebugUnitTest                              # JUnit + Robolectric，无需设备
./gradlew testStandardDebugUnitTest --tests '*.ProviderTest'     # 单个类
./gradlew testStandardDebugUnitTest --tests '*.RepositoryTest.failedStorageRemainsLockedUntilRetryOrExplicitReset'
./gradlew testStandardDebugUnitTest testXiaomiDebugUnitTest      # 改动小组件、清单或更新逻辑时两个变体都要跑
./gradlew lintStandardRelease lintXiaomiRelease
```

- 任务名必须带变体：`standard`（通用版）或 `xiaomi`（额外注册两张小米卡片）。
- 界面测试把截图写入 `app/build/reports/screens/`，改 UI 后可直接查看。
- `HubIntegrationTest` 默认跳过。它需要 Node 24 和上游固定提交 `3b2f86c` 的检出，占用回环端口 17329、17330：`TZ=UTC VERIFY_ANDROID=1 node tools/fixture-hub.cjs ../token-monitor`。
- `connectedStandardDebugAndroidTest` 需要设备，不要在装有同包名应用且数据有用的设备上运行。

## 架构

### 数据流

`Repository`（`data/`）是唯一的状态所有者，由 `MonitorApplication` 懒加载，界面、`RefreshWorker` 和 `TaskWatchService` 共用。

```
Source ─ Gateway ─┬─ Hub（/api/stats、SSE、/api/history）
                  └─ Direct（各服务商 → Quota）
        → Snapshot → Connection（附 records / samples）
        → Repository.commit → Storage.write（加密）
        → expose：forDisplay() → privateView() → StateFlow<State>（界面）+ Widgets.publish（桌面）
```

- `Saved` 是持久化根对象，含全部连接、缓存和偏好。Hub 连接（私有或公开统计）最多一个，直查连接可有多个。
- 界面没有总的 ViewModel。`MonitorApp` 收集 `repo.ui`，用枚举状态（`Page`、`Feature`、`DetailTab`）切换页面，并负责前台轮询和 SSE 的启停。`EditorSession` 是唯一的 ViewModel，只保存编辑草稿和 OAuth 登录过程。
- 会话分页、项目、订阅账本等 Hub 明细按需读取：composable 用 `remote(...)` 调 `repo.inspect(id) { ... }`，在 `HubReader` 上执行，结果只存在于界面状态。
- 小组件和通知通过 Intent action → `Launch` → `MonitorApp` 的 `LaunchedEffect(route)` 跳转。

### 不能破坏的规则

**并发**
- 不要在持有 `Repository.lock` 时做网络 I/O。先在锁内取快照，在锁外请求，再回锁内用 `replace(expected, …)` 写入。
- `replace` 和 `inspect` 用 `===` 比较连接或来源对象，以丢弃已删除、已编辑连接的迟到响应。不要改成 `==`，也不要无故 `copy` 正在使用的连接。
- 始终重新抛出 `CancellationException`。`optional { }` 已处理这一点。
- `ChatGptOAuth` 换取或刷新令牌的 POST 不可重放。轮换后的令牌要先落盘再查用量（`refreshOne` 中的 `renew`）。

**凭据与隐私**
- 密钥只存在于加密存储和 `Repository.data`。界面拿到的 `Source` 已经过 `redacted()`，因此编辑时密钥留空表示沿用原值（见 `connect`）。
- 给 `Source`、`Account`、`Window`、`HubUsage` 等增加敏感字段时，同步处理 `Source.redacted()`、`forDisplay()`（`AccountMatches.kt`）和 `privateView()`（`Privacy.kt`）。
- 导出使用 `ReportRow` 白名单，不要序列化 `Saved`。桌面只读 `WidgetData`，不放账户名、主机或会话信息。
- 会话标题、任务和 `PrivateStats` 只留在内存，保持 `@Transient`。
- 展示给用户的错误只能来自 `Problem` 的固定文案或 `explain()`，不要带上 URL、响应正文或原始异常。
- `HttpTransport` 不跟随重定向，并限制响应大小。更新器 `GitHubReleases` 使用独立客户端，不得携带账户信息。

**已安装用户的数据**
- `SealedFile` 的 JSON 配置只有 `ignoreUnknownKeys` 和 `encodeDefaults`。新增的持久化字段必须有默认值。重命名或删除枚举常量（`Service`、`Panel`、`QuotaOrder`、`ThemeColor`、`Metric` 等）会让旧数据无法读取，应用会进入锁定状态并提示清除数据。
- 任何以账户 ID 为键的设置（固定项、余额规则、自定义排序、提醒记录），都要在 `Repository.withoutPins` 中随连接清理。账户 ID 形如 `<sourceId>` 或 `<sourceId>/<provider>/<key>`。
- 改变 Hub 历史缓存的含义时递增 `HISTORY_FORMAT`，否则版本号相同的旧缓存会继续使用。

**统计口径**
- 总量以 Hub 的聚合值为准，不要把设备数值再相加。今日使用实时值替换历史中的同一天，不累加。
- `records`（每日最后一次读数，14 天）和 `samples`（5 分钟桶，6 小时，用于预测）都是观测值，不能据此推算消费。
- 只有 `MatchKind.ACCOUNT` 可以合并账户，同一密钥或同一额度池不算同一账户。

**小组件与进程**
- 小米卡片运行在 `:widgetProvider` 进程，只能读取加密的 `widget` 摘要并重绘。不要在 `BaseWidget` 路径中访问 `repository`、`updates`、网络或 WorkManager。
- 不要重命名 `UsageWidget`、`QuotaWidget`，也不要改 release 的 `.standalone` 包名后缀和签名，否则用户的卡片或升级路径会失效。

## 连带修改

**新增直查服务**（完整样例：提交 `5980a0e`）。编译器只会提示 `Gateway.kt` 的 `Direct.query` 和 `Connections.kt` 的 `guide()`，以下遗漏不会报错：
- `Connections.kt`：`credentialLabel()`、`destination()`，以及专用输入框
- `Transport.kt`：`Source.normalized()` 会清空未列入的 `accountId`、`projectId`；影响请求目标的新字段要加入 `sameDestination()`
- `Names.kt`：缺失时隐私模式和通知显示为「其他服务」
- `Kit.kt`：`logoId()`、`brandColor()` 和 `res/drawable/tool_*.xml`
- `AccountKeys.kt`：`comparisonKeys()`，用于和 Hub 账户比对，编码须与上游 `hashKey.js` 一致
- `Hub.kt`：Hub 侧以插件上报时，在 `parseProvider` 中映射 `plugin:…` 标识
- `Repository.connect` 的 `sameAccount`：决定编辑后是否保留历史和固定项
- 测试用 `ProviderTest.kt` 的 `Fixtures` 模拟传输层；文档更新 `INTERFACES.md`、`USER_GUIDE.md` 和 README 中的服务数量

**新增偏好**：在 `MonitorOptions` 或 `Saved` 加带默认值的字段，经 `repo.updateOptions` 写入（在此校验），需要时在 `privateView()` 中遮蔽。演示模式使用 `demoOptions`，不写入存储。

**小组件**：布局和 `Widgets.content` 需同时适配 2×2、4×2 和展开版。`miuiWidgetVersion` 在 xiaomi 清单和 `WidgetTest` 中各有一处，须同时修改。

**发布**：递增 `versionCode` 和三段式 `versionName`，标签为 `vX.Y.Z`，同步 README 与 `USER_GUIDE.md` 的版本和下载链接。附件名固定为 `TokenMonitor-X.Y.Z.apk`、`TokenMonitor-X.Y.Z-xiaomi-experimental.apk` 和 `SHA256SUMS.txt`，更新器按这些名称精确匹配。`licenses/` 与 `app/src/main/assets/licenses/` 内容须保持一致。

## 约定

- 界面文案直接在 Kotlin 中写简体中文，`strings.xml` 只服务于清单、小组件和预览。界面测试大多按可见文案查找节点，改文案时要一并搜索测试。
- 代码注释和提交信息用英文，文档用简体中文。
- 界面测试通常用 `InMemory`（`ScreenTest.kt`）和假的 `Fetcher` 构造 `Repository`，不访问网络。
