package io.github.tokenmonitor.mobile.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R

internal val digits = FontFamily(Font(R.font.manrope_bold, FontWeight.Bold))
internal val ink = Color(0xFF0C342F)
internal val mint = Color(0xFF8CF6C6)
internal val white = Color.White
internal val shape = RoundedCornerShape(24.dp)
internal val panel = RoundedCornerShape(16.dp)
internal val colors @Composable get() = MaterialTheme.colorScheme

private val day = lightColorScheme(
    primary = Color(0xFF007761), onPrimary = white,
    primaryContainer = Color(0xFFDCF5EB), onPrimaryContainer = Color(0xFF006A55),
    secondaryContainer = Color(0xFFDCF5EB), onSecondaryContainer = Color(0xFF006A55),
    background = Color(0xFFF4F7F6), onBackground = Color(0xFF142B26),
    surface = white, onSurface = Color(0xFF142B26),
    surfaceVariant = Color(0xFFECF1F0), onSurfaceVariant = Color(0xFF61726E),
    surfaceContainerLow = white, surfaceContainer = Color(0xFFF1F5F4),
    surfaceContainerHigh = white, surfaceContainerHighest = Color(0xFFEBF1EF),
    outline = Color(0xFFA9B8B4), outlineVariant = Color(0xFFE4EBE9),
    error = Color(0xFFAD461E), errorContainer = Color(0xFFFFEEE4),
    onErrorContainer = Color(0xFF8F371A),
)
private val night = darkColorScheme(
    primary = Color(0xFF76E4BD), onPrimary = Color(0xFF0C342B),
    primaryContainer = Color(0xFF1F453A), onPrimaryContainer = Color(0xFF92EBC9),
    secondaryContainer = Color(0xFF1F453A), onSecondaryContainer = Color(0xFF92EBC9),
    background = Color(0xFF101716), onBackground = Color(0xFFF3F8F6),
    surface = Color(0xFF1B2523), onSurface = Color(0xFFF3F8F6),
    surfaceVariant = Color(0xFF283734), onSurfaceVariant = Color(0xFFA1B7B0),
    surfaceContainerLow = Color(0xFF1B2523), surfaceContainer = Color(0xFF25312F),
    surfaceContainerHigh = Color(0xFF22312E), surfaceContainerHighest = Color(0xFF30413E),
    outline = Color(0xFF5E716C), outlineVariant = Color(0xFF314541),
    error = Color(0xFFFFAB82), errorContainer = Color(0xFF45291E), onErrorContainer = Color(0xFFFFD8C3),
)

@Composable
internal fun MonitorTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else day, content = content)
}

@Composable
internal fun Glyph(@DrawableRes id: Int, description: String? = null, size: Dp = 20.dp,
                   tint: Color = colors.onSurfaceVariant, modifier: Modifier = Modifier) {
    Icon(painterResource(id), description, modifier.size(size), tint = tint)
}

@Composable
internal fun GlyphButton(@DrawableRes icon: Int, label: String, active: Boolean = true,
                         tint: Color = colors.onSurface, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = active, modifier = Modifier.size(44.dp)) {
        Glyph(icon, label, 21.dp, if (active) tint else colors.outline)
    }
}

@Composable
internal fun CardBody(modifier: Modifier = Modifier, padding: Dp = 18.dp,
                      content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(shape).background(colors.surface).padding(padding), content = content)
}

@Composable
internal fun Section(title: String, more: String? = null, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.onBackground, modifier = Modifier.weight(1f))
        if (more != null) {
            Row(Modifier.clip(panel).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(more, fontSize = 13.sp, color = colors.primary, fontWeight = FontWeight.Medium)
                if (onClick != null) Glyph(R.drawable.ic_arrow, size = 14.dp, tint = colors.primary)
            }
        }
    }
}

@Composable
internal fun Pill(text: String, tint: Color = colors.primary, fill: Color = colors.primaryContainer) {
    Text(text, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium,
        color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(fill).padding(horizontal = 7.dp, vertical = 3.dp))
}

