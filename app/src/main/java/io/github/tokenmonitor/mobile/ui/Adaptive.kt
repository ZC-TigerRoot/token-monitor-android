package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Uses available content width after system bars, navigation and split-screen constraints. */
@Composable
internal fun AdaptiveFeed(
    first: LazyListScope.() -> Unit,
    second: LazyListScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val split = maxWidth >= 700.dp
        val gap = Arrangement.spacedBy(10.dp)
        val padding = PaddingValues(horizontal = if (split) 10.dp else 18.dp, vertical = 6.dp)
        if (split) {
            Row(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                LazyColumn(Modifier.weight(1f), contentPadding = padding, verticalArrangement = gap) {
                    first()
                    item { Spacer(Modifier.height(14.dp)) }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = padding, verticalArrangement = gap) {
                    second()
                    item { Spacer(Modifier.height(14.dp)) }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = gap) {
                first()
                second()
                item { Spacer(Modifier.height(14.dp)) }
            }
        }
    }
}

@Composable
internal fun AdaptivePanels(
    first: @Composable ColumnScope.() -> Unit,
    second: @Composable ColumnScope.() -> Unit,
) {
    AdaptiveFeed(first = {
        item { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), content = first) }
    }, second = {
        item { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp), content = second) }
    })
}

@Composable
internal fun SideNavigation(page: Page, onSelect: (Page) -> Unit) {
    NavigationRail(containerColor = colors.surface, windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Page.entries.forEach { entry ->
                NavigationRailItem(selected = page == entry, onClick = { onSelect(entry) },
                    icon = { Glyph(entry.icon, tint = if (page == entry) colors.primary else colors.onSurfaceVariant) },
                    label = { Text(entry.title) })
            }
        }
    }
}
