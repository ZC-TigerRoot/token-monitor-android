package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import java.time.LocalDate
import kotlin.math.min

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Welcome(now: Long, connect: () -> Unit, direct: () -> Unit, sample: () -> Unit, appearance: @Composable () -> Unit,
                     updates: () -> Unit) {
    var customize by rememberSaveable { mutableStateOf(false) }
    if (customize) DetailSheet("外观", { customize = false }) { appearance() }
    @Composable
    fun Intro() {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonitorMark(42.dp)
                Spacer(Modifier.width(12.dp))
                Text("Token Monitor", fontFamily = digits, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-.6).sp, modifier = Modifier.weight(1f))
                GlyphButton(R.drawable.ic_palette, "外观设置", tint = colors.primary) { customize = true }
            }
            Spacer(Modifier.height(32.dp))
            Text("随时查看用量和额度", fontSize = 28.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold,
                letterSpacing = (-.8).sp)
            Text("从已有的 Hub 同步每日用量，或直接查询服务商的剩余额度。两种方式可以一起使用。",
                fontSize = 15.sp, color = colors.onSurfaceVariant, lineHeight = 24.sp, modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(24.dp))
        }
    }
    @Composable
    fun Example() {
        val today = remember { LocalDate.now() }
        Column(Modifier.fillMaxWidth().heroSurface().padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("今日 Token", fontSize = 14.sp, color = palette.highlight)
                Spacer(Modifier.weight(1f))
                Pill("示例数据", palette.muted, white.copy(.12f))
            }
            Text("1,284,690", fontSize = 39.sp, fontFamily = digits, fontWeight = FontWeight.Bold, color = white,
                letterSpacing = (-1.6).sp, maxLines = 1)
            Spacer(Modifier.height(12.dp))
            Sparkline(listOf(55L, 69L, 41L, 80L, 60L, 108L, 92L), today, Modifier.height(52.dp), showDates = false)
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = white.copy(.16f))
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (LocalAppearance.current.animeMode) Logo("codex", 26.dp)
                else Glyph(R.drawable.tool_codex, size = 20.dp, tint = white)
                Spacer(Modifier.width(8.dp))
                Text("Codex", color = white, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                Text("5 小时剩余 ", color = palette.muted, fontSize = 12.sp)
                Text("73%", fontFamily = digits, color = palette.highlight, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    @Composable
    fun ColumnScope.Actions() {
        Spacer(Modifier.height(26.dp))
        Primary("连接同步服务器", icon = R.drawable.ic_cloud, onClick = connect)
        Spacer(Modifier.height(12.dp))
        Secondary("添加直查账户", icon = R.drawable.ic_key, onClick = direct)
        Spacer(Modifier.height(6.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = sample) { Text("先看离线演示", color = colors.onSurfaceVariant) }
            ResetForecastButton(now, demo = false)
            TextButton(onClick = updates) { Text("检查更新", color = colors.onSurfaceVariant) }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            Glyph(R.drawable.ic_shield, size = 15.dp)
            Spacer(Modifier.width(5.dp))
            Text("凭据在本机加密保存", fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
            contentAlignment = if (wide) Alignment.Center else Alignment.TopCenter) {
            if (wide) {
                Row(Modifier.widthIn(max = 1060.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    Box(Modifier.weight(1f)) { Example() }
                    Column(Modifier.weight(1f)) { Intro(); Actions() }
                }
            } else {
                Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()) { Intro(); Example(); Actions() }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Overview(data: Saved, now: Long, demo: Boolean, connect: () -> Unit, add: () -> Unit,
                      page: (Page) -> Unit, details: (DetailTab, String) -> Unit) {
    var period by rememberSaveable(data.options.initialPeriod) { mutableIntStateOf(data.options.initialPeriod) }
    val hub = data.hub
    val server = data.server
    val readings = data.readings
    val budgets = data.budgets(now)
    val usage = hub?.let {
        val raw = it.period(periodKeys[period])
        remember(raw, it.preferences) { raw?.presentModels(it.preferences) }
    }
    val visible = data.options.panels.filter {
        when (it) {
            Panel.TASKS -> hub != null && server?.source?.publicStats == false
            Panel.BUDGET -> budgets.isNotEmpty()
            Panel.BREAKDOWN -> hub != null || !demo
            else -> true
        }
    }.ifEmpty { listOf(Panel.TOTAL) }
    val split = (visible.size + 1) / 2
    val card: @Composable (Panel) -> Unit = { slot ->
        when (slot) {
            Panel.TOTAL -> if (hub != null) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    Hero(hub, period, usage, maxWidth >= 440.dp, { period = it }) { page(Page.HISTORY) }
                }
            } else {
                val selection = data.selected(now)
                if (selection != null) DirectHero(selection, now) { page(Page.QUOTA) }
                else Empty(R.drawable.ic_wallet, "暂无可用窗口", "查看账户信息或重新选择要显示的额度。", "查看额度") { page(Page.QUOTA) }
            }
            Panel.TASKS -> TaskPanel(data, now) { details(DetailTab.SESSIONS, "today") }
            Panel.BUDGET -> BudgetCard(budgets, !server?.error.isNullOrEmpty())
            Panel.QUOTAS -> {
                FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("额度概览", fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.CenterVertically))
                    ResetForecastButton(now, demo)
                    TextButton(onClick = { page(Page.QUOTA) }, contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp),
                        modifier = Modifier.heightIn(min = 34.dp).align(Alignment.CenterVertically)) {
                        Text("全部额度", fontSize = 13.sp)
                        Glyph(R.drawable.ic_arrow, size = 15.dp, tint = colors.primary)
                    }
                }
                if (readings.isEmpty()) {
                    Empty(R.drawable.ic_wallet, "还没有额度数据", "可在电脑的 Token Monitor 开启额度检测并同步，也可以在这里添加直查账户。", "添加直查账户", add)
                } else {
                    val chosen = data.selected(now).takeIf { data.pin != null || data.options.order == QuotaOrder.DEFAULT }
                    val groups = data.accountGroups(now)
                    val sorted = if (chosen == null || data.options.order == QuotaOrder.CUSTOM) groups else groups.sortedByDescending { row ->
                        row.readings.any { it.account.id == chosen.entry.account.id }
                    }
                    CardBody(Modifier.clickable { page(Page.QUOTA) }, padding = 0.dp) {
                        sorted.take(3).forEachIndexed { i, group ->
                            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = colors.outlineVariant)
                            val fixed = chosen?.takeIf { data.pin != null && group.readings.any { r -> r.account.id == it.entry.account.id } }
                            val focus = fixed ?: group.focus ?: group.choices.firstOrNull()
                            BriefQuota(focus?.entry ?: group.primary, focus?.window, now)
                        }
                    }
                }
            }
            Panel.BREAKDOWN -> {
                if (hub != null) {
                    val key = listOf("today", "month", "allTime")[period]
                    val devices = hub.devices.mapNotNull { row -> row.periods[key]?.let { Pair(row, it) } }
                    if (usage != null) {
                        BreakdownPanel(usage, devices)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Secondary("用量拆分", Modifier.weight(1f)) { details(DetailTab.USAGE, key) }
                            if (server?.source?.publicStats == false)
                                Secondary("项目排行", Modifier.weight(1f)) { details(DetailTab.PROJECTS, key) }
                        }
                    }
                    if (hub.devices.isNotEmpty() && hub.devices.all { it.stale })
                        Notice("所有设备都已停止上报，当前显示 Hub 最后收到的记录", warn = true)
                } else if (!demo) {
                    Spacer(Modifier.height(4.dp))
                    Empty(R.drawable.ic_cloud, "查看每日 Token 和费用", "连接电脑正在使用的 Hub，汇总不同设备的用量。直查账户会保留在手机上。", "连接同步服务器", connect)
                }
            }
        }
    }
    val first: @Composable ColumnScope.() -> Unit = {
        if (data.options.privacy) Notice("隐私模式已开启。点右上角盾牌恢复显示。")
        if (server != null && server.error.isNotBlank()) Notice("Hub 未更新，以下为缓存。${server.error}", warn = true)
        if (hub != null && hub.date != now.localDate().toString()) Notice("Hub 统计日期为 ${hub.date}，请检查时区或刷新数据", warn = true)
        if (hub?.mixedDates == true) Notice("设备的统计日期不同，汇总用量按手机日期展示。")
        visible.take(split).forEach { key(it) { card(it) } }
    }
    if (visible.size == 1) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = first)
    } else AdaptivePanels(first = first, second = {
        visible.drop(split).forEach { key(it) { card(it) } }
    })
}

