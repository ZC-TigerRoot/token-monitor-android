package io.github.tokenmonitor.mobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.drawToBitmap
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppearanceScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val memory = InMemory()
    private val repo = Repository(memory, Fetcher { _, _ -> error("Unexpected demo request") })

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()
    private fun screen(name: String): Bitmap {
        val image = compose.runOnIdle { compose.activity.findViewById<android.view.View>(android.R.id.content).drawToBitmap() }
        val file = File("build/reports/screens/appearance-$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return image
    }

    @Test fun chooseAppearanceBeforeConnecting() {
        compose.setContent { MonitorApp(repo) }
        compose.waitUntil(5000) { repo.ui.value.ready }
        compose.onNodeWithContentDescription("外观设置").performClick()
        tap("Claude 橙")
        compose.waitUntil(5000) { repo.ui.value.saved.appearance.theme == ThemeColor.CLAUDE }
        tap("二次元模式")
        compose.waitUntil(5000) { repo.ui.value.saved.appearance.animeMode }
        tap("完成")
        compose.onNodeWithText("连接同步服务器").assertIsDisplayed()
        assertEquals(Saved(appearance = Appearance(ThemeColor.CLAUDE, true)), memory.saved)
        screen("welcome")
        tap("先看离线演示")
        tap("设置")
        compose.onNodeWithText("Claude 橙").assertIsSelected()
        compose.onNodeWithText("二次元模式").assertIsOn()
    }

    @Test fun allChoicesAndAvatarSwitchWorkIndependentlyInDemo() {
        compose.setContent { MonitorApp(repo) }
        compose.waitUntil(5000) { repo.ui.value.ready }
        tap("先看离线演示")
        tap("设置")
        compose.onNodeWithText("GPT 绿").assertIsSelected()
        compose.onNodeWithText("二次元模式").assertIsOff()
        screen("defaults")
        tap("二次元模式")
        compose.waitUntil(5000) { repo.ui.value.saved.appearance.animeMode }
        for (theme in ThemeColor.entries) {
            tap(theme.label)
            compose.waitUntil(5000) { repo.ui.value.saved.appearance.theme == theme }
            compose.onNodeWithText(theme.label).assertIsSelected()
            compose.onNodeWithText("二次元模式").assertIsOn()
            assertEquals(Appearance(theme, true), memory.saved.appearance)
            if (theme == ThemeColor.DEEPSEEK) screen("settings")
            tap("概览")
            compose.onNodeWithText("1,284,690").assertIsDisplayed()
            screen(theme.name.lowercase())
            tap("设置")
        }
        tap("额度")
        screen("quota")
        tap("明细")
        tap("用量")
        tap("模型明细")
        compose.onNodeWithText("gpt-5.4").performScrollTo().assertIsDisplayed()
        screen("models")
        tap("设置")
        tap("二次元模式")
        compose.waitUntil(5000) { !repo.ui.value.saved.appearance.animeMode }
        compose.onNodeWithText("Grok 黄").assertIsSelected()
        tap("退出演示")
        compose.onNodeWithText("先看离线演示").assertExists()
        assertEquals(Saved(appearance = Appearance(ThemeColor.GROK)), memory.saved)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-xhdpi")
    fun narrowPhoneSupportsLargeTextAndDarkMode() {
        memory.saved = Saved(appearance = Appearance(ThemeColor.CLAUDE, true))
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
                MonitorApp(repo)
            }
        }
        compose.waitUntil(5000) { repo.ui.value.ready }
        compose.onNodeWithText("先看离线演示").performScrollTo().performClick()
        tap("设置")
        compose.onNodeWithText("Claude 橙").assertIsSelected()
        compose.onNodeWithText("二次元模式").performScrollTo().assertIsOn()
        screen("narrow-night")
        compose.onNodeWithText("DeepSeek 蓝").performScrollTo().performClick()
        compose.waitUntil(5000) { repo.ui.value.saved.appearance.theme == ThemeColor.DEEPSEEK }
        compose.onNodeWithText("DeepSeek 蓝").assertIsSelected()
    }

    @Test @Config(qualifiers = "zh-rCN-w1180dp-h820dp-land-mdpi")
    fun displayBoardInheritsAppearance() {
        memory.saved = Saved(appearance = Appearance(ThemeColor.CLAUDE, true))
        compose.setContent { MonitorApp(repo) }
        compose.waitUntil(5000) { repo.ui.value.ready }
        tap("先看离线演示")
        compose.onNodeWithContentDescription("显示器模式").performClick()
        compose.onNodeWithText("实时任务").assertIsDisplayed()
        screen("board")
        compose.onNodeWithContentDescription("退出显示器模式").performClick()
        tap("设置")
        compose.onNodeWithText("Claude 橙").assertIsSelected()
        compose.onNodeWithText("二次元模式").assertIsOn()
        screen("tablet")
    }

    @Test fun portraitsAreDistinctAndCodexUsesTheGptImage() {
        val resources = compose.activity.resources
        // Check the selected artwork and framing, including any transparency in the source.
        val centers = mapOf(
            ModelAvatar.GPT to Triple(R.drawable.avatar_gpt, 146, 68),
            ModelAvatar.CLAUDE to Triple(R.drawable.avatar_claude, 151, 64),
            ModelAvatar.DEEPSEEK to Triple(R.drawable.avatar_deepseek, 149, 89),
            ModelAvatar.GROK to Triple(R.drawable.avatar_grok, 170, 112),
            ModelAvatar.GEMINI to Triple(R.drawable.avatar_gemini, 149, 81),
            ModelAvatar.QWEN to Triple(R.drawable.avatar_qwen, 151, 76),
            ModelAvatar.KIMI to Triple(R.drawable.avatar_kimi, 154, 81),
            ModelAvatar.GLM to Triple(R.drawable.avatar_glm, 156, 80),
            ModelAvatar.MINIMAX to Triple(R.drawable.avatar_minimax, 132, 75),
            ModelAvatar.MIMO to Triple(R.drawable.avatar_mimo, 176, 102),
            ModelAvatar.DOUBAO to Triple(R.drawable.avatar_doubao, 148, 85),
            ModelAvatar.STEPFUN to Triple(R.drawable.avatar_stepfun, 170, 72),
        )
        for (model in ModelAvatar.entries) {
            val (resource, x, y) = centers.getValue(model)
            val original = BitmapFactory.decodeResource(resources, resource)
            val image = model.portrait(resources)
            assertEquals(image.width, image.height)
            assertEquals(0, image.getPixel(0, 0) ushr 24)
            assertEquals(model.name, original.getPixel(x, y), image.getPixel(image.width / 2, image.height / 2))
        }
        val gpt = ModelAvatar.GPT.portrait(resources)
        for (id in listOf("Codex", "ChatGPT", "openai/gpt-5.4-codex")) {
            assertSame(gpt, ModelAvatar.find(id)?.portrait(resources))
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w440dp-h360dp-land-xhdpi")
    fun everyModelPortraitRendersAndSwitchingOffRestoresTheDefaultIcon() {
        var enabled by mutableStateOf(false)
        val ids = listOf("GPT", "Claude", "DeepSeek", "Grok", "Gemini", "Qwen", "Kimi", "GLM",
            "MiniMax", "MiMo", "Doubao", "StepFun")
        compose.setContent {
            MonitorTheme(Appearance(animeMode = enabled)) {
                Surface(Modifier.fillMaxSize()) {
                    Column(verticalArrangement = Arrangement.SpaceEvenly) {
                        for (row in ids.chunked(4)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            for (id in row) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Logo("model", 82.dp, model = id)
                                Text(id, fontSize = 14.sp, modifier = Modifier.padding(top = 3.dp))
                            }
                        }
                    }
                }
            }
        }
        val before = screen("model-symbols")
        compose.runOnIdle { enabled = true }
        val after = screen("portraits")
        for (id in ids) {
            val label = compose.onNodeWithText(id).fetchSemanticsNode().boundsInRoot
            val x = label.center.x.toInt()
            val y = label.top.toInt() - 82
            assertNotEquals(id, before.getPixel(x, y), after.getPixel(x, y))
        }
        compose.runOnIdle { enabled = false }
        assertTrue(before.sameAs(screen("restored")))
    }
}
