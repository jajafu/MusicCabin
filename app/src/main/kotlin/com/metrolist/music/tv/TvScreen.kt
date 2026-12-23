/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.tv

import android.content.Context
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import coil3.compose.AsyncImage
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint
import com.metrolist.innertube.models.filterExplicit
import com.metrolist.innertube.models.filterVideoSongs
import com.metrolist.innertube.models.filterYoutubeShorts
import com.metrolist.music.R
import com.metrolist.music.BuildConfig
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.constants.AutoOpenPhotoFrameKey
import com.metrolist.music.constants.CheckForUpdatesKey
import com.metrolist.music.constants.HideExplicitKey
import com.metrolist.music.constants.HideVideoSongsKey
import com.metrolist.music.constants.HideYoutubeShortsKey
import com.metrolist.music.constants.VideoSongsOnlyKey
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.models.toMediaMetadata
import com.metrolist.music.playback.PlayerConnection
import com.metrolist.music.playback.queues.ListQueue
import com.metrolist.music.playback.queues.YouTubeQueue
import com.metrolist.music.utils.SyncUtils
import com.metrolist.music.utils.Updater
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import com.metrolist.music.utils.rememberPreference
import com.metrolist.music.ui.utils.resize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class TvPage { HOME, SEARCH, QUEUE, UPDATE, FRAME, LIBRARY, PLAYLIST, ACCOUNT }

private data class TvSongSection(
    val title: String,
    val label: String?,
    val songs: List<SongItem>,
    val playlists: List<PlaylistItem> = emptyList(),
)

