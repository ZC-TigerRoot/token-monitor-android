package io.github.tokenmonitor.mobile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.ui.palette
import io.github.tokenmonitor.mobile.widget.WidgetData
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AppearanceTest {
    @Test fun legacyDefaultsAndIndependentChangesSurviveReload() {
        assertEquals(Appearance(ThemeColor.GPT, false), Json.decodeFromString<Saved>("{}").appearance)
        assertNull(Json.decodeFromString<WidgetData>("{}").avatar)
        val original = Saved(listOf(Connection(Source(Service.CLAUDE, secret = "private"))), intervalMinutes = 60)
        val disk = InMemory(original)
        val offline = Fetcher { _, _ -> error("Appearance changes must not refresh connections") }
        val repo = Repository(disk, offline)
        runBlocking {
            repo.load()
            launch { repo.updateAppearance { it.copy(theme = ThemeColor.DEEPSEEK) } }
            launch { repo.updateAppearance { it.copy(animeMode = true) } }
        }
        val expected = Appearance(ThemeColor.DEEPSEEK, true)
        assertEquals(original.copy(appearance = expected), disk.saved)
        val restored = Repository(InMemory(Json.decodeFromString<Saved>(Json.encodeToString(disk.saved))), offline)
        runBlocking { restored.load() }
        assertEquals(expected, restored.ui.value.saved.appearance)
        assertEquals("", restored.ui.value.saved.connections.single().source.secret)
        runBlocking { restored.updateAppearance { it.copy(animeMode = false) } }
        assertEquals(expected.copy(animeMode = false), restored.ui.value.saved.appearance)
    }

    @Test fun modelsAndProviderAliasesUseTheSamePortraitWithoutMatchingUnrelatedTools() {
        val names = mapOf(
            ModelAvatar.GPT to listOf("codex", "Codex CLI", "openai-codex", "openai/codex-mini", "gpt-5-codex",
                "openai", "ChatGPT", "openai/gpt-5.4", "o3-mini"),
            ModelAvatar.CLAUDE to listOf("anthropic", "CLAUDE", "vendor/anthropic/claude-sonnet-4-6"),
            ModelAvatar.DEEPSEEK to listOf("deepseek", "dsh", "DeepSeek-R1:8b"),
            ModelAvatar.GROK to listOf("xai", "xAI/grok-4", "grok"),
            ModelAvatar.GEMINI to listOf("gemini-cli", "google/gemini-2.5-pro"),
            ModelAvatar.QWEN to listOf("qwen", "Qwen3.5-Coder", "通义千问"),
            ModelAvatar.KIMI to listOf("Kimi-K2", "moonshotai/kimi-k2.5"),
            ModelAvatar.GLM to listOf("zai", "zaiteam", "z-ai/glm-4.7", "智谱清言"),
            ModelAvatar.MINIMAX to listOf("mcode", "MiniMax-M2.5"),
            ModelAvatar.MIMO to listOf("mimo", "xiaomi/mimo-v2-flash"),
            ModelAvatar.DOUBAO to listOf("doubao-seed-1.6", "豆包-1.6"),
            ModelAvatar.STEPFUN to listOf("stepfun", "step-3.5-flash", "阶跃星辰"),
        )
        assertEquals(ModelAvatar.entries.toSet(), names.keys)
        names.forEach { (expected, ids) -> ids.forEach { assertEquals(it, expected, ModelAvatar.find(it)) } }
        listOf("hub", "device", "model", "", "opencode", "cursor", "my-gpt", "gptproxy",
            "openai/other", "thirdparty", "claudette", "grokker").forEach { assertNull(it, ModelAvatar.find(it)) }
    }

    @Test fun textKeepsContrastOnColoredSurfaces() {
        fun contrast(text: Color, surface: Color) {
            val a = text.luminance() + .05f
            val b = surface.luminance() + .05f
            assertTrue("Insufficient contrast for $text on $surface", maxOf(a, b) / minOf(a, b) >= 4.5f)
        }
        for (theme in ThemeColor.entries) {
            val palette = theme.palette
            for (scheme in listOf(palette.day, palette.night, palette.board)) {
                contrast(scheme.primary, scheme.surface)
                contrast(scheme.onPrimary, scheme.primary)
                contrast(scheme.primary, scheme.primaryContainer)
                contrast(scheme.onPrimaryContainer, scheme.primaryContainer)
                contrast(scheme.onSurfaceVariant, scheme.background)
                contrast(scheme.onErrorContainer, scheme.errorContainer)
                contrast(scheme.error, scheme.surface)
            }
            contrast(palette.highlight, palette.ink)
        }
    }
}
