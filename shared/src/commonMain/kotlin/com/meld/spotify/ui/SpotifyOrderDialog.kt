@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.meld.spotify.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meld.spotify.SpotifyError
import com.meld.spotify.library.SpotifyInAuto
import com.meld.spotify.library.SpotifyInHome
import com.meld.spotify.library.asUserOrderText
import com.meld.spotify.library.inUserOrder
import com.meld.spotify.library.turnedOffIn
import com.meld.spotify.library.userOrderAfterMove
import com.meld.spotify.library.userOrderOf
import com.meld.spotify.library.userOrderShowing
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.done
import com.metrolist.shared.generated.resources.meld_auto_order
import com.metrolist.shared.generated.resources.meld_auto_order_description
import com.metrolist.shared.generated.resources.meld_home_order
import com.metrolist.shared.generated.resources.meld_home_order_description
import com.metrolist.shared.generated.resources.meld_home_order_empty
import com.metrolist.shared.generated.resources.meld_spotify_liked_songs
import com.metrolist.shared.generated.resources.reset
import com.metrolist.shared.generated.resources.show_on_home
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.components.Dialog
import com.metrolist.shared.ui.components.ReorderMenu
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** The lists of Spotify's that the user can put in an order of their own. */
internal enum class SpotifyOrderKind {
    /** The Spotify rows of the home screen. */
    HOME,

    /** The lists of the Spotify folder of the car. */
    AUTO,
}

/** Which order the user is giving: the settings open the dialog by naming it, the host of the app draws it. */
internal object SpotifyOrderEditor {
    var editing by mutableStateOf<SpotifyOrderKind?>(null)
}

/** One thing to place: [name] is what the order knows it by, [title] what the user reads. */
private data class OrderRow(
    val name: String,
    val title: String,
)

/** For a list whose rows can also be turned off: [off] are the names of those that are, [label] what a switch says it does. */
private class RowSwitches(
    val label: String,
    val off: Set<String>,
    val onChange: (off: Set<String>) -> Unit,
)

/** The dialog [SpotifyOrderEditor] asks for, if any. Each host draws it once, with Meld's other dialogs. */
@Composable
internal fun SpotifyOrderHost() {
    val settings = Settings.shared
    when (SpotifyOrderEditor.editing) {
        SpotifyOrderKind.HOME -> {
            val home = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyInHome>() }
            val shelves = home?.feedRows?.collectAsState()?.value.orEmpty()
            // Rows that share a name move as one, and are listed as one: by the first of them.
            val rows = shelves.map { OrderRow(it.orderName, it.shownTitle()) }.distinctBy { it.name }
            val off = turnedOffIn(settings.meldSpotifyHomeOrder)
            OrderDialog(
                title = stringResource(Res.string.meld_home_order),
                description = stringResource(Res.string.meld_home_order_description),
                rows = rows,
                empty = stringResource(Res.string.meld_home_order_empty),
                order = userOrderOf(settings.meldSpotifyHomeOrder),
                onOrder = { settings.meldSpotifyHomeOrder = it.asUserOrderText(off) },
                switches =
                    RowSwitches(
                        label = stringResource(Res.string.show_on_home),
                        off = off,
                        onChange = { settings.meldSpotifyHomeOrder = userOrderOf(settings.meldSpotifyHomeOrder).asUserOrderText(it) },
                    ),
            )
        }

        SpotifyOrderKind.AUTO -> {
            val auto = remember { SpotifyInAuto.instance() }
            val liked = stringResource(Res.string.meld_spotify_liked_songs)
            var error by remember { mutableStateOf<SpotifyError?>(null) }
            val rows by produceState<List<OrderRow>?>(null, auto) {
                value =
                    try {
                        auto?.libraryFolders(liked).orEmpty().map { OrderRow(it.mediaId, it.title) }
                    } catch (failure: SpotifyError) {
                        error = failure
                        emptyList()
                    }
            }
            OrderDialog(
                title = stringResource(Res.string.meld_auto_order),
                description = stringResource(Res.string.meld_auto_order_description),
                rows = rows,
                empty = error?.let { stringResource(it.text()) }.orEmpty(),
                order = userOrderOf(settings.meldSpotifyAutoOrder),
                onOrder = { settings.meldSpotifyAutoOrder = it.asUserOrderText() },
            )
        }

        null -> {
            Unit
        }
    }
}

