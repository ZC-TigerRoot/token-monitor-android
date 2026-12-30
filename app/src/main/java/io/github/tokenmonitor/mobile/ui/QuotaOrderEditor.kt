package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.AccountGroup
import io.github.tokenmonitor.mobile.model.moveQuota

// Keep layout and hit testing stationary. Only the drawn rows move until the user drops.
private class QuotaDrag(val from: Int, private val edges: List<Int>) {
    val height = (edges[from + 1] - edges[from]).toFloat()
    var distance by mutableFloatStateOf(0f)
    val top get() = (edges[from] + distance).coerceIn(0f, edges.last() - height)
    private fun center(row: Int) = (edges[row] + edges[row + 1]) / 2f

    val to by derivedStateOf {
        var row = from
        if (distance > 0) {
            while (row + 1 < edges.lastIndex && top + height > center(row + 1)) row++
        } else {
            while (row > 0 && top < center(row - 1)) row--
        }
        row
    }

    fun translation(row: Int) = when {
        row == from -> top - edges[from]
        row > from && row <= to -> -height
        row < from && row >= to -> height
        else -> 0f
    }
}

@Composable
internal fun CustomQuotaOrder(groups: List<AccountGroup>, update: ChangeOptions) {
    val rows = groups.filter { it.orderIds.isNotEmpty() }
    if (rows.size < 2) {
        Caption("至少需要两个有稳定标识的账户才能调整顺序。")
        return
    }
    Caption("长按拖动账户，松手保存。所有来源共用此顺序。")
    val ids = rows.map { it.orderIds }
    val heights = remember(rows.size) { IntArray(rows.size) }
    var drag by remember(ids) { mutableStateOf<QuotaDrag?>(null) }
    val haptics = LocalHapticFeedback.current
    val move by rememberUpdatedState { index: Int, step: Int ->
        if (step != 0) update { it.moveQuota(rows, rows[index], step) }
    }

    // Both the sheet and settings page already scroll. Reveal the next slot and compensate
    // for the parent's motion so the lifted row stays under the finger.
    val requester = remember { BringIntoViewRequester() }
    val margin = with(LocalDensity.current) { 24.dp.toPx() }
    var listY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(drag) {
        val active = drag ?: return@LaunchedEffect
        snapshotFlow { active.top }.collect { top ->
            if (active.distance != 0f) {
                requester.bringIntoView(Rect(0f, top - margin, 1f, top + active.height + margin))
            }
        }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester).onGloballyPositioned {
        val y = it.positionInRoot().y
        drag?.let { active -> active.distance += listY - y }
        listY = y
    }.pointerInput(ids) {
        detectDragGesturesAfterLongPress(
            onDragStart = { point ->
                val edges = heights.runningFold(0, Int::plus)
                val from = heights.indices.firstOrNull { point.y < edges[it + 1] }
                if (from != null) {
                    drag = QuotaDrag(from, edges)
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            },
            onDrag = { change, amount ->
                change.consume()
                drag?.let { it.distance += amount.y }
            },
            onDragEnd = {
                drag?.let { move(it.from, it.to - it.from) }
                drag = null
            },
            onDragCancel = { drag = null },
        )
    }) {
        rows.forEachIndexed { index, group ->
            val lifted = drag?.from == index
            val modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .onSizeChanged { heights[index] = it.height }
                .zIndex(if (lifted) 1f else 0f)
                .graphicsLayer { translationY = drag?.translation(index) ?: 0f }
                .then(if (lifted) Modifier.shadow(4.dp, panel).background(colors.primaryContainer) else Modifier)
            OrderRow(group, modifier, canMoveUp = drag == null && index > 0,
                canMoveDown = drag == null && index < rows.lastIndex) { move(index, it) }
        }
    }
    if (rows.size != groups.size) Caption("没有稳定标识的账户保留原有顺序，显示在末尾。")
}

@Composable
private fun OrderRow(group: AccountGroup, modifier: Modifier, canMoveUp: Boolean, canMoveDown: Boolean, move: (Int) -> Unit) {
    val read = group.primary
    val account = read.account
    val title = listOf(account.title, account.label).filter(String::isNotBlank).joinToString(" · ")
    val source = if (group.merged) "已合并" else if (read.fromHub) "Hub 同步" else "手机直查"
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Glyph(R.drawable.ic_drag_handle, "长按拖动 $title", 19.dp, colors.outline, Modifier.padding(end = 5.dp))
        Logo(account.provider, 28.dp)
        Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Caption(listOf(source, account.plan).filter(String::isNotBlank).joinToString(" · "))
        }
        IconButton(enabled = canMoveUp, onClick = { move(-1) }) {
            Glyph(R.drawable.ic_arrow, "上移 $title", 20.dp, LocalContentColor.current, Modifier.rotate(-90f))
        }
        IconButton(enabled = canMoveDown, onClick = { move(1) }) {
            Glyph(R.drawable.ic_arrow, "下移 $title", 20.dp, LocalContentColor.current, Modifier.rotate(90f))
        }
    }
}
