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
import io.github.tokenmonitor.mobile.Alerts
import io.github.tokenmonitor.mobile.MonitorApplication
import io.github.tokenmonitor.mobile.TaskWatchService
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.data.State as MonitorState
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.explain
import io.github.tokenmonitor.mobile.updates.AppUpdates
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
internal fun MonitorApp(repo: Repository, route: Launch = Launch(),
                        updates: AppUpdates = (LocalContext.current.applicationContext as MonitorApplication).updates) {
    val state by repo.ui.collectAsStateWithLifecycle()
    MonitorTheme(state.saved.appearance) {
        MonitorContent(repo, route, state, updates)
    }
}

@Composable
private fun MonitorContent(repo: Repository, route: Launch, state: MonitorState, updates: AppUpdates) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var monitor by rememberSaveable { mutableStateOf(false) }
    var feature by rememberSaveable { mutableStateOf<Feature?>(null) }
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var detailTab by rememberSaveable { mutableStateOf(DetailTab.SESSIONS) }
    var detailPeriod by rememberSaveable { mutableStateOf("today") }
    var detailDevice by remember { mutableStateOf("") }
    val reports = rememberSaveableStateHolder()
    var detailRefresh by remember { mutableIntStateOf(0) }
    var demoRequested by rememberSaveable { mutableStateOf(false) }
    val demo = demoRequested && state.saved.connections.isEmpty()
    val sample = remember(demo) { if (demo) Examples.data(System.currentTimeMillis()) else null }
    var demoOptions by remember(demo) { mutableStateOf(MonitorOptions()) }
    val data = remember(sample, demoOptions, state.saved) {
        sample?.copy(appearance = state.saved.appearance, options = demoOptions)?.privateView() ?: state.saved
    }
    val session: EditorSession = viewModel()
    var draft by session.draft
    var choose by remember { mutableStateOf(false) }
    var widgets by rememberSaveable { mutableStateOf(false) }
    var widgetId by rememberSaveable { mutableIntStateOf(0) }
    var confirmReset by remember { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<Source?>(null) }
    var showUpdates by rememberSaveable { mutableStateOf(false) }
    fun openUpdates() {
        showUpdates = true
        if (updates.ui.value.release == null) updates.checkNow()
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val busy = state.busy.isNotEmpty()
    LaunchedEffect(repo) { repo.load() }
    val owner = LocalLifecycleOwner.current
    val sync = state.ready && !state.locked && !demo && draft == null && data.connections.any {
        if (it.source.service.isHub) data.hubCadence != 0 else data.directSeconds > 0
    }
    val watchUntil by TaskWatchService.until.collectAsStateWithLifecycle()
    LaunchedEffect(owner, repo, sync, state.hubGeneration, data.hubCadence, watchUntil) {
        if (sync && data.hubCadence == HUB_PUSH && data.server != null && watchUntil == 0L) {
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
        if (route.action in listOf(Widgets.OPEN_QUOTA, Widgets.OPEN_USAGE, Widgets.REFRESH, Widgets.SETUP,
                Alerts.OPEN_LEDGER, Alerts.OPEN_BUDGET, Alerts.OPEN_TASKS)) {
            monitor = false
            feature = if (route.action == Alerts.OPEN_BUDGET) Feature.ALERTS else null
            session.cancel()
            draft = null
            widgets = route.action == Widgets.SETUP
            widgetId = route.widgetId
            choose = false
            page = when (route.action) {
                Widgets.OPEN_QUOTA, Widgets.SETUP -> Page.QUOTA
                Alerts.OPEN_LEDGER -> { detailTab = DetailTab.LEDGER; detailPeriod = "today"; Page.DETAIL }
                Alerts.OPEN_TASKS -> { detailTab = DetailTab.SESSIONS; detailPeriod = "today"; detailDevice = ""; Page.DETAIL }
                Alerts.OPEN_BUDGET -> Page.SETTINGS
                else -> Page.HOME
            }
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
    fun update(change: (MonitorOptions) -> MonitorOptions) {
        if (demo) demoOptions = change(demoOptions)
        else runAction { repo.updateOptions(change) }
    }
    fun privacy() {
        update { it.copy(privacy = !it.privacy) }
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
        feature = null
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
    BackHandler(enabled = !monitor && draft == null && !choose && (widgets || feature != null || page != Page.HOME || demo)) {
        when {
            feature != null -> feature = null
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
    val editing = editor != null && state.saved.connections.any { it.source.id == editor.id }
    // A message from the previous save would cover the editor's bottom action.
    if (editor != null) LaunchedEffect(editor.id) { snack.currentSnackbarData?.dismiss() }
    if (!state.locked) {
        AutomaticUpdates(updates, state.saved.connections.isNotEmpty())
        if (showUpdates && !demo) UpdateSheet(updates) { showUpdates = false }
    }
    if (monitor && !noSource && !state.locked && editor == null) {
        BackHandler { monitor = false }
        DisplayBoard(data, now, demo, busy, state.streaming, { refresh() }, { monitor = false })
        return
    }
    val fullScreen = noSource || editor != null || widgets || state.locked || feature != null
    val directActions: @Composable (Source) -> Unit = { source ->
        DirectAccountActions(source, edit = { draft = source }, remove = { removeTarget = source })
    }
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
                        Header(page, data, busy, demo, now, state.streaming, ::exitDemo, { refresh() }, { choose = true }, { monitor = true }, ::privacy)
                        if (!demo && page == Page.HOME) UpdateNotice(updates, ::openUpdates)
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
                            editor != null -> ConnectionEditor(editor, editing = editing,
                                session = session, authorize = { session.authorize(repo, it) },
                                close = { session.cancel(); draft = null },
                                remove = { removeTarget = editor },
                                save = { input ->
                                    repo.connect(input)
                                    session.cancel()
                                    draft = null
                                    widgets = false
                                    now = System.currentTimeMillis()
                                    page = if (input.service.isHub) Page.HOME else Page.QUOTA
                                    val newCookie = editing && input.service == Service.CODINGPASS && input.secret.isNotBlank()
                                    message(if (newCookie) "Cookie 已更新，额度已刷新" else "连接成功，已保存到本机")
                                })
                            noSource -> Welcome(now, ::addHub, { choose = true }, { widgets = false; demoRequested = true }, appearance, ::openUpdates)
                            feature != null -> FeatureScreen(requireNotNull(feature), data, now, demo, state.alertWarning,
                                back = { feature = null }, update = ::update, message = ::message,
                                saveRules = { rules ->
                                    fun apply(current: MonitorOptions) = current.copy(
                                        alerts = if (current.privacy) rules.copy(dailyBudget = current.alerts.dailyBudget,
                                            monthlyBudget = current.alerts.monthlyBudget, wallets = current.alerts.wallets) else rules)
                                    if (demo) {
                                        demoOptions = apply(demoOptions)
                                        message("已应用到本次演示")
                                    } else runAction {
                                        repo.updateOptions(::apply)
                                        message("提醒与预算已保存")
                                        if (rules.enabled) repo.refresh()
                                    }
                                })
                            widgets -> WidgetSettings(data, now, demo, widgetId, onBack = { widgets = false },
                                pin = ::widgetPin, showContext = { enabled -> runAction { repo.showWidgetContext(enabled) } })
                            page == Page.HOME -> Overview(data, now, demo, ::addHub, { choose = true }, ::navigate) { tab, period ->
                                details(tab, period)
                            }
                            page == Page.HISTORY -> reports.SaveableStateProvider("history-${data.server?.source?.id}-${data.options.privacy}") {
                                History(data, now, ::addHub, repo, demo, detailRefresh) { date, device ->
                                    details(DetailTab.SESSIONS, date, device)
                                }
                            }
                            page == Page.DETAIL -> key(data.server?.source, demo, data.options.privacy) {
                                HubDetails(data, now, demo, repo, detailTab, detailPeriod, detailDevice, detailRefresh,
                                    ::addHub, { detailTab = it }, { detailPeriod = "today" })
                            }
                            page == Page.QUOTA -> Quotas(data, now, demo, ::pin, { choose = true },
                                { page = Page.SETTINGS }, ::manageWidgets, ::update, directActions)
                            else -> Settings(data, now, demo, state.busy, ::addHub,
                                { draft = it }, { choose = true }, ::refresh,
                                { value -> runAction { repo.schedule(value); message("刷新设置已保存") } },
                                { hub, seconds -> runAction { repo.foregroundInterval(hub, seconds); message("刷新设置已保存") } },
                                { monitor = true }, ::manageWidgets, ::exitDemo, appearance,
                                options = { OptionsCard(data, { feature = it }, ::privacy) },
                                directActions = directActions,
                                updateRow = { UpdateRow(updates, demo, ::openUpdates) })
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
    removeTarget?.let { target ->
        var removing by remember(target) { mutableStateOf(false) }
        val hub = target.service.isHub
        val name = if (!hub && target.name.isNotBlank()) "${target.service.title}「${target.name}」" else "「${target.title}」"
        Confirm(if (hub) "移除此连接？" else "删除直查账户？",
            "将清除${name}在本机的凭据、缓存、每日额度记录、固定项和余额提醒。服务器及其他设备不受影响。",
            if (removing) "处理中…" else if (hub) "移除" else "删除", { removeTarget = null }, waiting = removing) {
            removing = true
            runAction {
                try {
                    repo.remove(target.id)
                    if (draft?.id == target.id) {
                        session.cancel()
                        draft = null
                    }
                    if (repo.ui.value.saved.connections.isEmpty()) page = Page.HOME
                    message(if (hub) "已移除本机连接" else "已删除直查账户")
                } finally {
                    removeTarget = null
                }
            }
        }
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
                   refresh: () -> Unit, add: () -> Unit, monitor: () -> Unit, privacy: () -> Unit) {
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
        if (data.options.privacy || page == Page.HOME && !demo) {
            GlyphButton(R.drawable.ic_shield, if (data.options.privacy) "退出隐私模式" else "开启隐私模式",
                tint = if (data.options.privacy) colors.primary else colors.onSurfaceVariant, onClick = privacy)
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
