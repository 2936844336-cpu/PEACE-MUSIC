package com.peace.nativeapp.player

import com.peace.nativeapp.data.FavBridge
import com.peace.nativeapp.data.LocalTrack
import com.peace.nativeapp.data.Song

/**
 * Process-wide snapshot of the lists and callbacks vivo's island controller can browse.
 * Updated by MainActivity (favorites) and LocalMusicScreen (local library).
 */
internal object VivoIslandBridge {
    @Volatile
    private var favoriteSongs: List<Song> = emptyList()

    @Volatile
    private var localTracks: List<LocalTrack> = emptyList()

    /** Bound by MainActivity: (song, resultCallback) -> toggles favorite through MainViewModel. */
    var onFavoriteToggle: ((Song, (Boolean) -> Unit) -> Unit)? = null

    /** Bound by MainViewModel: (listId, index) -> starts playback of an island browse item. */
    var onPlayList: ((String, Int) -> Unit)? = null

    fun updateFavorites(songs: List<Song>) {
        favoriteSongs = songs.toList()
        PlaybackService.requestIslandSync()
    }

    fun updateLocalTracks(tracks: List<LocalTrack>) {
        localTracks = tracks.toList()
        PlaybackService.requestIslandSync()
    }

    fun favorites(): List<Song> = favoriteSongs

    fun localSongs(): List<Song> = localTracks.mapIndexed { i, t ->
        Song(
            platform = "local",
            songId = "local_${t.id}",
            mid = null,
            name = t.title,
            artists = listOf(t.artist),
            album = t.album,
            cover = t.coverUrl,
            duration = t.durationMs,
            localUri = t.uri,
            localLyric = t.lyric,
        )
    }

    fun songsFor(listId: String): List<Song>? = when (listId) {
        VivoIslandProtocol.FAVORITE_LIST_ID -> favoriteSongs
        VivoIslandProtocol.LOCAL_LIST_ID -> localSongs()
        else -> null
    }

    fun isFavorite(song: Song): Boolean =
        favoriteSongs.any { it.key == song.key } || FavBridge.isFav(song)

    /**
     * Called by the service when vivo sends setRating(HeartRating).
     * Optimistically updates the bridge on success so the island works even if the Activity
     * composition is no longer collecting favorites.
     */
    fun toggleFavorite(song: Song, onResult: (Boolean) -> Unit = {}) {
        val wasFavorite = isFavorite(song)
        val cb = onFavoriteToggle
        if (cb == null) {
            FavBridge.toggle(song)
            onResult(false)
            return
        }
        cb(song) { ok ->
            if (ok) {
                favoriteSongs = if (wasFavorite) {
                    favoriteSongs.filterNot { it.key == song.key }
                } else {
                    listOf(song) + favoriteSongs.filterNot { it.key == song.key }
                }
                PlaybackService.requestIslandSync()
            }
            onResult(ok)
        }
    }
}
