package io.github.tokenmonitor.mobile.ui

import androidx.activity.compose.LocalActivity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.explain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServicePicker(close: () -> Unit, select: (Service) -> Unit) {
    var query by remember { mutableStateOf("") }
    val services = Service.entries.filterNot { it.isHub }.filter {
        it.title.contains(query.trim(), true) || it.summary.contains(query.trim(), true)
    }
    ModalBottomSheet(onDismissRequest = close, containerColor = colors.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).imePadding()) {
            Text("添加直查账户", fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text("手机直接访问所选接口，密钥不会发给 Hub。", fontSize = 13.sp,
                color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp))
            OutlinedTextField(query, { query = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true,
                shape = panel, leadingIcon = { Glyph(R.drawable.ic_search) }, placeholder = { Text("搜索服务") })
            Spacer(Modifier.height(10.dp))
            if (services.isEmpty()) Text("没有匹配的服务，可尝试自定义余额接口。", color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 20.dp))
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 22.dp)) {
                items(services) { service ->
                    Row(Modifier.fillMaxWidth().clip(panel).clickable { select(service) }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Logo(if (service.name.startsWith("NEW_API")) "newapi" else service.provider)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(service.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(service.summary, color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                        Glyph(R.drawable.ic_arrow, size = 16.dp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Confirm(title: String, description: String, button: String, cancel: () -> Unit,
                     waiting: Boolean = false, accept: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!waiting) cancel() }, containerColor = colors.surface,
        title = { Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
        text = { Text(description, lineHeight = 22.sp) },
        confirmButton = { TextButton(onClick = accept, enabled = !waiting) { Text(button, color = colors.error) } },
        dismissButton = { TextButton(onClick = cancel, enabled = !waiting) { Text("取消") } })
}

@Composable
internal fun DirectAccountActions(source: Source, edit: () -> Unit, remove: () -> Unit) {
    val action = if (source.service == Service.CODINGPASS) "更新 Cookie" else "编辑账户"
    HorizontalDivider(Modifier.padding(top = 10.dp), color = colors.outlineVariant)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(edit, Modifier.weight(1f).semantics { contentDescription = "${source.title}，$action" }) {
            Glyph(R.drawable.ic_key, size = 16.dp, tint = colors.primary)
            Spacer(Modifier.width(5.dp))
            Text(action, fontSize = 13.sp)
        }
        TextButton(remove, Modifier.weight(1f).semantics { contentDescription = "${source.title}，删除账户" }) {
            Glyph(R.drawable.ic_trash, size = 16.dp, tint = colors.error)
            Spacer(Modifier.width(5.dp))
            Text("删除账户", color = colors.error, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun AccountPrivacyNotice() {
    Notice("点右上角盾牌退出隐私模式，即可编辑或删除已有账户。")
}

@Composable
internal fun SubHeader(title: String, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(R.drawable.ic_back, "返回", onClick = close)
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
    }
}

private fun Service.credentialLabel(): String = when (this) {
    Service.HUB -> "Hub 共享密钥（Secret）"
    Service.CODEX -> "ChatGPT 访问令牌"
    Service.CODINGPASS -> "控制台 Cookie 请求头"
    Service.VERCEL_TOKEN_PASS -> "Vercel AI Gateway API Key"
    Service.CLAUDE -> "Claude OAuth 访问令牌"
    Service.NEW_API_ACCOUNT, Service.SUB2API -> "账户访问令牌"
    Service.NEW_API_TOKEN -> "模型调用密钥"
    Service.COPILOT -> "Copilot OAuth 访问令牌"
    Service.HERMES -> "Nous Portal 访问令牌"
    Service.DEVIN -> "Devin 访问令牌"
    else -> "API Key"
}

private fun Service.guide(international: Boolean) = when (this) {
    Service.HUB -> "在电脑端打开多设备同步，填写同一 Hub 的地址和共享密钥。手机仅读取统计和历史，不会注册为采集设备。"
    Service.CODEX -> "使用本人已授权的 ChatGPT 访问令牌，可选填工作区 ID。普通 OpenAI API Key 不适用。令牌到期后需手动更新。"
    Service.CODINGPASS -> "登录 codingpass.ai/app，从控制台请求复制 Cookie 值，可含 Cookie: 前缀。仅发送至 codingpass.ai，登录失效后需要更新。请勿使用模型 API Key 或分享 Cookie。"
    Service.VERCEL_TOKEN_PASS -> "填写套餐所属团队的 AI Gateway API Key，不是 Vercel 个人访问令牌。只查询团队共享的 Token Pass 额度，不含普通网关余额。"
    Service.CLAUDE -> "使用可读取用量的 Claude OAuth 访问令牌，普通 Anthropic API Key 不适用。令牌到期后需手动更新。"
    Service.GLM -> if (international) "使用 api.z.ai 的 API Key，查询编程套餐窗口和可用余额。" else "使用智谱开放平台的 API Key，查询编程套餐窗口和可用余额。"
    Service.GLM_TEAM -> "填写智谱国内站的团队 API Key、组织 ID 和项目 ID，读取对应项目的共享额度。"
    Service.DEVIN -> "使用本人有权访问的组织 ID（如 org-123）或短名称（如 my-team），查询每日、每周额度和额外余额。"
    Service.MINIMAX, Service.MINIMAX_PAYG -> "选择密钥所属站点。不同区域的账号和余额相互独立。"
    Service.DEEPSEEK -> "使用 DeepSeek 开放平台的 API Key，显示接口返回的可用余额和币种。"
    Service.OPENROUTER -> "普通密钥可查看自身消费与限额。账户余额取决于密钥是否有 credits 权限。"
    Service.KIMI -> "使用 Kimi Code 编程套餐密钥，查询可用的短时、周和月额度。"
    Service.COPILOT -> "使用已授权访问 Copilot 用量接口的令牌。支持 github.com，权限和可用字段由服务端决定。"
    Service.OPENCODE_GO -> "使用 OpenCode Go API Key 查询订阅窗口。滚动时长按原项目约定显示为约 5 小时。"
    Service.CLINE -> "使用 Cline API Key 查询 ClinePass 订阅窗口。账户允许时也会读取积分和本月付费消费。"
    Service.FACTORY -> "使用 Factory API Key 查询 Droid 订阅用量。支持 Standard、Core 和旧版计费。"
    Service.HERMES -> "使用已获授权的 Nous Portal 访问令牌读取 Hermes 套餐和可用积分。到期后需手动更新。"
    Service.OLLAMA -> "使用 Ollama 云端 API Key，查询套餐与已购额度。"
    Service.NEW_API_ACCOUNT -> "使用具有 profile:read 权限的账户访问令牌。usage:read 可读取各期消费。旧版站点可能要求填写用户 ID。"
    Service.NEW_API_TOKEN -> "使用模型调用密钥查询该令牌的剩余额度。站点根地址可带 /v1。"
    Service.SUB2API -> "填写 Sub2API 站点根地址和本人账户访问令牌。令牌过期后需要手动更新。"
    Service.CUSTOM -> "输入完整 GET 地址，指定 JSON 数字字段。数组用数字下标，例如 balance_infos.0.total_balance。"
}

private fun Service.destination(international: Boolean) = when (this) {
    Service.CODEX -> "chatgpt.com"
    Service.CODINGPASS -> "codingpass.ai"
    Service.VERCEL_TOKEN_PASS -> "ai-gateway.vercel.sh"
    Service.CLAUDE -> "api.anthropic.com"
    Service.DEEPSEEK -> "api.deepseek.com"
    Service.OPENROUTER -> "openrouter.ai"
    Service.KIMI -> "api.kimi.com"
    Service.GLM -> if (international) "api.z.ai" else "open.bigmodel.cn"
    Service.GLM_TEAM -> "open.bigmodel.cn"
    Service.DEVIN -> "app.devin.ai"
    Service.MINIMAX, Service.MINIMAX_PAYG -> if (international) "api.minimax.io" else "api.minimaxi.com"
    Service.COPILOT -> "api.github.com"
    Service.OLLAMA -> "ollama.com"
    Service.OPENCODE_GO -> "opencode.ai"
    Service.CLINE -> "api.cline.bot"
    Service.FACTORY -> "api.factory.ai、app.factory.ai"
    Service.HERMES -> "portal.nousresearch.com"
    else -> ""
}

@Composable
internal fun ConnectionEditor(
    initial: Source, editing: Boolean, session: EditorSession, authorize: (Source) -> Unit,
    close: () -> Unit, remove: () -> Unit, save: suspend (Source) -> Unit,
) {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val wasSecure = (activity?.window?.attributes?.flags?.and(flag) ?: 0) != 0
        activity?.window?.addFlags(flag)
        onDispose { if (!wasSecure) activity?.window?.clearFlags(flag) }
    }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var form by remember(initial) { mutableStateOf(initial) }
    var divisor by remember(initial) { mutableStateOf(initial.mapping.divisor.toString()) }
    var monthlyGrant by remember(initial) {
        mutableStateOf(initial.monthlyGrant.takeIf { it > 0 }?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    val service = initial.service
    var oauth by remember(initial) { mutableStateOf(service == Service.CODEX && (!editing || initial.codexOAuth)) }
    val keepOAuth = oauth && editing && initial.codexOAuth
    var waiting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    BackHandler(onBack = close)
    fun submit(action: suspend () -> Unit) {
        if (waiting) return
        focus.clearFocus()
        keyboard?.hide()
        waiting = true
        error = ""
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.explain() }
            finally { waiting = false }
        }
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 14.dp)) {
        SubHeader(if (editing) "编辑连接" else if (service.isHub) "连接同步服务器" else "添加直查账户", close)
        if (session.pending) {
            DeviceLogin(session)
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            CardBody {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Logo(service.provider, 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(if (service.isHub) "Token Monitor Hub" else service.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        if (!service.hasUrl) Text(if (oauth) "auth.openai.com · chatgpt.com" else service.destination(form.international),
                            fontSize = 12.sp, color = colors.onSurfaceVariant)
                    }
                }
                Text(if (oauth) "通过 Codex 设备码在系统浏览器登录 ChatGPT，成功后自动续期。授权页可能显示 Codex，权限可能超过额度读取范围。本应用只查询用量，不会发起模型请求。"
                    else service.guide(form.international), fontSize = 13.sp, lineHeight = 21.sp,
                    color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
            }
            if (service == Service.CODEX) {
                Segments(listOf("ChatGPT OAuth", "访问令牌"), if (oauth) 0 else 1, Modifier.fillMaxWidth()) { index ->
                    if (!waiting && oauth != (index == 0)) {
                        oauth = index == 0
                        error = ""
                        session.cancel()
                        form = initial.copy(name = form.name, codexOAuth = oauth,
                            accountId = if (oauth == initial.codexOAuth) initial.accountId else "")
                    }
                }
                if (keepOAuth) Secondary("重新登录 ChatGPT") { if (!waiting) authorize(form) }
            }
            if (service.isHub) {
                Segments(listOf("密钥连接", "Worker 公开统计"), if (form.publicStats) 1 else 0, Modifier.fillMaxWidth()) {
                    if (!waiting) form = form.copy(publicStats = it == 1, secret = "")
                }
                if (form.publicStats) Text("仅适用于已启用公开统计的 Worker，不会发送密钥。该模式不包含完整历史和设备信息。",
                    color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 20.sp)
            }
            if (service.hasRegion) Segments(listOf("国内站", "国际站"), if (form.international) 1 else 0, Modifier.fillMaxWidth()) {
                if (!waiting) form = form.copy(international = it == 1, secret = "")
            }
            @Composable
            fun field(label: String, value: String, hint: String = "", type: KeyboardType = KeyboardType.Text, change: (String) -> Unit) {
                val cookie = service == Service.CODINGPASS && type == KeyboardType.Password
                OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) },
                    placeholder = if (hint.isBlank()) null else { { Text(hint, fontSize = 13.sp) } },
                    trailingIcon = if (!cookie || value.isEmpty()) null else { {
                        TextButton(onClick = { change("") }, enabled = !waiting) { Text("清空输入", fontSize = 12.sp) }
                    } },
                    enabled = !waiting, singleLine = !cookie, maxLines = if (cookie) 3 else 1, shape = panel,
                    visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false))
            }
            if (service.hasUrl) {
                field(when (service) {
                    Service.HUB -> "Hub 地址"
                    Service.CUSTOM -> "完整接口地址"
                    else -> "站点根地址"
                }, form.url, if (service == Service.CUSTOM) "https://example.com/user/balance" else "https://example.com",
                    KeyboardType.Uri) {
                    form = form.copy(url = it.take(2048), allowPrivateHttp = false, secret = "")
                }
                if (form.url.trim().startsWith("http://", true)) {
                    Row(Modifier.fillMaxWidth().clip(panel).background(colors.errorContainer)
                        .clickable(enabled = !waiting) { form = form.copy(allowPrivateHttp = !form.allowPrivateHttp) }
                        .padding(vertical = 10.dp, horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(form.allowPrivateHttp, { form = form.copy(allowPrivateHttp = it) }, enabled = !waiting)
                        Text("允许可信内网 IP 使用明文 HTTP。网络中的其他人可能看到密钥和统计数据。",
                            color = colors.onErrorContainer, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(end = 10.dp))
                    }
                }
            }
            if (!form.publicStats && !oauth) {
                if (editing && service == Service.CODINGPASS) {
                    Caption("原 Cookie 不会显示，留空则沿用。粘贴新 Cookie 后点「验证并保存」，验证失败不会覆盖原连接。")
                }
                field(service.credentialLabel(), form.secret,
                    if (editing && !initial.publicStats && !initial.codexOAuth) "留空沿用原凭据" else if (service == Service.CODINGPASS)
                        "名称=值; 名称=值" else "仅填写密钥，不含引号", KeyboardType.Password) {
                    form = form.copy(secret = it.take(16385))
                    error = ""
                }
                if (editing && service == Service.CODINGPASS && form.secret.isNotBlank()) {
                    Caption("若无法确认是同一账户，保存后会重置每日记录、固定项和余额提醒。旧版连接可先用原 Cookie 刷新一次。")
                }
            }
            val accountField = when (service) {
                Service.CODEX -> "ChatGPT Account ID（可选）"
                Service.NEW_API_ACCOUNT -> "New-Api-User 用户 ID（可选）"
                Service.GLM_TEAM -> "组织 ID（Organization）"
                Service.DEVIN -> "组织 ID 或短名称"
                else -> null
            }
            if (accountField != null && !oauth) {
                field(accountField, form.accountId, type = KeyboardType.Ascii) { form = form.copy(accountId = it.take(161)) }
            }
            if (service == Service.GLM_TEAM) {
                field("项目 ID（Project）", form.projectId, type = KeyboardType.Ascii) { form = form.copy(projectId = it.take(161)) }
            }
            if (service == Service.VERCEL_TOKEN_PASS) {
                field("月度总额度（USD，可选）", monthlyGrant, "留空或填 0 表示自动", KeyboardType.Decimal) {
                    monthlyGrant = it.take(32)
                    error = ""
                }
                Caption("月总额按 5 小时上限的 5 倍推算。仅在没有上限时使用这里填写的当期总额度，不是月费。")
            }
            if (!service.isHub) {
                field("账户名称（可选）", form.name, "例如个人或工作") { form = form.copy(name = it.take(40)) }
            }
            if (service == Service.CUSTOM) {
                val map = form.mapping
                Segments(listOf("Bearer", "X-API-Key"), if (map.apiKeyHeader) 1 else 0, Modifier.fillMaxWidth()) {
                    if (!waiting) form = form.copy(mapping = map.copy(apiKeyHeader = it == 1), secret = "")
                }
                field("剩余字段", map.remaining, "data.balance") { form = form.copy(mapping = map.copy(remaining = it.trim())) }
                field("已用字段（可选）", map.used, "data.used") { form = form.copy(mapping = map.copy(used = it.trim())) }
                field("总额字段（可选）", map.total, "data.total") { form = form.copy(mapping = map.copy(total = it.trim())) }
                field("币种或单位", map.currency, "USD、CNY 或 CREDITS") {
                    form = form.copy(mapping = map.copy(currency = it.trim().uppercase().take(8)))
                }
                field("金额换算除数", divisor, "单位为分时填 100", KeyboardType.Decimal) { divisor = it.take(22) }
            }
            Text(if (form.publicStats) "只读公开数据，连接后可在设置中移除。" else
                "仅连接你信任的服务。凭据由 Android Keystore 加密保护，保存在当前手机上。",
                color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 19.sp)
            if (editing) TextButton(onClick = remove, enabled = !waiting, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Glyph(R.drawable.ic_trash, size = 17.dp, tint = colors.error)
                Spacer(Modifier.width(5.dp))
                Text(if (service.isHub) "移除连接" else "删除直查账户", color = colors.error)
            }
        }
        val issue = error.ifBlank { session.error }
        if (issue.isNotBlank()) Notice(issue, Modifier.padding(top = 8.dp), warn = true)
        Primary(when {
            waiting -> "正在验证连接"
            oauth && !keepOAuth -> "使用 ChatGPT 登录"
            else -> "验证并保存"
        }, Modifier.padding(vertical = 12.dp),
            waiting = waiting) {
            if (oauth && !keepOAuth) {
                error = ""
                focus.clearFocus()
                keyboard?.hide()
                authorize(form)
            } else submit {
                val grant = if (monthlyGrant.isBlank()) 0.0 else monthlyGrant.trim().toBigDecimalOrNull()?.toDouble() ?: -1.0
                save(form.copy(monthlyGrant = grant, mapping = form.mapping.copy(divisor = divisor.toDoubleOrNull() ?: 0.0)))
            }
        }
    }
}
