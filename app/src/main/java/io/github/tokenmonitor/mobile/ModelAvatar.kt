package io.github.tokenmonitor.mobile

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.annotation.DrawableRes
import androidx.core.graphics.createBitmap
import kotlinx.serialization.Serializable

/** A fixed set of local illustrations. Persist the name, never an APK-specific resource number. */
@Serializable
internal enum class ModelAvatar(
    @DrawableRes private val artwork: Int,
    private val left: Int, private val top: Int, private val side: Int,
) {
    // Square viewports in the original drawable-nodpi images. Keep the source artwork intact.
    GPT(R.drawable.avatar_gpt, 78, 0, 136),
    CLAUDE(R.drawable.avatar_claude, 88, 1, 126),
    DEEPSEEK(R.drawable.avatar_deepseek, 60, 0, 178),
    GROK(R.drawable.avatar_grok, 95, 37, 150),
    GEMINI(R.drawable.avatar_gemini, 73, 5, 153),
    QWEN(R.drawable.avatar_qwen, 83, 8, 137),
    KIMI(R.drawable.avatar_kimi, 81, 8, 147),
    GLM(R.drawable.avatar_glm, 80, 4, 152),
    MINIMAX(R.drawable.avatar_minimax, 63, 6, 138),
    MIMO(R.drawable.avatar_mimo, 74, 0, 205),
    DOUBAO(R.drawable.avatar_doubao, 71, 8, 155),
    STEPFUN(R.drawable.avatar_stepfun, 98, 0, 145);

    private var cached: Bitmap? = null

    /** Both Compose and RemoteViews use the same framing. Only keep the small face crops. */
    @Synchronized
    fun portrait(resources: Resources): Bitmap {
        cached?.let { return it }
        val source = requireNotNull(BitmapFactory.decodeResource(resources, artwork))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setTranslate(-left.toFloat(), -top.toFloat()) })
            }
        }
        val result = createBitmap(side, side)
        val radius = side * .19f
        Canvas(result).drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), radius, radius, paint)
        cached = result
        return result
    }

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
