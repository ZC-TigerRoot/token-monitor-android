package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.model.*
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuotaLog(account: Account, rows: List<QuotaRecord>, now: Long, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = colors.background,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(account.provider, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("每日额度记录", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(listOf(account.title, account.label).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 13.sp, color = colors.onSurfaceVariant)
                }
                TextButton(onClick = close) { Text("完成") }
            }
            Text("仅保存在本机。显示近 14 天每天最后一次有效读数，余额变化可能包含充值或重置。缺少记录的日期会跳过。",
                fontSize = 13.sp, lineHeight = 20.sp, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 14.dp))
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(rows, key = { it.date }) { row ->
                    CardBody {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(LocalDate.parse(row.date).caption(now.localDate()), fontWeight = FontWeight.Bold,
                                fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Text(row.observedAt.clock(now, true), fontSize = 12.sp, color = colors.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(6.dp))
                        for (window in row.windows) {
                            DataLine(window.caption(), window.headline())
                            if (window.meter) window.meterValue?.let { Meter(it, brandColor(account.provider), 4.dp) }
                        }
                        row.spend?.let { spend ->
                            spend.today?.let { DataLine("当日已消费", amount(it, spend.currency)) }
                            if (row.windows.isEmpty() && spend.today == null) {
                                spend.week?.let { DataLine("周消费", amount(it, spend.currency)) }
                                spend.month?.let { DataLine("月消费", amount(it, spend.currency)) }
                                spend.lifetime?.let { DataLine("累计消费", amount(it, spend.currency)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
