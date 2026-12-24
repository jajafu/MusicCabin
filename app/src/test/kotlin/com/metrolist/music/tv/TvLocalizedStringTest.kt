/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.tv

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata as ExoMediaMetadata
import androidx.test.core.app.ApplicationProvider
import com.metrolist.music.R
import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.playback.VideoRenderTokenRegistry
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
    fun `tv mv mode strings resolve and format arguments`() {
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
