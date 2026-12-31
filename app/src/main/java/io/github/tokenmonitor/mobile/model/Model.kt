package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@Serializable
enum class Service(val title: String, val provider: String, val summary: String) {
    HUB("同步服务器", "hub", "桌面内置 Hub、Node Hub 或 Cloudflare Worker"),
    CODEX("Codex", "codex", "ChatGPT OAuth 登录或访问令牌 · 用量窗口与积分"),
    CODINGPASS("CodingPass", "codingpass", "控制台 Cookie · 套餐额度与按量钱包"),
    VERCEL_TOKEN_PASS("Vercel Token Pass", "vercel-token-pass", "AI Gateway API Key · 团队月度余额与 5 小时额度"),
    CLAUDE("Claude", "claude", "Claude OAuth 访问令牌 · 用量窗口"),
    DEEPSEEK("DeepSeek", "deepseek", "API Key · 账户可用余额"),
    OPENROUTER("OpenRouter", "openrouter", "API Key · 消费、限额与可用余额"),
    KIMI("Kimi Code", "kimi", "编程套餐 API Key · 用量窗口"),
    GLM("GLM / Z.ai", "zai", "编程套餐与账户余额 · 国内或国际站"),
    GLM_TEAM("GLM Team", "zaiteam", "国内团队 API Key · 组织与项目的共享额度"),
    MINIMAX("MiniMax Token Plan", "minimax", "编程套餐 · 国内或国际站"),
    MINIMAX_PAYG("MiniMax API", "minimax", "按量付费余额 · 国内或国际站"),
    COPILOT("GitHub Copilot", "copilot", "已授权的访问令牌 · 月度配额"),
    OLLAMA("Ollama", "ollama", "API Key · 套餐与已购积分"),
    OPENCODE_GO("OpenCode Go", "opencode", "Go API Key · 短时、周和月额度"),
    CLINE("Cline", "cline", "API Key · ClinePass、积分与消费"),
    FACTORY("Factory Droid", "factory", "API Key · 订阅额度与额外余额"),
    DEVIN("Devin", "devin", "访问令牌与组织 ID · 每日、每周与额外余额"),
    HERMES("Hermes Agent", "hermes", "Nous Portal 访问令牌 · 套餐与积分"),
    NEW_API_TOKEN("New API 令牌", "thirdparty", "模型调用密钥 · 该令牌的额度"),
    NEW_API_ACCOUNT("New API 账户", "thirdparty", "账户访问令牌 · 余额与消费"),
    SUB2API("Sub2API", "thirdparty", "账户访问令牌 · 余额与消费"),
    CUSTOM("自定义余额", "thirdparty", "GET 接口 · 自定义 JSON 字段");

    val isHub get() = this == HUB
    val hasUrl get() = isHub || provider == "thirdparty"
    val hasRegion get() = this == GLM || this == MINIMAX || this == MINIMAX_PAYG
}

@Serializable
data class Mapping(
    val remaining: String = "data.balance",
    val used: String = "",
    val total: String = "",
    val divisor: Double = 1.0,
    val currency: String = "USD",
    val apiKeyHeader: Boolean = false,
)

/** Credentials are serialized only inside the encrypted vault, never into saved UI state. */
@Serializable
data class Source(
    val service: Service,
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val url: String = "",
    val secret: String = "",
    val accountId: String = "",
    val international: Boolean = false,
    val publicStats: Boolean = false,
    val allowPrivateHttp: Boolean = false,
    val mapping: Mapping = Mapping(),
    val projectId: String = "",
    val codexOAuth: Boolean = false,
    val oauthUserId: String = "",
    val refreshToken: String = "",
    val expiresAt: Long? = null,
    internal val oauthAccountKey: String = "",
    val monthlyGrant: Double = 0.0,
) {
    val title get() = name.ifBlank { service.title }
    fun redacted() = copy(secret = "", refreshToken = "", oauthUserId = "", expiresAt = null, oauthAccountKey = "")

    override fun toString() = "Source($service)"
}

@Serializable
data class Breakdown(
    val name: String, val tokens: Long, val cost: Double? = null,
    val unpriced: Long = 0, val parts: TokenParts? = null, val timing: Timing? = null,
    val messages: Long? = null,
    // A local comparison, never a reported charge or a persisted price.
    @Transient val reference: PriceReference? = null,
)

@Serializable
data class Usage(
    val tokens: Long,
    val cost: Double? = null,
    val clients: List<Breakdown> = emptyList(),
    val models: List<Breakdown> = emptyList(),
    val output: Long? = null,
    val cacheRead: Long? = null,
    val unpriced: Long = 0,
    val cacheWrite: Long? = null,
    val unclassified: Long? = null,
    val timing: Timing? = null,
    val clientModels: Map<String, List<Breakdown>> = emptyMap(),
) {
    val parts get() = TokenParts.fromTotal(tokens, output, cacheRead, cacheWrite, unclassified)
}

@Serializable
data class Device(
    val name: String,
    val platform: String,
    val stale: Boolean,
    val updated: Long?,
    val periods: Map<String, Breakdown>,
    val id: String = "",
    val info: DeviceInfo? = null,
)

@Serializable
data class Day(val date: String, val usage: Usage, val activeMs: Long? = null, val messages: Long? = null)

