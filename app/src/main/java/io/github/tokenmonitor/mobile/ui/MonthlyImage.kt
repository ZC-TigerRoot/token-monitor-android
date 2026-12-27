package io.github.tokenmonitor.mobile.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import io.github.tokenmonitor.mobile.model.*
import java.io.OutputStream

/** The on-screen preview, saved PNG and Android share sheet all use the same immutable report. */
internal fun MonthlyReport.image(theme: ThemeColor): Bitmap {
    val ink = theme.palette.ink.toArgb()
    val highlight = theme.palette.highlight.toArgb()
    val caption = theme.palette.muted.toArgb()
    val accent = theme.palette.day.primary.toArgb()
    val light = theme.palette.day.primaryContainer.toArgb()
    val grey = Color.rgb(83, 99, 103)
    val bottom = if (rank.isEmpty()) 930 else 1030 + 92 * rank.size
    val result = createBitmap(1080, bottom + 124)
    val canvas = Canvas(result)
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) {
        paint.color = color
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, paint)
    }
    fun line(value: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false,
             max: Float = 920f, right: Boolean = false) {
        paint.textSize = size
        paint.color = color
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        val text = TextUtils.ellipsize(value.replace(Regex("[\\p{Cc}\\p{Cf}]"), " "), paint, max, TextUtils.TruncateAt.END)
        canvas.drawText(text.toString(), x, y, paint)
    }
    canvas.drawColor(Color.WHITE)
    rect(32f, 32f, 1016f, 420f, 48f, ink)
    line("Token Monitor", 84f, 116f, 43f, Color.WHITE, true)
    line("${month.year} 年 ${month.monthValue} 月", 992f, 113f, 36f, highlight, true, right = true)
    line(if (partial) "已记录的 Token" else "月度 Token", 84f, 194f, 33f, caption)
    val number = grouped(tokens)
    line(number, 78f, 306f, (1250f / number.length).coerceIn(56f, 106f), Color.WHITE, true)
    val badge = listOfNotNull(costLabel?.let { "估算 $it" }, comparison?.let { "较上月同期 $it" })
        .joinToString("     /     ").ifBlank { "已记录 ${count} 天" }
    line(badge, 84f, 395f, 35f, highlight, true)
    line("每日用量", 72f, 550f, 42f, ink, true)
    val summary = if (count == 0) "仅有月度汇总" else "已记录活跃 $active 天   ·   日峰值 ${compact(peak)}"
    line(summary, 1008f, 548f, 31f, grey, max = 650f, right = true)
    val step = 936f / series.size
    series.forEachIndexed { index, tokens ->
        val x = 72f + step * index
        val w = step - 7f
        if (tokens == null) {
            rect(x, 808f, w, 5f, 2.5f, Color.LTGRAY)
        } else {
            val height = (tokens.toFloat() / peak.coerceAtLeast(1L) * 200).coerceAtLeast(6f)
            rect(x, 814f - height, w, height, 6f, if (tokens == peak) ink else accent)
        }
        if (index in listOf(0, 7, 14, 21, series.lastIndex)) line("${index + 1}", x, 866f, 27f, grey)
    }
    if (rank.isNotEmpty()) {
        line(if (byModel) "常用模型" else "常用工具", 72f, 982f, 42f, ink, true)
        rank.forEachIndexed { i, (name, value) ->
            val y = 1060f + 92f * i
            line(name, 72f, y, 34f, ink, true, 680f)
            line(compact(value), 1008f, y, 34f, accent, true, 210f, right = true)
            rect(72f, y + 20f, 936f, 10f, 5f, light)
            rect(72f, y + 20f, (936f * value / tokens.coerceAtLeast(1L)).coerceIn(0f, 936f), 10f, 5f, accent)
        }
    }
    val footer = if (sample) "离线演示数据" else "Token Monitor Android"
    line(footer, 72f, bottom + 53f, 27f, accent, true)
    line("逐日记录 $count / ${series.size} 天   ·   灰色为无记录", 1008f, bottom + 53f, 26f, grey, right = true)
    return result
}

internal fun MonthlyReport.png(theme: ThemeColor, stream: OutputStream) {
    val bitmap = image(theme)
    try { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) }
    finally { bitmap.recycle() }
}
