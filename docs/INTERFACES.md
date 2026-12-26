# 接口与统计口径

参考上游 [Token Monitor 0.114.0](https://github.com/Javis603/token-monitor/tree/3b2f86ce0143827fde93683bbb5ed8d81727efe7)。本项目用 Kotlin 读取已有协议，所有面向用户的网络请求均为 GET。应用不会向 Hub 上传手机数据、注册设备或修改额度。上游接口和字段可能随版本和服务商政策变化。

## Hub

[Node 与电脑内置 Hub](https://github.com/Javis603/token-monitor/blob/3b2f86ce0143827fde93683bbb5ed8d81727efe7/src/hub/server.js) 以及 [Cloudflare Worker](https://github.com/Javis603/token-monitor/blob/3b2f86ce0143827fde93683bbb5ed8d81727efe7/worker/src/index.js) 使用同一套客户端代码。私有连接发送 `Authorization: Bearer <Hub Secret>`。公开模式只发无认证的公开统计请求，不能用它补全私有明细。

| 路径 | 客户端用途 |
| --- | --- |
| `/api/stats` | `periods.today`、`periods.month`、`periods.allTime` 的总数和明细，设备、`limits.providers`、`historyPreview` 及版本信息 |
| `/api/history` | `daily` 逐日数据。在 `summary.activeDaysComplete` 为真时补入 `dailyTotals` 的历史日期。同一天的详细记录优先 |
| `/api/public/stats` | 仅限开启公开统计的 Worker。使用服务端实际公开的用量预览和额度字段，不请求私有历史 |

- 设备统计以服务器聚合结果为准。应用不会将设备数值再次相加。历史和实时用量重叠的当天使用实时数据，可保留历史活动时长。缺少的日期显示为无记录。
- 当 `historyRevision` 非空、与上次完整成功读取时一致、且缓存不超过 24 小时时，复用历史并更新今天的数据。历史请求单独失败时保留已有记录并合入预览，界面提示历史不完整。
- 今日优先使用设备有效的时间窗口。无法确定一致日期时按手机本地日期回退。跨日且未更新的旧值不当作新一天的用量。费用使用美元估算，存在未定价 Token 时标出部分金额。
- `limits.providers` 按上游的窗口、积分、余额、消费、状态和重置时间展示。只要上游同步了兼容字段，手机就能显示没有直查适配器的服务。匿名账户或重复且无法区分的账户跳过长期关联。
- Hub 提供当前的额度快照。手机按账户保存最近 14 个自然日中各日最后一次有效记录。缺失的记录不插值，不把账户充值、重置或窗口变化推算成消费。

## 手机直查

以下 20 种配置包括上游已有服务、两种 New API 凭据和额外的通用字段映射。均需使用自己的授权凭据，默认请求头为 `Authorization: Bearer <credential>`。内置服务使用固定主机，New API、Sub2API 和自定义余额由用户指定站点。额度接口可能要求特定套餐、区域或权限。

| 配置 | 请求地址或路径 | 读取要点 |
| --- | --- | --- |
| Codex | `https://chatgpt.com/backend-api/wham/usage` | ChatGPT 访问令牌。可选 `ChatGPT-Account-Id`，读取主窗口、周窗口和积分等 |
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

## 安全与边界

- 使用 Android 的系统 TLS 验证，不跟随重定向。自填地址拒绝 URL 用户信息、查询字符串和片段。只有勾选允许明文后，才可对回环地址、私网 IP、共享地址段和 IPv6 ULA 使用 HTTP。明文连接仍可能被监听，应优先选 HTTPS。
- 手机端不读取电脑配置、浏览器 Cookie 或 CLI 会话，也不接管 OAuth 刷新。服务商令牌失效后需手动更新。若只想在手机看电脑已同步的额度，可只填 Hub 密钥。
- 连接配置与统计缓存通过 Android Keystore 持有的 AES-GCM 密钥加密后原子写入应用私有目录。桌面组件从独立的加密显示摘要读取，不含服务商凭据。数值会在桌面可见。
- 客户端不保存原始响应和错误正文。Hub 统计、历史和直查响应的解压后上限分别为 32、16、2 MiB。连接超时 8 秒，读取超时 14 秒，单次 HTTP 调用总超时 22 秒。若服务器关闭了复用的空闲连接，OkHttp 可以在同一次只读请求的总超时内重新连接。401、403、429 不会触发连接重试。
- 联调用例使用上游 Hub 代码和合成数据。各直查服务使用模拟响应验证字段和请求。没有使用个人账户在线逐项验收，真实权限及兼容性需以服务端返回为准。
