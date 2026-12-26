package io.github.tokenmonitor.mobile.data

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

internal data class State(
    val ready: Boolean = false,
    val saved: Saved = Saved(),
    val busy: Set<String> = emptySet(),
    val locked: Boolean = false,
    val warning: String = "",
)

/** The app and WorkManager share a single owner. Never hold the storage lock during network I/O. */
internal class Repository(
    private val storage: Storage,
    private val api: Fetcher,
    private val publish: (Saved) -> Unit = {},
) {
    private val state = MutableStateFlow(State())
    val ui = state.asStateFlow()
    private val lock = Mutex()
    private val refreshLock = Mutex()
    private var data = Saved()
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

    private fun expose() {
        // UI and widget projections do not contain credentials.
        val safe = data.copy(connections = data.connections.map { it.copy(source = it.source.copy(secret = "")) })
        val warning = try {
            publish(safe)
            ""
        } catch (_: Exception) {
            "本机已保存，桌面或后台刷新未更新，请稍后重试"
        }
        state.update { it.copy(ready = true, saved = safe, warning = warning, locked = false) }
    }

    private fun checkReady() {
        if (!state.value.ready || state.value.locked) throw Problem("本机存储尚未就绪")
    }

    private fun commit(updated: Saved) {
        checkReady()
        try {
            storage.write(updated)
        } catch (_: Exception) {
            throw Problem("无法安全保存数据，请检查手机存储和锁屏设置")
        }
        data = updated
        expose()
    }

    suspend fun connect(draft: Source): Unit = withContext(Dispatchers.IO) {
        load()
        val before = lock.withLock {
            checkReady()
            data.connections.find { it.source.id == draft.id }?.source
        }
        val reuse = before != null && draft.secret.isBlank() && !draft.publicStats
        val selected = if (reuse) {
            val value = draft.copy(secret = requireNotNull(before).secret).normalized()
            if (!value.sameDestination(before)) throw Problem("地址或账户已更换，请重新填写密钥")
            value
        } else draft.normalized()
        val snapshot = permits.withPermit { api.fetch(selected, null) }
        currentCoroutineContext().ensureActive()
        lock.withLock {
            // A removed or replaced source must not be revived by a late connection check.
            val index = data.connections.indexOfFirst { it.source.id == selected.id }
            if (data.connections.getOrNull(index)?.source != before) throw Problem("此连接已更改，请重新打开设置")
            if (selected.service.isHub && data.server != null && index == -1) throw Problem("已有同步服务器，请编辑原连接")
            // A GLM Team pool is keyed by its organization and project, independent of API key rotation.
            val sameAccount = before?.copy(name = selected.name) == selected ||
                (selected.service == Service.GLM_TEAM && before?.sameDestination(selected) == true)
            val old = data.connections.getOrNull(index).takeIf { sameAccount }
            val connection = Connection(selected, snapshot).withRecordsFrom(old)
            val list = data.connections.toMutableList()
            if (index < 0) list.add(connection) else list[index] = connection
            val next = if (sameAccount) data else data.withoutPins(selected.id)
            commit(next.copy(connections = list))
        }
    }

    private fun Saved.withoutPins(id: String) = copy(
        pin = pin?.takeUnless { it.accountId.substringBefore('/') == id },
        widgetPins = widgetPins.filterValues { it.accountId.substringBefore('/') != id },
    )

    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            commit(data.withoutPins(id).copy(connections = data.connections.filterNot { it.source.id == id }))
        }
    }

    suspend fun reset() = withContext(Dispatchers.IO) {
        lock.withLock {
            try { storage.clear() } catch (_: Exception) { throw Problem("未能清除本机存储，请稍后重试") }
            data = Saved()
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

    suspend fun refresh(id: String? = null, onlyIfOlderThan: Long? = null) = withContext(Dispatchers.IO) {
        load()
        // A widget tap during a schedule tick can reuse that tick's result.
        if (!refreshLock.tryLock()) return@withContext
        try {
            val initial = lock.withLock {
                checkReady()
                data.connections.filter { connection ->
                    (id == null || connection.source.id == id) &&
                        (onlyIfOlderThan == null || (connection.snapshot?.fetchedAt ?: 0) < onlyIfOlderThan)
                }
            }
            if (initial.isEmpty()) return@withContext
            state.update { it.copy(busy = initial.map { c -> c.source.id }.toSet()) }
            coroutineScope {
                initial.map { starting ->
                    async {
                        val changed = try {
                            permits.withPermit {
                                Connection(starting.source, api.fetch(starting.source, starting.snapshot))
                                    .withRecordsFrom(starting)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            starting.copy(error = error.explain())
                        }
                        lock.withLock {
                            val current = data.connections.indexOfFirst { it === starting }
                            if (current >= 0) {
                                val list = data.connections.toMutableList()
                                list[current] = changed
                                commit(data.copy(connections = list))
                            }
                        }
                        state.update { it.copy(busy = it.busy - starting.source.id) }
                    }
                }.awaitAll()
            }
        } finally {
            state.update { it.copy(busy = emptySet()) }
            refreshLock.unlock()
        }
    }
}
