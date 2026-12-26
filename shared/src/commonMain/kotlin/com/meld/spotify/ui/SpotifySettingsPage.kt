@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.meld.spotify.ui

import com.metrolist.shared.generated.resources.meld_home_from_listening_description
import com.metrolist.shared.generated.resources.meld_home_from_listening
import com.meld.spotify.library.refreshSpotifyInHome
import com.meld.spotify.SpotifyNotice
import com.meld.spotify.SpotifyNotices
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.generated.resources.meld_liked_order_report
import com.metrolist.shared.generated.resources.meld_liked_order_report_description
import com.metrolist.shared.ui.utils.setText
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.likes.SpotifyLikeSync
import com.meld.spotify.likes.SpotifyLikeSyncResult
import com.meld.spotify.likes.SpotifyLikeSyncStatus
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.account
import com.metrolist.shared.generated.resources.android_auto_title
import com.metrolist.shared.generated.resources.meld_auto_order
import com.metrolist.shared.generated.resources.meld_auto_order_description
import com.metrolist.shared.generated.resources.meld_home_order
import com.metrolist.shared.generated.resources.meld_home_order_description
import com.metrolist.shared.discord.platformOs
import com.metrolist.shared.generated.resources.home
import com.metrolist.shared.generated.resources.import_provider_spotify
import com.metrolist.shared.generated.resources.meld_spotify_connect
import com.metrolist.shared.generated.resources.meld_spotify_connect_description
import com.metrolist.shared.generated.resources.meld_spotify_connected
import com.metrolist.shared.generated.resources.meld_spotify_connected_as
import com.metrolist.shared.generated.resources.meld_spotify_connecting
import com.metrolist.shared.generated.resources.meld_spotify_disconnect
import com.metrolist.shared.generated.resources.meld_spotify_disconnect_confirm
import com.metrolist.shared.generated.resources.meld_spotify_disconnect_description
import com.metrolist.shared.generated.resources.meld_spotify_expired
import com.metrolist.shared.generated.resources.meld_spotify_expired_named
import com.metrolist.shared.generated.resources.meld_spotify_likes
import com.metrolist.shared.generated.resources.meld_spotify_likes_importing
import com.metrolist.shared.generated.resources.meld_spotify_likes_last_sync
import com.metrolist.shared.generated.resources.meld_spotify_likes_never_synced
import com.metrolist.shared.generated.resources.meld_spotify_likes_not_found
import com.metrolist.shared.generated.resources.meld_spotify_likes_pending
import com.metrolist.shared.generated.resources.meld_likes_to_youtube
import com.metrolist.shared.generated.resources.meld_likes_to_youtube_description
import com.metrolist.shared.generated.resources.meld_spotify_likes_pull
import com.metrolist.shared.generated.resources.meld_spotify_likes_pull_description
import com.metrolist.shared.generated.resources.meld_spotify_likes_push
import com.metrolist.shared.generated.resources.meld_spotify_likes_push_description
import com.metrolist.shared.generated.resources.meld_spotify_likes_sent
import com.metrolist.shared.generated.resources.meld_spotify_likes_sync_now
import com.metrolist.shared.generated.resources.meld_spotify_likes_syncing
import com.metrolist.shared.generated.resources.meld_spotify_likes_up_to_date
import com.metrolist.shared.generated.resources.meld_spotify_home_only
import com.metrolist.shared.generated.resources.meld_spotify_home_only_description
import com.metrolist.shared.generated.resources.meld_spotify_on_home
import com.metrolist.shared.generated.resources.meld_spotify_on_home_description
import com.metrolist.shared.generated.resources.meld_spotify_overview
import com.metrolist.shared.generated.resources.meld_spotify_status_expired
import com.metrolist.shared.generated.resources.meld_spotify_status_paused
import com.metrolist.shared.generated.resources.meld_spotify_use
import com.metrolist.shared.generated.resources.meld_spotify_use_description
import com.metrolist.shared.generated.resources.meld_spotify_in_library
import com.metrolist.shared.generated.resources.meld_spotify_in_library_description
import com.metrolist.shared.generated.resources.filter_library
import com.metrolist.shared.generated.resources.meld_spotify_status_not_connected
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.spotify_sign_in_again
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.settings.SettingsPageId
import com.metrolist.shared.ui.settings.SettingsTone
import com.metrolist.shared.ui.settings.SettingsUiRegistryBuilder
import com.metrolist.shared.ui.settings.settingsPageSubtitle
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform
import kotlin.time.Instant

/**
 * Registers the Spotify page and returns its id, or null where Meld's module is not registered or
 * there is no login window to open: the host passed none ([hostSignIn] is null) and gave Meld's module none.
 */
