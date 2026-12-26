package io.github.tokenmonitor.mobile

import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.tokenmonitor.mobile.data.SealedFile
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.widget.WidgetData
import io.github.tokenmonitor.mobile.widget.Widgets
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HubReportsDeviceTest {
    @Test fun encryptedAggregatesSurviveReloadButSessionAndProjectRowsRemainInMemory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = SealedFile(context, "test-analytics-${UUID.randomUUID()}", Saved.serializer())
        val sample = Examples.data(System.currentTimeMillis()).copy(widgetContext = true)
        try {
            file.write(sample)
            val restored = requireNotNull(file.read())
            val usage = requireNotNull(restored.hub)
            assertNull(usage.tasks)
            assertNull(usage.privateData)
            assertEquals(sample.hub?.months, usage.months)
            assertEquals(sample.hub?.today, usage.today)
            assertEquals(sample.hub?.summary, usage.summary)
            assertEquals(2L, restored.readings.first().account.info?.credits?.count)
            assertNull(restored.widgetContextPercent(System.currentTimeMillis()))
        } finally {
            file.delete()
        }
    }

    @Test fun contextPercentageIsOptionalAndIsClearedOnRemoteViewsReapply() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val now = System.currentTimeMillis()
        val sample = Examples.data(now)
        val enabled = WidgetData.from(sample.copy(widgetContext = true), now)
        val disabled = WidgetData.from(sample, now)
        instrumentation.runOnMainSync {
            val card = Widgets.content(context, true, enabled, now).apply(context, null)
            val label = card.findViewById<TextView>(R.id.widget_context)
            assertEquals(View.VISIBLE, label.visibility)
            assertEquals("上次上下文 40%", label.text.toString())
            Widgets.content(context, true, disabled, now).reapply(context, card)
            assertEquals(View.GONE, label.visibility)
            assertTrue(label.text.isEmpty())
        }
    }
}
