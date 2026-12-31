package io.github.tokenmonitor.mobile.model

import java.time.LocalDate

/** In-memory only. Always behind an explicit demo action, never mixed with real connections. */
object Examples {
    internal fun resetRadar(now: Long): ResetRadar {
        val hour = 3_600_000L
        val history = listOf(840L, 676L, 579L, 459L, 310L, 230L, 49L).mapIndexed { i, ago ->
            val card = i == 2 || i == 5
            RadarEvent("demo-$i", if (card) RadarKind.CARD else RadarKind.RESET, RadarStatus.COMPLETED,
                now - ago * hour, if (card) "部分订阅用户收到了一张重置卡。" else "本轮额度重置已完成。")
        }
        val hint = RadarEvent("demo-hint", RadarKind.RESET, RadarStatus.CANDIDATE, now - 4 * hour,
            "下一次重置尚未公布具体时间。")
        return ResetRadar(history + hint, now, syncOk = true)
    }

    fun data(now: Long): Saved {
        val today = now.localDate()
        val record = Source(Service.HUB, id = "example", name = "示例服务器")
        val profiles = listOf("codex" to "gpt-5.4", "claude" to "claude-sonnet-4-6", "cursor" to "cursor-auto", "gemini-cli" to "gemini-2.5-pro")
        fun period(total: Long, usd: Double): Usage {
            val diff = ((total / 121) % 24) / 100.0
            val shares = listOf(0.325 + diff, 0.365 - diff, 0.235 - diff / 2, 0.075 + diff / 2)
            val tokens = shares.map { (total * it).toLong() }.toMutableList()
            tokens[0] += total - tokens.sum()
            fun split(models: Boolean) = profiles.mapIndexed { i, pair ->
                val t = tokens[i]
                Breakdown(if (models) pair.second else pair.first, t, usd * shares[i],
                    parts = TokenParts.fromTotal(t, t / 5, t * 48 / 100, t / 20, 0),
                    timing = if (models) Timing((t * 200L / (52 + i * 11)).coerceAtLeast(1), t / 5, t) else null)
            }
            val models = split(true)
            return Usage(total, usd, split(false), models, total / 5, total * 48 / 100,
                cacheWrite = total / 20, timing = Timing(total * 3, total / 5, total),
                clientModels = profiles.mapIndexed { i, pair -> pair.first to listOf(models[i]) }.toMap())
        }
        val recent = listOf(1_284_690L, 951_302L, 1_462_810L, 876_121L, 542_386L, 1_006_531L, 713_584L)
        val history = (0..369).filter { it < 17 || it % 11 != 0 && it % 7 != 0 }.map { n ->
            recent.getOrElse(n) { 8_240L + (n * 48211L) % 230000L }
        }
        val olderPrice = (307.56 - 8.74) / history.drop(1).sum()
        val days = (0..369).filter { it < 17 || it % 11 != 0 && it % 7 != 0 }.mapIndexed { i, n ->
            val tokens = history[i]
            Day(today.minusDays(n.toLong()).toString(), period(tokens, if (n == 0) 8.74 else olderPrice * tokens),
                (1 + n % 6) * 3521000L, 24L + tokens / 2600)
        }
        val thisMonth = days.takeWhile { it.date.take(7) == today.toString().take(7) }
        val month = thisMonth.sumOf { it.usage.tokens }
        val periods = mapOf("today" to recent.first(), "month" to month, "allTime" to days.sumOf { it.usage.tokens })
        val devices = listOf("MacBook Pro", "Studio", "ThinkPad").mapIndexed { i, name ->
            Device(name, listOf("macOS", "Linux", "Windows")[i], i == 2, now - listOf(1, 5, 130)[i] * 60000L,
                periods.mapValues { (_, t) ->
                    val count = when (i) { 0 -> t - t / 4 - t / 8; 1 -> t / 4; else -> t / 8 }
                    Breakdown(name, count, 8.74 * count / recent.first())
                }, "device-$i", DeviceInfo(agent = "0.114.0", runtime = "desktop", receivedAt = now - (i + 1) * 5000L,
                    checks = listOf(ClientCheck("codex", "healthy", "direct", 1, 1, today.toString()),
                        ClientCheck("claude", if (i == 2) "waiting" else "healthy", "direct", 1, 1)),
                    date = today.toString(), projectsEnabled = true))
        }
        val tasks = listOf(
            LiveTask("codex", "优化首页加载速度", "gpt-5.4", "MacBook Pro", 68_250, TaskStatus.RUNNING, now, Long.MAX_VALUE),
            LiveTask("claude", "整理接口测试用例", "claude-sonnet-4-6", "Studio", 24_196, TaskStatus.WAITING, now, Long.MAX_VALUE),
        ).mapIndexed { i, task ->
            val n = requireNotNull(task.tokens)
            task.copy(session = SessionRecord("sample-$i", task.client, task.title, task.model, task.device, n,
                if (i == 0) "token-monitor" else "cloud-api", n * .000007, messages = 28L - i * 4,
                started = now - 900000, lastUsed = now - 7000, effort = if (i == 0) "high" else "medium",
                context = 64000L + 16000 * i, capacity = if (i == 0) 256000 else 200000,
                parts = TokenParts.fromTotal(n, n / 5, n / 2, n / 20, 0)?.copy(reasoning = if (i == 0) 3290 else null),
                timing = Timing(n * 3L, n / 5, n), cacheObserved = now, cacheSeconds = 3600,
                models = listOf(Breakdown(task.model, n, n * .000007)), deviceId = devices[i].id))
        }
        val base = HubUsage(days.first().usage, period(month, thisMonth.sumOf { it.usage.cost ?: 0.0 }),
            period(periods.getValue("allTime"), 307.56), devices, days, date = today.toString(),
            tasks = tasks, months = HistoryReport(days).monthly(),
            summary = days.activity(today).copy(complete = true, totalTokens = periods.getValue("allTime"), totalCost = 307.56),
            preferences = HubPreferences(aliases = mapOf("openai/gpt-5.4" to "gpt-5.4"),
                pricing = listOf(ModelPrice("demo-model", 1.2, 6.0, .12, null, null))))
        val records = tasks.mapNotNull { it.session }
        val ended = records.mapIndexed { i, row ->
            row.copy(key = "done-$i", title = listOf("整理发布清单", "修复搜索索引")[i],
                ended = true, started = now - 3600000, lastUsed = now - 1800000, cacheObserved = null)
        }
        val usage = base.copy(privateData = PrivateStats(
            periods = periodKeys.associateWith { key ->
                val period = requireNotNull(base.period(key))
                PeriodDetails(exampleProjects(period), if (key == "allTime") emptyList() else records + ended,
                    sessionsReported = key != "allTime")
            },
            deviceUsage = devices.associate { device -> device.id to device.periods.mapValues { (_, row) ->
                period(row.tokens, row.cost ?: 0.0)
            } },
            rangeRevisions = devices.associate { it.id to "sample" },
        ))
        fun inMinutes(minutes: Int) = now + minutes * 60_000L
        val accounts = listOf(
            Account("example/codex", "codex", "Codex", plan = "Plus", updated = now, windows = listOf(
                Window("5 小时", 73.0, resetsAt = inMinutes(145)),
                Window("每周", 56.0, resetsAt = inMinutes(3660)),
            ), info = AccountInfo(origin = "MacBook Pro", source = "oauth", workspace = "personal",
                credits = ResetCredits(2, inMinutes(4250)))),
            Account("example/claude", "claude", "Claude", plan = "Pro", updated = now, windows = listOf(
                Window("5 小时", 42.0, resetsAt = inMinutes(58)),
                Window("每周", 18.0, resetsAt = inMinutes(1640)),
            ), info = AccountInfo(origin = "Studio", source = "cli",
                lots = listOf(CreditLot(3.5, "USD", inMinutes(3100)), CreditLot(10.0, "USD", inMinutes(8900))))),
        )
        val local = Source(Service.DEEPSEEK, id = "local-example")
        val balance = Account(local.id, "deepseek", "DeepSeek", plan = "按量付费", updated = now, windows = listOf(
            Window("可用余额", remaining = 86.40, currency = "CNY", metric = Metric.CREDITS),
        ))
        fun sample(source: Source, accounts: List<Account>, hub: HubUsage? = null): Connection {
            var result: Connection? = null
            for (day in 6L downTo 0L) {
                val at = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).minusDays(day)
                    .toInstant().toEpochMilli()
                val values = accounts.map { a ->
                    a.copy(updated = at, windows = a.windows.map { window ->
                        window.copy(
                            percentLeft = window.percentLeft?.let { (it + day * 13.0) % 100 },
                            remaining = window.remaining?.plus(day * 2.30),
                            resetsAt = window.resetsAt?.minus(now - at),
                        )
                    })
                }
                result = Connection(source, Snapshot(at, hub, values)).withRecordsFrom(result)
            }
            val value = requireNotNull(result)
            val sampled = accounts.associate { a ->
                a.id to a.windows.mapNotNull { window ->
                    val left = window.availableValue ?: return@mapNotNull null
                    val step = when {
                        a.provider == "claude" && window.name == "每周" -> 2.0
                        window.name == "每周" -> 0.1
                        else -> 1.5
                    }
                    WindowSeries(window.name, window.metric, window.sampleUnit, a.plan, window.limit,
                        window.resetsAt, (4 downTo 0).map { Sample(now - it * 900_000L, left + step * it) })
                }
            }
            return value.copy(samples = sampled)
        }
        return Saved(listOf(sample(record, accounts, usage), sample(local, listOf(balance))),
            pin = Pin(accounts.first().id, "5 小时"))
    }

    private fun exampleProjects(usage: Usage) = listOf("token-monitor", "cloud-api", "mobile-ui", "docs").mapIndexed { i, label ->
        val row = usage.clients[i]
        Project(label, label, Usage(row.tokens, row.cost, listOf(row), listOf(usage.models[i])))
    }.sortedByDescending { it.usage.tokens }

    fun perDevice(hub: HubUsage, device: Device): HistoryReport {
        val share = when (device.id) { "device-0" -> .625; "device-1" -> .25; else -> .125 }
        fun scale(row: Breakdown) = Breakdown(row.name, (row.tokens * share).toLong(), row.cost?.times(share))
        val days = hub.days.map { day ->
            val usage = day.usage
            val total = (usage.tokens * share).toLong()
            day.copy(usage = Usage(total, usage.cost?.times(share), usage.clients.map(::scale), usage.models.map(::scale)),
                activeMs = day.activeMs?.let { (it * share).toLong() }, messages = day.messages?.let { (it * share).toLong() })
        }
        return HistoryReport(days, HistoryReport(days).monthly(), days.activity(LocalDate.parse(hub.date)).copy(complete = true))
    }

    fun range(hub: HubUsage, device: Device, key: String): RangeDetail {
        val today = LocalDate.parse(hub.date)
        val end = when (key) {
            "yesterday" -> today.minusDays(1)
            "week", "last7", "last30" -> today
            else -> LocalDate.parse(key)
        }
        val start = end.minusDays(when (key) {
            "week" -> today.dayOfWeek.value - 1L
            "last7" -> 6L
            "last30" -> 29L
            else -> 0L
        })
        val days = perDevice(hub, device).days.filter { it.date in start.toString()..end.toString() }
        val usage = days.map { it.usage }.combined()
        val rows = hub.privateData?.periods?.get("today")?.sessions.orEmpty().filter { it.device == device.name }
            .map { row -> if (end == today) row else row.copy(ended = true, cacheObserved = null,
                started = row.started?.minus(86400000L * (today.toEpochDay() - end.toEpochDay())),
                lastUsed = row.lastUsed?.minus(86400000L * (today.toEpochDay() - end.toEpochDay()))) }
        return RangeDetail(start.toString(), end.toString(), usage,
            PeriodDetails(if (days.isEmpty()) emptyList() else exampleProjects(usage), rows, sessionsReported = true))
    }

    fun ledger(now: Long): Ledger {
        val today = now.localDate()
        return Ledger(listOf(
            SubscriptionEntry("codex", "Codex", "个人", listOf(
                PlanPeriod("Plus", 2000, "USD", today.plusDays(3).minusMonths(5), 1, true)), "USD"),
            SubscriptionEntry("claude", "Claude", "工作", listOf(
                PlanPeriod("Pro", 2000, "USD", today.minusMonths(2), 1, true)), "USD"),
            SubscriptionEntry("deepseek", "DeepSeek", "", emptyList(), "CNY", listOf(
                TopUp(today.minusDays(1), 5000), TopUp(today.minusDays(23), 10000))),
        ), now)
    }
}