@Serializable
data class HubUsage(
    val today: Usage,
    val month: Usage? = null,
    val allTime: Usage? = null,
    val devices: List<Device> = emptyList(),
    val days: List<Day> = emptyList(),
    val historyRevision: String = "",
    val historyFetchedAt: Long = 0,
    val historyWarning: String = "",
    val date: String,
    val mixedDates: Boolean = false,
    // Private session titles are only needed while viewing live data.
    @Transient val tasks: List<LiveTask>? = null,
    @Transient val omittedSessions: Long = 0,
    @Transient val privateData: PrivateStats? = null,
    val months: List<MonthUsage> = emptyList(),
    val summary: HistorySummary? = null,
    val deviceCount: Int? = null,
    val preferences: HubPreferences = HubPreferences(),
    // A pre-details cache can have the same upstream revision but lack monthly data and splits.
    val historyFormat: Int = 0,
) {
    // Today in /api/history can lag behind the live aggregate. Replace, never sum,
    // that date, and do not label yesterday's cached counters as today's.
    fun calendar(): List<Day> {
        val history = days.find { it.date == date }
        val live = Day(date, today, history?.activeMs, history?.messages)
        return (days.filterNot { it.date == date } + live).sortedByDescending { it.date }
    }
}

@Serializable
enum class Metric { QUOTA, CREDITS, SPEND }

@Serializable
data class Window(
    val name: String,
    val percentLeft: Double? = null,
    val remaining: Double? = null,
    val used: Double? = null,
    val limit: Double? = null,
    val currency: String = "",
    val metric: Metric = Metric.QUOTA,
    val resetsAt: Long? = null,
    val boundary: String = "reset",
    val detail: String = "",
    val unlimited: Boolean = false,
    val meter: Boolean = true,
) {
    val meaningful: Boolean
        get() = unlimited || percentLeft != null || remaining != null || used != null

    fun elapsed(now: Long) = resetsAt != null && resetsAt <= now
}

@Serializable
data class Spend(
    val currency: String,
    val today: Double? = null,
    val week: Double? = null,
    val month: Double? = null,
    val lifetime: Double? = null,
) {
    val meaningful get() = today != null || week != null || month != null || lifetime != null
}

@Serializable
data class Account(
    val id: String,
    val provider: String,
    val title: String,
    val label: String = "",
    val plan: String = "",
    val windows: List<Window> = emptyList(),
    val spend: Spend? = null,
    val status: String = "ok",
    val stale: Boolean = false,
    val updated: Long? = null,
    val identified: Boolean = true,
    val info: AccountInfo? = null,
    // User-scoped identifiers from a verified response and aliases from a private Hub.
    internal val profileKey: String? = null,
    internal val keyAliases: List<String> = emptyList(),
    @Transient val match: AccountMatch? = null,
    @Transient val matchedHubId: String? = null,
) {
    val hasReading get() = windows.isNotEmpty() || spend?.meaningful == true || info?.hasReading == true
    val available get() = status == "ok" || status == "rateLimited"
    fun canPin(window: Window) = identified && windows.count { it.name == window.name } == 1
}

enum class MatchKind(val label: String) {
    ACCOUNT("同一账户"), CREDENTIAL("同一密钥"), POOL("同一额度池"), UNKNOWN("无法确认"),
}

data class AccountMatch(val kind: MatchKind, val peer: String = "", val group: Int? = null, val peerCount: Int = 1) {
    val label get() = kind.label + (group?.let { " #$it" } ?: "")
}

@Serializable
data class Snapshot(
    val fetchedAt: Long,
    val hub: HubUsage? = null,
    val accounts: List<Account> = emptyList(),
    val notice: String = "",
)

@Serializable
data class Connection(
    val source: Source,
    val snapshot: Snapshot? = null,
    val error: String = "",
    val records: Map<String, List<QuotaRecord>> = emptyMap(),
    val samples: Map<String, List<WindowSeries>> = emptyMap(),
)

@Serializable
data class Pin(val accountId: String, val window: String)

@Serializable
data class Saved(
    val connections: List<Connection> = emptyList(),
    val intervalMinutes: Int = 30,
    val pin: Pin? = null,
    val widgetPins: Map<Int, Pin> = emptyMap(),
    val hubSeconds: Int = HUB_PUSH,
    val directSeconds: Int = 300,
    val widgetContext: Boolean = false,
    val appearance: Appearance = Appearance(),
    val options: MonitorOptions = MonitorOptions(),
    val alerts: AlertMemory = AlertMemory(),
) {
    fun forWidget(id: Int) = widgetPins[id]?.let { copy(pin = it) } ?: this
}

data class Reading(val account: Account, val connection: Connection,
                   val warnAt: Int = 20, val wallet: WalletRule? = null) {
    val fromHub get() = connection.source.service.isHub
    val cached get() = connection.error.isNotEmpty() || account.stale || !account.available
    fun low(window: Window): Boolean {
        if (window.unlimited || window.metric == Metric.SPEND) return false
        window.percentLeft?.let { return it <= warnAt }
        val left = window.remaining ?: return false
        val floor = wallet?.balances?.find { it.name == window.name && it.currency == window.currency }
        return left <= (floor?.amount ?: 0.0)
    }
}

val Saved.server get() = connections.firstOrNull { it.source.service.isHub }
val Saved.hub get() = server?.snapshot?.hub
val Saved.readings get() = connections.flatMap { link ->
    val accounts = link.snapshot?.accounts.orEmpty()
    val prefs = link.snapshot?.hub?.preferences
    (prefs?.present(accounts) ?: accounts).map { Reading(it, link, options.alerts.warnAt, options.alerts.wallets[it.id]) }
}

fun Long.localDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(this).atZone(zone).toLocalDate()
