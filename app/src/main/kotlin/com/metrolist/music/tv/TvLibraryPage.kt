/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.innertube.models.SongItem
import com.metrolist.music.R
import com.metrolist.music.constants.SongSortType
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.playback.PlayerConnection
import com.metrolist.music.playback.queues.ListQueue
import com.metrolist.music.utils.SyncUtils
import kotlinx.coroutines.CoroutineScope

private enum class TvLibraryTab { LIKED, PLAYLISTS }

/**
 * TV Library page: split into Liked Songs and Saved Playlists tabs so users
 * can reach playlists directly without scrolling past all liked songs.
 */
@Composable
fun TvLibraryPage(
    database: MusicDatabase,
    playerConnection: PlayerConnection?,
    scope: CoroutineScope,
    syncUtils: SyncUtils,
    ready: Boolean,
    videoSongsOnly: Boolean = false,
    modifier: Modifier = Modifier,
    onOpenLocalPlaylist: (String) -> Unit,
    onAddToPlaylist: (SongItem) -> Unit,
) {
    val likedSongsFlow = remember(database) { database.likedSongs(SongSortType.CREATE_DATE, descending = true) }
    val savedPlaylistsFlow = remember(database) { database.playlistsByCreateDateAsc() }
    val likedSongs by likedSongsFlow.collectAsStateWithLifecycle(initialValue = null)
    val visibleLikedSongs = remember(likedSongs, videoSongsOnly) {
        likedSongs?.let { list ->
            if (videoSongsOnly) list.filter { it.song.isVideo } else list
        }
    }
    val savedPlaylists by savedPlaylistsFlow.collectAsStateWithLifecycle(initialValue = null)
    var activeTab by rememberSaveable { mutableStateOf(TvLibraryTab.LIKED) }
    val likedTitle = tvLocalizedString(R.string.tv_liked_songs, R.string.tv_liked_songs_zh_tw)
    val playlistsTitle = tvLocalizedString(R.string.tv_saved_playlists, R.string.tv_saved_playlists_zh_tw)
    val addLabel = tvLocalizedString(R.string.tv_add_to_playlist, R.string.tv_add_to_playlist_zh_tw)
    val saveLabel = tvLocalizedString(R.string.tv_save, R.string.tv_save_zh_tw)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "library_heading") {
            TvHeading(
                text = tvLocalizedString(R.string.tv_library, R.string.tv_library_zh_tw),
                label = if (videoSongsOnly) {
                    tvLocalizedString(R.string.tv_video_songs_only, R.string.tv_video_songs_only_zh_tw)
                } else {
                    null
                },
            )
        }
        item(key = "library_tabs") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 4.dp),
            ) {
                val likedSuffix = visibleLikedSongs?.let { " (${it.size})" }.orEmpty()
                val playlistsSuffix = savedPlaylists?.let { " (${it.size})" }.orEmpty()
                TvButton(
                    text = "$likedTitle$likedSuffix",
                    selected = activeTab == TvLibraryTab.LIKED,
                ) {
                    activeTab = TvLibraryTab.LIKED
                }
                TvButton(
                    text = "$playlistsTitle$playlistsSuffix",
                    selected = activeTab == TvLibraryTab.PLAYLISTS,
                ) {
                    activeTab = TvLibraryTab.PLAYLISTS
                }
            }
        }
        when (activeTab) {
            TvLibraryTab.LIKED -> {
                val songs = visibleLikedSongs
                if (songs == null) {
                    item(key = "liked_loading") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                            Text(
                                text = stringResource(R.string.tv_loading),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                } else {
                    if (songs.isNotEmpty()) {
                        item(key = "liked_play_all") {
                            TvButton(
                                text = tvLocalizedString(R.string.tv_play_all, R.string.tv_play_all_zh_tw),
                                selected = false,
                                enabled = ready,
                            ) {
                                playerConnection?.playQueue(
                                    ListQueue(
                                        title = likedTitle,
                                        items = songs.map { it.toMediaItem() },
                                    ),
                                )
                            }
                        }
                    }
                    itemsIndexed(songs, key = { _, song -> "liked_${song.id}" }) { index, song ->
                        TvLocalSongRow(
                            song = song,
                            syncUtils = syncUtils,
                            scope = scope,
                            database = database,
                            enabled = ready,
                            addLabel = addLabel,
                            onPlay = {
                                playerConnection?.playQueue(
                                    ListQueue(
                                        title = likedTitle,
                                        items = songs.map { it.toMediaItem() },
                                        startIndex = index,
                                    ),
                                )
                            },
                            onAddToPlaylist = onAddToPlaylist,
                        )
                    }
                    if (songs.isEmpty()) {
                        item(key = "liked_empty") {
                            TvMessage(
                                if (videoSongsOnly) {
                                    tvLocalizedString(
                                        R.string.tv_video_songs_only_empty,
                                        R.string.tv_video_songs_only_empty_zh_tw,
                                    )
                                } else {
                                    tvLocalizedString(
                                        R.string.tv_empty_liked_songs,
                                        R.string.tv_empty_liked_songs_zh_tw,
                                    )
                                },
                            )
                        }
                    }
                }
            }
            TvLibraryTab.PLAYLISTS -> {
                val playlists = savedPlaylists
                if (playlists == null) {
                    item(key = "saved_loading") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                            Text(
                                text = stringResource(R.string.tv_loading),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                } else {
                    if (playlists.isEmpty()) {
                        item(key = "saved_empty") {
                            TvMessage(
                                tvLocalizedString(
                                    R.string.tv_empty_saved_playlists,
                                    R.string.tv_empty_saved_playlists_zh_tw,
                                ),
                            )
                        }
                    }
                    itemsIndexed(playlists, key = { _, playlist -> "saved_${playlist.id}" }) { _, playlist ->
                        TvPlaylistRow(
                            title = playlist.title,
                            subtitle =
                                playlist.songCount
                                    .takeIf { it > 0 }
                                    ?.let {
                                        tvLocalizedString(R.string.tv_songs_count, R.string.tv_songs_count_zh_tw, it)
                                    }.orEmpty(),
                            thumbnailUrl = playlist.thumbnails.firstOrNull(),
                            bookmarked = playlist.playlist.bookmarkedAt != null,
                            bookmarkLabel = saveLabel,
                            onOpen = { onOpenLocalPlaylist(playlist.id) },
                            onToggleBookmark = { tvToggleLocalPlaylistBookmark(database, playlist.playlist) },
                        )
                    }
                }
            }
        }
    }
}
