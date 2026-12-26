package io.github.tokenmonitor.mobile.model

enum class TaskStatus(val label: String) {
    RUNNING("运行中"), WAITING("等待输入"), RECENT("最近活跃")
}

/** A short-lived projection of a private Hub session, never a transcript or a stored history. */
data class LiveTask(
    val client: String,
    val title: String,
    val model: String,
    val device: String,
    val tokens: Long?,
    val status: TaskStatus,
    val observedAt: Long,
    val expiresAt: Long,
    val session: SessionRecord? = null,
)

fun Saved.visibleTasks(now: Long): List<LiveTask> {
    if (server?.source?.publicStats != false || !server?.error.isNullOrBlank()) return emptyList()
    return hub?.tasks.orEmpty().filter { now in it.observedAt until it.expiresAt }
}

/** The launcher may show one opt-in percentage, never a task, title, model, project or host. */
fun Saved.widgetContextPercent(now: Long): Double? = if (!widgetContext) null else visibleTasks(now)
    .filter { it.status != TaskStatus.RECENT }
    .mapNotNull { it.session?.contextPercent }.maxOrNull()

const val HUB_PUSH = -1
val Saved.hubCadence get() = if (hubSeconds == HUB_PUSH && server?.source?.publicStats == true) 15 else hubSeconds
val hubIntervals = listOf(HUB_PUSH, 0, 5, 10, 15, 30, 60, 120, 300)
val directIntervals = listOf(0, 30, 60, 120, 300, 600, 900)
fun intervalText(seconds: Int) = when {
    seconds == HUB_PUSH -> "实时推送"
    seconds <= 0 -> "关闭"
    seconds < 60 -> "$seconds 秒"
    else -> "${seconds / 60} 分钟"
}
