package io.github.tokenmonitor.mobile.model

/**
 * Project a view before UI, accessibility, launcher and report code see any strings. This is
 * deliberately separate from the source of truth used to refresh accounts and evaluate rules.
 */
internal fun Saved.privateView(): Saved {
    if (!options.privacy) return this
    val config = options.copy(alerts = options.alerts.copy(dailyBudget = null, monthlyBudget = null, wallets = emptyMap()),
        report = options.report.copy(showCost = false))
    return copy(options = config, alerts = AlertMemory(), connections = connections.map { link ->
        link.copy(
            source = link.source.redacted().copy(name = "", url = "", accountId = "", projectId = "",
                mapping = Mapping(), monthlyGrant = 0.0),
            error = if (link.error.isBlank()) "" else "刷新失败",
            snapshot = link.snapshot?.let { shot ->
                shot.copy(notice = "", accounts = shot.accounts.map { account ->
                    account.copy(title = publicName(account.provider), label = "", plan = "", info = null, spend = null,
                        match = account.match?.copy(peer = ""), windows = account.windows.map { it.masked() })
                }, hub = shot.hub?.masked())
            },
            records = link.records.mapValues { (_, rows) -> rows.map { row ->
                row.copy(spend = null, windows = row.windows.filter { it.percentLeft != null || it.unlimited }.map { it.masked() })
            } },
            samples = emptyMap(),
        )
    })
}

internal fun Window.masked() = copy(remaining = null, used = null, limit = null, currency = "", detail = "")

private fun Usage.masked(): Usage {
    fun List<Breakdown>.safe() = map { it.copy(cost = null, unpriced = 0, reference = null) }
    return copy(cost = null, unpriced = 0, clients = clients.safe(), models = models.safe(),
        clientModels = clientModels.mapValues { it.value.safe() })
}

private fun HubUsage.masked() = copy(
    today = today.masked(), month = month?.masked(), allTime = allTime?.masked(),
    deviceCount = deviceCount ?: devices.size, devices = emptyList(), privateData = null,
    preferences = HubPreferences(hideCosts = true), historyWarning = if (historyWarning.isEmpty()) "" else "历史记录不完整",
    days = days.map { it.copy(usage = it.usage.masked()) },
    months = months.map { it.copy(usage = it.usage.masked()) },
    summary = summary?.copy(totalCost = null, unpriced = 0),
    tasks = tasks?.mapIndexed { index, task ->
        val title = "任务 ${index + 1}"
        task.copy(title = title, device = "", session = task.session?.copy(
            key = title, title = title, project = "", device = "", deviceId = "", cost = null, unpriced = 0,
            models = emptyList(), providers = emptyList(),
        ))
    },
)
