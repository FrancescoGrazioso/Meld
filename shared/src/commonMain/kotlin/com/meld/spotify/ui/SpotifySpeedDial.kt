package com.meld.spotify.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.meld.spotify.library.SpotifyCollectionType
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.ui.menu.SpeedDialToggle
import com.metrolist.shared.ui.menu.rememberSpeedDialToggle
import com.metrolist.shared.ui.navigation.LocalNavigator
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.SpotifyTracksScreen
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform

/**
 * Spotify lists in the app's Speed dial. The Speed dial keeps what is pinned as items of the app's own
 * kinds, so a Spotify list is pinned as a playlist with an id of Meld's: "local", which keeps the app from
 * asking YouTube about it. The grid asks here before it treats a tile as its own.
 */
private const val PREFIX = "meld-spotify:"

internal fun spotifySpeedDialId(
    type: SpotifyCollectionType,
    id: String,
): String = "$PREFIX${type.name}:$id"

/** Whether the Speed dial tile [item] is a pinned Spotify list. */
fun isSpotifySpeedDial(item: YTItem): Boolean = item.id.startsWith(PREFIX)

/** The screen a pinned Spotify list opens, null for any other tile or a kind this version does not know. */
internal fun spotifySpeedDialScreen(item: YTItem): Screen? {
    if (!isSpotifySpeedDial(item)) return null
    val rest = item.id.removePrefix(PREFIX)
    val type = SpotifyCollectionType.entries.firstOrNull { it.name == rest.substringBefore(':') } ?: return null
    return SpotifyTracksScreen(type, rest.substringAfter(':'), item.title)
}

/** What the grid does with a tile that is a pinned Spotify list. */
class SpotifySpeedDialTile internal constructor(
    val open: () -> Unit,
    val unpin: () -> Unit,
)

/** Null unless [item] is a pinned Spotify list: then the grid opens and unpins it through this. */
@Composable
fun rememberSpotifySpeedDialTile(item: YTItem): SpotifySpeedDialTile? {
    if (!isSpotifySpeedDial(item)) return null
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(item)
    return remember(item.id, navigator) {
        SpotifySpeedDialTile(
            open = { spotifySpeedDialScreen(current)?.let(navigator::navigate) },
            // The app's own menu for a playlist would play, share and edit a playlist that is not there.
            unpin = {
                scope.launch {
                    KoinPlatform
                        .getKoinOrNull()
                        ?.getOrNull<MusicDatabase>()
                        ?.speedDialDao()
                        ?.unpin(current.id)
                }
            },
        )
    }
}

/** The switch that pins a Spotify list to the Speed dial; null where the app's database is not at hand. */
@Composable
internal fun rememberSpotifySpeedDialToggle(
    type: SpotifyCollectionType,
    id: String,
    title: String,
    imageUrl: String?,
): SpeedDialToggle? {
    val database = remember { KoinPlatform.getKoinOrNull()?.getOrNull<MusicDatabase>() } ?: return null
    val item =
        remember(type, id, title, imageUrl) {
            PlaylistItem(id = spotifySpeedDialId(type, id), title = title, thumbnail = imageUrl, author = "Spotify", isLocal = true)
        }
    return rememberSpeedDialToggle(item, database)
}
