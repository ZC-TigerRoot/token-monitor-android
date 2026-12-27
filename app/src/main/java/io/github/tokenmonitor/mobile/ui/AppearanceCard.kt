package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.Appearance
import io.github.tokenmonitor.mobile.model.ThemeColor

@Composable
internal fun AppearanceCard(appearance: Appearance, onTheme: (ThemeColor) -> Unit, onAnime: (Boolean) -> Unit) {
    CardBody(padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("主题色", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text("明暗跟随系统", color = colors.onSurfaceVariant, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale
            val columns = when {
                maxWidth >= 324.dp * scale -> 4
                maxWidth >= 104.dp + 142.dp * scale -> 2
                else -> 1
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeColor.entries.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { theme ->
                            ThemeOption(theme, theme == appearance.theme, columns == 4, Modifier.weight(1f)) {
                                onTheme(theme)
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 14.dp, bottom = 4.dp), color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().clip(panel)
            .toggleable(appearance.animeMode, role = Role.Switch, onValueChange = onAnime)
            .padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text("二次元模式", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("将模型标志换成角色头像", fontSize = 12.sp, color = colors.onSurfaceVariant, lineHeight = 18.sp)
            }
            Switch(checked = appearance.animeMode, onCheckedChange = null)
        }
    }
}

@Composable
private fun ThemeOption(theme: ThemeColor, selected: Boolean, stacked: Boolean, modifier: Modifier, choose: () -> Unit) {
    val tones = if (isSystemInDarkTheme()) theme.palette.night else theme.palette.day
    val corners = RoundedCornerShape(15.dp)
    val tile = modifier.clip(corners).background(tones.primaryContainer.copy(alpha = if (selected) 1f else .58f))
        .then(if (selected) Modifier.border(1.5.dp, tones.primary, corners) else Modifier)
        .selectable(selected, role = Role.RadioButton, onClick = choose)
    val icon: @Composable () -> Unit = {
        Box {
            Logo(theme.provider, if (stacked) 38.dp else 32.dp)
            if (selected) {
                Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 2.dp).size(16.dp)
                    .background(tones.primary, CircleShape).border(1.dp, tones.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Glyph(R.drawable.ic_check, size = 11.dp, tint = tones.onPrimary)
                }
            }
        }
    }
    val label: @Composable () -> Unit = {
        Text(theme.label, color = tones.onPrimaryContainer, fontSize = if (stacked) 11.5.sp else 12.sp,
            lineHeight = 16.sp, letterSpacing = (-.2).sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
    if (stacked) {
        Column(tile.padding(vertical = 11.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            icon()
            label()
        }
    } else {
        Row(tile.heightIn(min = 52.dp).padding(7.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            icon()
            label()
        }
    }
}
