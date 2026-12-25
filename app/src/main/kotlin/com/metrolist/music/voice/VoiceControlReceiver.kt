/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.voice

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.StringRes
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.metrolist.music.R
import com.metrolist.music.constants.AllowVoiceFavoriteEditKey
import com.metrolist.music.constants.AllowVoicePlaybackControlKey
import com.metrolist.music.constants.MediaSessionConstants
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.PlaylistEntity
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.models.toMediaMetadata
import com.metrolist.music.playback.AndroidAutoLibrary
import com.metrolist.music.playback.MusicService
import com.metrolist.music.playback.cleanVoiceArtistQuery
import com.metrolist.music.playback.findVoiceArtistMatch
import com.metrolist.music.playback.orderSearchMetadata
import com.metrolist.music.playback.rankVoiceArtistSongs
import com.metrolist.music.playback.searchOnlineVoiceSongs
import com.metrolist.music.playback.shouldBuildVoiceRadio
import com.metrolist.music.playback.voicePlayMediaId
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import com.metrolist.music.utils.reportException
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@EntryPoint
@InstallIn(SingletonComponent::class)
interface VoiceControlEntryPoint {
    fun musicDatabase(): MusicDatabase
}

/**
 * Public broadcast entry for any voice assistant. Exported without any
 * caller restriction; access is gated by the user's privacy switches.
 *
 * Callers should use sendOrderedBroadcast() and read the result:
 * resultCode (OK / CANCELED), resultData (human message) and the result
 * extras ([VoiceControl.EXTRA_STATUS], plus title/mode when relevant).
 */