@Composable
@NonRestartableComposable
internal fun SettingsUiRegistryBuilder.spotifyPage(hostSignIn: (() -> Unit)?): SettingsPageId? {
    val connection = remember { KoinPlatform.getKoin().getOrNull<SpotifyConnection>() }
    val onSignIn = hostSignIn ?: rememberSpotifySignIn()
    if (connection == null || onSignIn == null) return null
    // State changes must rebuild the registry that owns these rows.
    val state by connection.state.collectAsState()
    val likeSync = remember { KoinPlatform.getKoin().getOrNull<SpotifyLikeSync>() }
    val likeStatus = likeSync?.status?.collectAsState()?.value
    val settings = Settings.shared
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(connection) { connection.refresh() }

    val status =
        when (val current = state) {
            is SpotifyConnectionState.Connected -> current.name ?: stringResource(Res.string.meld_spotify_connected)
            is SpotifyConnectionState.Expired -> stringResource(Res.string.meld_spotify_status_expired)
            is SpotifyConnectionState.Paused -> stringResource(Res.string.meld_spotify_status_paused)
            SpotifyConnectionState.Connecting -> stringResource(Res.string.meld_spotify_connecting)
            else -> stringResource(Res.string.meld_spotify_status_not_connected)
        }
    page(
        id = SettingsPageId.SPOTIFY,
        title = stringResource(Res.string.import_provider_spotify),
        subtitle = settingsPageSubtitle(stringResource(Res.string.meld_spotify_overview), status),
        icon = SpotifyIcon,
        tone = SettingsTone.GREEN,
    ) {
        group("spotifyAccount", stringResource(Res.string.account)) {
            when (val current = state) {
                SpotifyConnectionState.Disconnected -> {
                    action(
                        id = "spotifyConnect",
                        title = stringResource(Res.string.meld_spotify_connect),
                        description = stringResource(Res.string.meld_spotify_connect_description),
                        onClick = onSignIn,
                    )
                }

                SpotifyConnectionState.Connecting -> {
                    action(
                        id = "spotifyConnecting",
                        title = stringResource(Res.string.meld_spotify_connecting),
                        enabled = false,
                    ) {}
                }

                // Switched off, the account is as connected as before: the same row, and the switch under it.
                is SpotifyConnectionState.Connected, is SpotifyConnectionState.Paused -> {
                    val name = (current as? SpotifyConnectionState.Connected)?.name ?: (current as? SpotifyConnectionState.Paused)?.name
                    action(
                        id = "spotifyDisconnect",
                        title =
                            name?.let { stringResource(Res.string.meld_spotify_connected_as, it) }
                                ?: stringResource(Res.string.meld_spotify_connected),
                        description = stringResource(Res.string.meld_spotify_disconnect_description),
                        valueLabel = stringResource(Res.string.meld_spotify_disconnect),
                        confirmationMessage = stringResource(Res.string.meld_spotify_disconnect_confirm),
                        onClick = connection::logout,
                    )
                    switch(
                        id = "spotifyUse",
                        title = stringResource(Res.string.meld_spotify_use),
                        description = stringResource(Res.string.meld_spotify_use_description),
                        checked = current is SpotifyConnectionState.Connected,
                    ) { connection.pause(!it) }
                }

                is SpotifyConnectionState.Expired -> {
                    val message =
                        current.name?.let { stringResource(Res.string.meld_spotify_expired_named, it) }
                            ?: stringResource(Res.string.meld_spotify_expired)
                    custom("spotifyExpired", message) {
                        SpotifySignInNotice(message, stringResource(Res.string.spotify_sign_in_again), onSignIn)
                    }
                }

                is SpotifyConnectionState.Failed -> {
                    val message = stringResource(current.error.text(signingIn = true))
                    custom("spotifyFailed", message) {
                        SpotifySignInNotice(message, stringResource(Res.string.retry), onSignIn)
                    }
                }
            }
        }
        if (state is SpotifyConnectionState.Connected) {
            group("spotifyHome", stringResource(Res.string.home)) {
                switch(
                    id = "spotifyOnHome",
                    title = stringResource(Res.string.meld_spotify_on_home),
                    description = stringResource(Res.string.meld_spotify_on_home_description),
                    checked = settings.meldSpotifyOnHome,
                ) { settings.meldSpotifyOnHome = it }
                switch(
                    id = "meldHomeFromListening",
                    title = stringResource(Res.string.meld_home_from_listening),
                    description = stringResource(Res.string.meld_home_from_listening_description),
                    checked = settings.meldSpotifyOnHome && settings.meldHomeFromListening,
                    enabled = settings.meldSpotifyOnHome,
                ) {
                    settings.meldHomeFromListening = it
                    refreshSpotifyInHome()
                }
                switch(
                    id = "spotifyHomeOnly",
                    title = stringResource(Res.string.meld_spotify_home_only),
                    description = stringResource(Res.string.meld_spotify_home_only_description),
                    checked = settings.meldSpotifyOnHome && settings.meldHomeSpotifyOnly,
                    enabled = settings.meldSpotifyOnHome,
                ) { settings.meldHomeSpotifyOnly = it }
                action(
                    id = "spotifyHomeOrder",
                    title = stringResource(Res.string.meld_home_order),
                    description = stringResource(Res.string.meld_home_order_description),
                    enabled = settings.meldSpotifyOnHome,
                ) { SpotifyOrderEditor.editing = SpotifyOrderKind.HOME }
            }
            group("spotifyLibrary", stringResource(Res.string.filter_library)) {
                switch(
                    id = "spotifyInLibrary",
                    title = stringResource(Res.string.meld_spotify_in_library),
                    description = stringResource(Res.string.meld_spotify_in_library_description),
                    checked = settings.meldSpotifyInLibrary,
                ) { settings.meldSpotifyInLibrary = it }
            }
            // The car's media browser is Android's alone.
            if (platformOs == "Android") {
                group("spotifyAuto", stringResource(Res.string.android_auto_title)) {
                    action(
                        id = "spotifyAutoOrder",
                        title = stringResource(Res.string.meld_auto_order),
                        description = stringResource(Res.string.meld_auto_order_description),
                    ) { SpotifyOrderEditor.editing = SpotifyOrderKind.AUTO }
                }
            }
        }
        if (likeSync != null && likeStatus != null && state is SpotifyConnectionState.Connected) {
            group("spotifyLikes", stringResource(Res.string.meld_spotify_likes)) {
                switch(
                    id = "spotifyLikesPush",
                    title = stringResource(Res.string.meld_spotify_likes_push),
                    description = stringResource(Res.string.meld_spotify_likes_push_description),
                    checked = settings.meldSpotifyLikesPush,
                ) {
                    settings.meldSpotifyLikesPush = it
                    if (it) likeSync.syncNow()
                }
                switch(
                    id = "spotifyLikesPull",
                    title = stringResource(Res.string.meld_spotify_likes_pull),
                    description = stringResource(Res.string.meld_spotify_likes_pull_description),
                    checked = settings.meldSpotifyLikesPull,
                ) {
                    settings.meldSpotifyLikesPull = it
                    if (it) likeSync.syncNow()
                }
                switch(
                    id = "meldLikesToYouTube",
                    title = stringResource(Res.string.meld_likes_to_youtube),
                    description = stringResource(Res.string.meld_likes_to_youtube_description),
                    checked = settings.meldLikesToYouTube,
                ) { settings.meldLikesToYouTube = it }
                action(
                    id = "spotifyLikesSyncNow",
                    title = stringResource(Res.string.meld_spotify_likes_sync_now),
                    description = likeStatus.text(),
                    enabled = !likeStatus.syncing && (settings.meldSpotifyLikesPush || settings.meldSpotifyLikesPull),
                    onClick = likeSync::syncNow,
                )
                // For a bug report on the order of the liked songs: its shape, with no song in it.
                action(
                    id = "meldLikedOrderReport",
                    title = stringResource(Res.string.meld_liked_order_report),
                    description = stringResource(Res.string.meld_liked_order_report_description),
                ) {
                    scope.launch {
                        clipboard.setText(likeSync.orderReport(BuildConfig.APP_VERSION))
                        SpotifyNotices.show(SpotifyNotice.COPIED)
                    }
                }
            }
        }
    }
    return SettingsPageId.SPOTIFY
}

