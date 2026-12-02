package com.meld.local

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.meld_local_files
import com.metrolist.shared.generated.resources.meld_local_files_description
import com.metrolist.shared.ui.components.GridCard
import com.metrolist.shared.ui.components.LibraryItemContainer
import com.metrolist.shared.ui.components.ListCard
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.LocalFilesScreen
import com.metrolist.shared.ui.navigation.LocalNavigator
import com.metrolist.shared.ui.screens.LibraryFilter
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

/**
 * The library's way into the device's song files: an entry before the library's own, drawn as they are (a
 * row of the list, a tile of the grid), or null where the platform has no collection to read. It is a row of songs, so it shows with no filter or with Tracks,
 * and steps aside while the library is searched or [hidden] (the library showing Spotify alone).
 */
@Composable
fun localFilesLibraryRow(
    filter: LibraryFilter?,
    query: String,
    hidden: Boolean,
): (@Composable (isGridView: Boolean) -> Unit)? {
    val store = remember { KoinPlatform.getKoinOrNull()?.getOrNull<LocalFilesStore>() }
    if (store?.available != true || hidden || query.isNotBlank() || (filter != null && filter != LibraryFilter.TRACKS)) return null
    val navigator = LocalNavigator.current
    return { isGridView ->
        LibraryItemContainer(
            isGridView = isGridView,
            onMenuClick = null,
            modifier = Modifier.clickable { navigator.navigate(LocalFilesScreen) },
        ) {
            val title = stringResource(Res.string.meld_local_files)
            val subtitle = stringResource(Res.string.meld_local_files_description)
            if (isGridView) {
                GridCard(title = title, subtitle = subtitle, thumbnail = null, icon = MetrolistIcons.Outlined.LibraryMusic)
            } else {
                ListCard(title = title, subtitle = subtitle, thumbnail = null, icon = MetrolistIcons.Outlined.LibraryMusic)
            }
        }
    }
}
