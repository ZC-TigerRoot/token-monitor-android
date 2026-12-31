# Token Monitor Android

[Token Monitor](https://github.com/Javis603/token-monitor) 的独立安卓客户端，支持 Android 8.0（API 26）及以上。使用 Kotlin、Jetpack Compose、WorkManager 和 Android AppWidget 编写。手机可连接原有 Hub、直接查询服务商额度，也可同时启用两种数据源。无需修改电脑端或部署额外中转服务。

**[下载通用版 APK · 2.4.1](https://github.com/ZC-TigerRoot/token-monitor-android/releases/download/v2.4.1/TokenMonitor-2.4.1.apk)**　·　[小米实验版 APK · 2.4.1](https://github.com/ZC-TigerRoot/token-monitor-android/releases/download/v2.4.1/TokenMonitor-2.4.1-xiaomi-experimental.apk)　·　[版本说明和全部附件](https://github.com/ZC-TigerRoot/token-monitor-android/releases/tag/v2.4.1)　·　[SHA-256 校验文件](https://github.com/ZC-TigerRoot/token-monitor-android/releases/download/v2.4.1/SHA256SUMS.txt)　·　[签名证书摘要](https://github.com/ZC-TigerRoot/token-monitor-android/releases/download/v2.4.1/CERTIFICATE.txt)

**已安装 2.1.0 至 2.4.0 正式版的用户，可在「设置 → 关于 → 应用更新」检查并安装 2.4.1。** 使用 1.1.x 至 2.0.0 正式版时，请手动下载对应的安装包覆盖升级，无需卸载。

两款安装包选装其一。大多数用户可选通用版，包括小米、Redmi 和 POCO 用户。若已使用小米专属卡片，请继续安装小米实验版。两款均可在 **设置 → 桌面小组件** 添加安卓原生 2×2 和 4×2 卡片。尚未在澎湃 OS 真机验证。

1.0.0 和调试版与 2.4.1 正式版使用不同的包名。可保留旧版，在「Token Monitor Android」中重新连接账户和 Hub 并添加小组件。不同包名之间的数据不会自动迁移。

**2.4.1 的 GPT 重置预测改用与桌面版相同的 [Codex Resets](https://codex-resets.com/) 数据。** 一张卡片显示下次重置的排期或预测、上次重置时间和重置类型，不再展示原帖和历史动态。

**[安装、连接与澎湃 OS 桌面使用说明](USER_GUIDE.md)**　·　[接口与数据口径](docs/INTERFACES.md)　·　[构建与验证](docs/BUILD.md)

![横屏显示器使用 Claude 橙主题、二次元模式和离线演示数据](docs/images/appearance-board.png)

| 概览 | 用量趋势 | 额度 |
| --- | --- | --- |
| ![概览，离线示例](docs/images/overview.png) | ![趋势，离线示例](docs/images/history.png) | ![额度，离线示例](docs/images/quotas.png) |

上图为应用内置的示例，演示数据与真实连接隔离。

## 功能

当前源码的二次元模式使用[12 款社区头像](docs/images/appearance-portraits.png)。GPT、ChatGPT 和 Codex 共用白龙娘。角色署名和非商业使用条件见[第三方说明](licenses/NOTICE.txt)。

### 2.4.1 GPT 重置预测

在 **概览 → 额度概览** 或 **额度** 页点 **GPT 重置预测**，未连接账户时也可从欢迎页打开。摘要优先显示已公布的排期，没有排期时显示可用的预测时间或概率。查询不发送账户或用量，预测不改变个人额度倒计时。详见[使用说明](USER_GUIDE.md#gpt-重置预测)。

<img src="docs/images/reset-forecast.png" width="280" alt="GPT 重置预测摘要，离线演示数据。">

### 2.4.0 DeepSeek 参考估价

在 **概览 → 用量分布 → 工具** 中查看 Dsh 的 DeepSeek 参考价。第三方渠道优先匹配完整模型 ID 的自定义单价，参考金额不代表实付费用。详见[费用说明](USER_GUIDE.md#4-读懂额度与缓存)。

### 2.3.0 额度账户自定义排序

在 **额度 → 排序 → 自定义** 或 **设置 → 首页与账户** 中，长按账户行即可拖动。拖到列表边缘会自动滚动，松手保存，也可点箭头微调。额度列表、可用性和首页额度概览使用同一份顺序，切换预设排序不会清除手动排列。

<img src="docs/images/quota-order-drag.png" width="280" alt="长按拖动 Codex 账户到首位，使用离线示例数据。">

### 2.2.0 Vercel Token Pass 手机直查

在 **额度 → 手机直查 → 添加直查账户** 搜索 Vercel，填写团队的 AI Gateway API Key，即可查看月度余额、固定 5 小时额度和重置倒计时。无需安装桌面插件，普通网关余额不计入套餐。详见[添加步骤和读数说明](USER_GUIDE.md#添加-vercel-token-pass)。

<img src="docs/images/vercel-token-pass.png" width="280" alt="Vercel Token Pass 月度余额和 5 小时额度，使用模拟数据。">

### 2.1.1 直查账户管理

在 **额度 → 手机直查** 或 **设置 → 手机直查** 的账户卡片上，可直接更新 CodingPass Cookie、编辑其他服务的凭据，或确认删除本机账户。即使登录失效或没有缓存，也能删除。开启隐私模式时，请先点右上角盾牌退出。

升级后，建议先用原 Cookie 成功刷新一次。更换 Cookie 时，确认是同一账户就会保留每日记录、固定项和余额提醒。详见[更新凭据或删除直查账户](USER_GUIDE.md#更新凭据或删除直查账户)。

### 2.1.0 应用更新

连接账户或 Hub 后，应用默认每天检查一次 [GitHub 最新正式版](https://github.com/ZC-TigerRoot/token-monitor-android/releases/latest)，在非计费网络下自动下载匹配的通用版或小米实验版。概览会提示新版本，由你确认安装。也可关闭自动下载或改为手动检查。未连接时可在欢迎页点 **检查更新**。详见[更新步骤](USER_GUIDE.md#应用更新)和[更新面板截图](docs/images/app-update.png)。

### 2.0.0 监控、预算和报告

- **设置 → 提醒与预算**　按剩余比例或余额预警，确认恢复后再通知。可提前提醒订阅续费、套餐结束、积分和重置券到期。Hub 美元估算与各账户上报的实际消费可分设日预算和月预算。
- **电脑任务**　私有 Hub 支持运行、等待输入、上下文阈值和本轮结束提醒。手动开启 30 分钟、1 小时或 3 小时的后台监控后，可在通知栏停止。通知不含项目名和会话标题。
- **额度 → 可用性 / 排序**　对照多账户的短时与周额度，选择「自定义」后长按拖动账户，或按剩余、重置时间、异常排序。合并已确认的同一账户时仍可切换来源。桌面可自动展示更紧张的额度，手动固定优先。
- **额度预测**　按近 6 小时内的有效样本估算消耗速度和耗尽时间，提示能否撑到重置。只在有足够可比数据时显示。
- **设置 → 首页与账户**　隐藏和排列首页卡片，选择默认统计周期。概览右上方的盾牌可切换隐私模式。
- **趋势与月报**　完整日期可对比前一周期，按月查看同期变化。设置中的「导出与月报」可保存 CSV、JSON 和 PNG，选择展示费用、工具或模型排行并预览分享图。

首次使用请阅读[提醒设置、数据范围及限制](USER_GUIDE.md#8-监控预算和报告)。通知和额外的后台监控都默认关闭。

| 提醒与预算 | 额度预测 | 多账户可用性 |
| --- | --- | --- |
| ![分档预警和续费设置](docs/images/alerts.png) | ![额度下降速度和重置判断](docs/images/quota-forecast.png) | ![各账户的窗口、余量与状态](docs/images/quota-availability.png) |

另可查看[同一账户的补充窗口](docs/images/quota-combined.png)、[平板导出界面](docs/images/report-settings.png)和[可分享的月报示例](docs/images/monthly-share.png)。均使用合成数据。

### 1.3.0 新功能

- **主题色和模型头像**　在欢迎页点右上角的调色盘，或打开 **设置 → 外观**，可选 GPT 绿、Claude 橙、DeepSeek 蓝和 Grok 黄。明暗跟随系统。二次元模式可以独立开关，头像随应用提供。
- **每日额度图表**　在概览点账户右侧的图表，或在额度页点「每日记录」，查看近 7 天或 14 天的余额、剩余比例或服务商提供的消费。左右滑动可对照同一天的多个额度窗口。
- **跨来源账户识别**　私有 Hub 与手机直查可在本机比对账户、密钥或共享额度池。匹配后，两张卡片会标出对方的来源和名称，各自的历史、刷新和桌面固定项保持独立。
- **桌面小组件**　卡片可显示主题色和角色头像。缓存状态由时间标注，各窗口根据自己的读数显示低额度提醒。Android 8–11 的桌面组件进度条沿用默认色。

| 外观设置 | 每日额度图表 | 跨来源账户识别 |
| --- | --- | --- |
| ![选中 DeepSeek 蓝并开启二次元模式](docs/images/appearance-settings.png) | ![同一天的 5 小时和每周剩余额度](docs/images/quota-history.png) | ![两张示例卡片标注同一账户](docs/images/quota-matched.png) |

### Hub 明细与趋势报告

首次打开时可选择「先看离线演示」。实际可见的明细取决于设备上报内容和服务商支持情况。

- **明细** 支持搜索今日和本月会话，查看项目排行、工具与模型交叉统计、设备诊断和订阅账单日历。部分周期需要电脑端同步分页数据。
- **实时任务** 展示上下文占比和平均输出速度。点开后可查看输入、输出、缓存读写、推理用量和计费调用。4×2 组件可选显示最高上下文占比。
- **趋势** 增加设备筛选、工具和模型堆叠图、活跃时长、计费调用、月报、年度热力图和连续活跃记录。
- **额度** 在服务商有上报时显示重置券、分批积分、分项余额、请求次数、标准与实际费用、平均耗时等。订阅账本、价格与账户偏好都只从 Hub 读取。

| 年度热力图 | 模型用量 | 订阅日历 |
| --- | --- | --- |
| ![离线示例的年度统计](docs/images/hub-annual.png) | ![离线示例的 Token 构成与各模型速度](docs/images/hub-usage.png) | ![离线示例的套餐与充值日历](docs/images/hub-ledger.png) |

另可查看[手机会话列表](docs/images/hub-sessions.png)和[开启上下文显示的宽卡片](docs/images/hub-widget-context.png)。

### 基础功能

- 读取 Hub 的今日、本月、累计 Token 和估算费用。按工具、模型或设备查看明细。
- 每日趋势支持 7 天或 30 天分页、Token 与费用切换和单日详情。保留可用的历史记录及缺价标记。
- 展示 Hub 已同步的多账户额度和余额。当前源码支持 22 种直查配置，包括 ChatGPT / Codex 设备码 OAuth、CodingPass 套餐与按量钱包、[Vercel Token Pass 团队额度](USER_GUIDE.md#添加-vercel-token-pass)、Claude、DeepSeek、OpenRouter、GLM Team 等。
- 私有 Hub 支持实时推送，分别标示运行中、等待输入和最近活跃的会话。会话标题只留在内存中，公开统计不显示任务。
- 概览右上角可进入横屏显示器模式，保持屏幕常亮，切换统计周期和额度。平板按可用宽度显示侧边导航、双栏和账户网格。
- 为具有稳定标识的账户保留近 14 天每天最后一次有效额度记录。记录与服务商报告的实际消费分开显示。
- 2×2 同时显示额度、今日和累计 Token。4×2 还可查看估算费用。支持浅色与深色模式、单独选择各组件的账户及窗口。
- 支持离线缓存、手动刷新，分别设置 Hub 和直查的前台刷新间隔，另可设置后台刷新。连接、缓存及小组件摘要由 Android Keystore 管理的密钥在本机加密。

![平板双栏概览](docs/images/tablet.png)

## 桌面小组件

通过应用设置或启动器的小组件列表添加。点击卡片上的服务名称，为这张卡片单独选择账户和额度窗口。下图使用示例数据。2×2 卡片按桌面分配区域的短边居中显示为圆角正方形，4×2 卡片铺满可用区域。

<img src="docs/images/widget-2x2.png" width="160" alt="2×2 额度与用量"> <img src="docs/images/widget-4x2.png" width="344" alt="4×2 今日用量、估算费用和额度">

**4×2 展开视图**　桌面分配的区域达到 420 × 190 dp 时，卡片自动补充本月和累计 Token、对应的估算费用，以及同一账户的另一个有效额度窗口。缺少的项目自动隐藏。

<img src="docs/images/widget-4x2-tablet.png" width="600" alt="平板上的 4×2 用量总览，同时显示今日、本月、累计用量以及 5 小时和每周额度">

[Grok 黄和二次元头像](docs/images/appearance-widget-night.png)　·　[深色模式示例](docs/images/widget-4x2-tablet-night.png)　·　[平板上的小组件设置与预览](docs/images/tablet-widgets.png)

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `app/src/main/java/io/github/tokenmonitor/mobile/network` | Hub 读取、服务商请求与字段解析 |
| `app/src/main/java/io/github/tokenmonitor/mobile/data` | 原子文件、Keystore、数据源和并发控制 |
| `app/src/main/java/io/github/tokenmonitor/mobile/model` | 用量、额度、每日记录、显示与离线示例 |
| `app/src/main/java/io/github/tokenmonitor/mobile/ui` | 中文界面、连接编辑、趋势和组件管理 |
| `app/src/main/java/io/github/tokenmonitor/mobile/updates` | GitHub 正式版检查、下载、安装包校验与后台任务 |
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

CodingPass 查询与图标适配自 ZC-TigerRoot 的 CodingPass 0.1.0 插件。Vercel Token Pass 的查询规则与图标适配自同名 1.0.0 插件。设备码流程参考 [Codex 登录实现](https://github.com/openai/codex/blob/main/codex-rs/login/src/device_code_auth.rs)，服务端可用性取决于账号和工作区设置。

二次元头像来自 [ZipZipPipe 的第一组立绘](https://www.bilibili.com/opus/1233069202138464289)和[第二组立绘](https://www.bilibili.com/opus/1236803362705375305)，以及甶丶的 [MiMo](https://github.com/lmy414/ai-girl-stickers/issues/35) 和[阶跃星辰](https://github.com/lmy414/ai-girl-stickers/issues/19)。DeepSeek 鲸鱼娘原型由上善无形创作，ZipZipPipe 设计女仆版，遵循 [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh-hans)。这些插画及截图中的对应部分不适用代码的 MIT 许可。

项目代码保留 MIT 许可，详见 [LICENSE](LICENSE)、[上游版权声明](licenses/TokenMonitor-MIT.txt)、[CodingPass 许可](licenses/CodingPass-MIT.txt)、[Manrope 字体许可](licenses/Manrope-OFL.txt) 和 [第三方说明](licenses/NOTICE.txt)。
