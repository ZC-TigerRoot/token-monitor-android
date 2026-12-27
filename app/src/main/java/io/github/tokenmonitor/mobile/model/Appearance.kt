package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeColor(val label: String, val provider: String) {
    GPT("GPT 绿", "codex"),
    CLAUDE("Claude 橙", "claude"),
    DEEPSEEK("DeepSeek 蓝", "deepseek"),
    GROK("Grok 黄", "grok"),
}

@Serializable
data class Appearance(
    val theme: ThemeColor = ThemeColor.GPT,
    val animeMode: Boolean = false,
)
