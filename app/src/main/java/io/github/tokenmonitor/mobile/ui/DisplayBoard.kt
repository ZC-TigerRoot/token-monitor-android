package io.github.tokenmonitor.mobile.ui

import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val boardBackground = Color(0xFF080F10)
private val dashboardColors = darkColorScheme(
    background = boardBackground, surface = Color(0xFF142122), surfaceVariant = Color(0xFF263B3B),
    onSurface = Color(0xFFF3FAF8), onSurfaceVariant = Color(0xFFA0B9B6), primary = mint,
    primaryContainer = Color(0xFF1B4135), onPrimaryContainer = mint, outlineVariant = Color(0xFF2B3F40),
    error = Color(0xFFFFAB82),
)

@Composable
private fun DisplayWindow() {
    val activity = LocalActivity.current ?: return
    // Keep the original request across the configuration change caused by entering landscape.
    val original = rememberSaveable { activity.requestedOrientation }
    DisposableEffect(activity) {
        val window = activity.window
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val alreadyOn = window.attributes.flags and flag != 0
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val bars = WindowInsetsCompat.Type.systemBars()
        val behavior = controller.systemBarsBehavior
        window.addFlags(flag)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(bars)
        if (!activity.isInMultiWindowMode) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            if (!alreadyOn) window.clearFlags(flag)
            controller.systemBarsBehavior = behavior
            controller.show(bars)
            if (!activity.isChangingConfigurations && activity.requestedOrientation != original)
                activity.requestedOrientation = original
        }
    }
}

@Composable
internal fun DisplayBoard(data: Saved, now: Long, demo: Boolean, busy: Boolean, streaming: Boolean, refresh: () -> Unit, exit: () -> Unit) {
    DisplayWindow()
    MaterialTheme(colorScheme = dashboardColors) {
        Surface(Modifier.fillMaxSize(), color = boardBackground, contentColor = colors.onSurface) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val across = maxWidth >= 540.dp && maxWidth > maxHeight
                val dense = maxHeight < 480.dp || maxWidth < 700.dp
                val gutter = if (dense) 10.dp else 22.dp
                var focused by remember { mutableStateOf<Pin?>(null) }
                val choices = data.choices()
                val choice = choices.firstOrNull { it.pin == focused } ?: data.selected(now)
                val focus: (Choice) -> Unit = { focused = it.pin }
                var picking by remember { mutableStateOf(false) }
                if (picking) {
                    AlertDialog(onDismissRequest = { picking = false }, containerColor = colors.surface,
                        title = { Text("切换显示额度") }, text = {
                            LazyColumn {
                                items(choices) { option ->
                                    BoardQuotaLine(option, now, selected = option == choice) {
                                        focus(option)
                                        picking = false
                                    }
                                }
                            }
                        }, confirmButton = { TextButton(onClick = { picking = false }) { Text("关闭") } })
                }
                val side: @Composable () -> Unit = {
                    BoardSide(data, choice, choices, now, dense, focus) { picking = true }
                }
                val hub = data.hub
                Column(Modifier.fillMaxSize().padding(horizontal = gutter).padding(bottom = gutter),
                    verticalArrangement = Arrangement.spacedBy(if (dense) 4.dp else 12.dp)) {
                    BoardHeader(data, now, demo, busy, streaming, dense, refresh, exit)
                    val main: @Composable () -> Unit = {
                        if (hub != null) TokenBoard(hub, now, dense)
                        else DirectBoard(choice, now)
                    }
                    if (hub == null && choices.size <= 1) {
                        Box(Modifier.weight(1f).fillMaxWidth()) { main() }
                    } else if (across) {
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                            Box(Modifier.weight(1.38f).fillMaxHeight()) { main() }
                            Box(Modifier.weight(1f).fillMaxHeight()) { side() }
                        }
                    } else {
                        Box(Modifier.weight(1.1f).fillMaxWidth()) { main() }
                        Box(Modifier.weight(1f).fillMaxWidth()) { side() }
                    }
                }
            }
        }
    }
}

