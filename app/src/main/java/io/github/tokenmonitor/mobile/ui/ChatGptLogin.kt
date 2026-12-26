package io.github.tokenmonitor.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewModelScope
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.Source
import io.github.tokenmonitor.mobile.network.ChatGptOAuth
import io.github.tokenmonitor.mobile.network.ChatGptOAuth.Step
import io.github.tokenmonitor.mobile.network.explain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Survives switching to the browser and rotating. No device codes in bundles or on disk. */
internal class EditorSession : ViewModel() {
    val draft = mutableStateOf<Source?>(null)
    var pending by mutableStateOf(false)
        private set
    var code by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    var error by mutableStateOf("")
        private set
    var connected by mutableStateOf(false)
        private set
    private var job: Job? = null
    private val visible = MutableStateFlow(false)
    private var retry by mutableStateOf<CompletableDeferred<Unit>?>(null)
    val canRetryUsage get() = retry != null

    fun setVisible(value: Boolean) { visible.value = value }

    fun retryUsage() { retry?.complete(Unit) }

    // Only the suspended login holds the credentials. Cancelling or leaving the editor drops them.
    private suspend fun awaitUsageRetry(message: String) = withContext(Dispatchers.Main.immediate) {
        val signal = CompletableDeferred<Unit>()
        retry = signal
        status = message
        try {
            withTimeoutOrNull(120_000L) { signal.await() } != null
        } finally {
            if (retry === signal) retry = null
        }
    }

    fun authorize(repo: Repository, source: Source) {
        if (pending) return
        error = ""
        pending = true
        job = viewModelScope.launch {
            try {
                val session = ChatGptOAuth.Session(
                    // Keep the same coroutine across browser switches. Never cancel a POST in flight on stop.
                    awaitVisible = { visible.first { it } },
                    progress = { step, retrying ->
                        // Verification runs on IO. Post its status without blocking the request on a UI update.
                        launch {
                            if (step == Step.EXCHANGE) code = ""
                            status = when {
                                retrying -> "暂时无法解析 ${step.host}，正在重试…"
                                step == Step.USAGE -> "已获授权，正在验证额度…"
                                else -> "正在${step.action}…"
                            }
                        }
                    },
                    retryUsage = ::awaitUsageRetry,
                )
                repo.signIn(source, session) {
                    code = it
                    status = "正在等待授权…"
                }
                connected = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.explain()
            } finally {
                if (isActive) {
                    pending = false
                    code = ""
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        retry = null
        code = ""
        status = ""
        pending = false
        connected = false
        error = ""
    }
}

@Composable
internal fun DeviceLogin(session: EditorSession) {
    LifecycleStartEffect(session) {
        session.setVisible(true)
        onStopOrDispose { session.setVisible(false) }
    }
    val context = LocalContext.current
    val code = session.code
    var error by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (session.canRetryUsage) {
            Text("已获授权，额度尚未验证", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Notice(session.status, warn = true)
            Text("请在 2 分钟内重试，无需重新输入设备码。验证成功后才会保存连接。",
                color = colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 22.sp)
            Primary("重试验证额度", onClick = session::retryUsage)
        } else if (code.isEmpty()) {
            CircularProgressIndicator()
            Text(session.status)
        } else {
            CardBody {
                Text("ChatGPT 设备码", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(code, fontFamily = digits, fontWeight = FontWeight.Bold, fontSize = 30.sp,
                    color = colors.primary, modifier = Modifier.padding(vertical = 12.dp))
                Text("在 auth.openai.com 登录自己的账户，输入设备码并确认授权。完成后请返回 Token Monitor 继续验证额度，成功后会自动保存。",
                    fontSize = 14.sp, lineHeight = 22.sp, color = colors.onSurfaceVariant)
                TextButton(onClick = {
                    val clip = ClipData.newPlainText("ChatGPT", code)
                    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                    copied = runCatching { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip) }.isSuccess
                }) { Text(if (copied) "已复制设备码" else "复制设备码") }
            }
            Notice("仅在本人发起登录时使用此码，切勿分享。设备码最多有效 15 分钟。若页面提示未启用设备码登录，请检查账户安全设置。", warn = true)
            Primary("打开 ChatGPT 登录页") {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, ChatGptOAuth.LOGIN_PAGE.toUri())) }
                    .onFailure { error = "无法打开浏览器，请手动访问 ${ChatGptOAuth.LOGIN_PAGE}" }
            }
            if (error.isNotEmpty()) Notice(error, warn = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(session.status, Modifier.padding(start = 8.dp), color = colors.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        TextButton(onClick = session::cancel) { Text("取消登录") }
    }
}