class VoiceControlReceiver : BroadcastReceiver() {
    // MediaController requires every method call to happen on the thread of
    // its application looper. Coroutines resume here for controller calls,
    // while database and network work are offloaded to Dispatchers.IO so the
    // shared looper stays responsive for IPC callbacks and timeout timers.
    private val scope = CoroutineScope(voiceHandler.asCoroutineDispatcher() + SupervisorJob())

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != VoiceControl.ACTION) return
        val pending = goAsync()
        val command = intent.getStringExtra(VoiceControl.EXTRA_COMMAND).orEmpty()
        val query = intent.getStringExtra(VoiceControl.EXTRA_QUERY).orEmpty()
        scope.launch {
            try {
                // Broadcast receivers only get a few seconds; never leave the
                // caller waiting past this limit.
                val finished: Unit? = withTimeoutOrNull(RECEIVER_TIMEOUT_MS) {
                    handle(context, pending, command, query)
                }
                if (finished == null) {
                    finishWith(
                        pending,
                        Activity.RESULT_CANCELED,
                        VoiceControl.STATUS_ERROR,
                        context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                        null,
                    )
                }
            } catch (t: Throwable) {
                reportException(t)
                finishWith(
                    pending,
                    Activity.RESULT_CANCELED,
                    VoiceControl.STATUS_ERROR,
                    context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                    null,
                )
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handle(
        context: Context,
        pending: PendingResult,
        command: String,
        query: String,
    ) {
        val favoriteCommand = command == VoiceControl.COMMAND_LIKE || command == VoiceControl.COMMAND_UNLIKE
        if (favoriteCommand) {
            if (!context.dataStore.get(AllowVoiceFavoriteEditKey, true)) {
                finishWith(
                    pending,
                    Activity.RESULT_CANCELED,
                    VoiceControl.STATUS_DENIED,
                    context.voiceMessage(
                        R.string.voice_result_denied_favorite,
                        R.string.voice_result_denied_favorite_zh_tw,
                    ),
                    null,
                )
                return
            }
        } else {
            if (!context.dataStore.get(AllowVoicePlaybackControlKey, true)) {
                finishWith(
                    pending,
                    Activity.RESULT_CANCELED,
                    VoiceControl.STATUS_DENIED,
                    context.voiceMessage(
                        R.string.voice_result_denied_playback,
                        R.string.voice_result_denied_playback_zh_tw,
                    ),
                    null,
                )
                return
            }
        }

        val database = EntryPointAccessors.fromApplication(
            context.applicationContext,
            VoiceControlEntryPoint::class.java,
        ).musicDatabase()

        // Connecting a MediaController also cold-starts the service, so no
        // manual playback is required beforehand. The receiver's onReceive
        // context is a ReceiverRestrictedContext and must not bind services
        // (bindService throws ReceiverCallNotAllowedException there), so the
        // controller is built against the application context.
        val appContext = context.applicationContext
        val token = SessionToken(appContext, ComponentName(appContext, MusicService::class.java))
        val controllerFuture = MediaController.Builder(appContext, token)
            .setApplicationLooper(voiceThread.looper)
            .buildAsync()
        val controller = try {
            withTimeoutOrNull(CONTROLLER_TIMEOUT_MS) {
                controllerFuture.await()
            }
        } catch (t: Throwable) {
            MediaController.releaseFuture(controllerFuture)
            throw t
        }
        if (controller == null) {
            MediaController.releaseFuture(controllerFuture)
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_ERROR,
                context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                null,
            )
            return
        }
        try {
            when (command) {
                VoiceControl.COMMAND_PLAY_QUERY -> playQuery(context, pending, database, controller, query)
                VoiceControl.COMMAND_PLAY_ARTIST -> playArtist(context, pending, database, controller, query)
                VoiceControl.COMMAND_PLAY_LIKED -> playLiked(context, pending, database, controller)
                VoiceControl.COMMAND_PLAY -> resume(context, pending, database, controller)
                VoiceControl.COMMAND_PAUSE -> pause(context, pending, controller)
                VoiceControl.COMMAND_STOP -> stop(context, pending, controller)
                VoiceControl.COMMAND_NOW_PLAYING -> nowPlaying(context, pending, controller)
                VoiceControl.COMMAND_NEXT -> skipNext(context, pending, controller)
                VoiceControl.COMMAND_PREVIOUS -> skipPrevious(context, pending, controller)
                VoiceControl.COMMAND_LIKE -> setLiked(context, pending, controller, liked = true)
                VoiceControl.COMMAND_UNLIKE -> setLiked(context, pending, controller, liked = false)
                VoiceControl.COMMAND_REPEAT_TOGGLE -> toggleRepeat(context, pending, controller)
                VoiceControl.COMMAND_REPEAT_OFF -> setRepeat(context, pending, controller, Player.REPEAT_MODE_OFF)
                VoiceControl.COMMAND_REPEAT_ALL -> setRepeat(context, pending, controller, Player.REPEAT_MODE_ALL)
                VoiceControl.COMMAND_REPEAT_ONE -> setRepeat(context, pending, controller, Player.REPEAT_MODE_ONE)
                VoiceControl.COMMAND_REPEAT_STATE -> queryRepeat(context, pending, controller)
                VoiceControl.COMMAND_VOLUME_UP ->
                    changeVolume(context, pending, controller, MediaSessionConstants.VOLUME_MODE_UP, 0f)
                VoiceControl.COMMAND_VOLUME_DOWN ->
                    changeVolume(context, pending, controller, MediaSessionConstants.VOLUME_MODE_DOWN, 0f)
                VoiceControl.COMMAND_VOLUME_GET ->
                    changeVolume(context, pending, controller, MediaSessionConstants.VOLUME_MODE_GET, 0f)
                VoiceControl.COMMAND_VOLUME_SET -> {
                    val target = parseVoiceVolume(query)
                    if (target == null) {
                        finishWith(
                            pending,
                            Activity.RESULT_CANCELED,
                            VoiceControl.STATUS_ERROR,
                            context.voiceMessage(
                                R.string.voice_result_volume_invalid,
                                R.string.voice_result_volume_invalid_zh_tw,
                            ),
                            null,
                        )
                    } else {
                        changeVolume(context, pending, controller, MediaSessionConstants.VOLUME_MODE_SET, target)
                    }
                }
                else -> finishWith(
                    pending,
                    Activity.RESULT_CANCELED,
                    VoiceControl.STATUS_ERROR,
                    context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                    null,
                )
            }
        } finally {
            runCatching { controller.release() }
        }
    }

    private suspend fun playQuery(
        context: Context,
        pending: PendingResult,
        database: MusicDatabase,
        controller: MediaController,
        query: String,
    ) {
        if (query.isBlank()) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NOT_FOUND,
                context.voiceMessage(
                    R.string.voice_result_not_found,
                    R.string.voice_result_not_found_zh_tw,
                    query,
                ),
                null,
            )
            return
        }
        searchAndPlay(context, pending, database, controller, query, artistMode = false)
    }

    /**
     * 只講歌手時的點歌：先把「的歌」「歌」這類尾巴清掉，再用乾淨的歌手名去找，
     * 找到就播該歌手的歌，並回真的播了哪一首。
     */
    private suspend fun playArtist(
        context: Context,
        pending: PendingResult,
        database: MusicDatabase,
        controller: MediaController,
        query: String,
    ) {
        val artist = cleanVoiceArtistQuery(query)
        if (artist.isBlank()) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NOT_FOUND,
                context.voiceMessage(
                    R.string.voice_result_not_found,
                    R.string.voice_result_not_found_zh_tw,
                    query,
                ),
                null,
            )
            return
        }
        searchAndPlay(context, pending, database, controller, artist, artistMode = true)
    }

    private suspend fun searchAndPlay(
        context: Context,
        pending: PendingResult,
        database: MusicDatabase,
        controller: MediaController,
        query: String,
        artistMode: Boolean,
    ) {
        // 跟車機語音同一套找法：線上結果排前面，後面補本地收藏。
        val library = AndroidAutoLibrary(database) { emptyList() }
        val localSongs = withContext(Dispatchers.IO) {
            runCatchingNonCancellation { library.search(query) }.getOrDefault(emptyList())
        }

        val hasNetwork = context.isOnline()
        val onlineResult = if (hasNetwork) {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation { searchOnlineVoiceSongs(context, query) }
            }
        } else {
            null
        }
        val onlineSongs = onlineResult?.getOrDefault(emptyList()).orEmpty()

        if (onlineSongs.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation {
                    database.withTransaction {
                        onlineSongs.forEach { songItem ->
                            runCatching { insert(songItem.toMediaMetadata()) }
                        }
                    }
                }
            }
        }
        val ordered = orderSearchMetadata(
            online = onlineSongs.map { it.toMediaMetadata() },
            local = localSongs.map { it.toMediaMetadata() },
            prioritizeOnline = true,
        )
        if (ordered.isEmpty()) {
            // Local is empty here as well. A failed online search (or no
            // network at all) means "no network", not "not found".
            val searchFailed = !hasNetwork || onlineResult?.isFailure == true
            if (searchFailed) {
                finishWith(
                    pending,
                    Activity.RESULT_CANCELED,
                    VoiceControl.STATUS_NO_NETWORK,
                    context.voiceMessage(
                        R.string.voice_result_no_network,
                        R.string.voice_result_no_network_zh_tw,
                    ),
                    null,
                )
            } else {
                finishWith(
                    pending,
                    Activity.RESULT_CANCELED,
                    VoiceControl.STATUS_NOT_FOUND,
                    context.voiceMessage(
                        R.string.voice_result_not_found,
                        R.string.voice_result_not_found_zh_tw,
                        query,
                    ),
                    null,
                )
            }
            return
        }
        val candidates: List<MediaMetadata>
        val artistMatched: Boolean
        if (artistMode) {
            // 只要歌手名對得上的歌，完全相同的排前面；一個都對不上才退回
            // 全部結果，至少播最相關的一首（這時要照實告訴小助手沒對上）。
            val ranked = rankVoiceArtistSongs(ordered, query) { meta ->
                meta.artists.map { it.name }
            }
            candidates = ranked.ifEmpty { ordered }
            artistMatched = ranked.isNotEmpty()
        } else {
            candidates = ordered
            artistMatched = true
        }
        // Pass the already-selected song (and remaining candidates as fallback)
        // via VOICE_PLAY so the session starts playback and builds its radio
        // queue directly around candidates.first() without searching YouTube a
        // second time.
        val first = candidates.first()
        val buildRadio = shouldBuildVoiceRadio(
            firstIsOnline = onlineSongs.any { it.id == first.id },
            artistMode = artistMode,
            artistMatched = artistMatched,
            candidateCount = candidates.size,
        )
        val items = candidates.mapIndexed { index, metadata ->
            val mediaItem = metadata.toMediaItem()
            if (index == 0) {
                mediaItem.buildUpon()
                    .setMediaId(voicePlayMediaId(first.id, buildRadio = buildRadio))
                    .build()
            } else {
                mediaItem
            }
        }
        if (!applyMediaItemsAndPlay(controller, items, first.id)) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_ERROR,
                context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                null,
            )
            return
        }
        // title 欄位只放歌名，歌手走 artist 欄位；但念出來的訊息在知道歌手時
        // 要帶上「歌名 - 歌手」，因為文件叫小助手直接念訊息、不要自己拼字。
        val title = first.title
        val artist = if (artistMode) {
            findVoiceArtistMatch(first.artists.map { it.name }, query)
                ?: first.artists.firstOrNull()?.name.orEmpty()
        } else {
            first.artists.firstOrNull()?.name.orEmpty()
        }
        val spoken = formatVoiceSpokenSong(title, artist)
        if (artistMode && !artistMatched) {
            finishWith(
                pending,
                Activity.RESULT_OK,
                VoiceControl.STATUS_PLAYED,
                context.voiceMessage(
                    R.string.voice_result_played_artist_fallback,
                    R.string.voice_result_played_artist_fallback_zh_tw,
                    query,
                    spoken,
                ),
                Bundle().apply {
                    putString(VoiceControl.EXTRA_TITLE, title)
                    putString(VoiceControl.EXTRA_ARTIST, artist)
                    putBoolean(VoiceControl.EXTRA_ARTIST_MATCHED, false)
                },
            )
            return
        }
        if (artistMode) {
            finishWith(
                pending,
                Activity.RESULT_OK,
                VoiceControl.STATUS_PLAYED,
                context.voiceMessage(
                    R.string.voice_result_played_artist,
                    R.string.voice_result_played_artist_zh_tw,
                    artist.ifBlank { query },
                    title,
                ),
                Bundle().apply {
                    putString(VoiceControl.EXTRA_TITLE, title)
                    putString(VoiceControl.EXTRA_ARTIST, artist)
                    putBoolean(VoiceControl.EXTRA_ARTIST_MATCHED, true)
                },
            )
        } else {
            finishWith(
                pending,
                Activity.RESULT_OK,
                VoiceControl.STATUS_PLAYED,
                context.voiceMessage(
                    R.string.voice_result_played,
                    R.string.voice_result_played_zh_tw,
                    spoken,
                ),
                Bundle().apply {
                    putString(VoiceControl.EXTRA_TITLE, title)
                    putString(VoiceControl.EXTRA_ARTIST, artist)
                },
            )
        }
    }

    private suspend fun playLiked(
        context: Context,
        pending: PendingResult,
        database: MusicDatabase,
        controller: MediaController,
    ) {
        val songs = withContext(Dispatchers.IO) {
            runCatchingNonCancellation { database.likedSongsByLikedOrderAsc().first() }.getOrDefault(emptyList())
        }
        if (songs.isEmpty()) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_EMPTY,
                context.voiceMessage(R.string.voice_result_empty, R.string.voice_result_empty_zh_tw),
                null,
            )
            return
        }
        // Only send the single liked-playlist entry item over Binder; the session
        // resolves the full playlist from AndroidAutoLibrary in matching order.
        val first = songs.first()
        val firstSongId = first.song.id
        val likedNodeItem = first.toMediaItem().buildUpon()
            .setMediaId("${MusicService.PLAYLIST}/${PlaylistEntity.LIKED_PLAYLIST_ID}/$firstSongId")
            .build()
        if (!applyMediaItemsAndPlay(controller, listOf(likedNodeItem), firstSongId)) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_ERROR,
                context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                null,
            )
            return
        }
        val firstTitle = first.song.title
        val firstArtist = first.orderedArtists.firstOrNull()?.name.orEmpty()
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_PLAYED,
            context.voiceMessage(
                R.string.voice_result_played_liked,
                R.string.voice_result_played_liked_zh_tw,
                songs.size,
                formatVoiceSpokenSong(firstTitle, firstArtist),
            ),
            Bundle().apply {
                putString(VoiceControl.EXTRA_TITLE, firstTitle)
                putString(VoiceControl.EXTRA_ARTIST, firstArtist)
            },
        )
    }

    private suspend fun resume(
        context: Context,
        pending: PendingResult,
        database: MusicDatabase,
        controller: MediaController,
    ) {
        if (controller.mediaItemCount == 0) {
            // 冷啟動時服務還在背後把上次的清單讀回來，先等一下；
            // 沒等到才當作真的沒歌，不然會蓋掉使用者原本的清單。
            awaitRestoredQueue(controller)
        }
        if (controller.mediaItemCount == 0) {
            // 沒歌可繼續時直接播喜愛清單；連喜愛都是空的才明確請對方先點歌。
            val liked = withContext(Dispatchers.IO) {
                runCatchingNonCancellation { database.likedSongsByLikedOrderAsc().first() }.getOrDefault(emptyList())
            }
            if (liked.isNotEmpty()) {
                val first = liked.first()
                val firstSongId = first.song.id
                val likedNodeItem = first.toMediaItem().buildUpon()
                    .setMediaId(
                        "${MusicService.PLAYLIST}/${PlaylistEntity.LIKED_PLAYLIST_ID}/$firstSongId",
                    )
                    .build()
                if (!applyMediaItemsAndPlay(controller, listOf(likedNodeItem), firstSongId)) {
                    finishWith(
                        pending,
                        Activity.RESULT_CANCELED,
                        VoiceControl.STATUS_ERROR,
                        context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                        null,
                    )
                    return
                }
                val firstTitle = first.song.title
                val firstArtist = first.orderedArtists.firstOrNull()?.name.orEmpty()
                finishWith(
                    pending,
                    Activity.RESULT_OK,
                    VoiceControl.STATUS_PLAYED,
                    context.voiceMessage(
                        R.string.voice_result_played_liked,
                        R.string.voice_result_played_liked_zh_tw,
                        liked.size,
                        formatVoiceSpokenSong(firstTitle, firstArtist),
                    ),
                    Bundle().apply {
                        putString(VoiceControl.EXTRA_TITLE, firstTitle)
                        putString(VoiceControl.EXTRA_ARTIST, firstArtist)
                    },
                )
                return
            }
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NO_SONG,
                context.voiceMessage(
                    R.string.voice_result_no_queue_hint,
                    R.string.voice_result_no_queue_hint_zh_tw,
                ),
                null,
            )
            return
        }
        // stop() 之後播放器會回到閒置狀態，要先 prepare()，play() 才會真的出聲。
        playAfterPossibleStop(controller)
        val metadata = controller.currentMediaItem?.mediaMetadata
        val currentTitle = metadata?.title?.toString().orEmpty()
        val currentArtist = metadata?.artist?.toString().orEmpty()
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_PLAYING,
            context.voiceMessage(R.string.voice_result_playing, R.string.voice_result_playing_zh_tw),
            Bundle().apply {
                putString(VoiceControl.EXTRA_TITLE, currentTitle)
                putString(VoiceControl.EXTRA_ARTIST, currentArtist)
            },
        )
    }

    private suspend fun awaitRestoredQueue(controller: MediaController) {
        repeat(RESTORE_POLL_TIMES) {
            if (controller.mediaItemCount > 0) return
            delay(RESTORE_POLL_INTERVAL_MS)
        }
    }

    /**
     * Applies [items] through the session and starts playback only after the
     * session finishes resolving [items] into the player timeline. Waiting
     * before calling prepare()/play() avoids briefly resuming a paused old
     * track during network resolution and avoids putting an empty cold-start
     * player into STATE_ENDED + playWhenReady=true.
     */
    private suspend fun applyMediaItemsAndPlay(
        controller: MediaController,
        items: List<MediaItem>,
        expectedFirstMediaId: String,
    ): Boolean {
        val previousTimeline = controller.currentTimeline
        val timelineApplied = CompletableDeferred<Boolean>()
        val listener = object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED || timeline != previousTimeline) {
                    val currentId = controller.currentMediaItem?.mediaId
                    if (currentId == expectedFirstMediaId) {
                        timelineApplied.complete(true)
                    } else if (timeline.isEmpty) {
                        timelineApplied.complete(false)
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                    mediaItem?.mediaId == expectedFirstMediaId
                ) {
                    timelineApplied.complete(true)
                }
            }
        }
        controller.addListener(listener)
        try {
            controller.setMediaItems(items)
            val resolved = withTimeoutOrNull(PLAYBACK_START_TIMEOUT_MS) {
                timelineApplied.await()
            } ?: false
            if (!resolved) return false

            playAfterPossibleStop(controller)
            var started = false
            withTimeoutOrNull(PLAYBACK_START_TIMEOUT_MS) {
                while (!started) {
                    started = controller.currentMediaItem?.mediaId == expectedFirstMediaId &&
                        controller.playWhenReady &&
                        (
                            controller.isPlaying ||
                                controller.playbackState == Player.STATE_BUFFERING ||
                                controller.playbackState == Player.STATE_READY
                            )
                    if (!started) delay(PLAYBACK_START_POLL_INTERVAL_MS)
                }
            }
            return started
        } finally {
            controller.removeListener(listener)
        }
    }

    private fun playAfterPossibleStop(controller: MediaController) {
        if (controller.playbackState == Player.STATE_IDLE) {
            controller.prepare()
        }
        controller.play()
    }

    private fun stop(context: Context, pending: PendingResult, controller: MediaController) {
        if (controller.mediaItemCount == 0) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NO_SONG,
                context.voiceMessage(R.string.voice_result_no_song, R.string.voice_result_no_song_zh_tw),
                null,
            )
            return
        }
        // 真正停下來（通知列也會收掉），清單留著，之後用 play 還能繼續播。
        controller.stop()
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_STOPPED,
            context.voiceMessage(R.string.voice_result_stopped, R.string.voice_result_stopped_zh_tw),
            null,
        )
    }

    private suspend fun nowPlaying(
        context: Context,
        pending: PendingResult,
        controller: MediaController,
    ) {
        if (controller.mediaItemCount == 0) {
            awaitRestoredQueue(controller)
        }
        val item = controller.currentMediaItem
        val title = item?.mediaMetadata?.title?.toString().orEmpty()
        if (controller.mediaItemCount == 0 || item == null || title.isBlank()) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NO_SONG,
                context.voiceMessage(R.string.voice_result_no_song, R.string.voice_result_no_song_zh_tw),
                null,
            )
            return
        }
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        val spoken = formatVoiceSpokenSong(title, artist)
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_NOW_PLAYING,
            context.voiceMessage(
                R.string.voice_result_now_playing,
                R.string.voice_result_now_playing_zh_tw,
                spoken,
            ),
            Bundle().apply {
                putString(VoiceControl.EXTRA_TITLE, title)
                putString(VoiceControl.EXTRA_ARTIST, artist)
                putBoolean(VoiceControl.EXTRA_IS_PLAYING, controller.isPlaying)
            },
        )
    }

    private fun pause(context: Context, pending: PendingResult, controller: MediaController) {
        if (controller.mediaItemCount == 0) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NO_SONG,
                context.voiceMessage(R.string.voice_result_no_song, R.string.voice_result_no_song_zh_tw),
                null,
            )
            return
        }
        controller.pause()
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_PAUSED,
            context.voiceMessage(R.string.voice_result_paused, R.string.voice_result_paused_zh_tw),
            null,
        )
    }

    private suspend fun skipNext(
        context: Context,
        pending: PendingResult,
        controller: MediaController,
    ) {
        if (controller.mediaItemCount == 0) {
            awaitRestoredQueue(controller)
        }
        if (!controller.hasNextMediaItem()) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NO_SONG,
                context.voiceMessage(R.string.voice_result_no_next, R.string.voice_result_no_next_zh_tw),
                null,
            )
            return
        }
        val target = runCatching {
            controller.getMediaItemAt(controller.nextMediaItemIndex).mediaMetadata
        }.getOrNull()
        val targetTitle = target?.title?.toString().orEmpty()
        val targetArtist = target?.artist?.toString().orEmpty()
        controller.seekToNext()
        playAfterPossibleStop(controller)
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_NEXT,
            context.voiceMessage(
                R.string.voice_result_next,
                R.string.voice_result_next_zh_tw,
                formatVoiceSpokenSong(targetTitle, targetArtist),
            ),
            Bundle().apply {
                putString(VoiceControl.EXTRA_TITLE, targetTitle)
                putString(VoiceControl.EXTRA_ARTIST, targetArtist)
            },
        )
    }

    private suspend fun skipPrevious(
        context: Context,
        pending: PendingResult,
        controller: MediaController,
    ) {
        if (controller.mediaItemCount == 0) {
            awaitRestoredQueue(controller)
        }
        if (!controller.hasPreviousMediaItem()) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NO_SONG,
                context.voiceMessage(R.string.voice_result_no_previous, R.string.voice_result_no_previous_zh_tw),
                null,
            )
            return
        }
        val target = runCatching {
            controller.getMediaItemAt(controller.previousMediaItemIndex).mediaMetadata
        }.getOrNull()
        val targetTitle = target?.title?.toString().orEmpty()
        val targetArtist = target?.artist?.toString().orEmpty()
        controller.seekToPreviousMediaItem()
        playAfterPossibleStop(controller)
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_PREVIOUS,
            context.voiceMessage(
                R.string.voice_result_previous,
                R.string.voice_result_previous_zh_tw,
                formatVoiceSpokenSong(targetTitle, targetArtist),
            ),
            Bundle().apply {
                putString(VoiceControl.EXTRA_TITLE, targetTitle)
                putString(VoiceControl.EXTRA_ARTIST, targetArtist)
            },
        )
    }

    private suspend fun setLiked(
        context: Context,
        pending: PendingResult,
        controller: MediaController,
        liked: Boolean,
    ) {
        if (controller.mediaItemCount == 0) {
            awaitRestoredQueue(controller)
        }
        val mediaId = controller.currentMediaItem?.mediaId?.substringAfterLast("/").orEmpty()
        if (mediaId.isBlank()) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NO_SONG,
                context.voiceMessage(R.string.voice_result_no_song, R.string.voice_result_no_song_zh_tw),
                null,
            )
            return
        }
        // Ask the service to explicitly set the target liked state for this
        // mediaId and wait until the database transaction commits. This avoids
        // track-change races, fire-and-forget false positives, and podcast
        // episode state mismatches while keeping MusicService as the single writer.
        val result = runCatchingNonCancellation {
            controller.sendCustomCommand(
                MediaSessionConstants.CommandSetLiked,
                Bundle().apply {
                    putString(MediaSessionConstants.EXTRA_MEDIA_ID, mediaId)
                    putBoolean(MediaSessionConstants.EXTRA_LIKED, liked)
                },
            ).await()
        }.getOrNull()
        if (result?.resultCode != SessionResult.RESULT_SUCCESS) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_ERROR,
                context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                null,
            )
            return
        }
        val outcome = result.extras.getString(MediaSessionConstants.EXTRA_LIKED_OUTCOME).orEmpty()
        val title = result.extras.getString(MediaSessionConstants.EXTRA_SONG_TITLE).orEmpty()
        val artist = result.extras.getString(MediaSessionConstants.EXTRA_SONG_ARTIST).orEmpty()
        val spoken = formatVoiceSpokenSong(title, artist)
        val songExtras = Bundle().apply {
            putString(VoiceControl.EXTRA_TITLE, title)
            putString(VoiceControl.EXTRA_ARTIST, artist)
        }
        when (outcome) {
            MediaSessionConstants.LIKED_OUTCOME_NO_SONG -> finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_NO_SONG,
                context.voiceMessage(R.string.voice_result_no_song, R.string.voice_result_no_song_zh_tw),
                null,
            )
            MediaSessionConstants.LIKED_OUTCOME_ALREADY_LIKED -> finishWith(
                pending,
                Activity.RESULT_OK,
                VoiceControl.STATUS_ALREADY_LIKED,
                context.voiceMessage(
                    R.string.voice_result_already_liked,
                    R.string.voice_result_already_liked_zh_tw,
                    spoken,
                ),
                songExtras,
            )
            MediaSessionConstants.LIKED_OUTCOME_ALREADY_UNLIKED -> finishWith(
                pending,
                Activity.RESULT_OK,
                VoiceControl.STATUS_ALREADY_UNLIKED,
                context.voiceMessage(
                    R.string.voice_result_already_unliked,
                    R.string.voice_result_already_unliked_zh_tw,
                    spoken,
                ),
                songExtras,
            )
            MediaSessionConstants.LIKED_OUTCOME_LIKED -> finishWith(
                pending,
                Activity.RESULT_OK,
                VoiceControl.STATUS_LIKED,
                context.voiceMessage(R.string.voice_result_liked, R.string.voice_result_liked_zh_tw, spoken),
                songExtras,
            )
            MediaSessionConstants.LIKED_OUTCOME_UNLIKED -> finishWith(
                pending,
                Activity.RESULT_OK,
                VoiceControl.STATUS_UNLIKED,
                context.voiceMessage(R.string.voice_result_unliked, R.string.voice_result_unliked_zh_tw, spoken),
                songExtras,
            )
            else -> finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_ERROR,
                context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                null,
            )
        }
    }

    private fun toggleRepeat(context: Context, pending: PendingResult, controller: MediaController) {
        val next = when (controller.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        controller.repeatMode = next
        finishRepeat(context, pending, next)
    }

    private fun setRepeat(context: Context, pending: PendingResult, controller: MediaController, mode: Int) {
        controller.repeatMode = mode
        finishRepeat(context, pending, mode)
    }

    private fun queryRepeat(context: Context, pending: PendingResult, controller: MediaController) {
        finishRepeat(context, pending, controller.repeatMode)
    }

    private fun finishRepeat(context: Context, pending: PendingResult, mode: Int) {
        val (modeId, modeName) = when (mode) {
            Player.REPEAT_MODE_ALL -> VoiceControl.MODE_ALL to context.voiceMessage(
                R.string.voice_repeat_mode_all,
                R.string.voice_repeat_mode_all_zh_tw,
            )
            Player.REPEAT_MODE_ONE -> VoiceControl.MODE_ONE to context.voiceMessage(
                R.string.voice_repeat_mode_one,
                R.string.voice_repeat_mode_one_zh_tw,
            )
            else -> VoiceControl.MODE_OFF to context.voiceMessage(
                R.string.voice_repeat_mode_off,
                R.string.voice_repeat_mode_off_zh_tw,
            )
        }
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_REPEAT,
            context.voiceMessage(
                R.string.voice_result_repeat,
                R.string.voice_result_repeat_zh_tw,
                modeName,
            ),
            Bundle().apply { putString(VoiceControl.EXTRA_MODE, modeId) },
        )
    }

    /**
     * 語音助手說大聲一點、小聲一點或「音量調到 80」時走這裡。實際數值由
     * 服務端以自訂指令套用到 playerVolume（App 內音量，不是系統音量），
     * 回傳結果帶套用後的新音量，照實念給使用者聽。
     */
    private suspend fun changeVolume(
        context: Context,
        pending: PendingResult,
        controller: MediaController,
        mode: String,
        target: Float,
    ) {
        val result = runCatchingNonCancellation {
            controller.sendCustomCommand(
                MediaSessionConstants.CommandSetVolume,
                Bundle().apply {
                    putString(MediaSessionConstants.EXTRA_VOLUME_MODE, mode)
                    putFloat(MediaSessionConstants.EXTRA_VOLUME, target)
                },
            ).await()
        }.getOrNull()
        if (result?.resultCode != SessionResult.RESULT_SUCCESS) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_ERROR,
                context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                null,
            )
            return
        }
        val newVolume = result.extras.getFloat(MediaSessionConstants.EXTRA_VOLUME, -1f)
        if (newVolume < 0f) {
            finishWith(
                pending,
                Activity.RESULT_CANCELED,
                VoiceControl.STATUS_ERROR,
                context.voiceMessage(R.string.voice_result_error, R.string.voice_result_error_zh_tw),
                null,
            )
            return
        }
        val percent = (newVolume * 100).roundToInt()
        finishWith(
            pending,
            Activity.RESULT_OK,
            VoiceControl.STATUS_VOLUME,
            context.voiceMessage(
                R.string.voice_result_volume,
                R.string.voice_result_volume_zh_tw,
                percent,
            ),
            Bundle().apply { putFloat(VoiceControl.EXTRA_VOLUME, newVolume) },
        )
    }

    private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }

    private fun Context.isOnline(): Boolean {
        val manager = getSystemService(ConnectivityManager::class.java) ?: return false
        return manager.activeNetwork != null
    }

    private fun Context.voiceMessage(@StringRes english: Int, @StringRes chinese: Int, vararg args: Any): String =
        voiceLocalizedString(this, english, chinese, *args)

    private fun finishWith(
        pending: PendingResult,
        code: Int,
        status: String,
        message: String,
        extras: Bundle?,
    ) {
        // Results go to the goAsync() PendingResult: after goAsync() the
        // receiver's own setters are no longer usable (they throw), and the
        // values set there would never reach the caller.
        pending.setResultCode(code)
        pending.setResultData(message)
        pending.setResultExtras(
            (extras ?: Bundle()).apply {
                putString(VoiceControl.EXTRA_STATUS, status)
                putString(VoiceControl.EXTRA_MESSAGE, message)
            },
        )
    }

    private companion object {
        // Shared looper thread: see the scope comment above. The controller's
        // application looper must be this thread's looper.
        val voiceThread = HandlerThread("VoiceControl").apply { start() }
        val voiceHandler = Handler(voiceThread.looper)

        const val CONTROLLER_TIMEOUT_MS = 8_000L
        const val RECEIVER_TIMEOUT_MS = 9_000L
        // The session resolves setMediaItems asynchronously (network) before
        // the requested content reaches the player; wait for it to start.
        const val PLAYBACK_START_TIMEOUT_MS = 5_000L
        const val PLAYBACK_START_POLL_INTERVAL_MS = 200L
        // 上次的清單是服務在背後讀回來的，通常幾百毫秒內會出現；
        // 最多等 1 秒，播報入口整體 9 秒的上限還夠用。
        const val RESTORE_POLL_TIMES = 10
        const val RESTORE_POLL_INTERVAL_MS = 100L
    }
}