@Composable
private fun BoardHeader(data: Saved, now: Long, demo: Boolean, busy: Boolean, streaming: Boolean, dense: Boolean,
                        refresh: () -> Unit, exit: () -> Unit) {
    val synced = data.server?.snapshot?.fetchedAt ?: data.connections.mapNotNull { it.snapshot?.fetchedAt }.maxOrNull()
    val warning = data.connections.any { it.error.isNotEmpty() }
    val time = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }
    val stamp = synced?.let {
        if (it.localDate() != now.localDate()) it.clock(now) else Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(time)
    }
    val interval = if (data.hub == null) data.directSeconds else data.hubCadence
    val cadence = when {
        interval == 0 -> "手动刷新"
        interval == HUB_PUSH && streaming -> "实时推送"
        interval == HUB_PUSH -> "每 5 秒查询"
        else -> "每 ${intervalText(interval)}"
    }
    Row(Modifier.fillMaxWidth().height(if (dense) 45.dp else 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.brand), null, Modifier.size(if (dense) 25.dp else 34.dp))
        Spacer(Modifier.width(9.dp))
        if (!dense) {
            Text("Token Monitor", fontFamily = digits, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Spacer(Modifier.width(20.dp))
        }
        Box(Modifier.size(7.dp).background(if (warning) colors.error else mint, CircleShape))
        val info = when {
            demo -> "离线演示"
            warning -> "部分数据为缓存"
            stamp == null -> "等待同步"
            else -> "更新于 $stamp"
        }
        Text(info + if (demo || dense) "" else " · $cadence",
            modifier = Modifier.weight(1f).padding(start = 7.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (warning) colors.error else colors.onSurfaceVariant, fontSize = if (dense) 12.sp else 14.sp)
        Text(now.clock(now), fontSize = if (dense) 19.sp else 26.sp, fontFamily = digits, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        if (!demo) {
            if (busy) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else GlyphButton(R.drawable.ic_refresh, "刷新显示器", onClick = refresh)
        }
        GlyphButton(R.drawable.ic_exit_display, "退出显示器模式", onClick = exit)
    }
}

@Composable
private fun LargeNumber(value: String, modifier: Modifier, tint: Color = white, maximum: Int = 164) {
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        BasicText(value, style = TextStyle(color = tint, fontFamily = digits, fontWeight = FontWeight.Bold),
            maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(12.sp, maximum.sp, 1.sp))
    }
}

private fun Modifier.displayPanel() = clip(shape).background(Brush.linearGradient(
    listOf(Color(0xFF103D36), Color(0xFF0C2B29), Color(0xFF102324))))

