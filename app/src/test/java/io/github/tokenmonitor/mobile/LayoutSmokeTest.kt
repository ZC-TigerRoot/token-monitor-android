package io.github.tokenmonitor.mobile

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xxhdpi")
class LayoutSmokeTest {
    @Test fun launcherPreviewsShowTodayOnlyOnceAndTotalsOnlyOnCompactCard() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun labels(view: View): List<String> = when (view) {
            is TextView -> listOf(view.text.toString())
            is ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
            else -> emptyList()
        }
        for (layout in listOf(R.layout.preview_quota, R.layout.preview_usage)) {
            val texts = labels(RemoteViews(context.packageName, layout).apply(context, null))
            assertEquals(1, texts.count { it == context.getString(R.string.widget_today) })
            assertEquals(1, texts.count { it == context.getString(R.string.widget_preview_limit) })
            assertEquals(layout == R.layout.preview_quota, context.getString(R.string.widget_lifetime) in texts)
            assertEquals(layout == R.layout.preview_usage, context.getString(R.string.widget_preview_cost) in texts)
        }
    }

    @Test fun layoutsInflateInWidgetHost() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf(R.layout.widget_usage, R.layout.widget_usage_expanded, R.layout.widget_quota,
            R.layout.preview_quota, R.layout.preview_usage).forEach {
            val view = RemoteViews(context.packageName, it).apply(context, null)
            assertEquals(android.R.id.background, view.id)
        }
    }
}
