package com.peace.nativeapp.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The player handed to MediaLibrarySession.
 *
 * Besides keeping PEACE's existing command routing (next/prev resolve URLs through
 * PlayerController), it records MediaSession's listeners so the service can force a fresh
 * player-info snapshot after a metadata-only replaceMediaItem. ExoPlayer sometimes replaces the
 * timeline snapshot without dispatching a new metadata event; vivo would then keep showing the
 * old favorite / loop state.
 */
open class VivoIslandPlayer(real: Player) : ForwardingPlayer(real) {
    private val listeners = CopyOnWriteArrayList<Player.Listener>()

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon()
            .add(Player.COMMAND_PLAY_PAUSE)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .build()

    override fun isCommandAvailable(command: Int): Boolean = when (command) {
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_PREVIOUS -> true
        else -> super.isCommandAvailable(command)
    }

    override fun addListener(listener: Player.Listener) {
        listeners.addIfAbsent(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)
        super.removeListener(listener)
    }

    override fun play() {
        PlaybackDiag.log("ISLAND", "FWD play isPlaying=${isPlaying} item=${currentMediaItemIndex}")
        super.play()
    }

    override fun pause() {
        PlaybackDiag.log("ISLAND", "FWD pause isPlaying=${isPlaying}")
        super.pause()
    }

    override fun seekToNextMediaItem() {
        if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) {
            PlayerController.next()
        } else super.seekToNextMediaItem()
    }

    override fun seekToNext() {
        if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) {
            PlayerController.next()
        } else super.seekToNext()
    }

    override fun seekToPreviousMediaItem() {
        if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) {
            PlayerController.prev()
        } else super.seekToPreviousMediaItem()
    }

    override fun seekToPrevious() {
        if (PlayerController.hasController() && PlayerController.queue.value.isNotEmpty()) {
            PlayerController.prev()
        } else super.seekToPrevious()
    }

    /**
     * Must be called on the main thread. Replays the current player snapshot to every listener
     * registered by MediaSession so its PlayerWrapper rebuilds PlayerInfo and pushes metadata
     * (favorite rating, loop mode extras) to the legacy vivo controller.
     */
    fun announceCurrentState(
        transitionReason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED,
    ) {
        val rawItem: MediaItem = currentMediaItem ?: return
        val metadata = rawItem.mediaMetadata
        val item = rawItem.buildUpon().setMediaMetadata(metadata).build()
        val timeline = currentTimeline
        val tracks = currentTracks
        val playbackState = playbackState
        val playing = isPlaying
        val ready = playWhenReady
        for (listener in listeners) {
            runCatching {
                listener.onTimelineChanged(timeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
            }
            runCatching { listener.onMediaItemTransition(item, transitionReason) }
            runCatching { listener.onMediaMetadataChanged(metadata) }
            runCatching { listener.onTracksChanged(tracks) }
            runCatching { listener.onPlaybackStateChanged(playbackState) }
            runCatching { listener.onIsPlayingChanged(playing) }
            runCatching {
                listener.onPlayWhenReadyChanged(ready, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            }
        }
        PlaybackDiag.log(
            "ISLAND",
            "announce listeners=${listeners.size} loop=${metadata.extras?.getLong(
                VivoIslandProtocol.LOOP_MODE_KEY, -1L
            )} favorite=${(metadata.overallRating as? androidx.media3.common.HeartRating)?.isHeart}",
        )
    }
}
