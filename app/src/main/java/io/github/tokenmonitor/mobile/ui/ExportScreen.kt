package io.github.tokenmonitor.mobile.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.tokenmonitor.mobile.model.*
import kotlinx.coroutines.*
import java.io.File
import java.time.YearMonth

internal fun Context.shareImage(report: MonthlyReport, theme: ThemeColor): Intent {
    val dir = File(cacheDir, "monthly-reports").apply { mkdirs() }
    dir.listFiles()?.filter { it.isFile && it.lastModified() < System.currentTimeMillis() - 86_400_000L }
        ?.forEach { it.delete() }
    val dest = File.createTempFile("TokenMonitor-${report.month}-", ".png", dir)
    dest.outputStream().use { report.png(theme, it) }
    val uri = FileProvider.getUriForFile(this, "$packageName.reports", dest)
    return Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(contentResolver, "Token Monitor 月报", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

@Composable
internal fun ExportScreen(data: Saved, now: Long, demo: Boolean, update: ChangeOptions, message: (String) -> Unit) {
    val months = remember(data) { data.reportMonths() }
    if (months.isEmpty()) {
        Box(Modifier.padding(18.dp)) { Notice("暂无可导出的记录。请先刷新 Hub 或有稳定标识的额度账户。") }
        return
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var key by rememberSaveable { mutableStateOf(months.first().toString()) }
    val month = months.firstOrNull { it.toString() == key } ?: months.first()
    val options = data.options.report
    val theme = data.appearance.theme
    val today = now.localDate()
    val report = remember(data, month, today) { data.monthlyReport(month, today, demo) }
    var all by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val rows = remember(data, month, all) { data.reportRows(month.takeUnless { all }) }
    val base = (if (demo) "TokenMonitor-Demo-" else "TokenMonitor-") + month
    fun change(block: (ReportOptions) -> ReportOptions) = update { it.copy(report = block(it.report)) }
    fun runExport(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message("未能导出，请检查可用空间、保存位置或分享应用") }
            finally { busy = false }
        }
    }
    fun write(uri: Uri?, format: ReportFormat) {
        if (uri == null) return
        runExport {
            withContext(Dispatchers.IO) {
                check(uri.scheme == "content")
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { output ->
                    if (format == ReportFormat.PNG) requireNotNull(report).png(theme, output)
                    else writeReportRows(rows, format, output)
                }
            }
            message("${format.name} 已保存")
        }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { write(it, ReportFormat.CSV) }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { write(it, ReportFormat.JSON) }
    val png = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { write(it, ReportFormat.PNG) }
    AdaptivePanels(first = {
        Section("报告月份")
        Choices(months.map { it.toString() }, months.indexOf(month)) { key = months[it].toString() }
        if (data.options.privacy) Notice("隐私模式已开启。导出的报告不含金额、余额和排名。")
        if (data.connections.any { it.error.isNotBlank() }) Notice("部分连接刷新失败，使用最后一次有效记录。", warn = true)
        CardBody {
            if (!data.options.privacy) Toggle("包含费用和余额", options.showCost, "同时应用到数据文件和月报") { enabled ->
                change { it.copy(showCost = enabled) }
            }
            if (report != null) {
                Toggle("上月同期对比", options.showComparison, "两个月相同天数都有记录时显示") { enabled ->
                    change { it.copy(showComparison = enabled) }
                }
                if (!data.options.privacy) {
                    Toggle("展示用量排行", options.showRanking, "图片中最多展示 4 项，分享前请核对名称。") { enabled ->
                        change { it.copy(showRanking = enabled) }
                    }
                    if (options.showRanking) Segments(listOf("按工具", "按模型"), if (options.byModel) 1 else 0,
                        Modifier.fillMaxWidth()) { index -> change { it.copy(byModel = index == 1) } }
                }
            }
        }
        Section("导出数据")
        CardBody {
            Segments(listOf("所选月份", "全部记录"), if (all) 1 else 0, Modifier.fillMaxWidth()) { all = it == 1 }
            Spacer(Modifier.height(10.dp))
            Caption("共 ${rows.size} 条记录。包含 Hub 逐日与月度汇总、额度快照和服务商消费。账户使用编号，不含凭据、主机名或会话内容。")
            Caption("各来源分开导出。月度汇总和每日记录有重叠，请勿相加。")
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val prefix = if (all) "TokenMonitor-" + (if (demo) "Demo-" else "") + "All" else base
                Primary("保存 CSV", Modifier.weight(1f), enabled = rows.isNotEmpty() && !busy) {
                    runCatching { csv.launch("$prefix.csv") }.onFailure { message("系统文件选择器不可用") }
                }
                Primary("保存 JSON", Modifier.weight(1f), enabled = rows.isNotEmpty() && !busy) {
                    runCatching { json.launch("$prefix.json") }.onFailure { message("系统文件选择器不可用") }
                }
            }
        }
    }, second = {
        Section("月报预览")
        if (report == null) Notice("该月没有 Hub 用量。直查额度记录仍可保存为数据文件。")
        else {
            key(report, theme) {
                val preview by produceState<Bitmap?>(null) {
                    value = withContext(Dispatchers.Default) { report.image(theme) }
                }
                preview?.let { bitmap ->
                    Image(bitmap.asImageBitmap(), "$month 月报，${grouped(report.tokens)} Token",
                        Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Primary("保存 PNG", Modifier.weight(1f), enabled = !busy) {
                    runCatching { png.launch("$base.png") }.onFailure { message("系统文件选择器不可用") }
                }
                Primary("分享月报", Modifier.weight(1f), enabled = !busy) {
                    runExport {
                        val share = withContext(Dispatchers.IO) { context.shareImage(report, theme) }
                        context.startActivity(Intent.createChooser(share, "分享月报"))
                    }
                }
            }
        }
    })
}