@Composable
fun TvScreen(
    database: MusicDatabase,
    playerConnection: PlayerConnection?,
    syncUtils: SyncUtils,
    onExitApp: () -> Unit,
) {
    val context = LocalContext.current
    val isChinese = LocalConfiguration.current.locales[0].language == "zh"
    val recommendationTitle = stringResource(
        if (isChinese) R.string.tv_recommendations_zh_tw else R.string.tv_recommendations
    )
    val quickPicksTitle = stringResource(R.string.tv_quick_picks)
    val addToPlaylistLabel = tvLocalizedString(R.string.tv_add_to_playlist, R.string.tv_add_to_playlist_zh_tw)
    val saveLabel = tvLocalizedString(R.string.tv_save, R.string.tv_save_zh_tw)
    val videoSongsOnly by rememberPreference(
        VideoSongsOnlyKey,
        defaultValue = false,
    )
    val quickPicksFlow = remember(database) { database.quickPicks() }
    val quickPicks by quickPicksFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val localSongs = remember(quickPicks, videoSongsOnly) {
        val base = if (videoSongsOnly) quickPicks.filter { it.song.isVideo } else quickPicks
        base.take(6)
    }
    val ready by playerConnection?.service?.isPlayerReady?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }
    val playing by playerConnection?.isEffectivelyPlaying?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }
    val metadata by playerConnection?.mediaMetadata?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<MediaMetadata?>(null) }
    val queueWindows by playerConnection?.queueWindows?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(emptyList<Timeline.Window>()) }
    val currentQueueIndex by playerConnection?.currentWindowIndex?.collectAsStateWithLifecycle()
        ?: remember { mutableIntStateOf(-1) }
    val shuffleEnabled by playerConnection?.shuffleModeEnabled?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }
    val repeatMode by playerConnection?.repeatMode?.collectAsStateWithLifecycle()
        ?: remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }

    var page by remember { mutableStateOf(TvPage.HOME) }
    var homeReload by remember { mutableIntStateOf(0) }
    var homeSections by remember { mutableStateOf<List<TvSongSection>>(emptyList()) }
    var homeLoading by remember { mutableStateOf(true) }
    var homeFailed by remember { mutableStateOf(false) }
    var updateBannerDismissed by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var railHasFocus by remember { mutableStateOf(false) }
    var playlistTarget by remember { mutableStateOf<TvPlaylistTarget?>(null) }
    var playlistReturnPage by remember { mutableStateOf(TvPage.HOME) }
    var addToPlaylistSong by remember { mutableStateOf<SongItem?>(null) }
    val tvScope = rememberCoroutineScope()
    var searchText by remember { mutableStateOf("") }
    var searchTerm by remember { mutableStateOf("") }
    var searchReload by remember { mutableIntStateOf(0) }
    var searchSongs by remember { mutableStateOf<List<SongItem>>(emptyList()) }
    var searchLoading by remember { mutableStateOf(false) }
    var searchFailed by remember { mutableStateOf(false) }

    val homeFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val queueFocus = remember { FocusRequester() }
    val libraryFocus = remember { FocusRequester() }
    val accountFocus = remember { FocusRequester() }
    val searchFieldFocus = remember { FocusRequester() }
    val railListState = rememberLazyListState()
    val queueListState = rememberLazyListState()
    val railCanScrollUp by remember { derivedStateOf { railListState.canScrollBackward } }
    val railCanScrollDown by remember { derivedStateOf { railListState.canScrollForward } }
    var playbackProgress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(playerConnection, metadata?.id, playing) {
        val player = playerConnection?.player
        if (player == null || metadata == null) {
            playbackProgress = 0f
            return@LaunchedEffect
        }
        fun sample(): Float {
            val dur = runCatching { player.duration }.getOrDefault(0L)
            val pos = runCatching { player.currentPosition }.getOrDefault(0L)
            return if (dur > 0L) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
        }
        playbackProgress = sample()
        while (playing && isActive) {
            delay(1_000L)
            playbackProgress = sample()
        }
    }
    LaunchedEffect(page, currentQueueIndex) {
        if (page == TvPage.QUEUE && currentQueueIndex in queueWindows.indices) {
            // +2 accounts for the Queue heading and Shuffle/Repeat action row.
            // Skip re-scrolling when the active track is already visible so D-pad
            // focus stays anchored while browsing or acting on visible queue rows.
            val targetIndex = (currentQueueIndex + 2).coerceAtLeast(0)
            val alreadyVisible = queueListState.layoutInfo.visibleItemsInfo.any { it.index == targetIndex }
            if (!alreadyVisible) {
                queueListState.scrollToItem(targetIndex)
            }
        }
    }

    val updateState = remember { TvUpdateState() }
    val updateScope = rememberCoroutineScope()
    // Keep the template read on the non-formatting overload, then supply the error message
    // only when a check fails.
    val noApkText = tvLocalizedString(R.string.tv_update_no_apk, R.string.tv_update_no_apk_zh_tw)
    val failedToCheckTemplate = stringResource(R.string.failed_to_check_updates)
    val checkFailedText: (String) -> String = { message -> String.format(failedToCheckTemplate, message) }
    val downloadingText: (Int) -> String = { percent ->
        tvLocalizedString(context, R.string.tv_update_downloading, R.string.tv_update_downloading_zh_tw, percent)
    }
    val updateFailedText: (String) -> String = { message ->
        tvLocalizedString(context, R.string.tv_update_failed, R.string.tv_update_failed_zh_tw, message)
    }

    // Automatic update check on TV launch, mirroring the phone flow in MainActivity.
    // TV shows an in-app banner instead of a system notification.
    LaunchedEffect(Unit) {
        if (BuildConfig.UPDATER_AVAILABLE) {
            val enabled = withContext(Dispatchers.IO) {
                context.dataStore.get(CheckForUpdatesKey, true)
            }
            if (enabled) {
                updateState.check(
                    scope = updateScope,
                    context = context,
                    failedText = checkFailedText,
                    noApkText = noApkText,
                    forceRefresh = false,
                )
            }
        }
    }

    // Open the TV photo frame automatically right after launch when enabled
    // (toggle in the frame's Display settings).
    LaunchedEffect(Unit) {
        val autoOpen = withContext(Dispatchers.IO) {
            context.dataStore.get(AutoOpenPhotoFrameKey, false)
        }
        if (autoOpen) page = TvPage.FRAME
    }
    BackHandler(page != TvPage.HOME || !railHasFocus) {
        when {
            page == TvPage.PLAYLIST -> page = playlistReturnPage
            page != TvPage.HOME -> page = TvPage.HOME
            else -> {
                tvScope.launch {
                    railListState.scrollToItem(0)
                    withFrameNanos { }
                    runCatching { homeFocus.requestFocus() }
                }
            }
        }
    }
    LaunchedEffect(page) {
        suspend fun focusRailItem(index: Int, requester: FocusRequester) {
            railListState.scrollToItem(index)
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
        when (page) {
            TvPage.HOME -> focusRailItem(0, homeFocus)
            TvPage.SEARCH -> focusRailItem(2, searchFocus)
            TvPage.QUEUE -> focusRailItem(3, queueFocus)
            TvPage.LIBRARY -> focusRailItem(4, libraryFocus)
            TvPage.ACCOUNT -> focusRailItem(5, accountFocus)
            TvPage.PLAYLIST -> Unit
            TvPage.UPDATE -> Unit
            TvPage.FRAME -> Unit
        }
    }

    fun openPlaylist(target: TvPlaylistTarget) {
        playlistReturnPage = page
        playlistTarget = target
        page = TvPage.PLAYLIST
    }

    LaunchedEffect(homeReload, videoSongsOnly) {
        // Guard against a cancelled (superseded) request overwriting the
        // state of its replacement: only the latest request may publish.
        val activeRequest = homeReload
        val activeVideoOnly = videoSongsOnly
        fun isCurrent() = activeRequest == homeReload && activeVideoOnly == videoSongsOnly
        homeLoading = true
        homeFailed = false
        try {
            homeSections = withContext(Dispatchers.IO) {
                val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                val hideVideos = context.dataStore.get(HideVideoSongsKey, false)
                val hideShorts = context.dataStore.get(HideYoutubeShortsKey, false)
                val seen = hashSetOf<String>()
                val seenPlaylists = hashSetOf<String>()
                buildList {
                    if (activeVideoOnly) {
                        var homePage = YouTube.home().getOrThrow()
                        var pagesFetched = 1
                        while (size < 4) {
                            for (section in homePage.sections) {
                                if (size == 4) break
                                val songs = filterTvSongItems(
                                    items = section.items.filterIsInstance<SongItem>(),
                                    hideExplicit = hideExplicit,
                                    hideVideos = hideVideos,
                                    hideShorts = hideShorts,
                                    videoSongsOnly = true,
                                )
                                    .filter { it.id !in seen }
                                    .take(8)
                                if (songs.isEmpty()) continue
                                seen.addAll(songs.map { it.id })
                                add(
                                    TvSongSection(
                                        section.title.ifBlank { recommendationTitle },
                                        section.label,
                                        songs,
                                    ),
                                )
                            }
                            val nextContinuation = homePage.continuation
                            if (size >= 4 || nextContinuation == null || pagesFetched >= 4) break
                            homePage = YouTube.home(continuation = nextContinuation).getOrNull() ?: break
                            pagesFetched++
                        }
                        if (size < 2) {
                            val charts = YouTube.getChartsPage().getOrNull()
                            if (charts != null) {
                                for (section in charts.sections) {
                                    if (size == 4) break
                                    val songs = filterTvSongItems(
                                        items = section.items.filterIsInstance<SongItem>(),
                                        hideExplicit = hideExplicit,
                                        hideVideos = hideVideos,
                                        hideShorts = hideShorts,
                                        videoSongsOnly = true,
                                    )
                                        .filter { it.id !in seen }
                                        .take(8)
                                    if (songs.isEmpty()) continue
                                    seen.addAll(songs.map { it.id })
                                    add(
                                        TvSongSection(
                                            section.title.ifBlank { recommendationTitle },
                                            null,
                                            songs,
                                        ),
                                    )
                                }
                            }
                        }
                    } else {
                        for (section in YouTube.home().getOrThrow().sections) {
                            if (size == 4) break
                            val songs = filterTvSongItems(
                                items = section.items.filterIsInstance<SongItem>(),
                                hideExplicit = hideExplicit,
                                hideVideos = hideVideos,
                                hideShorts = hideShorts,
                                videoSongsOnly = false,
                            )
                                .filter { it.id !in seen }
                                .take(6)
                            val playlists = section.items.filterIsInstance<PlaylistItem>()
                                .filter { it.id !in seenPlaylists }
                                .take(6)
                            if (songs.isEmpty() && playlists.isEmpty()) continue
                            seen.addAll(songs.map { it.id })
                            seenPlaylists.addAll(playlists.map { it.id })
                            add(
                                TvSongSection(
                                    section.title.ifBlank { recommendationTitle },
                                    section.label,
                                    songs,
                                    playlists,
                                ),
                            )
                        }
                    }
                }
            }
            if (!isCurrent()) return@LaunchedEffect
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (!isCurrent()) return@LaunchedEffect
            homeFailed = true
        } finally {
            if (isCurrent()) homeLoading = false
        }
    }

    LaunchedEffect(searchTerm, searchReload, videoSongsOnly) {
        if (searchTerm.isBlank()) return@LaunchedEffect
        // Same superseded-request guard as the home effect above: rapid
        // consecutive searches must not let the cancelled request publish
        // a stale failure or loading state.
        val activeTerm = searchTerm
        val activeRequest = searchReload
        val activeVideoOnly = videoSongsOnly
        fun isCurrent() = activeTerm == searchTerm && activeRequest == searchReload && activeVideoOnly == videoSongsOnly
        searchLoading = true
        searchFailed = false
        searchSongs = emptyList()
        try {
            searchSongs = withContext(Dispatchers.IO) {
                val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                val hideVideos = context.dataStore.get(HideVideoSongsKey, false)
                val hideShorts = context.dataStore.get(HideYoutubeShortsKey, false)
                val filter =
                    if (activeVideoOnly) YouTube.SearchFilter.FILTER_VIDEO else YouTube.SearchFilter.FILTER_SONG
                filterTvSongItems(
                    items = YouTube.search(searchTerm, filter).getOrThrow().items.filterIsInstance<SongItem>(),
                    hideExplicit = hideExplicit,
                    hideVideos = hideVideos,
                    hideShorts = hideShorts,
                    videoSongsOnly = activeVideoOnly,
                )
                    .distinctBy { it.id }
                    .take(50)
            }
            if (!isCurrent()) return@LaunchedEffect
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (!isCurrent()) return@LaunchedEffect
            searchFailed = true
        } finally {
            if (isCurrent()) searchLoading = false
        }
    }

    val submitSearch = {
        val query = searchText.trim()
        if (query.isNotEmpty()) {
            searchTerm = query
            searchReload++
        }
    }

    if (page == TvPage.FRAME) {
        androidx.compose.runtime.CompositionLocalProvider(LocalPlayerConnection provides playerConnection) {
            TvPhotoFrameScreen(onExit = { page = TvPage.HOME })
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(
                    start = TV_OVERSCAN_HORIZONTAL,
                    end = TV_OVERSCAN_HORIZONTAL,
                    top = 14.dp,
                    bottom = 10.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Surface(
                modifier = Modifier
                    .width(228.dp)
                    .fillMaxHeight()
                    .onFocusChanged { railHasFocus = it.hasFocus },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 22.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 10.dp, top = 2.dp, bottom = 2.dp),
                    )
                    TvNavigationItem(
                        tvLocalizedString(R.string.tv_stop_and_exit, R.string.tv_stop_and_exit_zh_tw),
                        R.drawable.close,
                        false,
                    ) { confirmExit = true }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        thickness = 1.dp,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    if (railCanScrollUp) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.expand_less),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        state = railListState,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        item {
                            TvNavigationItem(
                                stringResource(R.string.home),
                                R.drawable.home_outlined,
                                page == TvPage.HOME || (page == TvPage.PLAYLIST && playlistReturnPage == TvPage.HOME),
                                Modifier.focusRequester(homeFocus),
                            ) {
                                page = TvPage.HOME
                            }
                        }
                        item {
                            TvNavigationItem(
                                tvLocalizedString(R.string.tv_photo_frame_title, R.string.tv_photo_frame_title_zh_tw),
                                R.drawable.insert_photo,
                                false,
                            ) {
                                page = TvPage.FRAME
                            }
                        }
                        item {
                            TvNavigationItem(stringResource(R.string.search), R.drawable.search, page == TvPage.SEARCH, Modifier.focusRequester(searchFocus)) {
                                page = TvPage.SEARCH
                            }
                        }
                        item {
                            TvNavigationItem(stringResource(R.string.queue), R.drawable.queue_music, page == TvPage.QUEUE, Modifier.focusRequester(queueFocus)) {
                                page = TvPage.QUEUE
                            }
                        }
                        item {
                            TvNavigationItem(
                                tvLocalizedString(R.string.tv_library, R.string.tv_library_zh_tw),
                                R.drawable.library_music,
                                page == TvPage.LIBRARY || (page == TvPage.PLAYLIST && playlistReturnPage == TvPage.LIBRARY),
                                Modifier.focusRequester(libraryFocus),
                            ) {
                                page = TvPage.LIBRARY
                            }
                        }
                        item {
                            TvNavigationItem(tvLocalizedString(R.string.tv_account, R.string.tv_account_zh_tw), R.drawable.account, page == TvPage.ACCOUNT, Modifier.focusRequester(accountFocus)) {
                                page = TvPage.ACCOUNT
                            }
                        }
                        if (BuildConfig.UPDATER_AVAILABLE) {
                            item {
                                TvNavigationItem(tvLocalizedString(R.string.tv_update, R.string.tv_update_zh_tw), R.drawable.update, page == TvPage.UPDATE) {
                                    page = TvPage.UPDATE
                                }
                            }
                        }
                    }
                    if (railCanScrollDown) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.expand_more),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            when (page) {
                TvPage.HOME -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        state = rememberLazyListState(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (BuildConfig.UPDATER_AVAILABLE && updateState.hasUpdate && updateState.latestVersion != null && !updateBannerDismissed) {
                            item(key = "tv_update_banner") {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = tvLocalizedString(
                                                    R.string.tv_update_available,
                                                    R.string.tv_update_available_zh_tw,
                                                    updateState.latestVersion!!,
                                                ),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                            Text(
                                                text = tvLocalizedString(R.string.tv_update_desc, R.string.tv_update_desc_zh_tw),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                        TvButton(tvLocalizedString(R.string.tv_dismiss, R.string.tv_dismiss_zh_tw), false) {
                                            updateBannerDismissed = true
                                        }
                                        TvButton(tvLocalizedString(R.string.tv_update, R.string.tv_update_zh_tw), true) {
                                            page = TvPage.UPDATE
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "tv_video_songs_only_toggle") {
                            TvVideoSongsOnlyCard(
                                checked = videoSongsOnly,
                                onToggle = {
                                    val next = !videoSongsOnly
                                    tvScope.launch(Dispatchers.IO) {
                                        context.dataStore.edit { prefs ->
                                            prefs[VideoSongsOnlyKey] = next
                                            if (next) {
                                                prefs[HideVideoSongsKey] = false
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        if (localSongs.isNotEmpty()) {
                            item(key = "quick_picks_heading") {
                                TvHeading(
                                    stringResource(R.string.quick_picks),
                                    tvLocalizedString(R.string.tv_listening_history, R.string.tv_listening_history_zh_tw),
                                )
                            }
                            item(key = "quick_picks_row") {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    itemsIndexed(localSongs, key = { _, song -> "local_${song.id}" }) { index, song ->
                                        TvCarouselCard(
                                            title = song.title,
                                            subtitle = song.orderedArtists.joinToString { it.name },
                                            thumbnailUrl = song.thumbnailUrl?.resize(320, 320),
                                            enabled = ready,
                                            onClick = {
                                                playerConnection?.playQueue(
                                                    ListQueue(
                                                        title = quickPicksTitle,
                                                        items = localSongs.map { it.toMediaItem() },
                                                        startIndex = index,
                                                    ),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        homeSections.forEachIndexed { sectionIndex, section ->
                            item(key = "section_$sectionIndex") {
                                TvHeading(section.title, section.label)
                            }
                            if (section.songs.isNotEmpty()) {
                                item(key = "section_songs_$sectionIndex") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        items(section.songs, key = { "remote_${it.id}" }) { song ->
                                            TvCarouselCard(
                                                title = song.title,
                                                subtitle = song.artists.joinToString { it.name },
                                                thumbnailUrl = song.thumbnail.resize(320, 320),
                                                enabled = ready,
                                                onClick = {
                                                    playerConnection?.playQueue(
                                                        YouTubeQueue(WatchEndpoint(videoId = song.id), song.toMediaMetadata()),
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            if (section.playlists.isNotEmpty()) {
                                item(key = "section_playlists_$sectionIndex") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        items(section.playlists, key = { "playlist_${it.id}" }) { playlist ->
                                            TvCarouselCard(
                                                title = playlist.title,
                                                subtitle = listOfNotNull(playlist.author?.name, playlist.songCountText).joinToString(" · "),
                                                thumbnailUrl = playlist.thumbnail?.resize(320, 320),
                                                enabled = true,
                                                onClick = { openPlaylist(TvPlaylistTarget.Online(playlist.id)) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (homeLoading) {
                            item(key = "home_loading") {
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
                        }
                        if (homeFailed) {
                            item(key = "home_failed") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = tvLocalizedString(R.string.tv_home_load_failed, R.string.tv_home_load_failed_zh_tw),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    )
                                    TvButton(stringResource(R.string.retry), false) { homeReload++ }
                                }
                            }
                        }
                        if (!homeLoading && localSongs.isEmpty() && homeSections.isEmpty() && !homeFailed) {
                            item {
                                TvMessage(
                                    if (videoSongsOnly) {
                                        tvLocalizedString(R.string.tv_video_songs_only_empty, R.string.tv_video_songs_only_empty_zh_tw)
                                    } else {
                                        stringResource(R.string.tv_empty_home)
                                    },
                                )
                            }
                        }
                    }
                }
                TvPage.SEARCH -> {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvHeading(
                            text = stringResource(R.string.search),
                            label = if (videoSongsOnly) {
                                tvLocalizedString(R.string.tv_video_songs_only, R.string.tv_video_songs_only_zh_tw)
                            } else {
                                null
                            },
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = searchText,
                                onValueChange = { searchText = it },
                                label = { Text(stringResource(R.string.tv_search_hint)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                                modifier = Modifier.weight(1f).focusRequester(searchFieldFocus),
                            )
                            if (searchText.isNotEmpty()) {
                                TvButton(stringResource(R.string.clear), false) {
                                    searchText = ""
                                    searchTerm = ""
                                    searchSongs = emptyList()
                                    searchFailed = false
                                }
                            }
                            TvButton(stringResource(R.string.search), false) { submitSearch() }
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(searchSongs, key = { it.id }) { song ->
                                TvOnlineSongRow(
                                    song = song,
                                    database = database,
                                    syncUtils = syncUtils,
                                    scope = tvScope,
                                    enabled = ready,
                                    addLabel = addToPlaylistLabel,
                                    onPlay = {
                                        playerConnection?.playQueue(
                                            YouTubeQueue(WatchEndpoint(videoId = song.id), song.toMediaMetadata())
                                        )
                                    },
                                    onAddToPlaylist = { addToPlaylistSong = song },
                                )
                            }
                            if (searchLoading) {
                                item(key = "search_loading") {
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
                            }
                            if (searchFailed) {
                                item(key = "search_failed") {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = tvLocalizedString(R.string.tv_search_failed, R.string.tv_search_failed_zh_tw),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                        )
                                        TvButton(stringResource(R.string.retry), false) { searchReload++ }
                                    }
                                }
                            }
                            if (searchTerm.isNotBlank() && !searchLoading && !searchFailed && searchSongs.isEmpty()) {
                                item {
                                    TvMessage(
                                        if (videoSongsOnly) {
                                            tvLocalizedString(R.string.tv_video_songs_only_empty, R.string.tv_video_songs_only_empty_zh_tw)
                                        } else {
                                            stringResource(R.string.tv_no_results)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                TvPage.QUEUE -> {
                    val removeLabel = tvLocalizedString(R.string.tv_remove_song, R.string.tv_remove_song_zh_tw)
                    val repeatLabel = when (repeatMode) {
                        Player.REPEAT_MODE_ALL -> tvLocalizedString(R.string.tv_repeat_all, R.string.tv_repeat_all_zh_tw)
                        Player.REPEAT_MODE_ONE -> tvLocalizedString(R.string.tv_repeat_one, R.string.tv_repeat_one_zh_tw)
                        else -> tvLocalizedString(R.string.tv_repeat_off, R.string.tv_repeat_off_zh_tw)
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        state = queueListState,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "queue_heading") { TvHeading(stringResource(R.string.queue)) }
                        if (queueWindows.isNotEmpty()) {
                            item(key = "queue_controls") {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(bottom = 4.dp),
                                ) {
                                    TvButton(
                                        text = tvLocalizedString(R.string.tv_shuffle, R.string.tv_shuffle_zh_tw),
                                        selected = shuffleEnabled,
                                        enabled = ready,
                                    ) {
                                        val player = playerConnection?.player ?: return@TvButton
                                        player.shuffleModeEnabled = !player.shuffleModeEnabled
                                    }
                                    TvButton(
                                        text = repeatLabel,
                                        selected = repeatMode != Player.REPEAT_MODE_OFF,
                                        enabled = ready,
                                    ) {
                                        val player = playerConnection?.player ?: return@TvButton
                                        player.repeatMode = when (player.repeatMode) {
                                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                            else -> Player.REPEAT_MODE_OFF
                                        }
                                    }
                                }
                            }
                        }
                        if (queueWindows.isEmpty()) item { TvMessage(stringResource(R.string.tv_empty_queue)) }
                        itemsIndexed(queueWindows, key = { index, window -> "${index}_${window.mediaItem.mediaId}" }) { index, window ->
                            val item = window.mediaItem
                            TvQueueSongRow(
                                item = item,
                                database = database,
                                syncUtils = syncUtils,
                                scope = tvScope,
                                enabled = ready,
                                selected = index == currentQueueIndex,
                                addLabel = addToPlaylistLabel,
                                removeLabel = removeLabel,
                                onPlay = {
                                    val player = playerConnection?.player ?: return@TvQueueSongRow
                                    val timeline = player.currentTimeline
                                    val actualIndex = (0 until timeline.windowCount).firstOrNull {
                                        timeline.getWindow(it, Timeline.Window()).uid == window.uid
                                    } ?: return@TvQueueSongRow
                                    player.seekTo(actualIndex, 0L)
                                    playerConnection.play()
                                },
                                onAddToPlaylist = { addToPlaylistSong = it },
                                onRemove =
                                    if (index != currentQueueIndex) {
                                        {
                                            val player = playerConnection?.player
                                            if (player != null) {
                                                val timeline = player.currentTimeline
                                                val actualIndex = (0 until timeline.windowCount).firstOrNull {
                                                    timeline.getWindow(it, Timeline.Window()).uid == window.uid
                                                }
                                                if (actualIndex != null) {
                                                    player.removeMediaItem(actualIndex)
                                                }
                                            }
                                        }
                                    } else {
                                        null
                                    },
                            )
                        }
                    }
                }
                TvPage.LIBRARY -> {
                    TvLibraryPage(
                        database = database,
                        playerConnection = playerConnection,
                        scope = tvScope,
                        syncUtils = syncUtils,
                        ready = ready,
                        videoSongsOnly = videoSongsOnly,
                        modifier = Modifier.weight(1f),
                        onOpenLocalPlaylist = { openPlaylist(TvPlaylistTarget.Local(it)) },
                        onAddToPlaylist = { addToPlaylistSong = it },
                    )
                }
                TvPage.PLAYLIST -> {
                    val target = playlistTarget
                    if (target == null) {
                        TvMessage(
                            tvLocalizedString(R.string.tv_loading, R.string.tv_loading),
                        )
                    } else {
                        TvPlaylistDetailPage(
                            target = target,
                            database = database,
                            playerConnection = playerConnection,
                            scope = tvScope,
                            syncUtils = syncUtils,
                            ready = ready,
                            videoSongsOnly = videoSongsOnly,
                            modifier = Modifier.weight(1f),
                            onAddToPlaylist = { addToPlaylistSong = it },
                            onDeleted = {
                                playlistTarget = null
                                page = TvPage.LIBRARY
                            },
                            onBack = { page = playlistReturnPage },
                        )
                    }
                }
                TvPage.FRAME -> Unit
                TvPage.ACCOUNT -> {
                    TvAuthPage(modifier = Modifier.weight(1f))
                }
                TvPage.UPDATE -> {
                    TvUpdatePage(
                        state = updateState,
                        modifier = Modifier.weight(1f),
                        onCheck = {
                            updateState.check(
                                scope = updateScope,
                                context = context,
                                failedText = checkFailedText,
                                noApkText = noApkText,
                                forceRefresh = true,
                            )
                        },
                        onDownload = {
                            updateState.download(
                                scope = updateScope,
                                context = context,
                                downloadingText = downloadingText,
                                failedText = updateFailedText,
                            )
                        },
                        onInstall = { updateState.startInstall(context) },
                        onOpenSettings = {
                            Updater.openUnknownSourcesSettings(context)
                        },
                    )
                }
            }
        }

        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (metadata != null) {
                    LinearProgressIndicator(
                        progress = { playbackProgress },
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = TV_OVERSCAN_HORIZONTAL,
                            end = TV_OVERSCAN_HORIZONTAL,
                            top = 14.dp,
                            bottom = TV_OVERSCAN_VERTICAL,
                        ),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvArtwork(metadata?.thumbnailUrl?.resize(144, 144), 64.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = metadata?.title ?: stringResource(R.string.tv_nothing_playing),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = metadata?.artists?.joinToString { it.name }.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val currentDbSongFlow = remember(database, metadata?.id) { database.song(metadata?.id) }
                    val currentDbSong by currentDbSongFlow.collectAsStateWithLifecycle(initialValue = null)
                    val currentLiked = currentDbSong?.song?.liked == true
                    val currentLikeLabel = tvLocalizedString(
                        if (currentLiked) R.string.tv_unlike_song else R.string.tv_like_song,
                        if (currentLiked) R.string.tv_unlike_song_zh_tw else R.string.tv_like_song_zh_tw,
                    )
                    if (metadata != null) {
                        val activeSong = metadata!!
                        TvRowIconButton(
                            icon = if (currentLiked) R.drawable.favorite else R.drawable.favorite_border,
                            description = currentLikeLabel,
                            active = currentLiked,
                        ) {
                            val songItem = activeSong.toYTItem()
                            tvToggleSongLike(tvScope, database, syncUtils, songItem) { isLiked ->
                                tvShowLikeToast(context, activeSong.title, isLiked)
                            }
                        }
                    }
                    TvButton(stringResource(R.string.previous), false, enabled = ready) {
                        playerConnection?.seekToPrevious()
                    }
                    val playLabel = tvLocalizedString(R.string.tv_play, R.string.tv_play_zh_tw)
                    val pauseLabel = tvLocalizedString(R.string.tv_pause, R.string.tv_pause_zh_tw)
                    TvButton(if (playing) pauseLabel else playLabel, false, enabled = ready) {
                        playerConnection?.togglePlayPause()
                    }
                    TvButton(stringResource(R.string.next), false, enabled = ready) {
                        playerConnection?.seekToNext()
                    }
                }
            }
        }

        if (confirmExit) {
            val cancelFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                runCatching { cancelFocus.requestFocus() }
            }
            AlertDialog(
                onDismissRequest = { confirmExit = false },
                title = { Text(tvLocalizedString(R.string.tv_stop_and_exit, R.string.tv_stop_and_exit_zh_tw)) },
                text = { Text(tvLocalizedString(R.string.tv_stop_and_exit_confirm, R.string.tv_stop_and_exit_confirm_zh_tw)) },
                confirmButton = {
                    Button(
                        onClick = { confirmExit = false; onExitApp() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.heightIn(min = 52.dp).tvFocusRing(),
                    ) {
                        Text(tvLocalizedString(R.string.tv_stop_and_exit, R.string.tv_stop_and_exit_zh_tw))
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { confirmExit = false },
                        modifier = Modifier.heightIn(min = 52.dp).focusRequester(cancelFocus).tvFocusRing(),
                    ) {
                        Text(stringResource(R.string.photo_frame_cancel))
                    }
                },
            )
        }

        addToPlaylistSong?.let { song ->
            TvAddToPlaylistDialog(
                song = song,
                database = database,
                syncUtils = syncUtils,
                scope = tvScope,
                onDismiss = { addToPlaylistSong = null },
            )
        }
    }
}

internal fun filterTvSongItems(
    items: List<SongItem>,
    hideExplicit: Boolean,
    hideVideos: Boolean,
    hideShorts: Boolean,
    videoSongsOnly: Boolean,
): List<SongItem> =
    items
        .filterExplicit(hideExplicit)
        .let { if (videoSongsOnly) it.filter { song -> song.isOfficialMusicVideo } else it.filterVideoSongs(hideVideos) }
        .filterYoutubeShorts(hideShorts)

@Composable
private fun TvVideoSongsOnlyCard(
    checked: Boolean,
    onToggle: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onToggle,
        shape = shape,
        color = when {
            focused -> colors.primaryContainer
            checked -> colors.surfaceContainerHigh
            else -> colors.surfaceContainer
        },
        border = when {
            focused -> BorderStroke(3.dp, colors.onSurface)
            checked -> BorderStroke(2.dp, colors.primary)
            else -> BorderStroke(1.dp, colors.outlineVariant)
        },
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.music_video),
                contentDescription = null,
                tint = if (checked || focused) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tvLocalizedString(R.string.tv_video_songs_only, R.string.tv_video_songs_only_zh_tw),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (focused) colors.onPrimaryContainer else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = tvLocalizedString(R.string.tv_video_songs_only_desc, R.string.tv_video_songs_only_desc_zh_tw),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (focused) colors.onPrimaryContainer.copy(alpha = 0.85f) else colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
            )
        }
    }
}

@Composable
internal fun TvHeading(text: String, label: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 4.dp, height = if (label.isNullOrBlank()) 22.dp else 36.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
        )
        Column {
            Text(
                text = text,
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 24.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (!label.isNullOrBlank()) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 16.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TvNavigationItem(
    text: String,
    icon: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val highlighted = focused || selected
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth().heightIn(min = 38.dp).onFocusChanged { focused = it.isFocused },
            shape = RoundedCornerShape(10.dp),
            color = when {
                focused -> colors.primary
                selected -> colors.primaryContainer
                else -> colors.surface
            },
            border = if (focused) BorderStroke(2.dp, colors.onSurface) else null,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val contentColor = when {
                    focused -> colors.onPrimary
                    selected -> colors.onPrimaryContainer
                    else -> colors.onSurfaceVariant
                }
                Icon(painterResource(icon), contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun tvLocalizedString(english: Int, chinese: Int, vararg args: Any): String {
    val id = if (LocalConfiguration.current.locales[0].language == "zh") chinese else english
    return if (args.isEmpty()) stringResource(id) else stringResource(id, *args)
}

/**
 * Same selection as the composable overload, for coroutine callbacks where
 * [stringResource] cannot be called.
 */
internal fun tvLocalizedString(context: Context, english: Int, chinese: Int, vararg args: Any): String {
    val id = if (context.resources.configuration.locales[0].language == "zh") chinese else english
    return if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
}

@Composable
internal fun TvArtwork(url: String?, size: Dp) {
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNullOrBlank()) {
            Icon(painterResource(R.drawable.music_note), contentDescription = null, modifier = Modifier.size(32.dp))
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                error = painterResource(R.drawable.music_note),
            )
        }
    }
}

@Composable
internal fun TvMessage(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(12.dp),
    )
}

@Composable
internal fun TvButton(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .heightIn(min = 52.dp),
        border = if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else null,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected || focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (selected || focused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TvCarouselCard(
    title: String,
    subtitle: String,
    thumbnailUrl: String?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .width(188.dp)
            .onFocusChanged { focused = it.isFocused },
        shape = RoundedCornerShape(14.dp),
        color = if (focused) colors.primaryContainer else colors.surfaceContainer,
        border = if (focused) BorderStroke(3.dp, colors.onSurface) else null,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TvArtwork(thumbnailUrl, 164.dp)
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
                color = if (focused) colors.onPrimaryContainer else colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(min = 44.dp),
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (focused) colors.onPrimaryContainer.copy(alpha = 0.85f) else colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvSongRow(
    title: String,
    artists: String,
    thumbnailUrl: String?,
    enabled: Boolean,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    trailingActions: @Composable RowScope.() -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val active = selected || focused
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent { event ->
                    val native = event.nativeKeyEvent
                    val isSelectKey =
                        native.keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                            native.keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
                            native.keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER
                    // Swallow key-repeat downs while the row itself is focused so holding OK
                    // for long-press does not fall through to FocusDirection.Enter and jump
                    // focus onto the first trailing action button.
                    focused && isSelectKey && event.type == KeyEventType.KeyDown && native.repeatCount > 0
                }
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvArtwork(thumbnailUrl, 72.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (artists.isNotBlank()) {
                    Text(
                        text = artists,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = trailingActions,
            )
        }
    }
}
