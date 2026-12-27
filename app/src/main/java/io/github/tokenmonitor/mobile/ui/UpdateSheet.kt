package io.github.tokenmonitor.mobile.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.tokenmonitor.mobile.BuildConfig
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.updates.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun AutomaticUpdates(updates: AppUpdates, connected: Boolean) {
    val state by updates.ui.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(connected, state.automatic, updates) { updates.schedule(connected) }
    LaunchedEffect(connected, state.automatic, state.autoDownload, updates, owner) {
        if (connected && state.automatic) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            updates.check()
        }
    }
}

@Composable
internal fun UpdateNotice(updates: AppUpdates, open: () -> Unit) {
    val state by updates.ui.collectAsStateWithLifecycle()
    val version = state.release?.version ?: return
    if (state.postponed || !state.automatic) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(panel)
        .background(colors.primaryContainer).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(if (state.ready) "$version 已下载，可安装" else "发现新版本 $version", Modifier.weight(1f),
            color = colors.onPrimaryContainer, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        TextButton(onClick = updates::postpone) { Text("稍后") }
        TextButton(onClick = open) { Text("查看更新") }
    }
}

@Composable
internal fun UpdateRow(updates: AppUpdates, demo: Boolean, open: () -> Unit) {
    val state by updates.ui.collectAsStateWithLifecycle()
    val detail = when {
        demo -> "离线演示"
        state.step == UpdateStep.CHECKING -> "正在检查"
        state.step == UpdateStep.DOWNLOADING -> "正在下载"
        state.ready -> "可安装"
        state.release != null -> "发现新版"
        else -> "检查更新"
    }
    SettingRow(R.drawable.ic_refresh, "应用更新", detail, enabled = !demo, onClick = open)
}

@Composable
internal fun UpdateSheet(updates: AppUpdates, close: () -> Unit) {
    val context = LocalContext.current
    val state by updates.ui.collectAsStateWithLifecycle()
    val release = state.release
    val scope = rememberCoroutineScope()
    var launchError by remember { mutableStateOf("") }
    var allowed by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = updates.canInstall && context.packageManager.canRequestPackageInstalls()
    }
    fun open(intent: Intent, error: String) {
        launchError = ""
        try { context.startActivity(intent) }
        catch (_: Exception) { launchError = error }
    }
    fun check() {
        launchError = ""
        updates.checkNow()
    }

    DetailSheet("应用更新", close) {
        CardBody {
            Text("Token Monitor  ${BuildConfig.VERSION_NAME}", fontFamily = digits,
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Caption(if (BuildConfig.FLAVOR == "xiaomi") "小米实验版 · GitHub Releases" else "通用版 · GitHub Releases")
            Spacer(Modifier.height(14.dp))
            val message = when (state.step) {
                UpdateStep.CHECKING -> "正在检查 GitHub 正式版…"
                UpdateStep.DOWNLOADING -> "正在下载 ${release?.version}" + (state.progress?.let { " · $it%" } ?: "…")
                UpdateStep.VERIFYING -> "正在核对安装包和签名…"
                UpdateStep.IDLE -> when {
                    state.ready -> "${release?.version} 已下载并通过校验"
                    release != null -> "发现新版本 ${release.version}"
                    state.error.isNotEmpty() -> "暂时无法检查更新"
                    state.checkedAt > 0L -> "当前已是最新版本"
                    else -> "检查是否有新版本"
                }
            }
            Text(message, fontWeight = FontWeight.SemiBold, color = colors.primary, fontSize = 15.sp)
            if (state.step != UpdateStep.IDLE) {
                Spacer(Modifier.height(10.dp))
                val percent = state.progress
                if (state.step == UpdateStep.DOWNLOADING && percent != null) {
                    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (state.checkedAt > 0) {
                val time = Instant.ofEpochMilli(state.checkedAt).atZone(ZoneId.systemDefault())
                Caption("上次检查  ${time.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))}", Modifier.padding(top = 6.dp))
            }
        }
        if (state.error.isNotBlank()) Notice(state.error, warn = true)
        if (launchError.isNotBlank()) Notice(launchError, warn = true)
        if (!updates.canInstall) {
            Notice("调试版可检查正式版发布信息。两者包名不同，请到 GitHub 发布页获取正式版。")
        }
        when {
            state.step == UpdateStep.DOWNLOADING || state.step == UpdateStep.CHECKING ->
                Secondary("取消", onClick = updates::cancel)
            state.step == UpdateStep.VERIFYING -> Unit
            release == null || !updates.canInstall -> Primary("检查更新", icon = R.drawable.ic_refresh, onClick = ::check)
            !state.ready -> {
                Primary("下载 ${release.version}", onClick = updates::downloadNow)
                Caption("将使用当前网络下载匹配的 APK。下载后会核对 SHA-256、版本、包名和签名。")
            }
            !allowed -> {
                Primary("允许此来源安装应用") {
                    open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
                        "无法打开系统设置，请在系统的「安装未知应用」中允许此应用")
                }
                Caption("在系统设置中允许 Token Monitor 安装应用，返回后点「安装更新」。安装完成后可关闭此权限。")
            }
            else -> {
                Primary("安装更新") {
                    scope.launch {
                        updates.prepareInstall(release)?.let { open(it, "无法打开系统安装器，请检查安装权限") }
                    }
                }
                Caption("将打开 Android 安装器，由你确认覆盖安装。无需卸载当前版本。")
            }
        }
        if (updates.canInstall) CardBody {
            Toggle("自动检查更新", state.automatic, "连接账户或 Hub 后，每天检查一次 GitHub 正式版", updates::setAutomatic)
            if (state.automatic) {
                HorizontalDivider(color = colors.outlineVariant)
                Toggle("自动下载安装包", state.autoDownload, "仅使用非计费网络，安装前会请你确认", updates::setAutoDownload)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = {
                open(Intent(Intent.ACTION_VIEW, (release?.page ?: "$RELEASES/latest").toUri()), "无法打开发布页，请检查浏览器")
            }) { Text("GitHub 发布页") }
            if (updates.canInstall && release != null && state.step == UpdateStep.IDLE) {
                TextButton(onClick = ::check) { Text("重新检查") }
            }
        }
    }
}
