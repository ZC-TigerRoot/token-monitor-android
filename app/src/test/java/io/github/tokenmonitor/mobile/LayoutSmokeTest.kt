package io.github.tokenmonitor.mobile

import android.content.Context
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xxhdpi")
class LayoutSmokeTest {
    @Test fun layoutsInflateInWidgetHost() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf(R.layout.widget_usage, R.layout.widget_quota, R.layout.preview_quota, R.layout.preview_usage).forEach {
            val view = RemoteViews(context.packageName, it).apply(context, null)
            assertEquals(android.R.id.background, view.id)
        }
    }
}
