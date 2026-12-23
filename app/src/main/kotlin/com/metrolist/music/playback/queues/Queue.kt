/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.playback.queues

import androidx.media3.common.MediaItem
import com.metrolist.music.extensions.metadata
import com.metrolist.music.models.MediaMetadata

interface Queue {
    val preloadItem: MediaMetadata?

    suspend fun getInitialStatus(): Status

    fun hasNextPage(): Boolean

    suspend fun nextPage(): List<MediaItem>

    data class Status(
        val title: String?,
        val items: List<MediaItem>,
        val mediaItemIndex: Int,
        val position: Long = 0L,
    ) {
        fun filterExplicit(enabled: Boolean = true) =
            if (enabled) {
                copy(
                    items = items.filterExplicit(),
                )
            } else {
                this
            }

        fun filterVideoSongs(disableVideos: Boolean = false) =
            if (disableVideos) {
                copy(
                    items = items.filterVideoSongs(true),
                )
            } else {
                this
            }

        fun filterVideoSongsOnly(enabled: Boolean = false): Status {
            if (!enabled) return this
            val selected = items.getOrNull(mediaItemIndex)
            val filtered =
                items.mapIndexedNotNull { index, item ->
                    if (index == mediaItemIndex || item.metadata?.isOfficialMusicVideo == true) {
                        item
                    } else {
                        null
                    }
                }
            if (filtered.isEmpty()) {
                return copy(items = emptyList(), mediaItemIndex = 0)
            }
            val newIndex =
                if (selected != null) {
                    items.take(mediaItemIndex).count { it.metadata?.isOfficialMusicVideo == true }
                } else {
                    0
                }
            return copy(
                items = filtered,
                mediaItemIndex = newIndex,
            )
        }
    }
}

fun List<MediaItem>.filterExplicit(enabled: Boolean = true) =
    if (enabled) {
        filterNot {
            it.metadata?.explicit == true
        }
    } else {
        this
    }

fun List<MediaItem>.filterVideoSongs(disableVideos: Boolean = false) =
    if (disableVideos) {
        filterNot { it.metadata?.isVideoSong == true }
    } else {
        this
    }

fun List<MediaItem>.filterVideoSongsOnly(enabled: Boolean = false) =
    if (enabled) {
        filter { it.metadata?.isOfficialMusicVideo == true }
    } else {
        this
    }
