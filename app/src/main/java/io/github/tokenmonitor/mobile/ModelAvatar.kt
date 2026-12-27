package io.github.tokenmonitor.mobile

import androidx.annotation.DrawableRes
import kotlinx.serialization.Serializable

/** A fixed set of local illustrations. Persist the name, never an APK-specific resource number. */
@Serializable
internal enum class ModelAvatar(@DrawableRes val drawable: Int) {
    GPT(R.drawable.avatar_gpt),
    CLAUDE(R.drawable.avatar_claude),
    DEEPSEEK(R.drawable.avatar_deepseek),
    GROK(R.drawable.avatar_grok),
    GEMINI(R.drawable.avatar_gemini),
    QWEN(R.drawable.avatar_qwen),
    KIMI(R.drawable.avatar_kimi),
    GLM(R.drawable.avatar_glm),
    MINIMAX(R.drawable.avatar_minimax),
    MIMO(R.drawable.avatar_mimo),
    DOUBAO(R.drawable.avatar_doubao),
    STEPFUN(R.drawable.avatar_stepfun);

    companion object {
        // Match the model component of catalog IDs such as "openrouter/anthropic/claude-sonnet-4".
        // Require a name boundary so a tool or a custom alias containing a model name stays intact.
        fun find(id: String): ModelAvatar? {
            val name = id.trim().trimEnd('/').substringAfterLast('/').trim().lowercase()
            return when (name) {
                "openai", "openai-codex" -> GPT
                "anthropic" -> CLAUDE
                "dsh" -> DEEPSEEK
                "xai", "x.ai", "x-ai" -> GROK
                "moonshotai" -> KIMI
                "zai", "z.ai", "z-ai", "zaiteam", "zcode", "zhipu", "zhipuai" -> GLM
                "mcode" -> MINIMAX
                else -> when (name.removePrefix("xiaomi-").takeWhile { it.isLetter() }) {
                    "gpt", "chatgpt", "codex" -> GPT
                    "claude" -> CLAUDE
                    "deepseek", "深度求索" -> DEEPSEEK
                    "grok" -> GROK
                    "gemini" -> GEMINI
                    "qwen", "qwq", "千问", "通义千问" -> QWEN
                    "kimi", "moonshot", "月之暗面" -> KIMI
                    "glm", "chatglm", "智谱", "智谱清言" -> GLM
                    "minimax", "海螺" -> MINIMAX
                    "mimo", "小米mimo" -> MIMO
                    "doubao", "豆包" -> DOUBAO
                    "step", "stepfun", "阶跃星辰" -> STEPFUN
                    "o" -> if (name.substringBefore('-') in listOf("o1", "o3", "o4")) GPT else null
                    else -> null
                }
            }
        }
    }
}
