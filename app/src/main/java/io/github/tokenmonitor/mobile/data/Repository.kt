package io.github.tokenmonitor.mobile.data

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

internal data class State(
    val ready: Boolean = false,
    val saved: Saved = Saved(),
    val busy: Set<String> = emptySet(),
    val streaming: Boolean = false,
    val locked: Boolean = false,
    val warning: String = "",
    val alertWarning: String = "",
    val hubGeneration: Int = 0,
)

/** The app and WorkManager share a single owner. Never hold the storage lock during network I/O. */
internal class Repository(
    private val storage: Storage,
    private val api: Fetcher,
    private val send: (List<Signal>) -> Unit,
    private val publish: (Saved) -> Unit,
) {
    constructor(storage: Storage, api: Fetcher, publish: (Saved) -> Unit = {}) : this(storage, api, {}, publish)

    private val state = MutableStateFlow(State())
    val ui = state.asStateFlow()
    private val lock = Mutex()
    private data class Attempt(val at: Long, val retryAfter: Long = 0)
    private val attempts = mutableMapOf<String, Attempt>()
    private var data = Saved()
    private var hubGeneration = 0
    private val taskTracker = TaskTracker()
    private val streamLock = Mutex()
    private var ledgerAttempt: Pair<String, Long>? = null
    private val permits = Semaphore(3)

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (state.value.ready) return@withLock
            try {
                data = storage.read()
                expose()
            } catch (e: Exception) {
                state.value = State(ready = true, locked = true, warning = "无法解密本机数据。请先解锁手机并重试，或清除本机配置后重新连接。")
            }
        }
    }

    suspend fun retryLoad() {
        lock.withLock { if (state.value.locked) state.value = State() }
        load()
    }

    private fun expose(publishWidgets: Boolean = true, projected: Saved? = null) {
        // UI and widget projections do not contain credentials.
        val safe = (projected ?: data.forDisplay()).copy(alerts = AlertMemory()).privateView()
        val warning = if (!publishWidgets) state.value.warning else try {
            publish(safe)
            ""
        } catch (_: Exception) {
            "本机已保存，桌面或后台刷新未更新，请稍后重试"
        }
        state.update { it.copy(ready = true, saved = safe, warning = warning, locked = false, hubGeneration = hubGeneration) }
    }

    private fun checkReady() {
        if (!state.value.ready || state.value.locked) throw Problem("本机存储尚未就绪")
    }

    private fun commit(updated: Saved, refreshed: String? = null, ledger: Ledger? = null) {
        checkReady()
        val now = System.currentTimeMillis()
        val projected = updated.forDisplay()
        val result = if (refreshed != null && updated.options.alerts.enabled)
            projected.evaluate(now, refreshed, ledger) else null
        val next = if (result == null) updated else updated.copy(alerts = result.state)
        try {
            storage.write(next)
        } catch (_: Exception) {
            throw Problem("无法安全保存数据，请检查手机存储和锁屏设置")
        }
        val replaced = data.server?.source !== next.server?.source
        if (replaced) hubGeneration++
        if (replaced || !next.options.alerts.taskAlerts) taskTracker.clear()
        if (data.server?.source !== next.server?.source || data.options.alerts.renewals != next.options.alerts.renewals) {
            ledgerAttempt = null
            state.update { it.copy(alertWarning = "") }
        }
        data = next
        expose(projected = projected)
        if (refreshed != null) dispatch(refreshed, result?.events.orEmpty(), now)
    }

    private fun dispatch(id: String, other: List<Signal>, now: Long) {
        if (!data.options.alerts.enabled) return
        val tasks = if (id == data.server?.source?.id) taskTracker.observe(data, now) else emptyList()
        if (other.isEmpty() && tasks.isEmpty()) return
        try { send(other + tasks) }
        catch (_: Exception) { state.update { it.copy(alertWarning = "系统通知未能送达，请检查通知权限和类别设置。") } }
    }

    suspend fun signIn(
        draft: Source, session: ChatGptOAuth.Session = ChatGptOAuth.Session(), showCode: (String) -> Unit,
    ) {
        require(draft.service == Service.CODEX)
        val oauth = api.oauth()
        val source = oauth.login(draft, session, showCode)
        currentCoroutineContext().ensureActive()
        connect(source) { selected -> oauth.verifyUsage(session) { verify(selected) } }
    }

    private suspend fun verify(source: Source) = permits.withPermit { api.fetch(source, null) }

    suspend fun connect(draft: Source) = connect(draft, ::verify)

    private suspend fun connect(draft: Source, check: suspend (Source) -> Snapshot): Unit = withContext(Dispatchers.IO) {
        load()
        val before = lock.withLock {
            checkReady()
            data.connections.find { it.source.id == draft.id }?.source
        }
        val reuse = before != null && draft.secret.isBlank() && !draft.publicStats
        val selected = if (reuse) {
            requireNotNull(before)
            val value = draft.copy(secret = before.secret, refreshToken = before.refreshToken, oauthUserId = before.oauthUserId,
                expiresAt = before.expiresAt, oauthAccountKey = before.oauthAccountKey).normalized()
            if (!value.sameDestination(before)) throw Problem("地址或账户已更换，请重新填写密钥")
            value
        } else draft.normalized()
        val snapshot = check(selected)
        currentCoroutineContext().ensureActive()
        lock.withLock {
            // A removed or replaced source must not be revived by a late connection check.
            val index = data.connections.indexOfFirst { it.source.id == selected.id }
            val current = data.connections.getOrNull(index)
            if (current?.source != before) throw Problem("此连接已更改，请重新打开设置")
            if (selected.service.isHub && data.server != null && index == -1) throw Problem("已有同步服务器，请编辑原连接")
            val sameAccount = when {
                before == null || !before.sameDestination(selected) -> false
                selected.service == Service.CODINGPASS -> {
                    val key = current?.snapshot?.accounts?.singleOrNull()?.profileKey
                    if (key.isNullOrBlank()) before.secret == selected.secret
                    else key == snapshot.accounts.singleOrNull()?.profileKey
                }
                before.copy(name = selected.name, monthlyGrant = selected.monthlyGrant) == selected -> true
                // A GLM Team pool is keyed by its organization and project, independent of API key rotation.
                selected.service == Service.GLM_TEAM -> true
                // Different users may belong to the same ChatGPT workspace.
                selected.codexOAuth -> selected.accountId.isNotBlank() && selected.oauthUserId.isNotBlank() &&
                    before.oauthUserId == selected.oauthUserId
                else -> false
            }
            val connection = Connection(selected, snapshot).withRecordsFrom(current.takeIf { sameAccount })
            val list = data.connections.toMutableList()
            if (index < 0) list.add(connection) else list[index] = connection
            val next = if (sameAccount) data else data.withoutPins(selected.id)
            commit(next.copy(connections = list), selected.id)
            attempts[selected.id] = Attempt(snapshot.fetchedAt)
        }
    }

    private fun Saved.withoutPins(id: String) = copy(
        pin = pin?.takeUnless { it.accountId.substringBefore('/') == id },
        widgetPins = widgetPins.filterValues { it.accountId.substringBefore('/') != id },
        widgetContext = widgetContext && server?.source?.id != id,
        options = options.copy(
            customOrder = options.customOrder.filterNot { it.substringBefore('/') == id },
            alerts = options.alerts.copy(wallets = options.alerts.wallets.filterKeys { it.substringBefore('/') != id }),
        ),
        alerts = if (server?.source?.id == id) AlertMemory() else alerts.copy(
            limits = alerts.limits.filterKeys { !it.startsWith("${id.length}:$id:") },
            notices = alerts.notices.filterKeys { !it.startsWith("credit:${id.length}:$id:") &&
                !it.startsWith("budget:${id.length}:$id:") },
        ),
    )

    suspend fun remove(id: String): Unit = withContext(Dispatchers.IO) {
        lock.withLock {
            commit(data.withoutPins(id).copy(connections = data.connections.filterNot { it.source.id == id }))
            attempts.remove(id)
        }
    }

    suspend fun reset() = withContext(Dispatchers.IO) {
        lock.withLock {
            try { storage.clear() } catch (_: Exception) { throw Problem("未能清除本机存储，请稍后重试") }
            data = Saved()
            hubGeneration++
            attempts.clear()
            taskTracker.clear()
            ledgerAttempt = null
            state.update { it.copy(alertWarning = "") }
            expose()
        }
    }

    suspend fun pin(value: Pin?) = withContext(Dispatchers.IO) {
        lock.withLock { commit(data.copy(pin = value)) }
    }

    suspend fun pinWidget(id: Int, value: Pin?, installed: Set<Int>) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (id <= 0 || id !in installed) throw Problem("该小组件已移除")
            if (value != null && data.choices().none { it.pin == value && it.entry.account.canPin(it.window) })
                throw Problem("该额度窗口已变更，请重新选择")
            val selections = data.widgetPins.filterKeys { it in installed }.toMutableMap()
            if (value == null) selections.remove(id) else selections[id] = value
            commit(data.copy(widgetPins = selections))
        }
    }

    suspend fun schedule(minutes: Int) = withContext(Dispatchers.IO) {
        require(minutes in listOf(0, 15, 30, 60, 180))
        lock.withLock { commit(data.copy(intervalMinutes = minutes)) }
    }

    suspend fun showWidgetContext(enabled: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock { commit(data.copy(widgetContext = enabled)) }
    }

    suspend fun updateAppearance(change: (Appearance) -> Appearance) = withContext(Dispatchers.IO) {
        lock.withLock {
            val next = change(data.appearance)
            if (next != data.appearance) commit(data.copy(appearance = next))
        }
    }

    suspend fun updateOptions(change: (MonitorOptions) -> MonitorOptions) = withContext(Dispatchers.IO) {
        lock.withLock {
            val next = change(data.options)
            require(next.alerts.valid() && next.initialPeriod in 0..2 && next.panels.isNotEmpty() &&
                next.panels == next.panels.distinct())
            if (next != data.options) {
                val memory = when {
                    !next.alerts.enabled -> AlertMemory()
                    next.alerts.levels != data.options.alerts.levels || next.alerts.low != data.options.alerts.low ->
                        data.alerts.copy(limits = emptyMap())
                    else -> data.alerts
                }
                commit(data.copy(options = next, alerts = memory))
                if (!next.alerts.enabled) state.update { it.copy(alertWarning = "") }
            }
        }
    }

    /** Never hand credentials to a composable or retain a previous server's response after an edit. */
    suspend fun <T> inspect(id: String, query: suspend HubReader.() -> T): T = withContext(Dispatchers.IO) {
        val source = lock.withLock {
            checkReady()
            data.server?.source?.takeIf { it.id == id && !it.publicStats }
                ?: throw Problem("请先连接私有 Hub")
        }
        val value = permits.withPermit { api.hubReader(source).query() }
        lock.withLock {
            if (data.server?.source !== source) throw Problem("连接已更换，请重新打开")
        }
        value
    }

    suspend fun readPreferences(id: String) = withContext(Dispatchers.IO) {
        val before = lock.withLock { data.server } ?: return@withContext
        val old = before.snapshot?.hub?.preferences ?: return@withContext
        val fresh = inspect(id) { preferences(old, emptyMap(), force = true) }
        lock.withLock {
            val current = data.server ?: return@withLock
            if (current.source !== before.source || current.snapshot?.hub?.preferences != old) return@withLock
            val snapshot = current.snapshot
            replace(current, current.copy(snapshot = snapshot.copy(hub = snapshot.hub.copy(preferences = fresh))))
        }
    }

    suspend fun foregroundInterval(hub: Boolean, seconds: Int) = withContext(Dispatchers.IO) {
        require(seconds in if (hub) hubIntervals else directIntervals)
        lock.withLock { commit(if (hub) data.copy(hubSeconds = seconds) else data.copy(directSeconds = seconds)) }
    }

    private fun due(connection: Connection, now: Long): Boolean {
        val hub = connection.source.service.isHub
        val interval = when {
            !hub -> data.directSeconds
            data.hubCadence != HUB_PUSH -> data.hubCadence
            state.value.streaming -> 300 // Periodically check history and device freshness even on a quiet stream.
            else -> 5
        }
        if (interval <= 0) return false
        val attempt = attempts[connection.source.id]
        if (attempt != null && now < attempt.retryAfter && now >= attempt.at) return false
        // A restored private snapshot deliberately has no session titles.
        if (hub && !connection.source.publicStats && attempt == null) return true
        val last = attempt?.at ?: connection.snapshot?.fetchedAt ?: return true
        return now < last || now - last >= interval * 1000L
    }

    suspend fun refresh(id: String? = null, onlyIfOlderThan: Long? = null, foregroundAt: Long? = null) =
        withContext(Dispatchers.IO) {
            load()
            // Reserve sources independently. A slow provider must not block live Hub updates.
            val initial = lock.withLock {
                checkReady()
                data.connections.filter { link ->
                    val key = link.source.id
                    key !in state.value.busy && (id == null || key == id) &&
                        (onlyIfOlderThan == null || (link.snapshot?.fetchedAt ?: 0) < onlyIfOlderThan) &&
                        (foregroundAt == null || due(link, foregroundAt))
                }.also { links ->
                    if (links.isNotEmpty()) state.update { it.copy(busy = it.busy + links.map { link -> link.source.id }) }
                }
            }
            if (initial.isEmpty()) return@withContext
            coroutineScope {
                initial.map { link ->
                    async { permits.withPermit { refreshOne(link, foregroundAt) } }.also { job ->
                        job.invokeOnCompletion { state.update { it.copy(busy = it.busy - link.source.id) } }
                    }
                }.awaitAll()
            }
            if (initial.any { it.source.service.isHub }) checkRenewals()
        }

    /** The subscription ledger never goes to storage. Its absence cannot fail a usage refresh. */
    private suspend fun checkRenewals() {
        val now = System.currentTimeMillis()
        val (source, hub) = lock.withLock {
            val rules = data.options.alerts
            val server = data.server ?: return
            val hub = data.hub ?: return
            if (!rules.enabled || !rules.renewals || server.source.publicStats || server.error.isNotBlank()) return
            val revision = hub.privateData?.subscriptionsUpdatedAt.orEmpty() + ":" + now.localDate()
            val interval = if (state.value.alertWarning.isEmpty()) 6 * 3_600_000L else 15 * 60_000L
            if (ledgerAttempt?.let { it.first == revision && now - it.second in 0 until interval } == true) return
            ledgerAttempt = revision to now
            server.source to hub
        }
        val ledger = try {
            inspect(source.id) { subscriptions(hub.preferences) }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { lock.withLock { if (ledgerAttempt?.second == now) ledgerAttempt = null } }
            throw e
        } catch (_: Exception) {
            lock.withLock {
                if (data.server?.source === source && ledgerAttempt?.second == now)
                    state.update { it.copy(alertWarning = "订阅日历未能更新，续费提醒可能延迟。") }
            }
            return
        }
        lock.withLock {
            if (data.server?.source === source && ledgerAttempt?.second == now &&
                data.options.alerts.enabled && data.options.alerts.renewals) {
                state.update { it.copy(alertWarning = "") }
                commit(data, source.id, ledger)
            }
        }
    }

    /** Call under lock. A late response cannot revive a removed or edited source. */
    private fun replace(expected: Connection, updated: Connection, fast: Boolean = false,
                        observed: Boolean = false): Boolean {
        val index = data.connections.indexOfFirst { it === expected }
        if (index < 0) return false
        val next = data.copy(connections = data.connections.toMutableList().apply { set(index, updated) })
        val old = expected.snapshot
        val fresh = updated.snapshot
        // Heartbeats and task-only changes don't require re-encrypting history every time.
        val unchanged = fast && expected.error == updated.error && old != null && fresh != null &&
            old.fetchedAt / 60_000 == fresh.fetchedAt / 60_000 &&
            fresh.copy(fetchedAt = old.fetchedAt, hub = fresh.hub?.copy(
                tasks = old.hub?.tasks, privateData = old.hub?.privateData)) == old
        if (unchanged) {
            val updateContext = data.widgetContext && data.widgetContextPercent(old!!.fetchedAt) !=
                next.widgetContextPercent(fresh!!.fetchedAt)
            data = next
            expose(publishWidgets = updateContext)
            if (observed) dispatch(updated.source.id, emptyList(), System.currentTimeMillis())
        } else commit(next, updated.source.id.takeIf { observed })
        return true
    }

    /** The visible activity and opt-in monitoring service share one stream. */
    suspend fun watchHub() = streamLock.withLock { streamHub() }

    private suspend fun streamHub() = withContext(Dispatchers.IO) {
        load()
        val source = lock.withLock { data.server?.source?.takeIf { !it.publicStats && data.hubCadence == HUB_PUSH } }
            ?: return@withContext
        while (isActive) {
            var reconnect = 60_000L
            try {
                api.events(source).collect { push ->
                    state.first { source.id !in it.busy }
                    val incoming = push.hub ?: return@collect
                    val previousHub = lock.withLock { data.hub }
                    val wanted = incoming.privateData?.settingRevisions.orEmpty()
                    val preferences = if (wanted.isNotEmpty() && wanted != previousHub?.privateData?.settingRevisions)
                        api.hubReader(source).preferences(previousHub?.preferences ?: HubPreferences(), wanted)
                    else null
                    lock.withLock {
                        val current = data.server ?: return@withLock
                        if (current.source != source || data.hubCadence != HUB_PUSH) return@withLock
                        state.update { it.copy(streaming = true) }
                        val previous = current.snapshot
                        if (source.id in state.value.busy || (previous?.fetchedAt ?: 0) > push.fetchedAt) return@withLock
                        val old = previous?.hub
                        val hub = incoming.copy(preferences = preferences ?: old?.preferences ?: HubPreferences())
                        val merged = if (old == null || old.historyFetchedAt == 0L) hub else hub.withCachedHistory(old)
                        val updated = Connection(source, push.copy(hub = merged)).withRecordsFrom(current)
                        replace(current, updated, fast = true, observed = true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if ((e as? Problem)?.status in listOf(401, 403, 429)) reconnect = 300_000L
            } finally {
                state.update { it.copy(streaming = false) }
            }
            delay(reconnect)
            if (lock.withLock { data.server?.source != source || data.hubCadence != HUB_PUSH }) break
        }
    }

    private suspend fun refreshOne(starting: Connection, foregroundAt: Long?) {
        var expected = starting
        val id = expected.source.id
        suspend fun renew(): Boolean {
            currentCoroutineContext().ensureActive()
            // A successful refresh can invalidate the previous refresh token. Persist its
            // replacement before attempting usage, even if the view closes or usage fails.
            return withContext(NonCancellable) {
                val rotated = api.oauth().renew(expected.source)
                lock.withLock {
                    val updated = expected.copy(source = rotated)
                    replace(expected, updated).also { if (it) expected = updated }
                }
            }
        }
        suspend fun request() = if (foregroundAt == null) api.fetch(expected.source, expected.snapshot)
            else api.live(expected.source, expected.snapshot)

        var backoff = 0L
        val clock = foregroundAt ?: System.currentTimeMillis()
        val changed = try {
            val source = expected.source
            val expiring = source.codexOAuth && source.expiresAt?.let { it <= clock + 60_000 } == true
            if (expiring && !renew()) return
            val snapshot = try {
                request()
            } catch (e: Problem) {
                if (!source.codexOAuth || expiring || e.status != 401) throw e
                if (!renew()) return
                request()
            }
            Connection(expected.source, snapshot).withRecordsFrom(expected)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            backoff = when ((e as? Problem)?.status) {
                401, 403 -> 300_000L
                429 -> 120_000L
                else -> 15_000L
            }
            expected.copy(error = e.explain())
        }
        currentCoroutineContext().ensureActive()
        lock.withLock {
            if (replace(expected, changed, fast = foregroundAt != null, observed = changed.error.isBlank())) {
                attempts[id] = Attempt(clock, clock + backoff)
            }
        }
    }
}