/** The status line: what is running or how "sync now" ended, the last sync, then what waits and what Spotify does not have. */
@Composable
private fun SpotifyLikeSyncStatus.text(): String {
    val outcome = result
    val now =
        when {
            importTotal > 0 -> stringResource(Res.string.meld_spotify_likes_importing, importDone, importTotal)
            syncing -> stringResource(Res.string.meld_spotify_likes_syncing)
            outcome is SpotifyLikeSyncResult.Failed -> stringResource(outcome.error.text())
            outcome is SpotifyLikeSyncResult.Done && outcome.sent > 0 -> stringResource(Res.string.meld_spotify_likes_sent, outcome.sent)
            outcome is SpotifyLikeSyncResult.Done && pending == 0 -> stringResource(Res.string.meld_spotify_likes_up_to_date)
            else -> null
        }
    val last =
        if (syncedAt > 0) {
            val time = Instant.fromEpochMilliseconds(syncedAt).toLocalDateTime(TimeZone.currentSystemDefault())
            stringResource(Res.string.meld_spotify_likes_last_sync, "${time.date} ${time.hour.twoDigits()}:${time.minute.twoDigits()}")
        } else {
            stringResource(Res.string.meld_spotify_likes_never_synced)
        }
    return listOfNotNull(
        now,
        last,
        stringResource(Res.string.meld_spotify_likes_pending, pending).takeIf { pending > 0 },
        stringResource(Res.string.meld_spotify_likes_not_found, notFound).takeIf { notFound > 0 },
    ).joinToString(" • ")
}

private fun Int.twoDigits() = toString().padStart(2, '0')

@Composable
private fun SpotifySignInNotice(
    message: String,
    buttonLabel: String,
    onSignIn: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(MetrolistIcons.Outlined.Warning, null, tint = MaterialTheme.colorScheme.error)
            Text(message, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = onSignIn, shapes = ButtonDefaults.shapes()) { Text(buttonLabel) }
    }
}