/**
 * A list to drag into order. [rows] come as their source has them and are shown as [order] places them;
 * null while they load. Every move is kept at once through [onOrder]; an empty order is the source's own again.
 * With [switches] each row can be turned off as well: it stays in the list, to be turned on again.
 */
@Composable
private fun OrderDialog(
    title: String,
    description: String,
    rows: List<OrderRow>?,
    empty: String,
    order: List<String>,
    onOrder: (List<String>) -> Unit,
    switches: RowSwitches? = null,
) {
    val close = { SpotifyOrderEditor.editing = null }
    // What is on screen: what the order says, until a drag moves a row, and again once the drag is kept.
    var shown by remember(rows, order) { mutableStateOf(rows.orEmpty().inUserOrder(order, OrderRow::name)) }
    var dragged by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val reorderState =
        rememberReorderableLazyListState(listState) { from, to ->
            val fromIndex = shown.indexOfFirst { it.name == from.key }
            val toIndex = shown.indexOfFirst { it.name == to.key }
            if (fromIndex >= 0 && toIndex >= 0) {
                shown = shown.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
                dragged = true
            }
        }
    LaunchedEffect(reorderState.isAnyItemDragging) {
        if (reorderState.isAnyItemDragging || !dragged) return@LaunchedEffect
        dragged = false
        onOrder(userOrderShowing(shown.map { it.name }, order))
    }

    // A list keeps showing the row that was first, wherever a change puts it: without a word it would scroll away
    // with that row, and a row sent to the top would land above what is on screen.
    fun stay(top: Boolean) =
        if (top) listState.requestScrollToItem(0) else listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)

    fun move(
        from: Int,
        to: Int,
    ) {
        stay(top = to == 0)
        onOrder(userOrderAfterMove(shown.map { it.name }, order, from, to))
    }

    Dialog(onDismissRequest = close) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.widthIn(max = 560.dp).heightIn(max = 640.dp).padding(vertical = 16.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )
                }
                when {
                    rows == null -> {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() }
                    }

                    shown.isEmpty() -> {
                        Text(empty, Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
                    }

                    else -> {
                        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            itemsIndexed(shown, key = { _, row -> row.name }) { index, row ->
                                ReorderableItem(reorderState, key = row.name) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val on = switches == null || row.name !in switches.off
                                        Text(
                                            text = row.title,
                                            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (switches != null) {
                                            val label = "${switches.label}: ${row.title}"
                                            Switch(
                                                checked = on,
                                                onCheckedChange = { switches.onChange(if (it) switches.off - row.name else switches.off + row.name) },
                                                modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = label },
                                            )
                                        }
                                        val up = index > 0
                                        val down = index < shown.lastIndex
                                        ReorderMenu(
                                            onMoveUp = if (up) ({ move(index, index - 1) }) else null,
                                            onMoveDown = if (down) ({ move(index, index + 1) }) else null,
                                            dragHandleModifier = Modifier.draggableHandle(),
                                            onMoveToTop = if (up) ({ move(index, 0) }) else null,
                                            onMoveToBottom = if (down) ({ move(index, shown.lastIndex) }) else null,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    TextButton(
                        onClick = {
                            stay(top = true)
                            onOrder(emptyList())
                            switches?.onChange(emptySet())
                        },
                        enabled = order.isNotEmpty() || !switches?.off.isNullOrEmpty(),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(Res.string.reset))
                    }
                    Box(Modifier.weight(1f))
                    TextButton(onClick = close, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.done)) }
                }
            }
        }
    }
}
