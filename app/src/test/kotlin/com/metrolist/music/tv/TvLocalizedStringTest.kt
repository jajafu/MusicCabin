/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.tv

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.preferencesOf
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata as ExoMediaMetadata
import androidx.test.core.app.ApplicationProvider
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import com.metrolist.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import com.metrolist.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_UGC
import com.metrolist.music.R
import com.metrolist.music.constants.HideVideoSongsKey
import com.metrolist.music.constants.VideoSongsOnlyKey
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.playback.VideoRenderTokenRegistry
import com.metrolist.music.playback.queues.Queue
import com.metrolist.music.playback.queues.filterVideoSongsOnly
import com.metrolist.music.utils.shouldHideVideoSongsInApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guards TV string lookup: the formatting overload must only be used when format
 * arguments are present. Reading a template with the no-argument overload is safe.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TvLocalizedStringTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `tv update strings format their arguments`() {
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_update_downloading,
                R.string.tv_update_downloading_zh_tw,
                42,
            ).contains("42"),
        )
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_update_failed,
                R.string.tv_update_failed_zh_tw,
                "boom",
            ).contains("boom"),
        )
    }

    @Test
    fun `format strings can be read as templates without arguments`() {
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_update_downloading,
                R.string.tv_update_downloading_zh_tw,
            ).contains("%1\$d"),
        )
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_update_failed,
                R.string.tv_update_failed_zh_tw,
            ).contains("%1\$s"),
        )
    }

    @Test
    fun `check failure string accepts the exception message`() {
        val template = context.getString(R.string.failed_to_check_updates)
        assertTrue(template.contains("%s"))
        assertTrue(String.format(template, "boom").contains("boom"))
    }

    @Test
    fun `update page strings without format specifiers read as plain text`() {
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_update_no_apk,
                R.string.tv_update_no_apk_zh_tw,
            ).isNotBlank(),
        )
    }

    @Test
    fun `tv liked feedback strings format song title`() {
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_liked_song_added,
                R.string.tv_liked_song_added_zh_tw,
                "Next Dawn",
            ).contains("Next Dawn"),
        )
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_liked_song_removed,
                R.string.tv_liked_song_removed_zh_tw,
                "Next Dawn",
            ).contains("Next Dawn"),
        )
    }

    @Test
    fun `queue media item converts to tv song item from metadata tag or fallback`() {
        val taggedItem =
            MediaMetadata(
                id = "vid123",
                title = "Next Dawn",
                artists = listOf(MediaMetadata.Artist(id = "art1", name = "Claire Kuo")),
                duration = 240,
                thumbnailUrl = "https://example.com/art.jpg",
            ).toMediaItem()

        val fromTag = taggedItem.toTvSongItem()
        assertEquals("vid123", fromTag?.id)
        assertEquals("Next Dawn", fromTag?.title)
        assertEquals(listOf("Claire Kuo"), fromTag?.artists?.map { it.name })

        val untaggedItem =
            MediaItem.Builder()
                .setMediaId("vid456")
                .setMediaMetadata(
                    ExoMediaMetadata.Builder()
                        .setTitle("Green Light")
                        .setArtist("Sun Yanzi")
                        .setArtworkUri(Uri.parse("https://example.com/green.jpg"))
                        .build(),
                )
                .build()

        val fromFallback = untaggedItem.toTvSongItem()
        assertEquals("vid456", fromFallback?.id)
        assertEquals("Green Light", fromFallback?.title)
        assertEquals(listOf("Sun Yanzi"), fromFallback?.artists?.map { it.name })
        assertEquals("https://example.com/green.jpg", fromFallback?.thumbnail)

        val blankIdItem = MediaItem.Builder().setMediaId("").build()
        assertNull(blankIdItem.toTvSongItem())
    }

    @Test
    fun `tv mv mode and video-only strings resolve and format arguments`() {
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_frame_switch_to_mv,
                R.string.tv_frame_switch_to_mv_zh_tw,
            ).isNotBlank(),
        )
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_frame_switch_to_slideshow,
                R.string.tv_frame_switch_to_slideshow_zh_tw,
            ).isNotBlank(),
        )
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_frame_mv_resolution_label,
                R.string.tv_frame_mv_resolution_label_zh_tw,
                "720p",
            ).contains("720p"),
        )
        assertTrue(
            tvLocalizedString(
                context,
                R.string.tv_video_songs_only,
                R.string.tv_video_songs_only_zh_tw,
            ).isNotBlank(),
        )
        assertTrue(
            tvLocalizedString(
                context,
                R.string.photo_frame_show_lyrics_action,
                R.string.photo_frame_show_lyrics_action_zh_tw,
            ).isNotBlank(),
        )
        assertTrue(
            tvLocalizedString(
                context,
                R.string.photo_frame_hide_lyrics_action,
                R.string.photo_frame_hide_lyrics_action_zh_tw,
            ).isNotBlank(),
        )
    }

    @Test
    fun `filterTvSongItems enforces official MV mode and overrides hideVideos`() {
        val audioSong = SongItem(
            id = "atv1",
            title = "Audio Song",
            artists = listOf(Artist("Artist A", "a1")),
            musicVideoType = MUSIC_VIDEO_TYPE_ATV,
            thumbnail = "https://example.com/1.jpg",
        )
        val untypedSong = SongItem(
            id = "null1",
            title = "Untyped Song",
            artists = listOf(Artist("Artist A", "a1")),
            musicVideoType = null,
            thumbnail = "https://example.com/2.jpg",
        )
        val omvSong = SongItem(
            id = "omv1",
            title = "Official MV",
            artists = listOf(Artist("Artist B", "b1")),
            musicVideoType = MUSIC_VIDEO_TYPE_OMV,
            thumbnail = "https://example.com/3.jpg",
        )
        val explicitOmvSong = SongItem(
            id = "omv2",
            title = "Explicit Official MV",
            artists = listOf(Artist("Artist B", "b1")),
            musicVideoType = MUSIC_VIDEO_TYPE_OMV,
            thumbnail = "https://example.com/3b.jpg",
            explicit = true,
        )
        val ugcSong = SongItem(
            id = "ugc1",
            title = "User Uploaded Video",
            artists = listOf(Artist("Artist C", "c1")),
            musicVideoType = MUSIC_VIDEO_TYPE_UGC,
            thumbnail = "https://example.com/4.jpg",
        )
        val all = listOf(audioSong, untypedSong, omvSong, explicitOmvSong, ugcSong)

        val videoOnly = filterTvSongItems(
            items = all,
            hideExplicit = false,
            hideVideos = true,
            hideShorts = false,
            videoSongsOnly = true,
        )
        assertEquals(listOf("omv1", "omv2"), videoOnly.map { it.id })

        val videoOnlyNoExplicit = filterTvSongItems(
            items = all,
            hideExplicit = true,
            hideVideos = true,
            hideShorts = false,
            videoSongsOnly = true,
        )
        assertEquals(listOf("omv1"), videoOnlyNoExplicit.map { it.id })

        val normalHideVideos = filterTvSongItems(
            items = all,
            hideExplicit = false,
            hideVideos = true,
            hideShorts = false,
            videoSongsOnly = false,
        )
        assertEquals(listOf("atv1", "null1"), normalHideVideos.map { it.id })
    }

    @Test
    fun `video songs only lifts hide video songs preference`() {
        val hiddenOnly = preferencesOf(HideVideoSongsKey to true)
        assertTrue(hiddenOnly.shouldHideVideoSongsInApp())

        val liftedByVideoOnly = preferencesOf(
            HideVideoSongsKey to true,
            VideoSongsOnlyKey to true,
        )
        assertFalse(liftedByVideoOnly.shouldHideVideoSongsInApp())
    }

    @Test
    fun `queue status filterVideoSongsOnly keeps selected song and official MVs only`() {
        val audio1 = MediaMetadata(
            id = "aud1",
            title = "Audio 1",
            artists = listOf(MediaMetadata.Artist("a1", "Artist")),
            duration = 180,
            musicVideoType = MUSIC_VIDEO_TYPE_ATV,
        ).toMediaItem()
        val omv1 = MediaMetadata(
            id = "omv1",
            title = "Official MV 1",
            artists = listOf(MediaMetadata.Artist("a2", "Artist")),
            duration = 200,
            musicVideoType = MUSIC_VIDEO_TYPE_OMV,
        ).toMediaItem()
        val audio2 = MediaMetadata(
            id = "aud2",
            title = "Audio 2",
            artists = listOf(MediaMetadata.Artist("a3", "Artist")),
            duration = 190,
            musicVideoType = null,
        ).toMediaItem()
        val ugc1 = MediaMetadata(
            id = "ugc1",
            title = "User Video 1",
            artists = listOf(MediaMetadata.Artist("a4", "Artist")),
            duration = 210,
            musicVideoType = MUSIC_VIDEO_TYPE_UGC,
        ).toMediaItem()
        val omv2 = MediaMetadata(
            id = "omv2",
            title = "Official MV 2",
            artists = listOf(MediaMetadata.Artist("a5", "Artist")),
            duration = 220,
            musicVideoType = MUSIC_VIDEO_TYPE_OMV,
        ).toMediaItem()

        val selectedOmvStatus = Queue.Status(
            title = "Radio",
            items = listOf(audio1, omv1, audio2, ugc1, omv2),
            mediaItemIndex = 4,
        )
        val filteredOmv = selectedOmvStatus.filterVideoSongsOnly(true)
        assertEquals(listOf("omv1", "omv2"), filteredOmv.items.map { it.mediaId })
        assertEquals(1, filteredOmv.mediaItemIndex)

        // When user explicitly taps a non-OMV song, keep that exact song at the active index
        // while filtering all other queue items to official MVs only.
        val selectedAudioStatus = Queue.Status(
            title = "Album",
            items = listOf(audio1, omv1, audio2, ugc1, omv2),
            mediaItemIndex = 2,
        )
        val filteredAudioSelected = selectedAudioStatus.filterVideoSongsOnly(true)
        assertEquals(listOf("omv1", "aud2", "omv2"), filteredAudioSelected.items.map { it.mediaId })
        assertEquals(1, filteredAudioSelected.mediaItemIndex)

        // List helper (used by radio/nextPage) strictly keeps only official MVs.
        val listFiltered = listOf(audio1, omv1, audio2, ugc1, omv2).filterVideoSongsOnly(true)
        assertEquals(listOf("omv1", "omv2"), listFiltered.map { it.mediaId })

        // Audio-only queue keeps only the single clicked song instead of silently keeping all audio tracks.
        val audioOnlyStatus = Queue.Status(
            title = "Audio",
            items = listOf(audio1, audio2, ugc1),
            mediaItemIndex = 1,
        )
        val onlySelectedKept = audioOnlyStatus.filterVideoSongsOnly(true)
        assertEquals(listOf("aud2"), onlySelectedKept.items.map { it.mediaId })
        assertEquals(0, onlySelectedKept.mediaItemIndex)
    }

    @Test
    fun `frame mv mode token registry keeps active across overlapping screen transitions`() {
        val registry = VideoRenderTokenRegistry()
        assertFalse(registry.isActive())
        assertTrue(registry.acquire("phone_photo_frame"))
        assertTrue(registry.acquire("phone_photo_frame_v2"))
        assertTrue(registry.release("phone_photo_frame"))
        assertTrue(registry.isActive())
        assertFalse(registry.release("phone_photo_frame_v2"))
        assertFalse(registry.isActive())
    }
}
