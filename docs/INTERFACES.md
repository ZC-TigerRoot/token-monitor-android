# 接口与统计口径

参考上游 [Token Monitor 0.114.0](https://github.com/Javis603/token-monitor/tree/3b2f86ce0143827fde93683bbb5ed8d81727efe7)。Hub 只使用 GET。ChatGPT 授权、续期和 CodingPass 控制台的只读查询使用 POST。应用不会向 Hub 上传手机数据、注册设备或修改额度。上游接口和字段可能随版本和服务商政策变化。

## GitHub 应用更新

更新使用独立的 HTTPS 客户端，向本仓库的 [`releases/latest`](https://github.com/ZC-TigerRoot/token-monitor-android/releases/latest) 发出 GET 请求。只接受当前仓库 `releases/tag/v主.次.补丁` 形式的跳转。比较三个数字后，仅在发现更新时读取该标签的 `SHA256SUMS.txt`，从中精确匹配当前变体的文件名。请求不携带 Hub 地址、账户、密钥、用量或 GitHub 令牌。GitHub 可见正常的网络请求信息，包括 IP 地址和含版本号的 User-Agent。

APK 从相同标签下载，文件跳转仅接受指定的 GitHub HTTPS 附件域名。校验清单上限 64 KiB，APK 上限 100 MiB。下载到应用私有缓存后，检查文件摘要、包名、版本名、递增的构建号、小米组件标记和本机签名。只有通过校验的 APK 才会进入可分享目录。点安装时再次校验，向系统安装器发放单个文件的临时只读权限。

正式版的前台检查与 WorkManager 共用检查记录，自动检查成功后 24 小时内复用结果。失败后自动重试至少间隔 1 小时，手动检查不受此限制。更新偏好和公开版本信息与账户数据分开保存。小米组件进程不启动更新检查。

## GPT 重置预测（WhenReset）

从欢迎页、概览或额度页打开雷达、手动刷新时，独立的 [WhenReset.kt](../app/src/main/java/io/github/tokenmonitor/mobile/network/WhenReset.kt) 仅请求 [公开 JSON](https://whenreset.uk/api/radar.json)（HTTPS GET，不跟随重定向，上限 2 MiB）。不传递 Hub、账户、令牌或用量；站点能看到 IP 和应用版本等常规请求信息。响应只在打开的面板中使用，不加入连接缓存、后台任务或提醒。离线演示不发请求。另行点按链接才打开固定原站或指定账号的 HTTPS 原帖。

- 接受 `version=1`、`account.username=thsottiaux` 和至多 1000 条事件。按 `publishedAt` 逆序排列，按 `id` 去重，略去 `dismissed`。同步时效取 `sync.lastSuccessAt` 而非手机请求时间；状态异常、时间缺失、超过 1 小时或超前超过 1 分钟时提示延迟。
- [预测逻辑](../app/src/main/java/io/github/tokenmonitor/mobile/model/ResetRadar.kt) 参考 [WhenReset 1.0.3](https://github.com/zack6116/obsidian-whenreset/blob/f9d0121417e756c4c47e93bef2c49cc86631d0c0/src/model.ts)。先取尚未确认且 `resetAt` 在未来的最近一项 `scheduled`。其次在最近一次确认之后、7 天内的候选原文里匹配星期提示，按美国太平洋时间和夏令时匹配同星期几的历史重置时刻，保留最多两项未来时刻及当日窗口截止时间。
- 无上述依据时，只用已发布的 `completed` 重置和发卡记录，按 `occurrenceId`（缺失时用 `id`）保留最新一次。至少 5 个正间隔才估算。将长于当前等待时长的间隔升序排列，按从零起算的 `floor((n-1) × p)` 取第 25、50、75 分位，加到最近一次确认时间并去重。无可用间隔时不生成时间。一般积极信号、预告和待核实消息均不算确认；时间走过也不生成确认事件。

## Hub

[Node 与电脑内置 Hub](https://github.com/Javis603/token-monitor/blob/3b2f86ce0143827fde93683bbb5ed8d81727efe7/src/hub/server.js) 以及 [Cloudflare Worker](https://github.com/Javis603/token-monitor/blob/3b2f86ce0143827fde93683bbb5ed8d81727efe7/worker/src/index.js) 使用同一套客户端代码。私有连接发送 `Authorization: Bearer <Hub Secret>`。公开模式只发无认证的公开统计请求，不能用它补全私有明细。

| 路径 | 客户端用途 |
| --- | --- |
| `/api/stats` | `periods.today`、`periods.month`、`periods.allTime` 的总数和明细，设备、`limits.providers`、`historyPreview` 及版本信息 |
| `/api/stats/stream` | 私有 Hub 在应用前台或用户主动开启的限时监控期间使用 SSE，读取 `snapshot` 和 `stats` 完整帧。不申请增量补丁，忽略心跳注释 |
| `/api/history` | `daily` 逐日数据。在 `summary.activeDaysComplete` 为真时补入 `dailyTotals` 的历史日期。同一天的详细记录优先 |
| `/api/public/stats` | 仅限开启公开统计的 Worker。使用服务端实际公开的用量预览和额度字段，不请求私有历史 |
| `/api/devices?sessions=0` | 选择设备后按需读取逐设备历史。旧版忽略参数时仍跳过会话字段 |
| `/api/fixed-ranges` | 按设备和版本请求昨日、本周、近 7 天、近 30 天的统计与会话、项目分页。逐日明细在索引和页面请求中附加 `daily=1` |
| `/api/all-time-projects` | 进入累计项目排行时读取设备因上报大小限制而省略的汇总。核对索引、分页与整批 SHA-256 摘要后合并 |
| `/api/health`、`/api/sync/content` | 设备页读取运行环境、构建、服务器时间和同步能力。健康检查不附密钥 |
| `/api/subscriptions` | 打开订阅页时读取套餐历史和充值。主动启用续费通知后，Hub 刷新时另按日历日期、订阅版本和上次检查时间按需查询 |
| `/api/sync/settings/{kind}` | 按版本获取 `modelAliases`、`customPricing`、`limitAccountPresentation`。可在设备页手动重新读取 |

- 设备统计以服务器聚合结果为准。应用不会将设备数值再次相加。历史和实时用量重叠的当天使用实时数据，可保留历史活动时长。缺少的日期显示为无记录。
- 当 `historyRevision` 非空、与上次完整成功读取时一致、且缓存不超过 24 小时时，复用历史并更新今天的数据。历史请求单独失败时保留已有记录并合入预览，界面提示历史不完整。
- 今日优先使用设备有效的时间窗口。无法确定一致日期时按手机本地日期回退。跨日且未更新的旧值不当作新一天的用量。费用使用美元估算，存在未定价 Token 时标出部分金额。
- `limits.providers` 按上游的窗口、积分、余额、消费、状态和重置时间展示。只要上游同步了兼容字段，手机就能显示没有直查适配器的服务。匿名账户或重复且无法区分的账户跳过长期关联。
- Hub 提供当前的额度快照。手机按账户保存最近 14 个自然日中各日最后一次有效记录。缺失的记录不插值，不把账户充值、重置或窗口变化推算成消费。

### 额度图表与跨来源识别

- 图表以最后一次成功读取的手机本地日期为截止日。按窗口、指标和币种拆分序列，百分比固定在 0–100%，余额按实际范围绘制，消费柱从零线起算。缺失日断线，不限量单独标示。周、月和累计消费均为各日读取的快照。
- 仅把私有 Hub 有稳定标识的账户与同服务的直查连接进行本机比对。按上游 [hashKey.js](https://github.com/Javis603/token-monitor/blob/3b2f86ce0143827fde93683bbb5ed8d81727efe7/src/shared/hashKey.js) 的编码规则匹配 `accountKey`。Ollama、OpenCode 和 Cline 还可使用上游提供的 `accountKeyAliases`。重复标识或一次命中多个 Hub 账户时不确认关联。
- [Codex](https://github.com/Javis603/token-monitor/blob/3b2f86ce0143827fde93683bbb5ed8d81727efe7/src/shared/providers/codex/auth.js) 同时核对规范化的邮箱和工作区。仅有工作区、邮箱前缀、显示名、套餐或相同读数时不判断为同一账户。GLM Team 按组织与项目识别共享额度池。部分服务仅能核对同一密钥，第三方站点还要匹配适配器和地址。CodingPass 0.1.0 的额度结果缺少可供比对的用户标识。
- 比对不增加请求。服务端返回的账户身份只以摘要参与关联，直查密钥的比对摘要在内存中生成。界面展示的关联不写入账户绑定、不合并读数，也不影响组件固定和历史保留。详见 [AccountKeys.kt](../app/src/main/java/io/github/tokenmonitor/mobile/network/AccountKeys.kt) 和 [AccountMatches.kt](../app/src/main/java/io/github/tokenmonitor/mobile/data/AccountMatches.kt)。

### 明细与统计范围

- 会话与项目从私有统计和分页获取。只把会话摘要、项目、分时记录和订阅账本留在内存。观察状态过期后会话仍可出现在今日或本月记录中。会话页不加载对话正文、问题内容或逐条工具调用。
- 活跃时长沿用 Hub 的记录，跨设备同时活动会重叠。计费调用按上游的用量事件计数。历史可用时优先用月度汇总，缺月时按现有日期补充。完整历史标记缺失时不宣称获得终身活跃天数。今日仍使用实时用量，只从当日历史补入时长与调用数。
- 已知输入为总量扣除输出、缓存读写及未分类 Token 的剩余值。会话直接使用其输入计数。推理数包含在输出内。缓存命中率以缓存读取除以普通输入加缓存读写，只对已知部分计算。输出速度与消耗速度用有计时的输出或总 Token 数除以对应的请求耗时。不能用全天用量或应用打开时长替代。
- 额度详情支持重置券、分批积分、赠送与现金余额、请求数、来源设备，以及服务商提供的用量摘要。部分直查响应也可携带这些字段，不会额外发送请求。重置券只展示，无法在手机端核销。
- 月度和年度续费以套餐开始日为锚点，短月取月底。指定续费日替换最近一期，随后以该日为新锚点。按币种分组统计，订阅计划、充值记录、模型估算与服务商实际扣费各自独立。
- 私有 Hub 的模型别名仅影响分组，价格页展示电脑端共享的单价，不对已有费用重复计价。账户别名和排序不改变绑定标识。共享偏好在统计缓存中加密保存。公开模式不访问附加接口。
- DeepSeek 模型的 `modelCosts` 可能缺少对应键，且不一定有 `modelUnpricedTokens`。仅在缺少金额、没有部分计价迹象、用量各分项能完整还原总数时单列参考价。保留明确的 0 和已知金额，跳过免费标记。优先按未经别名处理的完整 ID 匹配 `customPricing`（不区分大小写，保留渠道前缀）；自定义费率冲突或缺少所需分项时不拼用公开价。
- 无自定义匹配时，[DeepSeekPricing.kt](../app/src/main/java/io/github/tokenmonitor/mobile/model/DeepSeekPricing.kt) 按 [DeepSeek 公开价](https://api-docs.deepseek.com/quick_start/pricing/)折算 Flash 和 V4 Pro 的美元参考范围。缓存读取按命中、普通输入与缓存写入按未命中计算，推理不重复计费。不从模型名推断实际服务商，不向服务商发送请求。只在展示时计算，既不写回 Hub 或统计缓存，也不改变趋势曲线、预算、组件或导出的 Hub 金额。
- 工具行通过 `clientModels` 按原始模型 ID 关联。某个工具使用了该模型的全部 Token 时，可以直接沿用该模型的参考价；多个工具共用一个模型时，只对能由单个工具完整拆分的部分计价。工具行已有金额时不覆盖；交叉统计缺失时不凭工具名称推断模型或单价。参考金额只按模型汇总一次。
- 4×2 小组件可选显示上次同步时运行和等待任务中的最高上下文占比。仅传递数字，默认关闭。标题、设备名、项目名和会话标识不进入组件摘要。

### 任务与刷新

- 使用私有统计的 `periods.today.sessions` 与设备的同名字段。重复会话优先用设备行以保留主机名。忽略过期设备、已归档及已删除会话。仅使用已获准上报的标题、项目标签、工具、模型及 Token 数等摘要，标题不会持久化，也不发往桌面组件。
- 对照[桌面会话状态规则](https://github.com/Javis603/token-monitor/blob/3b2f86ce0143827fde93683bbb5ed8d81727efe7/src/shared/sessionLive.js)，在 `liveActivity` 与 `sessionActivity` 中优先取有效且最新的观测，30 秒后失效。没有有效观测时，只在最近 10 分钟内采用明确的未结束标志或等待输入标志。仅有近期使用记录时显示“最近活跃”，不计入运行中。同步失败后隐藏任务。服务器省略会话或标题时，手机无法补全。
- 私有 Hub 默认使用推送。连接断开或不兼容时退回 5 秒查询，稍后再尝试推送。可选关闭或 5、10、15、30、60、120、300 秒查询。公开模式不打开推送，默认 15 秒。直查支持关闭或 30、60、120、300、600、900 秒，默认 300 秒。不同来源的请求可同时处理，同一来源不会重叠刷新。
- 快速更新只合并实时统计，保留上次完整历史的版本号。持续推送时每 5 分钟另检查历史和设备新鲜度。普通模式离开前台关闭推送并停止高频请求。后台沿用 [WorkManager 定期任务](https://developer.android.com/reference/androidx/work/PeriodicWorkRequest)，最短 15 分钟，可能被系统延后。

### 2.0.0 本机监控

- 通知默认关闭。按额度、预算、到期、任务分通道，锁屏不展示事件内容。用户启用时按系统版本申请[通知运行时权限](https://developer.android.com/develop/ui/compose/notifications/notification-permission)。只有用户在应用内主动开始限时监控才会启动非导出的 `dataSync` 前台服务。该服务与界面互斥持有推送连接，断开时沿用 Hub 定时回退，不加速手机直查。可通过通知、应用页面、关闭任务提醒或移除 Hub 停止。考虑[系统前台服务时限](https://developer.android.com/develop/background-work/services/fgs/timeout)，超时退出，不自动重启。
- 额度只使用有稳定标识且没有过期的成功读数。同一账户、窗口和阈值跨刷新去重。预算按来源、周期、币种和限额分开判断。先保存加密提醒状态再发送系统通知。任务状态机只用内存，以设备、客户端和会话标识区分，跳过「最近活跃」。本轮结束需要此前的活动以及明确的 `turnEnded=true`。
- 私有 Hub 的订阅提醒只在开启后按需读取。日期和版本未变时最多每 6 小时重新检查一次，失败后等后续刷新重试。只持久化去重标记，服务、账户和计划明细仍只保留在内存中。只读余额和额度接口不增加请求。
- 同一账户合并只采用确定的账户身份。优先健康且较新的来源，并补入其他来源独有的有效窗口。卡片、可用性、告警与自动选择均沿用窗口的原始来源。匹配同一密钥、共享池或不确定的结果不会触发账户合并。
- 短时记录独立于 14 天日记录，每个窗口在 5 分钟时间桶内保留最后一次观测，跨度最多 6 小时。预测使用同一窗口内的净减少量除以观测时长。至少需要 3 个观测点和 10 分钟跨度，超过 65 分钟的断档、剩余量上升、重置、套餐、上限或单位变化后重新积累样本。只展示 30 天内可推算的耗尽时间。预测不会写入账单。

### 隐私与报告

- 隐私视图在进入 Compose、桌面组件和报告前移除金额、账户标签和私人明细。消息不写会话标题或设备名称。退出隐私模式不会改变真实账户的数据与预算。
- CSV 与 JSON 使用独立的字段清单，不直接序列化含连接配置的存储对象。日期为 `YYYY-MM-DD`，月份为 `YYYY-MM`，`observedAt` 和 `resetsAt` 使用 Unix 毫秒。账户序号只在本次导出内有意义。CSV 用 UTF-8 BOM、双引号和 CRLF。JSON 为行对象数组。缺值不补零。服务商消费沿用原币种和原统计周期。
- 月报使用当月实时汇总，历史月份优先取月度汇总，缺失时才合并可用日期。图片不含账户和会话数据。保存使用系统文件选择器。分享使用[只读内容 URI](https://developer.android.com/training/secure-file-sharing/share-file)，只开放应用缓存中的月报子目录，下一次生成分享图片时清理超过一天的临时文件。

## 手机直查

以下 22 种配置均需使用自己的授权凭据，默认请求头为 `Authorization: Bearer <credential>`。内置服务使用固定主机，New API、Sub2API 和自定义余额由用户指定站点。额度接口可能要求特定套餐、区域或权限。

| 配置 | 请求地址或路径 | 读取要点 |
| --- | --- | --- |
| Codex | `https://chatgpt.com/backend-api/wham/usage` | ChatGPT 设备码 OAuth 或手动访问令牌。可选 `ChatGPT-Account-Id`，读取主窗口、周窗口和积分等 |
| CodingPass | `https://codingpass.ai/api/auth/state`、`/api/app/usage`、`/api/app/wallet` | 仅使用本站控制台 Cookie，读取套餐、额度窗口、按量钱包和本月按量消费 |
| Vercel Token Pass | `https://ai-gateway.vercel.sh/v1/credits` | 团队 AI Gateway API Key，仅查询 Token Pass 月度余额和固定 5 小时额度 |
| Claude | `https://api.anthropic.com/api/oauth/usage?cedar_ember=1` | OAuth 访问令牌，附带 `anthropic-beta: oauth-2025-04-20` |
| DeepSeek | `https://api.deepseek.com/user/balance` | 各币种的 `total_balance` |
| OpenRouter | `https://openrouter.ai/api/v1/key` 和 `/api/v1/credits` | 密钥消费与限额、账户积分。权限不足时可单独展示能读取的部分 |
| Kimi Code | `https://api.kimi.com/coding/v1/usages` | 编程套餐及各限制窗口 |
| GLM / Z.ai | `open.bigmodel.cn` 或 `api.z.ai` 的 `/api/monitor/usage/quota/limit` 和 `/api/biz/account/query-customer-account-report` | 选择国内或国际站。套餐及账户余额可独立返回 |
| GLM Team | `https://open.bigmodel.cn/api/monitor/usage/quota/limit?type=2` | 国内团队密钥，同时发送 `bigmodel-organization` 和 `bigmodel-project`。同一组织与项目更换密钥保留记录 |
| MiniMax Token Plan | `api.minimaxi.com` 或 `api.minimax.io` 的 `/v1/token_plan/remains` | 个别状态码或缺少窗口时尝试同站 `/v1/api/openplatform/coding_plan/remains` |
| MiniMax API | 同上两站的 `/account/query_balance` | 读取按量付费账户余额 |
| GitHub Copilot | `https://api.github.com/copilot_internal/user` | `Authorization: token <credential>`，另带编辑器与 API 版本头 |
| Ollama | `https://ollama.com/api/balance` | 套餐和已购积分 |
| OpenCode Go | `https://opencode.ai/zen/go/v1/usage` | 短时、每周、每月限制 |
| Cline | `https://api.cline.bot/api/v1/users` 下的 `/me/plan/usage-limits`、`/me`、`/{id}/balance`、`/{id}/usages/daily` | 按可用数据组合订阅、积分和当月消费。日消费排除免费模型的标价 |
| Factory Droid | `api.factory.ai` 的 `/api/app/auth/me`、`/api/billing/limits` 或 `/api/organization/subscription/usage` | 兼容上游的 `app.factory.ai` 账户路径及旧订阅格式 |
| Devin | `https://app.devin.ai/api/{组织路径}/billing/quota/usage` | 使用组织 ID 和 `x-cog-org-id`，或 `org/{短名称}` 路径。仅在返回 404 或 405 时尝试同一组织的旧路径。读取日、周和额外余额 |
| Hermes Agent | `https://portal.nousresearch.com/api/oauth/account` | Nous Portal 访问令牌，套餐与积分 |
| New API 令牌 | 站点 `/api/usage/token/` | 模型调用密钥。按站点的额度换算规则显示 |
| New API 账户 | 站点 `/api/user/self` 和可选 `/api/data/self` | 账户访问令牌和可选 `New-Api-User`。按可用时间桶读取今日、近七天和本月消费 |
| Sub2API | 站点 `/api/v1/auth/me`，可选 `/api/v1/usage/stats` 和 `/api/v1/usage/dashboard/stats` | 账户访问令牌。余额和可用的消费统计 |
| 自定义余额 | 用户输入完整 GET 地址 | 认证头可选 Bearer 或 `X-API-Key`。按路径解析剩余、已用与总量后除以换算除数 |

两种 New API 均尝试不带密钥的 `/api/status` 获取单位和站点配置。自定义字段只读取指定的数字或数字字符串，支持数组下标，例如 `balance_infos.0.total_balance`。不会执行表达式、脚本或远程跳转。接口没有有效读数时显示失败信息，保留可用的旧值。

具体路径和请求头见 [Gateway.kt](../app/src/main/java/io/github/tokenmonitor/mobile/network/Gateway.kt)。订阅、按量计费和多请求服务分别见 [Plans.kt](../app/src/main/java/io/github/tokenmonitor/mobile/network/Plans.kt)、[Wallets.kt](../app/src/main/java/io/github/tokenmonitor/mobile/network/Wallets.kt) 和 [Subscriptions.kt](../app/src/main/java/io/github/tokenmonitor/mobile/network/Subscriptions.kt)。

### ChatGPT / Codex

设备码流程参考 [Codex 开源实现](https://github.com/openai/codex/blob/main/codex-rs/login/src/device_code_auth.rs)及[授权刷新逻辑](https://github.com/openai/codex/blob/main/codex-rs/login/src/auth/manager.rs)。它使用 Codex 公共 OAuth 客户端与非公开的订阅用量接口，属于独立兼容实现。授权范围可能比只读额度更广，不会用该授权调用模型。具体支持情况取决于 OpenAI、账户及工作区策略。

设备码申请和轮询仅使用 `https://auth.openai.com/api/accounts/deviceauth/` 下的 `usercode` 与 `token`。系统浏览器打开固定的 `https://auth.openai.com/codex/device`。轮询遵守服务端间隔且最多持续 15 分钟，只有轮询端点的 403 和 404 表示继续等待。经用户确认后用授权码和 PKCE 验证值向 `https://auth.openai.com/oauth/token` 交换令牌，验证用量成功才保存。令牌响应中的工作区和过期时间仅作请求路由和续期提示。

登录界面不可见时暂停发起新请求，已发出的请求继续执行，设备码有效期照常计算。仅授权轮询和首次额度验证遇到 DNS 解析失败时自动重试最多 3 次，分别等待 2、4、8 秒，轮询等待时间不短于服务端指定的间隔。额度验证仍无法解析域名时，可在提示出现后 2 分钟内手动重试同一次登录的额度查询。未验证的凭据只保留在当前登录协程中。申请设备码、交换授权码和令牌续期均不会自动重发。

OAuth 连接在即将过期时续期，或收到用量接口 401 后尝试一次续期和重查。若服务端轮换刷新令牌，先原子保存新凭据再查询用量。重新授权时同时核对用户和工作区标识，以免把不同成员的额度记录合并。手动令牌不自动续期。设备码不写入存储或界面状态包，访问令牌和刷新令牌不会发布到界面或组件。

### CodingPass

适配自本机安装的 ZC-TigerRoot [CodingPass 0.1.0 插件](https://github.com/Javis603/token-monitor-plugins/tree/main/plugins/codingpass)。手机端直接使用 Kotlin 请求固定站点，凭据不从电脑导入。保存前通过 GET 检查 `userId`。随后对 usage 发送 `{"json":{}}`，对 wallet 发送 `{}`，两项均为 POST，使用 Cookie、Origin 和 Referer，不附加 Bearer。

验证成功后，仅在本机加密缓存中保留 `userId` 的摘要。旧版缓存首次刷新时也会核对登录状态。后续常规刷新沿用该摘要。更换 Cookie 时重新验证，只有摘要一致才沿用原连接的每日记录、固定项和余额提醒。该摘要不进入界面、组件或 Hub 插件账户匹配。验证失败不会覆盖原连接，删除连接无需网络请求。

兼容 oRPC 包装及普通对象。优先读取 `live.global` 的实时计数与 `quota` 的套餐上限，按美元微单位换算。未开始的 5 小时窗口不显示重置时间，月额度可回退到 `monthEnd`。钱包按 `rateBps` 换算，钱包失败不丢弃有效套餐窗口。控制台接口非公开，可能随站点调整变化。Hub 里的 `plugin:codingpass:plan` 也会被识别为 CodingPass。

### Vercel Token Pass

按 Vercel Token Pass 1.0.0 插件的读数规则实现。只发一次 GET，读取 `token_pass.remaining` 和 `token_pass.window` 的 `limit`、`used`，两者分别使用各自的 `resets_at`。固定窗口剩余为上限减已用，最低为零。月总额优先取有效窗口上限的 5 倍；缺少上限时才使用该账户选填的 `monthlyGrant`。总额未知或低于月余额时不计算月进度。

不使用顶层 `balance` 或 `total_used`。明确返回 `token_pass: null` 时提示未开通，不当作零余额；缺少套餐字段或无有效读数时报告查询失败。Hub 中的 `plugin:vercel-token-pass:pass` 使用相同服务名，保留独立记录，不根据余额推断团队身份。

## 安全与边界

- 使用 Android 的系统 TLS 验证，不跟随重定向。自填地址拒绝 URL 用户信息、查询字符串和片段。只有勾选允许明文后，才可对回环地址、私网 IP、共享地址段和 IPv6 ULA 使用 HTTP。明文连接仍可能被监听，应优先选 HTTPS。
- 手机端不自动读取电脑配置、浏览器 Cookie 或 CLI 会话。CodingPass 需要用户主动填写本站 Cookie。只想看电脑已同步的额度时，可只填 Hub 密钥。
- 连接配置与统计缓存通过 Android Keystore 持有的 AES-GCM 密钥加密后原子写入应用私有目录。桌面组件从独立的加密显示摘要读取，不含服务商凭据。数值会在桌面可见。
- 客户端不保存原始响应和错误正文。Hub 统计、历史和直查响应上限分别为 32、16、2 MiB。普通请求连接超时 8 秒，读取超时 14 秒，总超时 22 秒。SSE 每帧上限 32 MiB，读取超时 65 秒。只读 GET 可以在单次调用内恢复失效的连接。前台定时读取遇到 401、403 或 429 会延长间隔。
- 联调用例使用上游 Hub 代码和合成数据。各直查服务使用模拟响应验证字段和请求。没有使用个人账户在线逐项验收，真实权限及兼容性需以服务端返回为准。
