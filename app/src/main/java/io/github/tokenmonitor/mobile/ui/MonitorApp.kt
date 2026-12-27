package io.github.tokenmonitor.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.data.State as MonitorState
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.explain
import io.github.tokenmonitor.mobile.widget.Launch
import io.github.tokenmonitor.mobile.widget.Widgets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

internal enum class Page(val title: String, val icon: Int) {
    HOME("概览", R.drawable.ic_home), HISTORY("趋势", R.drawable.ic_trend),
    DETAIL("明细", R.drawable.ic_layers),
    QUOTA("额度", R.drawable.ic_wallet), SETTINGS("设置", R.drawable.ic_tune)
}

@Composable
internal fun MonitorApp(repo: Repository, route: Launch = Launch()) {
    val state by repo.ui.collectAsStateWithLifecycle()
    MonitorTheme(state.saved.appearance) {
        MonitorContent(repo, route, state)
    }
}

@Composable
private fun MonitorContent(repo: Repository, route: Launch, state: MonitorState) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var monitor by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var detailTab by rememberSaveable { mutableStateOf(DetailTab.SESSIONS) }
    var detailPeriod by rememberSaveable { mutableStateOf("today") }
    var detailDevice by remember { mutableStateOf("") }
    val reports = rememberSaveableStateHolder()
    var detailRefresh by remember { mutableIntStateOf(0) }
    var demoRequested by rememberSaveable { mutableStateOf(false) }
    val demo = demoRequested && state.saved.connections.isEmpty()
    val sample = remember(demo) { if (demo) Examples.data(System.currentTimeMillis()) else null }
    val data = sample?.copy(appearance = state.saved.appearance) ?: state.saved
    val session: EditorSession = viewModel()
    var draft by session.draft
    var choose by remember { mutableStateOf(false) }
    var widgets by rememberSaveable { mutableStateOf(false) }
    var widgetId by rememberSaveable { mutableIntStateOf(0) }
    var confirmReset by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val busy = state.busy.isNotEmpty()
    LaunchedEffect(repo) { repo.load() }
    val owner = LocalLifecycleOwner.current
    val sync = state.ready && !state.locked && !demo && draft == null && data.connections.any {
        if (it.source.service.isHub) data.hubCadence != 0 else data.directSeconds > 0
    }
    LaunchedEffect(owner, repo, sync, data.server?.source, data.hubCadence) {
        if (sync && data.hubCadence == HUB_PUSH && data.server != null) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { repo.watchHub() }
        }
    }
    LaunchedEffect(owner, repo, sync, demo, monitor) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val tick = System.currentTimeMillis()
                now = tick
                if (sync) launch {
                    try { repo.refresh(foregroundAt = tick) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Preserve the last available data. */ }
                }
                delay(if (monitor || sync) 1000L else 15_000L)
            }
        }
    }
    LaunchedEffect(route) {
        if (route.action in listOf(Widgets.OPEN_QUOTA, Widgets.OPEN_USAGE, Widgets.REFRESH, Widgets.SETUP)) {
            monitor = false
            session.cancel()
            draft = null
            widgets = route.action == Widgets.SETUP
            widgetId = route.widgetId
            choose = false
            page = if (route.action in listOf(Widgets.OPEN_QUOTA, Widgets.SETUP)) Page.QUOTA else Page.HOME
        }
    }

    fun message(value: String) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            snack.showSnackbar(value)
        }
    }
    fun runAction(block: suspend () -> Unit) {
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message(e.explain()) }
        }
    }
    fun addHub() { draft = data.server?.source ?: Source(Service.HUB) }
    fun details(tab: DetailTab, period: String = "today", device: String = "") {
        detailTab = tab
        detailPeriod = period
        detailDevice = device
        page = Page.DETAIL
    }
    fun navigate(next: Page) {
        if (next == Page.DETAIL && page != next) details(detailTab)
        else page = next
    }
    LaunchedEffect(session.connected) {
        if (session.connected) {
            draft = null
            widgets = false
            page = Page.QUOTA
            session.cancel()
            message("已登录 ChatGPT，额度已更新")
        }
    }
    fun exitDemo() {
        demoRequested = false
        widgets = false
        page = Page.HOME
    }
    fun refresh(id: String? = null) {
        if (busy || demo) return
        runAction {
            repo.refresh(id)
            now = System.currentTimeMillis()
            detailRefresh++
            val issues = repo.ui.value.saved.connections.filter { (id == null || it.source.id == id) && it.error.isNotEmpty() }
            message(if (issues.isEmpty()) "数据已刷新" else "${issues.size} 个连接刷新失败，可在设置中检查")
        }
    }
    fun pin(value: Pin?) {
        if (demo) return message("演示模式不会更改桌面数据")
        runAction {
            repo.pin(value)
            message(if (value == null) "已恢复自动选择" else "已设为桌面额度")
        }
    }
    fun widgetPin(id: Int, value: Pin?) {
        if (id == 0) return pin(value)
        if (demo) return message("演示模式不会更改桌面数据")
        runAction {
            repo.pinWidget(id, value, Widgets.installed(context).map { it.id }.toSet())
            message(if (value == null) "此组件已跟随默认选择" else "已更新此小组件")
        }
    }
    fun manageWidgets() {
        widgetId = 0
        widgets = true
    }
    BackHandler(enabled = !monitor && draft == null && !choose && (widgets || page != Page.HOME || demo)) {
        when {
            widgets -> widgets = false
            page == Page.DETAIL && detailPeriod !in periodKeys -> page = Page.HISTORY
            page != Page.HOME -> page = Page.HOME
            demo -> exitDemo()
        }
    }
    if (!state.ready) {
        Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
            MonitorMark(62.dp)
        }
        return
    }
    val noSource = data.connections.isEmpty()
    val editor = draft
    if (monitor && !noSource && !state.locked && editor == null) {
        BackHandler { monitor = false }
        DisplayBoard(data, now, demo, busy, state.streaming, { refresh() }, { monitor = false })
        return
    }
    val fullScreen = noSource || editor != null || widgets || state.locked
    val appearance: @Composable () -> Unit = {
        AppearanceCard(data.appearance,
            onTheme = { theme -> runAction { repo.updateAppearance { it.copy(theme = theme) } } },
            onAnime = { enabled -> runAction { repo.updateAppearance { it.copy(animeMode = enabled) } } })
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val rail = maxWidth >= 600.dp && !fullScreen
        Row(Modifier.fillMaxSize()) {
            if (rail) SideNavigation(page, ::navigate)
            Scaffold(
                containerColor = colors.background,
                contentColor = colors.onSurface,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snack) },
                topBar = {
                    if (!fullScreen) Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                        Header(page, data, busy, demo, now, state.streaming, ::exitDemo, { refresh() }, { choose = true }, { monitor = true })
                        if (state.warning.isNotBlank()) Notice(state.warning, Modifier.padding(horizontal = 18.dp), warn = true)
                    }
                },
                bottomBar = {
                    if (!fullScreen && !rail) Navigation(page, ::navigate)
                },
            ) { inset ->
                Box(Modifier.fillMaxSize().padding(inset).consumeWindowInsets(inset), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = if (editor != null || state.locked) 640.dp else 1320.dp).fillMaxSize()) {
                        when {
                            state.locked -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                                Notice(state.warning, warn = true)
                                Spacer(Modifier.height(20.dp))
                                Primary("重试") { runAction { repo.retryLoad() } }
                                TextButton(onClick = { confirmReset = true }) { Text("清除本机数据", color = colors.error) }
                            }
                            editor != null -> ConnectionEditor(editor,
                                editing = state.saved.connections.any { it.source.id == editor.id },
                                session = session, authorize = { session.authorize(repo, it) },
                                close = { session.cancel(); draft = null },
                                remove = {
                                    repo.remove(editor.id)
                                    session.cancel()
                                    draft = null
                                    if (repo.ui.value.saved.connections.isEmpty()) page = Page.HOME
                                    message("已移除本机连接")
                                },
                                save = { input ->
                                    repo.connect(input)
                                    session.cancel()
                                    draft = null
                                    widgets = false
                                    now = System.currentTimeMillis()
                                    page = if (input.service.isHub) Page.HOME else Page.QUOTA
                                    message("连接成功，已保存到本机")
                                })
                            noSource -> Welcome(::addHub, { choose = true }, { widgets = false; demoRequested = true }, appearance)
                            widgets -> WidgetSettings(data, now, demo, widgetId, onBack = { widgets = false },
                                pin = ::widgetPin, showContext = { enabled -> runAction { repo.showWidgetContext(enabled) } })
                            page == Page.HOME -> Overview(data, now, demo, ::addHub, { choose = true }, ::navigate) { tab, period ->
                                details(tab, period)
                            }
                            page == Page.HISTORY -> reports.SaveableStateProvider("history-${data.server?.source?.id}") {
                                History(data, now, ::addHub, repo, demo, detailRefresh) { date, device ->
                                    details(DetailTab.SESSIONS, date, device)
                                }
                            }
                            page == Page.DETAIL -> key(data.server?.source, demo) {
                                HubDetails(data, now, demo, repo, detailTab, detailPeriod, detailDevice, detailRefresh,
                                    ::addHub, { detailTab = it }, { detailPeriod = "today" })
                            }
                            page == Page.QUOTA -> Quotas(data, now, demo, ::pin, { choose = true },
                                { page = Page.SETTINGS }, ::manageWidgets)
                            else -> Settings(data, now, demo, state.busy, ::addHub,
                                { draft = it }, { choose = true }, ::refresh,
                                { value -> runAction { repo.schedule(value); message("刷新设置已保存") } },
                                { hub, seconds -> runAction { repo.foregroundInterval(hub, seconds); message("刷新设置已保存") } },
                                { monitor = true }, ::manageWidgets, ::exitDemo, appearance)
                        }
                    }
                }
            }
        }
    }
    if (choose) ServicePicker({ choose = false }) {
        choose = false
        draft = Source(it)
    }
    if (confirmReset) Confirm("清除本机数据？", "会删除已保存的账号、密钥和缓存，不影响服务器上的数据。",
        "清除", { confirmReset = false }) {
        confirmReset = false
        runAction { repo.reset() }
    }
}

