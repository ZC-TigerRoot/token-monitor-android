package io.github.tokenmonitor.mobile.widget

import io.github.tokenmonitor.mobile.ModelAvatar
import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.Serializable

/** Only what the launcher is allowed to display. No account name, host, or credential. */
@Serializable
internal data class WidgetData(
    val hasSources: Boolean = false,
    val tokens: Long? = null,
    val cost: String = "",
    val day: String = "",
    val hubAt: Long? = null,
    val hubError: Boolean = false,
    val provider: String = "",
    val window: Window? = null,
    val observedAt: Long? = null,
    val quotaError: Boolean = false,
    val missingPin: Boolean = false,
    val monthTokens: Long? = null,
    val allTimeTokens: Long? = null,
    val secondary: Window? = null,
    val monthCost: String? = null,
    val allTimeCost: String? = null,
    val contextPercent: Double? = null,
    val theme: ThemeColor = ThemeColor.GPT,
    val avatar: ModelAvatar? = null,
    val low: Boolean? = null,
    val secondaryLow: Boolean? = null,
) {
    companion object {
        private fun Usage.estimate() = cost?.let { cost(it, unpriced, short = true) }

        fun from(saved: Saved, now: Long): WidgetData {
            val privacy = saved.options.privacy
            val choice = saved.selected(now)
            val hub = saved.hub
            val read = choice?.entry
            val item = choice?.window
            val other = read?.account?.windows?.firstOrNull {
                it.name != item?.name && it.meaningful && !it.elapsed(now) && it.metric != Metric.SPEND
            }
            fun customWarning(window: Window?) = if (window == null || read == null ||
                read.warnAt == 20 && read.wallet == null) null else read.low(window)
            return WidgetData(
                hasSources = saved.connections.isNotEmpty(),
                tokens = hub?.today?.tokens, day = hub?.date.orEmpty(),
                monthTokens = hub?.month?.tokens, allTimeTokens = hub?.allTime?.tokens,
                monthCost = if (privacy) null else hub?.month?.estimate(),
                allTimeCost = if (privacy) null else hub?.allTime?.estimate(),
                cost = if (privacy) "—" else hub?.today?.let { it.estimate() ?: "—" }.orEmpty(),
                hubAt = saved.server?.snapshot?.fetchedAt,
                hubError = !saved.server?.error.isNullOrEmpty(),
                provider = read?.account?.let { if (privacy) publicName(it.provider) else it.title }.orEmpty(),
                window = if (privacy) item?.masked() else item?.copy(detail = ""),
                secondary = if (privacy) other?.masked() else other?.copy(detail = ""),
                low = customWarning(item), secondaryLow = customWarning(other),
                observedAt = read?.account?.updated ?: read?.connection?.snapshot?.fetchedAt,
                quotaError = read?.cached == true,
                missingPin = saved.pin != null && choice == null,
                contextPercent = saved.widgetContextPercent(now),
                theme = saved.appearance.theme,
                avatar = if (saved.appearance.animeMode) read?.account?.provider?.let(ModelAvatar::find) else null,
            )
        }
    }

    fun usageTitle(now: Long): String = when {
        day.isEmpty() || day == now.localDate().toString() -> "今日 Token"
        else -> day.takeLast(5).replace('-', '/') + " Token"
    }

    fun monthTitle(now: Long): String {
        val month = day.take(7)
        return if (month.isEmpty() || month == now.localDate().toString().take(7)) "本月 Token" else "$month Token"
    }

    val usageOnly get() = tokens != null && window == null && !missingPin

    fun compactLines(now: Long): List<Pair<String, String>> = buildList {
        if (tokens != null) {
            if (!usageOnly) add(usageTitle(now) to compact(tokens))
            if (monthTokens != null && (usageOnly || allTimeTokens == null)) {
                add(monthTitle(now) to compact(monthTokens))
            }
            if (allTimeTokens != null) add("累计 Token" to compact(allTimeTokens))
            if (!usageOnly && size < 2 && cost.isNotBlank() && cost != "—") add("估算费用" to cost)
        } else secondary?.let { add(it.caption() to if (it.elapsed(now)) "待刷新" else it.headline(true)) }
    }

    fun syncTime(now: Long, expanded: Boolean = false): String {
        val stamp = hubAt?.clock(now) ?: return "点按查看"
        val label = if (hubError) "缓存" else "同步"
        // The expanded header shares its width with the title. Keep the time with its label.
        return if (expanded && ' ' in stamp) "$label ${stamp.substringAfter(' ')}\n${stamp.substringBefore(' ')}"
        else "$label $stamp"
    }

    fun quotaMeta(now: Long, window: Window? = this.window): String = when {
        missingPin -> "请重新选择"
        window == null -> if (hasSources) "点按查看" else "点按连接"
        window.elapsed(now) -> window.resetDescription(now)
        quotaError -> "缓存 " + (observedAt?.clock(now) ?: "")
        window.resetsAt != null -> window.resetsAt.clock(now, true) + when (window.boundary) {
            "expiry" -> " 到期"
            "mixed" -> " 变更"
            else -> " 重置"
        }
        observedAt != null -> observedAt.clock(now) + " 更新"
        else -> ""
    }
}

/** One default projection also covers widgets added while the app process is stopped. */
@Serializable
internal data class WidgetCache(
    val default: WidgetData = WidgetData(),
    val overrides: Map<Int, WidgetData> = emptyMap(),
) {
    operator fun get(id: Int) = overrides[id] ?: default

    companion object {
        fun from(saved: Saved, slots: List<WidgetSlot>, now: Long): WidgetCache {
            val projections = slots.filter { it.id in saved.widgetPins }.associate {
                it.id to WidgetData.from(saved.forWidget(it.id), now)
            }
            return WidgetCache(WidgetData.from(saved, now), projections)
        }
    }
}