@Composable
internal fun Segments(options: List<String>, selected: Int, modifier: Modifier = Modifier,
                      compact: Boolean = false, onSelect: (Int) -> Unit) {
    Row(modifier.selectableGroup().clip(RoundedCornerShape(15.dp)).background(colors.surfaceVariant).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEachIndexed { i, label ->
            val active = i == selected
            val width = if (compact) Modifier else Modifier.weight(1f)
            Box(width.clip(RoundedCornerShape(12.dp))
                .background(if (active) colors.surface else Color.Transparent)
                .selectable(active, role = Role.Tab, onClick = { onSelect(i) })
                .padding(horizontal = if (compact) 10.dp else 5.dp, vertical = if (compact) 6.dp else 9.dp),
                contentAlignment = Alignment.Center) {
                Text(label, fontSize = if (compact) 12.sp else 14.sp, maxLines = 1,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) colors.primary else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun Notice(text: String, modifier: Modifier = Modifier, warn: Boolean = false) {
    val tint = if (warn) colors.onErrorContainer else colors.onPrimaryContainer
    Row(modifier.fillMaxWidth().clip(panel).background(if (warn) colors.errorContainer else colors.primaryContainer)
        .padding(13.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Glyph(R.drawable.ic_info, size = 17.dp, tint = tint, modifier = Modifier.padding(top = 1.dp))
        Text(text, fontSize = 13.sp, color = tint, lineHeight = 20.sp)
    }
}

@Composable
internal fun Primary(label: String, modifier: Modifier = Modifier, icon: Int? = null,
                     enabled: Boolean = true, waiting: Boolean = false, onClick: () -> Unit) {
    Button(onClick, modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled && !waiting, shape = panel,
        colors = ButtonDefaults.buttonColors(disabledContainerColor = colors.surfaceVariant)) {
        if (waiting) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Glyph(icon, size = 18.dp, tint = colors.onPrimary)
            Spacer(Modifier.width(8.dp))
        }
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
internal fun Secondary(label: String, modifier: Modifier = Modifier, icon: Int? = null, onClick: () -> Unit) {
    Surface(onClick, modifier.fillMaxWidth().heightIn(min = 50.dp), color = colors.primaryContainer, shape = panel) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Glyph(icon, size = 18.dp, tint = colors.onPrimaryContainer)
                Spacer(Modifier.width(8.dp))
            }
            Text(label, color = colors.onPrimaryContainer, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
    }
}

@Composable
internal fun Empty(icon: Int, heading: String, detail: String, action: String? = null, onClick: () -> Unit = {}) {
    CardBody {
        Box(Modifier.size(42.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Glyph(icon, tint = colors.primary, size = 22.dp)
        }
        Spacer(Modifier.height(14.dp))
        Text(heading, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(detail, color = colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 22.sp,
            modifier = Modifier.padding(top = 7.dp))
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            Secondary(action, onClick = onClick)
        }
    }
}

private fun logoId(id: String): Int? = when (id.lowercase()) {
    "codex", "openai" -> R.drawable.tool_codex
    "codingpass" -> R.drawable.tool_codingpass
    "claude", "anthropic" -> R.drawable.tool_claude
    "deepseek", "dsh" -> R.drawable.tool_deepseek
    "copilot" -> R.drawable.tool_copilot
    "opencode" -> R.drawable.tool_opencode
    "cursor" -> R.drawable.tool_cursor
    "zai", "zcode", "zaiteam" -> R.drawable.tool_zai
    "minimax", "mcode" -> R.drawable.tool_minimax
    "openrouter" -> R.drawable.tool_openrouter
    "ollama" -> R.drawable.tool_ollama
    "kimi" -> R.drawable.tool_kimi
    "cline" -> R.drawable.tool_cline
    "newapi" -> R.drawable.tool_newapi
    "gemini-cli", "gemini" -> R.drawable.tool_gemini
    "cherrystudio" -> R.drawable.tool_cherrystudio
    "qwen" -> R.drawable.tool_qwen
    "qoder" -> R.drawable.tool_qoder
    "hermes", "hermes-agent" -> R.drawable.tool_hermes_agent
    "zed" -> R.drawable.tool_zed
    "openclaw" -> R.drawable.tool_openclaw
    "antigravity" -> R.drawable.tool_antigravity
    "mimo" -> R.drawable.tool_mimo
    "volcengine" -> R.drawable.tool_volcengine
    "factory", "droid" -> R.drawable.tool_droid
    "codebuddy" -> R.drawable.tool_codebuddy
    "workbuddy" -> R.drawable.tool_workbuddy
    "kiro" -> R.drawable.tool_kiro
    "xai" -> R.drawable.tool_xai
    "grok" -> R.drawable.tool_grok
    "trae" -> R.drawable.tool_trae
    "thirdparty" -> R.drawable.tool_thirdparty
    "hub" -> R.drawable.ic_cloud
    "device" -> R.drawable.ic_screen
    "model" -> R.drawable.ic_layers
    else -> null
}

@Composable
internal fun brandColor(id: String): Color = when (id) {
    "codingpass" -> if (colors.surface.luminance() < .5f) Color(0xFFFF996B) else Color(0xFFD44510)
    "claude" -> if (colors.surface.luminance() < .5f) Color(0xFFFFAE86) else Color(0xFFC15D36)
    "codex" -> if (colors.surface.luminance() < .5f) Color(0xFF65DCC6) else Color(0xFF008773)
    "deepseek", "dsh", "gemini", "gemini-cli", "kimi" ->
        if (colors.surface.luminance() < .5f) Color(0xFF99BCFF) else Color(0xFF3E6EDA)
    "copilot", "cursor", "openrouter", "kiro" ->
        if (colors.surface.luminance() < .5f) Color(0xFFBDAAFF) else Color(0xFF7860CB)
    "minimax", "openclaw" -> if (colors.surface.luminance() < .5f) Color(0xFFFF9A9A) else Color(0xFFC94C5B)
    else -> colors.primary
}

@Composable
internal fun Logo(id: String, size: Dp = 40.dp) {
    val icon = logoId(id)
    val tint = brandColor(id)
    Box(Modifier.size(size).background(tint.copy(alpha = .11f), RoundedCornerShape(size * .34f)),
        contentAlignment = Alignment.Center) {
        if (icon == null) {
            Text(id.take(1).uppercase(), fontWeight = FontWeight.Bold, color = tint, fontSize = 16.sp)
        } else {
            Image(painterResource(icon), null, Modifier.size(size * .58f),
                colorFilter = if (id in listOf("antigravity", "mimo", "newapi")) null else ColorFilter.tint(tint))
        }
    }
}

@Composable
internal fun Meter(value: Double, tint: Color, height: Dp = 6.dp) {
    val ratio = (value / 100).toFloat().coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(height).background(colors.surfaceVariant, CircleShape)) {
        if (ratio > 0f) Box(Modifier.fillMaxWidth(ratio).fillMaxHeight().background(tint, CircleShape))
    }
}
