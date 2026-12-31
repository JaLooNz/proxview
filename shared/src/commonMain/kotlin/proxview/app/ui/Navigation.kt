package proxview.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import proxview.app.AppState
import proxview.app.Tab

/** A line of the menu: a place to go to, or something to do */
internal sealed interface MenuItem {
    val label: String
}

internal class Go(val tab: Tab, override val label: String = tab.label) : MenuItem

internal class Act(override val label: String, val enabled: Boolean, val run: () -> Unit) : MenuItem

/** A part of the app in the menu: a heading and its lines, in the order they are listed */
internal class MenuSection(val title: String, val items: List<MenuItem>)

/** The views of a capture, what the menu lists under View */
internal val VIEWS = listOf(Tab.FRAMES, Tab.CARDS, Tab.APDUS, Tab.TIMELINE)

/** The menu, from the top. Every tab once. Nothing that changes files while a capture runs */
internal fun menuSections(state: AppState, saveAs: () -> Unit): List<MenuSection> {
    val free = !state.sniffing
    val open = state.title.isNotEmpty()
    return listOf(
        MenuSection(
            "File",
            listOf(
                Act("New capture", free) { state.newCapture() },
                Act("Open…", free && state.platform.canPick) { state.pickFile() },
                Go(Tab.FILES),
                Act("Save", free && open) { state.save() },
                Act("Save as…", free && open, saveAs),
                Act("Close", free && open) { state.closeCapture() },
            ),
        ),
        MenuSection("View", VIEWS.map(::Go)),
        MenuSection("Device and settings", listOf(Go(Tab.CONNECTION), Go(Tab.SETTINGS), Go(Tab.LOG))),
    )
}

/** Wide enough to keep the menu open beside the content, the expanded width of Material */
internal val MENU_BESIDE = 840.dp

/** The three lines that open the menu. Drawn: the app has no icon library */
@Composable
internal fun MenuButton(open: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurface
    IconButton(onClick = open, modifier = Modifier.semantics { contentDescription = "Menu" }) {
        Canvas(Modifier.size(22.dp, 16.dp)) {
            val w = 2.dp.toPx()
            for (i in 0..2) {
                val y = w / 2 + i * (size.height - w) / 2
                drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = w, cap = StrokeCap.Round)
            }
        }
    }
}

/** The bar above the content on a narrow screen: the menu button and where one is */
@Composable
internal fun TopBar(title: String, open: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = if (LocalLow.current) 0.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MenuButton(open)
        Text(title, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    HorizontalDivider()
}

/**
 * What the menu shows, in the drawer of a narrow screen or beside the content of a wide one. `home`: the start screen is
 * shown, no line is the current one. `chosen` after a choice
 */
@Composable
internal fun MenuContent(state: AppState, home: Boolean, saveAs: () -> Unit, chosen: () -> Unit = {}) {
    Column(Modifier.testTag("menu").fillMaxHeight().width(240.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text("ProxView", Modifier.padding(start = 16.dp, top = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        for ((i, s) in menuSections(state, saveAs).withIndex()) {
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
            if (s.title.isNotEmpty()) {
                Text(
                    s.title,
                    Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (item in s.items) {
                if (item is Act && !item.enabled) {
                    Text(
                        item.label,
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    )
                    continue
                }
                NavigationDrawerItem(
                    label = { Text(item.label) },
                    selected = item is Go && !home && state.tab == item.tab,
                    onClick = {
                        when (item) {
                            is Go -> state.tab = item.tab
                            is Act -> item.run()
                        }
                        chosen()
                    },
                )
            }
        }
    }
}

/** The views of the open capture, one tap from each other. The menu has the rest of the app */
@Composable
internal fun ViewTabs(state: AppState) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        for (t in VIEWS) {
            val on = state.tab == t
            val place = remember { BringIntoViewRequester() }
            LaunchedEffect(on) { if (on) place.bringIntoView() }
            Column(
                Modifier.bringIntoViewRequester(place).semantics { selected = on }.clickable(role = Role.Tab) { state.tab = t }.padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    t.label,
                    Modifier.padding(vertical = if (LocalLow.current) 7.dp else 12.dp),
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                )
                Box(Modifier.height(2.dp).width(36.dp).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background))
            }
        }
    }
    HorizontalDivider()
}
