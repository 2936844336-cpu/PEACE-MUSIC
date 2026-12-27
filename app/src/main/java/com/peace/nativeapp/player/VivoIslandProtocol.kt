package com.peace.nativeapp.player

/**
 * Strings shared with vivo's MusicWidgetMix controller (OriginOS atomic island).
 * The typo in "meida" is part of vivo's legacy public protocol and must stay verbatim.
 */
internal object VivoIslandProtocol {
    const val SUPPORT_EVENT_KEY = "vivomusicmix.media.metadata.support_event"
    const val LOOP_MODE_KEY = "vivomusicmix.media.metadata.LOOP_MODE"

    // vivo only understands these three media-level loop modes.
    const val LOOP_LIST = 1
    const val LOOP_SINGLE = 2
    const val LOOP_RANDOM = 3

    const val LOOP_COMMAND_ACTION = "vivomusicmix.media.action.PLAY_MODE"

    const val ROOT_ID = "peace_vivo_root"
    const val PAGE_KEY = "vivomusicmix_key_media_page"
    const val HAS_MORE_KEY = "vivomusicmix_key_has_more"
    const val CURRENT_LIST_ID = "vivomusicmix_current_list"
    const val FAVORITE_LIST_ID = "vivomusicmix_favorite_list"
    const val LOCAL_LIST_ID = "vivomusicmix_local_list"
    const val CURRENT_ITEM_PREFIX = "$CURRENT_LIST_ID:"
    const val FAVORITE_ITEM_PREFIX = "$FAVORITE_LIST_ID:"
    const val LOCAL_ITEM_PREFIX = "$LOCAL_LIST_ID:"
    const val PAGE_SIZE = 50

    // 8 = LRC, 16 = position/seek, 64 = heart favorite, 128 = loop mode,
    // 256 = the current queue, 512 = favorites, 1024 = local library.
    const val SUPPORT_EVENT = 8L + 16L + 64L + 128L + 256L + 512L + 1024L

    /**
     * PEACE has two independent switches: playMode (0 single / 1 list) and shuffle.
     * vivo only accepts a single tri-state mode.
     */
    fun vivoLoopMode(playMode: Int, shuffle: Boolean): Int = when {
        shuffle -> LOOP_RANDOM
        playMode == 0 -> LOOP_SINGLE
        else -> LOOP_LIST
    }

    fun vivoLoopModeOf(playMode: Int): Int = when (playMode) {
        2 -> LOOP_SINGLE
        1 -> LOOP_RANDOM
        else -> LOOP_LIST
    }
}
