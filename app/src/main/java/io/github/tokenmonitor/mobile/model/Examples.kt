package io.github.tokenmonitor.mobile.model

/** In-memory only. Always behind an explicit demo action, never mixed with real connections. */
object Examples {
    fun data(now: Long): Saved {
        val today = now.localDate()
        val record = Source(Service.HUB, id = "example", name = "示例服务器")
        val profiles = listOf("codex" to "gpt-5.4", "claude" to "claude-sonnet-4-6", "cursor" to "cursor-auto", "gemini-cli" to "gemini-2.5-pro")
        fun period(total: Long, usd: Double): Usage {
            val shares = listOf(0.484, 0.316, 0.125, 0.075)
            val tokens = shares.map { (total * it).toLong() }.toMutableList()
            tokens[0] += total - tokens.sum()
            fun split(models: Boolean) = profiles.mapIndexed { i, pair ->
                Breakdown(if (models) pair.second else pair.first, tokens[i], usd * shares[i])
            }
            return Usage(total, usd, split(false), split(true), total / 5, total * 48 / 100)
        }
        val recent = listOf(1_284_690L, 951_302L, 1_462_810L, 876_121L, 542_386L, 1_006_531L, 713_584L)
        val days = (0..44).map { n ->
            val tokens = recent.getOrElse(n) { 230_690L + (n * 481539L) % 1240000L }
            Day(today.minusDays(n.toLong()).toString(), period(tokens, 8.74 * tokens / recent.first()), (1 + n % 6) * 3521000L)
        }
        val month = days.take(today.dayOfMonth).sumOf { it.usage.tokens }
        val periods = mapOf("today" to recent.first(), "month" to month, "allTime" to days.sumOf { it.usage.tokens })
        val devices = listOf("MacBook Pro", "Studio", "ThinkPad").mapIndexed { i, name ->
            Device(name, listOf("macOS", "Linux", "Windows")[i], i == 2, now - listOf(1, 5, 130)[i] * 60000L,
                periods.mapValues { (_, t) ->
                    val count = when (i) { 0 -> t - t / 4 - t / 8; 1 -> t / 4; else -> t / 8 }
                    Breakdown(name, count, 8.74 * count / recent.first())
                })
        }
        val usage = HubUsage(days.first().usage, period(month, month * 8.74 / recent.first()),
            period(periods.getValue("allTime"), 307.56), devices, days, date = today.toString(),
            tasks = listOf(
                LiveTask("codex", "优化首页加载速度", "gpt-5.4", "MacBook Pro", 68_250, TaskStatus.RUNNING, now, Long.MAX_VALUE),
                LiveTask("claude", "整理接口测试用例", "claude-sonnet-4-6", "Studio", 24_196, TaskStatus.WAITING, now, Long.MAX_VALUE),
            ))
        fun inMinutes(minutes: Int) = now + minutes * 60_000L
        val accounts = listOf(
            Account("example/codex", "codex", "Codex", plan = "Plus", updated = now, windows = listOf(
                Window("5 小时", 73.0, resetsAt = inMinutes(145)),
                Window("每周", 56.0, resetsAt = inMinutes(3660)),
            )),
            Account("example/claude", "claude", "Claude", plan = "Pro", updated = now, windows = listOf(
                Window("5 小时", 42.0, resetsAt = inMinutes(58)),
                Window("每周", 18.0, resetsAt = inMinutes(1640)),
            )),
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
            return requireNotNull(result)
        }
        return Saved(listOf(sample(record, accounts, usage), sample(local, listOf(balance))),
            pin = Pin(accounts.first().id, "5 小时"))
    }
}