@Composable
private fun Navigation(page: Page, change: (Page) -> Unit) {
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = .7f))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = 66.dp).selectableGroup()
            .padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Page.entries.forEach { entry ->
                val active = page == entry
                val tone = if (active) colors.primary else colors.onSurfaceVariant
                Column(Modifier.weight(1f).clip(panel).selectable(active, role = Role.Tab, onClick = { change(entry) })
                    .padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(52.dp, 31.dp)
                        .background(if (active) colors.primaryContainer else colors.surface, CircleShape),
                        contentAlignment = Alignment.Center) { Glyph(entry.icon, size = 21.dp, tint = tone) }
                    Text(entry.title, fontSize = 11.sp, lineHeight = 17.sp,
                        color = tone, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun Header(page: Page, data: Saved, busy: Boolean, demo: Boolean, now: Long, streaming: Boolean, exit: () -> Unit,
                   refresh: () -> Unit, add: () -> Unit, monitor: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 9.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (page == Page.HOME) {
            MonitorMark(38.dp)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(when (page) {
                Page.HOME -> "Token Monitor"
                Page.HISTORY -> "用量趋势"
                Page.DETAIL -> "Hub 明细"
                Page.QUOTA -> "账户额度"
                Page.SETTINGS -> "设置"
            }, fontFamily = if (page == Page.HOME) digits else FontFamily.Default,
                fontWeight = FontWeight.Bold, maxLines = 1, fontSize = if (page == Page.HOME) 20.sp else 23.sp,
                letterSpacing = (-.5).sp, color = colors.onBackground, overflow = TextOverflow.Ellipsis)
            if (page == Page.HOME) {
                val warning = data.connections.any { it.error.isNotEmpty() }
                val last = data.connections.mapNotNull { it.snapshot?.fetchedAt }.maxOrNull()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(if (warning) colors.error else colors.primary, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(when {
                        demo -> "仅显示示例数据"
                        busy -> "正在刷新…"
                        warning -> "部分数据未更新"
                        streaming -> "Hub 实时推送"
                        last != null -> "更新于 ${last.clock(now)}"
                        else -> "等待更新"
                    }, color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }
        if (page == Page.HOME) GlyphButton(R.drawable.ic_screen, "显示器模式", onClick = monitor)
        if (demo) {
            TextButton(onClick = exit) { Text("退出演示", fontSize = 13.sp) }
        } else {
            if (page == Page.QUOTA) GlyphButton(R.drawable.ic_plus, "添加账户", onClick = add)
            if (busy) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else GlyphButton(R.drawable.ic_refresh, "刷新全部", onClick = refresh)
        }
    }
}
