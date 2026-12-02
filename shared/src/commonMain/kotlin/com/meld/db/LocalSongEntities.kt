package com.meld.db

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * A song file of the device the user put in a Spotify playlist. Spotify cannot hold a file, so the song
 * stays here, with what is needed to show its row while the device's collection has not been read.
 */
@Entity(tableName = "spotify_playlist_local_song", primaryKeys = ["playlistId", "songId"])
data class SpotifyPlaylistLocalSongEntity(
    val playlistId: String,
    val songId: String,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationSeconds: Long?,
    val artwork: String?,
    val addedAt: Long,
)

/** The cover the user chose for a song file, in place of the one the file carries. */
@Entity(tableName = "local_song_cover")
data class LocalSongCoverEntity(
    @PrimaryKey val songId: String,
    val artwork: String,
    val changedAt: Long,
)

@Dao
interface LocalSongDao {
    @Query("SELECT * FROM spotify_playlist_local_song WHERE playlistId = :playlistId ORDER BY addedAt, songId")
    fun songsOf(playlistId: String): Flow<List<SpotifyPlaylistLocalSongEntity>>

    @Query("SELECT playlistId FROM spotify_playlist_local_song WHERE songId = :songId")
    suspend fun playlistsWith(songId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(song: SpotifyPlaylistLocalSongEntity)

    @Query("DELETE FROM spotify_playlist_local_song WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun remove(
        playlistId: String,
        songId: String,
    )

    @Query("SELECT * FROM local_song_cover")
    fun covers(): Flow<List<LocalSongCoverEntity>>

    @Query("SELECT * FROM local_song_cover WHERE songId = :songId")
    suspend fun cover(songId: String): LocalSongCoverEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setCover(cover: LocalSongCoverEntity)

    @Query("DELETE FROM local_song_cover WHERE songId = :songId")
    suspend fun clearCover(songId: String)
}
