package proxview.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import proxview.app.AppState
import proxview.core.live.ApduGroup
import proxview.core.live.ApduRow
import proxview.core.live.ApduTree

/** What is folded in the tree. */
class TreeFolds {
    /** Folded cards, by the key of their visit */
    var cards by mutableStateOf(emptySet<Int>())
        private set

    /** Whether commands show their response, those that are yet to come as well */
    var responses by mutableStateOf(true)
        private set

    /** Commands that do it the other way */
    private var others by mutableStateOf(emptySet<Int>())

    fun isOpen(command: Int) = responses != command in others

    fun turnCard(key: Int) {
        cards = if (key in cards) cards - key else cards + key
    }

    fun turnCommand(key: Int) {
        others = if (key in others) others - key else others + key
    }

    fun turnAll() {
        responses = !responses
        others = emptySet()
    }

    /** Opens what `key` is in. */
    fun reveal(tree: ApduTree, key: Int) {
        tree.groupOf(key)?.let { cards = cards - cardKey(it) }
        val e = tree.exchangeOf(key) ?: return
        if (e.response?.key == key && !isOpen(e.key)) turnCommand(e.key)
    }
}

/** There is little room: a name that can be read stands without its bytes. */
private fun short(title: String) = title.replace(NAMED, "$1")

private val NAMED = Regex("[0-9A-F]{4,} (\"[^\"]+\")")

private fun cardKey(g: ApduGroup) = g.visit?.key ?: -1

/** A line of the tree. */
private sealed interface Node {
    val id: String

    class Card(val group: ApduGroup, val open: Boolean) : Node {
        override val id = "card ${cardKey(group)}"
    }

    /** `open`: null if there is nothing to fold */
    class Item(val row: ApduRow, val open: Boolean?) : Node {
        override val id = "apdu ${row.key}"
    }

    class Silent(val command: Int) : Node {
        override val id = "silent $command"
    }
}

private fun nodes(tree: ApduTree, folds: TreeFolds, waiting: Boolean): List<Node> {
    val out = ArrayList<Node>()
    // the card may still answer the last command
    val last = if (waiting) tree.groups.lastOrNull()?.exchanges?.lastOrNull() else null
    for (g in tree.groups) {
        val card = cardKey(g) !in folds.cards
        out += Node.Card(g, card)
        if (!card) continue
        for (e in g.exchanges) {
            val command = e.command
            val response = e.response
            if (command == null) {
                response?.let { out += Node.Item(it, null) }
                continue
            }
            val open = folds.isOpen(command.key)
            val pending = response == null && e === last
            out += Node.Item(command, if (pending) null else open)
            if (open && response != null) out += Node.Item(response, null)
            if (open && response == null && !pending) out += Node.Silent(command.key)
        }
    }
    return out
}

/** Cards, their commands, and under each command its response. A tap goes to the APDU. */
@Composable
fun ApduTreePane(state: AppState, tree: ApduTree, folds: TreeFolds, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val shown by remember(tree, folds) { derivedStateOf { nodes(tree, folds, state.sniffing) } }
    // unfolds and then scrolls only if it is out of sight, a tap in the tree leaves the tree where it is
    LaunchedEffect(state.selectedApdu, state.jump) {
        val key = state.selectedApdu ?: return@LaunchedEffect
        folds.reveal(tree, key)
        val then = nodes(tree, folds, state.sniffing)
        // what was unfolded has to be in the list first
        list.awaitItems(then.size)
        val i = then.indexOfFirst { it is Node.Item && it.row.key == key }
        val seen = list.layoutInfo.let { l -> l.visibleItemsInfo.filter { it.offset >= l.viewportStartOffset && it.offset + it.size <= l.viewportEndOffset } }
        if (i >= 0 && seen.none { it.key == "apdu $key" }) list.scrollToItem(maxOf(0, i - 3))
    }
    LaunchedEffect(shown.size, state.follow) {
        if (state.follow && state.sniffing && shown.isNotEmpty()) list.scrollToItem(shown.size - 1)
    }
    Column(modifier) {
        TextButton(onClick = folds::turnAll) { Text(if (folds.responses) "Hide responses" else "Show responses") }
        LazyColumn(Modifier.fillMaxSize().testTag("apdu-tree"), state = list) {
            items(shown, key = { it.id }) { n ->
                when (n) {
                    is Node.Card -> CardNode(n) { folds.turnCard(cardKey(n.group)) }
                    is Node.Item -> ItemNode(n, state.selectedApdu == n.row.key, { state.showApdu(n.row.key) }) { folds.turnCommand(n.row.key) }
                    is Node.Silent -> Text("No response", Modifier.padding(start = 56.dp, top = 6.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun CardNode(n: Node.Card, fold: () -> Unit) {
    val v = n.group.visit
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = fold).heightIn(min = 40.dp).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        FoldMark(n.open, "card", 32.dp)
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                TypeMark(v?.type ?: n.group.exchanges.first().let { it.command ?: it.response }!!.apdu.type)
                Text(v?.title ?: "Before the first card", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val names = v?.applications.orEmpty().joinToString { it.label.ifEmpty { it.aid } }
            if (names.isNotEmpty()) Text(names, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ItemNode(n: Node.Item, on: Boolean, go: () -> Unit, fold: () -> Unit) {
    val marks = LocalMarks.current
    val a = n.row.apdu
    Row(
        Modifier.fillMaxWidth().background(if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.background)
            .semantics { selected = on }.clickable(onClick = go).heightIn(min = 34.dp).padding(start = if (a.response) 24.dp else 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (n.open == null) Spacer(Modifier.width(32.dp)) else Box(Modifier.clickable(role = Role.Button, onClick = fold).heightIn(min = 34.dp), contentAlignment = Alignment.Center) { FoldMark(n.open, "response", 32.dp) }
        Text(if (a.response) "\u2190" else "\u2192", Modifier.padding(end = 6.dp), color = if (a.response) marks.card else marks.reader, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text(remember(n.row) { short(n.row.text.title) }, color = if (n.row.text.error) marks.bad else MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FoldMark(open: Boolean, what: String, width: Dp) {
    Box(Modifier.width(width).semantics { contentDescription = if (open) "Fold $what" else "Unfold $what" }, contentAlignment = Alignment.Center) {
        Text(if (open) "\u25BE" else "\u25B8", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}
