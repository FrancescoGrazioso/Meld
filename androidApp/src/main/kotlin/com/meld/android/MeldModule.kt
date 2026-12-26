package com.meld.android

import com.meld.android.spotify.forgetSpotifyWebSession
import android.os.Looper
import android.os.Handler
import com.meld.android.local.AndroidLocalCoverFiles
import com.meld.android.local.AndroidLocalFiles
import com.meld.spotify.download.SongDownloads
import com.meld.spotify.meldModule
import com.meld.spotify.playback.PlayerQueueTarget
import com.metrolist.android.playback.SongDownloadManager
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.flow.map
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.spotifyimport.androidSpotifyImportManager
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module

/** What only Android can supply to Meld: its player's queue functions, its downloads and its logout hook. */
val meldModule: Module =
    meldModule(
        queueTarget = { scope ->
            val connection = get<PlayerConnection>()
            PlayerQueueTarget(
                scope = scope,
                queueState = connection.queueState,
                shuffleEnabled = connection.shuffleModeEnabled,
                // finite: recommendations follow the Spotify tracks only if the user has auto-load on, as for a playlist.
                play = { songs, title -> connection.playQueue(songs, queueTitle = title, finite = true) },
                enqueue = { connection.addToQueue(it) },
                enqueueNext = { connection.addToQueue(it, playNext = true) },
                reorder = connection::reorderQueueEntries,
                toggleShuffle = connection::toggleShuffle,
            )
        },
        // The import manager is a process-wide singleton that keeps its own signed-in client.
        onLogout = {
            androidSpotifyImportManager.logout()
            // The cookie store belongs to the main thread's WebView; a disconnect can come from any.
            Handler(Looper.getMainLooper()).post(::forgetSpotifyWebSession)
        },
        songDownloads = {
            val manager = get<SongDownloadManager>()
            SongDownloads { songs -> manager.downloadAll(songs) }
        },
        downloadedSongIds = { get<MusicDatabase>().dao().cachedAudioIdsByKind("DOWNLOAD").map { it.toSet() } },
        localFiles = { AndroidLocalFiles(androidContext(), includeVideos = { Settings.shared.meldLocalVideos }) },
        localCoverFiles = { AndroidLocalCoverFiles(androidContext()) },
    )
