package io.github.tokenmonitor.mobile.model

private val names = mapOf(
    "codingpass" to "CodingPass",
    "vercel-token-pass" to "Vercel Token Pass",
    "claude" to "Claude", "codex" to "Codex", "opencode" to "OpenCode", "cursor" to "Cursor",
    "hermes" to "Hermes Agent", "hermes-agent" to "Hermes Agent", "openclaw" to "OpenClaw",
    "gemini-cli" to "Gemini CLI", "gemini" to "Gemini", "antigravity" to "Antigravity",
    "droid" to "Factory Droid", "factory" to "Factory Droid", "ollama" to "Ollama",
    "kimi" to "Kimi", "copilot" to "GitHub Copilot", "commandcode" to "Command Code",
    "mimo" to "Xiaomi MiMo", "zai" to "GLM", "zaiteam" to "GLM Team", "workbuddy" to "WorkBuddy",
    "qodercn" to "Qoder CN", "deepseek" to "DeepSeek", "minimax" to "MiniMax",
    "openrouter" to "OpenRouter", "volcengine" to "火山引擎", "alibaba" to "阿里云",
    "stepfun" to "阶跃星辰", "notion" to "Notion AI", "opendesign" to "OpenDesign",
    "thirdparty" to "第三方 API", "cherrystudio" to "Cherry Studio", "lmstudio" to "LM Studio",
    "codebuddy" to "CodeBuddy", "typesafe" to "TypeSafe", "trae" to "Trae CN",
)

fun displayName(provider: String): String = names[provider] ?: provider.replaceFirstChar { it.uppercase() }

internal fun publicName(provider: String): String = names[provider.lowercase()] ?: "其他服务"

fun windowName(label: String, kind: String, minutes: Long? = null): String {
    return when (label.lowercase()) {
        "5-hour", "5 hour", "5h", "5 hours", "5-hour limit" -> "5 小时"
        "daily", "daily limit" -> "每日"
        "weekly", "weekly limit", "7-day", "7d" -> "每周"
        "monthly", "monthly limit" -> "每月"
        "credits" -> "可用额度"
        "balance" -> "可用余额"
        "credit balance" -> "已购余额"
        "usage credits" -> "额外消费"
        "token quota" -> "令牌额度"
        "api key limit" -> "密钥额度"
        "included credits" -> "套餐余额"
        "" -> when {
            minutes == 300L -> "5 小时"
            minutes == 43200L -> "每月"
            kind == "weekly" -> "每周"
            kind == "daily" -> "每日"
            minutes != null && minutes in 60..1439 && minutes % 60 == 0L -> "${minutes / 60} 小时"
            kind == "session" -> "当前时段"
            kind == "billing" -> "账单周期"
            else -> "额度"
        }
        else -> label
    }
}
