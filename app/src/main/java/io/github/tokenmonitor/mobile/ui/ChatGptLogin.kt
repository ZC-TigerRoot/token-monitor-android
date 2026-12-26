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
import androidx.lifecycle.viewModelScope
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.Source
import io.github.tokenmonitor.mobile.network.ChatGptOAuth
import io.github.tokenmonitor.mobile.network.explain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Survives switching to the browser and rotating. No device codes in bundles or on disk. */
internal class EditorSession : ViewModel() {
    val draft = mutableStateOf<Source?>(null)
    var pending by mutableStateOf(false)
        private set
    var code by mutableStateOf("")
        private set
    var error by mutableStateOf("")
        private set
    var connected by mutableStateOf(false)
        private set
    private var job: Job? = null

    fun authorize(repo: Repository, source: Source) {
        if (pending) return
        error = ""
        pending = true
        job = viewModelScope.launch {
            try {
                repo.signIn(source) { code = it }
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
        code = ""
        pending = false
        connected = false
        error = ""
    }
}

@Composable
internal fun DeviceLogin(session: EditorSession) {
    val context = LocalContext.current
    val code = session.code
    var error by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (code.isEmpty()) {
            CircularProgressIndicator()
            Text("正在申请设备码…")
        } else {
            CardBody {
                Text("ChatGPT 设备码", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(code, fontFamily = digits, fontWeight = FontWeight.Bold, fontSize = 30.sp,
                    color = colors.primary, modifier = Modifier.padding(vertical = 12.dp))
                Text("在 auth.openai.com 登录自己的账户，输入本页设备码并确认授权。完成后返回应用，验证额度后会自动保存。",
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
                Text("  等待授权并验证额度…", color = colors.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        TextButton(onClick = session::cancel) { Text("取消登录") }
    }
}
