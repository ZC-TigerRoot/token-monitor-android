package io.github.tokenmonitor.mobile

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ApplicationProvider
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.widget.WidgetData
import io.github.tokenmonitor.mobile.widget.WidgetSlot
import io.github.tokenmonitor.mobile.widget.Widgets
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContextWidgetTest {
    @Test fun wideViewShowsOnlyOptedInPercentageWithoutOverwritingExistingFields() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val now = System.currentTimeMillis()
        val example = Examples.data(now)
        val enabled = WidgetData.from(example.copy(widgetContext = true), now)
        val disabled = WidgetData.from(example, now)
        for ((w, h) in listOf(250 to 100, 344 to 160, 420 to 190, 600 to 285)) {
            val host = AppWidgetHostView(context)
            fun show(data: WidgetData) {
                val views = Widgets.views(context, WidgetSlot(10, wide = true), data, now)
                // Use the framework host so the test exercises the same layout selection as the launcher.
                Shadow.directlyOn<Unit, AppWidgetHostView>(host, AppWidgetHostView::class.java, "updateAppWidget",
                    ClassParameter.from(RemoteViews::class.java, views))
                fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec(
                    (dp * context.resources.displayMetrics.density).toInt(), View.MeasureSpec.EXACTLY)
                host.measure(exact(w), exact(h))
                host.layout(0, 0, host.measuredWidth, host.measuredHeight)
            }
            show(enabled)
            fun label(id: Int): TextView = host.findViewById(id)
            val contextLabel = label(R.id.widget_context)
            assertEquals("上次上下文 40%", contextLabel.text.toString())
            assertEquals("估算 $8.74", label(R.id.widget_cost).text.toString())
            val file = File("build/reports/screens/widget-context-$w.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use { host.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            for (id in listOf(R.id.widget_cost, R.id.widget_total, R.id.widget_context, R.id.widget_sync)) {
                val item = label(id)
                assertEquals(View.VISIBLE, item.visibility)
                assertEquals("Clipped ${item.text} at $w", 0, item.layout.getEllipsisCount(0))
                assertTrue("Height ${item.text} at $w (${item.height} vs ${item.layout.height})", item.height >= item.layout.height)
            }
            show(disabled)
            assertEquals(View.GONE, label(R.id.widget_context).visibility)
            assertTrue(label(R.id.widget_context).text.isEmpty())
        }
    }
}
