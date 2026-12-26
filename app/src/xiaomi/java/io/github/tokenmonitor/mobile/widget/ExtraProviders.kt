package io.github.tokenmonitor.mobile.widget

class XiaomiQuotaWidget : BaseWidget()
class XiaomiUsageWidget : BaseWidget()

internal val extraProviders = listOf(
    WidgetProvider(XiaomiQuotaWidget::class.java, wide = false, xiaomi = true),
    WidgetProvider(XiaomiUsageWidget::class.java, wide = true, xiaomi = true),
)