@Composable
private fun TokenBoard(hub: HubUsage, now: Long, dense: Boolean) {
    var period by rememberSaveable { mutableIntStateOf(0) }
    val today = if (hub.date == now.localDate().toString()) "今日" else hub.date.takeLast(5).replace('-', '/')
    val labels = listOf(today, "本月", "累计")
    val periods = listOf(hub.today, hub.month, hub.allTime)
    val selected = periods[period]
    val end = LocalDate.parse(hub.date)
    val samples = remember(hub.days, hub.today, end) {
        val daily = hub.calendar().associateBy { it.date }
        (6L downTo 0L).map { daily[end.minusDays(it).toString()]?.usage?.tokens }
    }
    BoxWithConstraints(Modifier.fillMaxSize().displayPanel().padding(if (dense) 14.dp else 26.dp)) {
        val showChart = maxHeight > 185.dp && samples.count { it != null } >= 2
        val showTotals = maxHeight >= 140.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${labels[period]} Token", color = mint, fontSize = if (dense) 14.sp else 21.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                Segments(labels, period, compact = true) { period = it }
            }
            LargeNumber(selected?.let { grouped(it.tokens) } ?: "—", Modifier.fillMaxWidth().weight(1.3f))
            if (showChart) {
                if (!dense || period != 0) Text("近 7 日 Token", color = colors.onSurfaceVariant, fontSize = 12.sp)
                Sparkline(samples, end, Modifier.weight(1f), showDates = !dense)
            }
            if (showTotals) {
                Spacer(Modifier.height(if (dense) 8.dp else 20.dp))
                HorizontalDivider(color = white.copy(.12f))
                Spacer(Modifier.height(if (dense) 7.dp else 16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in labels.indices.filter { it != period }) {
                        Column(Modifier.weight(1f)) {
                            Text("${labels[i]} Token", color = colors.onSurfaceVariant, fontSize = if (dense) 11.sp else 14.sp)
                            LargeNumber(periods[i]?.tokens?.let(::compact) ?: "—",
                                Modifier.fillMaxWidth().height(if (dense) 28.dp else 54.dp), maximum = if (dense) 22 else 38)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("估算费用", color = colors.onSurfaceVariant, fontSize = if (dense) 11.sp else 14.sp)
                        LargeNumber(cost(selected?.cost, selected?.unpriced ?: 0, true),
                            Modifier.fillMaxWidth().height(if (dense) 28.dp else 54.dp), mint, if (dense) 22 else 38)
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectBoard(choice: Choice?, now: Long) {
    Column(Modifier.fillMaxSize().displayPanel().padding(22.dp)) {
        if (choice == null) {
            Text("当前没有可显示的额度", color = mint)
            return@Column
        }
        val account = choice.entry.account
        val item = choice.window
        Text(listOf(account.title, account.label, item.caption()).filter { it.isNotBlank() }.joinToString(" · "),
            color = mint, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        LargeNumber(if (item.elapsed(now)) "—" else item.headline(true), Modifier.weight(1f).fillMaxWidth())
        item.meterValue?.takeIf { item.meter && !item.elapsed(now) }?.let { Meter(it, mint, 10.dp) }
        Text(listOf(if (choice.entry.cached) "缓存" else "手机直查", item.resetDescription(now)).filter { it.isNotBlank() }
            .joinToString(" · "), color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun BoardQuotaLine(choice: Choice, now: Long, selected: Boolean = false, click: () -> Unit) {
    val account = choice.entry.account
    val window = choice.window
    val caption = listOf(account.title, account.label, window.caption()).filter { it.isNotBlank() }.joinToString(" · ")
    Row(Modifier.fillMaxWidth().clip(panel).clickable(onClick = click).heightIn(min = 48.dp)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Logo(account.provider, 30.dp)
        Spacer(Modifier.width(9.dp))
        Text(caption, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontSize = 14.sp, lineHeight = 18.sp, color = if (selected) mint else colors.onSurface)
        Spacer(Modifier.width(8.dp))
        Text(if (window.elapsed(now)) "—" else window.headline(true),
            color = if (choice.entry.cached || (window.percentLeft ?: 100.0) <= 20) colors.error else mint,
            fontWeight = FontWeight.Bold, fontFamily = digits, maxLines = 1)
    }
}

@Composable
private fun BoardSide(data: Saved, choice: Choice?, choices: List<Choice>, now: Long, dense: Boolean,
                      focus: (Choice) -> Unit, pick: () -> Unit) {
    val tasks = data.visibleTasks(now)
    val gap = if (dense) 8.dp else 16.dp
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
        if (data.hub != null && choice != null) {
            val canPick = choices.size > 1
            CardBody(modifier = Modifier.clip(shape).clickable(enabled = canPick, onClickLabel = "切换显示额度", onClick = pick),
                padding = if (dense) 13.dp else 22.dp) {
                val item = choice.window
                val expired = item.elapsed(now)
                val tint = if (choice.entry.cached || expired || (item.percentLeft ?: 100.0) <= 20) colors.error else mint
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val account = choice.entry.account
                            Text(listOf(account.title, account.label).filter { it.isNotBlank() }.joinToString(" · "),
                                fontWeight = FontWeight.SemiBold, fontSize = if (dense) 16.sp else 22.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (canPick) Glyph(R.drawable.ic_arrow, "切换显示额度", size = 16.dp, tint = mint)
                        }
                        Text(item.caption() + if (choice.entry.cached) " · 缓存" else "", color = colors.onSurfaceVariant,
                            fontSize = if (dense) 12.sp else 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    LargeNumber(if (expired) "—" else item.headline(true),
                        Modifier.widthIn(max = if (dense) 114.dp else 220.dp).height(if (dense) 44.dp else 80.dp), tint,
                        if (dense) 34 else 62)
                }
                item.meterValue?.takeIf { item.meter && !expired }?.let {
                    Spacer(Modifier.height(gap))
                    Meter(it, tint, if (dense) 5.dp else 8.dp)
                }
                if (item.resetsAt != null) Text(item.resetDescription(now), color = colors.onSurfaceVariant,
                    fontSize = if (dense) 11.sp else 14.sp, modifier = Modifier.padding(top = gap))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val extras = choices.filter { it != choice }
            val showOthers = data.hub != null && extras.isNotEmpty() && maxHeight >= 365.dp
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                if (data.hub != null) {
                    Column(Modifier.fillMaxWidth().weight(1f).clip(shape).background(colors.surface)
                        .padding(horizontal = if (dense) 13.dp else 22.dp).padding(top = if (dense) 10.dp else 20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("实时任务", fontWeight = FontWeight.Bold, fontSize = if (dense) 14.sp else 19.sp,
                                modifier = Modifier.weight(1f))
                            if (tasks.isNotEmpty()) Text("${tasks.count { it.status == TaskStatus.RUNNING }} 运行中",
                                color = mint, fontSize = if (dense) 12.sp else 14.sp)
                        }
                        if (tasks.isEmpty()) Text(data.taskMessage(), color = colors.onSurfaceVariant,
                            fontSize = if (dense) 12.sp else 15.sp, modifier = Modifier.padding(top = 8.dp))
                        LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = gap)) {
                            items(tasks) { task -> TaskLine(task, dense, now) }
                        }
                    }
                }
                if (showOthers || data.hub == null) {
                    Column(Modifier.fillMaxWidth().weight(if (showOthers) .96f else 1f).clip(shape).background(colors.surface)
                        .padding(horizontal = if (dense) 13.dp else 22.dp).padding(top = if (dense) 10.dp else 18.dp)) {
                        Text("其他额度", fontWeight = FontWeight.Bold, fontSize = if (dense) 15.sp else 18.sp)
                        LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = gap)) {
                            items(extras) { other -> BoardQuotaLine(other, now) { focus(other) } }
                        }
                    }
                }
            }
        }
    }
}