@Composable
internal fun Modifier.heroSurface(): Modifier {
    val theme = palette
    return clip(RoundedCornerShape(26.dp)).background(theme.hero).drawBehind {
        drawCircle(Brush.radialGradient(listOf(theme.swatch.copy(alpha = .13f), Color.Transparent),
            Offset(size.width, 0f), size.width * .82f), radius = size.width,
            center = Offset(size.width, 0f))
    }
}

@Composable
private fun Hero(hub: HubUsage, period: Int, usage: Usage?, roomy: Boolean, select: (Int) -> Unit, trends: () -> Unit) {
    Column(Modifier.fillMaxWidth().heroSurface().padding(horizontal = 19.dp, vertical = 17.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Token 用量", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = palette.muted,
                modifier = Modifier.weight(1f))
            Row(Modifier.clip(CircleShape).background(white.copy(.09f)).padding(3.dp)) {
                listOf("今日", "本月", "累计").forEachIndexed { i, text ->
                    Box(Modifier.clip(CircleShape).background(if (period == i) palette.highlight else Color.Transparent)
                        .clickable { select(i) }.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(text, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold,
                            color = if (period == i) palette.ink else palette.muted)
                    }
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        val tokenText = usage?.let { grouped(it.tokens) } ?: "—"
        Text(tokenText, color = white, fontSize = when {
            roomy && tokenText.length <= 11 -> 54.sp
            tokenText.length <= 10 -> 39.sp
            tokenText.length <= 13 -> 32.sp
            else -> 24.sp
        }, letterSpacing = (-1.6).sp, fontFamily = digits, fontWeight = FontWeight.Bold, maxLines = 1)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (usage == null) "该周期暂无数据" else "估算费用", fontSize = 13.sp, color = palette.muted)
            if (usage != null) {
                Text(cost(usage.cost, usage.unpriced), color = palette.highlight, fontSize = 15.sp, fontFamily = digits,
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 7.dp))
            }
            Spacer(Modifier.weight(1f))
            if ((hub.deviceCount ?: hub.devices.size) > 0) {
                Glyph(R.drawable.ic_screen, size = 13.dp, tint = palette.muted)
                Text(" ${hub.deviceCount ?: hub.devices.size} 台设备", fontSize = 12.sp, color = palette.muted)
            }
        }
        usage?.models?.referenceSubtotal()?.let {
            Text("DeepSeek 参考 ${it.range}（未计入合计）", color = palette.muted,
                fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
        val end = LocalDate.parse(hub.date)
        val week = remember(hub) {
            val daily = hub.calendar().associateBy { it.date }
            (6L downTo 0L).map { daily[end.minusDays(it).toString()]?.usage?.tokens }
        }
        if (week.count { it != null } > 1) {
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "查看每日趋势", onClick = trends)) {
                if (period != 0) Text("近 7 日 Token", fontSize = 11.sp, color = palette.highlight)
                Sparkline(week, end, Modifier.height(if (roomy) 96.dp else 60.dp))
            }
        }
        if (roomy && usage != null && (usage.output != null || usage.cacheRead != null)) {
            HorizontalDivider(Modifier.padding(vertical = 16.dp), color = white.copy(.14f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                for ((label, value) in listOf("输出 Token" to usage.output, "缓存读取" to usage.cacheRead)) {
                    if (value != null) Column(Modifier.weight(1f)) {
                        Text(label, color = palette.muted, fontSize = 12.sp)
                        Text(grouped(value), color = white, fontFamily = digits, fontSize = 20.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        usage?.timing?.let { timing ->
            val rates = listOfNotNull(timing.perSecond?.let { "输出 ${rate(it)} tok/s" },
                timing.perMinute?.let { "消耗 ${compact(it.toLong())} tok/min" })
            if (rates.isNotEmpty()) Text(rates.joinToString("  ·  "), fontSize = 12.sp, color = palette.highlight,
                modifier = Modifier.padding(top = 8.dp))
        }
        if ((usage?.unpriced ?: 0) > 0) {
            Text("部分模型没有定价，费用仅含已计价部分", fontSize = 11.sp, color = palette.highlight)
        }
    }
}

@Composable
private fun DirectHero(choice: Choice, now: Long, open: () -> Unit) {
    val window = choice.window
    Column(Modifier.fillMaxWidth().heroSurface().clickable(onClick = open).padding(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val account = choice.entry.account
            Text(listOf(account.title, account.label).filter { it.isNotBlank() }.joinToString(" · "),
                fontWeight = FontWeight.SemiBold, color = white,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Pill(if (choice.entry.cached) "缓存" else "手机直查", palette.highlight, white.copy(.1f))
        }
        Spacer(Modifier.height(12.dp))
        Text(if (window.elapsed(now)) "待刷新" else window.headline(), color = white, fontFamily = digits,
            fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.7).sp)
        Text(listOf(window.caption(), window.resetDescription(now)).filter { it.isNotEmpty() }.joinToString(" · "),
            color = palette.highlight, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
internal fun Sparkline(samples: List<Long?>, end: LocalDate, modifier: Modifier = Modifier, showDates: Boolean = true) {
    val theme = palette
    val peak = samples.filterNotNull().maxOrNull()?.coerceAtLeast(1) ?: 1
    Canvas(modifier.fillMaxWidth().defaultMinSize(minHeight = if (showDates) 60.dp else 52.dp)
        .semantics { contentDescription = "近七日 Token 趋势" }) {
        val inset = 6.dp.toPx()
        val step = (size.width - 2 * inset) / (samples.lastIndex.coerceAtLeast(1))
        val bottom = size.height - 4.dp.toPx()
        val usable = bottom - 8.dp.toPx()
        val points = samples.mapIndexed { i, value -> value?.let {
            Offset(inset + step * i, bottom - usable * it.toFloat() / peak)
        } }
        for (n in 1..3) {
            val y = bottom - usable * n / 3
            drawLine(white.copy(alpha = .08f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 8f)))
        }
        val brush = Brush.verticalGradient(listOf(theme.highlight.copy(.30f), theme.highlight.copy(.01f)))
        for ((i, p) in points.withIndex()) {
            if (p == null) continue
            val prev = points.getOrNull(i - 1)
            if (prev != null) {
                val line = Path().apply {
                    moveTo(prev.x, prev.y)
                    cubicTo(prev.x + step * .42f, prev.y, p.x - step * .42f, p.y, p.x, p.y)
                }
                drawPath(line, theme.highlight, style = Stroke(2.35.dp.toPx(), cap = StrokeCap.Round))
                line.lineTo(p.x, size.height)
                line.lineTo(prev.x, size.height)
                line.close()
                drawPath(line, brush)
            } else if (points.getOrNull(i + 1) == null) drawCircle(theme.highlight, 2.8.dp.toPx(), p)
            if (i == points.lastIndex) {
                drawCircle(theme.highlight.copy(.2f), 6.dp.toPx(), p)
                drawCircle(theme.ink, 4.dp.toPx(), p)
                drawCircle(theme.highlight, 3.dp.toPx(), p)
            }
        }
    }
    if (showDates) {
        Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            samples.forEachIndexed { i, _ ->
                val date = end.minusDays((samples.lastIndex - i).toLong())
                Text("${date.monthValue}/${date.dayOfMonth}", fontSize = 10.sp,
                    color = if (i == samples.lastIndex) theme.highlight else theme.muted)
            }
        }
    }
}

@Composable
internal fun BreakdownPanel(
    usage: Usage, devices: List<Pair<Device, Breakdown>> = emptyList(), title: String = "用量分布",
) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var showAll by remember { mutableStateOf(false) }
    val options = if (devices.isNotEmpty()) listOf("工具", "模型", "设备") else listOf("工具", "模型")
    val index = min(selected, options.lastIndex)
    if (usage.clients.isEmpty() && usage.models.isEmpty() && devices.isEmpty()) return
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Segments(options, index, compact = true) { selected = it; showAll = false }
    }
    CardBody {
        val entries = when (index) {
            0 -> usage.clients
            1 -> usage.models
            else -> devices.map { it.second }.sortedByDescending { it.tokens }
        }
        if (entries.isEmpty()) Text("服务器未提供该项明细", color = colors.onSurfaceVariant, fontSize = 14.sp)
        entries.take(if (showAll) entries.size else 5).forEachIndexed { i, row ->
            if (i > 0) Spacer(Modifier.height(16.dp))
            val label = if (index == 0) displayName(row.name) else row.name
            val device = if (index == 2) devices.find { it.second === row }?.first else null
            val key = when (index) { 0 -> row.name; 1 -> "model"; else -> "device" }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(key, 36.dp, model = if (index == 1) row.name else null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
                        Text(compact(row.tokens), fontSize = 14.sp, fontFamily = digits, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                    Meter(if (usage.tokens > 0) row.tokens.toDouble() / usage.tokens * 100 else 0.0, brandColor(key), 4.dp)
                    Row(Modifier.padding(top = 4.dp)) {
                        val note = if (device == null) grouped(row.tokens) + " Token"
                            else listOf(device.platform, if (device.stale) "上报已过期" else "已上报").filter { it.isNotBlank() }.joinToString(" · ")
                        Text(note, fontSize = 11.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                        row.costLabel()?.let { Text(it, fontSize = 11.sp, color = colors.onSurfaceVariant) }
                    }
                }
            }
        }
        if (entries.size > 5) TextButton(onClick = { showAll = !showAll }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (showAll) "收起" else "查看全部 ${entries.size} 项")
        }
    }
}
