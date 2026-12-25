/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.constants

import android.os.Bundle
import androidx.media3.session.SessionCommand

object MediaSessionConstants {
    const val ACTION_TOGGLE_LIBRARY = "TOGGLE_LIBRARY"
    const val ACTION_TOGGLE_START_RADIO = "TOGGLE_START_RADIO"
    const val ACTION_TOGGLE_LIKE = "TOGGLE_LIKE"
    const val ACTION_SET_LIKED = "SET_LIKED"
    const val ACTION_TOGGLE_SHUFFLE = "TOGGLE_SHUFFLE"
    const val ACTION_TOGGLE_REPEAT_MODE = "TOGGLE_REPEAT_MODE"
    const val ACTION_ADD_TO_TARGET_PLAYLIST = "ADD_TO_TARGET_PLAYLIST"
    const val ACTION_SET_VOLUME = "SET_VOLUME"
    const val ACTION_PLAY_NEXT = "PLAY_NEXT"
    const val ACTION_ADD_TO_QUEUE = "ADD_TO_QUEUE"

    val CommandToggleLibrary = SessionCommand(ACTION_TOGGLE_LIBRARY, Bundle.EMPTY)
    val CommandToggleLike = SessionCommand(ACTION_TOGGLE_LIKE, Bundle.EMPTY)
    val CommandSetLiked = SessionCommand(ACTION_SET_LIKED, Bundle.EMPTY)
    val CommandToggleStartRadio = SessionCommand(ACTION_TOGGLE_START_RADIO, Bundle.EMPTY)
    val CommandToggleShuffle = SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY)
    val CommandToggleRepeatMode = SessionCommand(ACTION_TOGGLE_REPEAT_MODE, Bundle.EMPTY)
    val CommandAddToTargetPlaylist = SessionCommand(ACTION_ADD_TO_TARGET_PLAYLIST, Bundle.EMPTY)
    val CommandSetVolume = SessionCommand(ACTION_SET_VOLUME, Bundle.EMPTY)
    val CommandPlayNext = SessionCommand(ACTION_PLAY_NEXT, Bundle.EMPTY)
    val CommandAddToQueue = SessionCommand(ACTION_ADD_TO_QUEUE, Bundle.EMPTY)

    // Wire format of PLAY_NEXT / ADD_TO_QUEUE: the caller passes the car mediaId
    // ("song/<id>", "playlist/<id>/<id>", "youtube_playlist/<browseId>/<videoId>", …) in
    // EXTRA_MEDIA_ID; the session resolves it to a playable item and dispatches to
    // MusicService.playNext / addToQueue.
    const val EXTRA_MEDIA_ID = "media_id"

    // Wire format of the SET_VOLUME custom command: the caller passes a mode
    // (absolute set / relative step / state query) and, for absolute sets, the
    // target as a 0..1 fraction; the result extras always carry the applied
    // volume so callers can report the new level.
    const val EXTRA_VOLUME_MODE = "volume_mode"
    const val EXTRA_VOLUME = "volume"
    const val VOLUME_MODE_SET = "set"
    const val VOLUME_MODE_UP = "up"
    const val VOLUME_MODE_DOWN = "down"
    const val VOLUME_MODE_GET = "get"

    // Voice "louder"/"quieter" step: 10 percent of the app volume range.
    const val VOLUME_STEP = 0.1f

    // Wire format of SET_LIKED: caller passes EXTRA_MEDIA_ID (song ID) and EXTRA_LIKED
    // (target boolean state). The result extras report EXTRA_LIKED_OUTCOME along with
    // EXTRA_SONG_TITLE / EXTRA_SONG_ARTIST once the database write has committed.
    const val EXTRA_LIKED = "liked"
    const val EXTRA_LIKED_OUTCOME = "liked_outcome"
    const val EXTRA_SONG_TITLE = "song_title"
    const val EXTRA_SONG_ARTIST = "song_artist"
    const val LIKED_OUTCOME_LIKED = "liked"
    const val LIKED_OUTCOME_UNLIKED = "unliked"
    const val LIKED_OUTCOME_ALREADY_LIKED = "already_liked"
    const val LIKED_OUTCOME_ALREADY_UNLIKED = "already_unliked"
    const val LIKED_OUTCOME_NO_SONG = "no_song"

    const val TARGET_PLAYLIST_AUTO = "auto"
}
