package com.metrolist.music.playback

import androidx.media3.common.MediaItem
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import com.metrolist.innertube.pages.SearchSummary
import com.metrolist.music.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSearchPolicyTest {
    @Test
    fun `summary ranking keeps top result song and skips non-song items and episodes`() {
        val summaries =
            listOf(
                SearchSummary(
                    title = "Top result",
                    items =
                        listOf(
                            song(id = "exact-top", title = "如果有一天", artist = "梁靜茹"),
                            ArtistItem(
                                id = "artist",
                                title = "梁靜茹",
                                thumbnail = null,
                                shuffleEndpoint = null,
                                radioEndpoint = null,
                            ),
                        ),
                ),
                SearchSummary(
                    title = "Songs",
                    items =
                        listOf(
                            song(id = "other-1", title = "勇氣", artist = "梁靜茹"),
                            song(id = "other-2", title = "暖暖", artist = "梁靜茹"),
                            song(id = "episode", title = "如果有一天 Podcast", artist = "Host", isEpisode = true),
                            song(id = "other-1", title = "勇氣", artist = "梁靜茹"),
                        ),
                ),
            )

        val firstRun = rankVoiceSearchSongs(summaries, query = "梁靜茹 如果有一天").map(SongItem::id)
        val secondRun = rankVoiceSearchSongs(summaries, query = "梁靜茹 如果有一天").map(SongItem::id)

        assertEquals(listOf("exact-top", "other-1", "other-2"), firstRun)
        assertEquals(firstRun, secondRun)
    }

    @Test
    fun `query ranking prefers exact title and artist match regardless of word order`() {
        val candidates =
            listOf(
                song(id = "nuan", title = "暖暖", artist = "梁靜茹"),
                song(id = "yongqi-other", title = "勇氣", artist = "棉子"),
                song(id = "yongqi-live", title = "勇氣 (Live)", artist = "梁靜茹"),
                song(id = "yongqi-fish", title = "勇氣", artist = "梁靜茹"),
            )

        assertEquals(
            listOf("yongqi-fish", "yongqi-live", "yongqi-other", "nuan"),
            rankVoiceQuerySongs(candidates, "梁靜茹 勇氣").map(SongItem::id),
        )
        assertEquals(
            listOf("yongqi-fish", "yongqi-live", "yongqi-other", "nuan"),
            rankVoiceQuerySongs(candidates, "勇氣 梁靜茹").map(SongItem::id),
        )
        assertEquals(
            listOf("yongqi-fish", "yongqi-live", "yongqi-other", "nuan"),
            rankVoiceQuerySongs(candidates, "梁靜茹的勇氣").map(SongItem::id),
        )
    }

    @Test
    fun `query ranking handles Chinese possessive connector without breaking titles containing 的`() {
        val candidates =
            listOf(
                song(id = "qingtian", title = "晴天", artist = "周杰倫"),
                song(id = "xingfu", title = "說好的幸福呢", artist = "周杰倫"),
            )

        assertEquals(
            listOf("xingfu", "qingtian"),
            rankVoiceQuerySongs(candidates, "周杰倫的說好的幸福呢").map(SongItem::id),
        )
        assertEquals(
            listOf("xingfu", "qingtian"),
            rankVoiceQuerySongs(candidates, "說好的幸福呢").map(SongItem::id),
        )
    }

    @Test
    fun `query ranking still promotes matching title when YouTube returns English artist name`() {
        val candidates =
            listOf(
                song(id = "nuan", title = "暖暖", artist = "梁靜茹"),
                song(id = "ruguo-fish", title = "如果有一天", artist = "Fish Leong"),
                song(id = "ruguo-andy", title = "如果有一天", artist = "劉德華"),
            )

        assertEquals(
            listOf("ruguo-fish", "ruguo-andy", "nuan"),
            rankVoiceQuerySongs(candidates, "梁靜茹 如果有一天").map(SongItem::id),
        )
    }

    @Test
    fun `artist-only query prefers artist songs over medley titles containing artist name`() {
        val candidates =
            listOf(
                song(id = "medley", title = "梁靜茹經典串燒", artist = "DJ Mix"),
                song(id = "yongqi", title = "勇氣", artist = "梁靜茹"),
                song(id = "nuan", title = "暖暖", artist = "梁靜茹"),
            )

        assertEquals(
            listOf("yongqi", "nuan", "medley"),
            rankVoiceQuerySongs(candidates, "梁靜茹").map(SongItem::id),
        )
    }

    @Test
    fun `title-only query preserves original YouTube order among exact matches`() {
        val candidates =
            listOf(
                song(id = "longer", title = "如果有一天我變得很有錢", artist = "毛不易"),
                song(id = "live", title = "如果有一天 (Live)", artist = "梁靜茹"),
                song(id = "fish", title = "如果有一天", artist = "梁靜茹"),
                song(id = "andy", title = "如果有一天", artist = "劉德華"),
            )

        assertEquals(
            listOf("fish", "andy", "live", "longer"),
            rankVoiceQuerySongs(candidates, "如果有一天").map(SongItem::id),
        )
    }

    @Test
    fun `multi-word English query matches title and artist in either order`() {
        val candidates =
            listOf(
                song(id = "rock", title = "We Will Rock You", artist = "Queen"),
                song(id = "remaster", title = "Bohemian Rhapsody (Remastered 2011)", artist = "Queen"),
                song(id = "exact", title = "Bohemian Rhapsody", artist = "Queen"),
            )

        assertEquals(
            listOf("exact", "remaster", "rock"),
            rankVoiceQuerySongs(candidates, "Queen Bohemian Rhapsody").map(SongItem::id),
        )
        assertEquals(
            listOf("exact", "remaster", "rock"),
            rankVoiceQuerySongs(candidates, "Bohemian Rhapsody Queen").map(SongItem::id),
        )
    }

    @Test
    fun `audio track beats video song within the same relevance tier`() {
        val candidates =
            listOf(
                song(id = "mv", title = "如果有一天", artist = "梁靜茹", musicVideoType = MUSIC_VIDEO_TYPE_OMV),
                song(id = "audio", title = "如果有一天", artist = "梁靜茹"),
            )

        assertEquals(
            listOf("audio", "mv"),
            rankVoiceQuerySongs(candidates, "梁靜茹 如果有一天").map(SongItem::id),
        )
    }

    @Test
    fun `single-character title does not hijack a longer title query`() {
        val candidates =
            listOf(
                song(id = "short", title = "愛", artist = "梁靜茹"),
                song(id = "full", title = "愛久見人心", artist = "梁靜茹"),
            )

        assertEquals(
            listOf("full", "short"),
            rankVoiceQuerySongs(candidates, "梁靜茹 愛久見人心").map(SongItem::id),
        )
    }

    @Test
    fun `voicePlayMediaId encodes and parses radio and queue modes`() {
        val radioId = voicePlayMediaId("abc123", buildRadio = true)
        val queueId = voicePlayMediaId("xyz789", buildRadio = false)

        assertEquals(VoicePlayRequest(songId = "abc123", buildRadio = true), parseVoicePlayMediaId(radioId))
        assertEquals(VoicePlayRequest(songId = "xyz789", buildRadio = false), parseVoicePlayMediaId(queueId))
        assertNull(parseVoicePlayMediaId("voice_play/unknown/abc123"))
        assertNull(parseVoicePlayMediaId("voice_play/radio/"))
        assertNull(parseVoicePlayMediaId("song/abc123"))
    }

    @Test
    fun `cold database cannot drop direct online result`() {
        val online = listOf(metadata("online-top"))

        val ordered =
            orderSearchMetadata(
                online = online,
                local = emptyList(),
                prioritizeOnline = true,
            )

        assertEquals(listOf("online-top"), ordered.map(MediaMetadata::id))
    }

    @Test
    fun `voice prioritizes online relevance while taps preserve local order`() {
        val online = listOf(metadata("online"), metadata("duplicate"))
        val local = listOf(metadata("local"), metadata("duplicate"))

        assertEquals(
            listOf("online", "duplicate", "local"),
            orderSearchMetadata(online, local, prioritizeOnline = true).map(MediaMetadata::id),
        )
        assertEquals(
            listOf("local", "duplicate", "online"),
            orderSearchMetadata(online, local, prioritizeOnline = false).map(MediaMetadata::id),
        )
    }

    @Test
    fun `empty search results remain empty`() {
        assertTrue(
            orderSearchMetadata(
                online = emptyList(),
                local = emptyList(),
                prioritizeOnline = true,
            ).isEmpty(),
        )
    }

    @Test
    fun `radio plan starts with selected result and keeps continuation items`() {
        val seed = mediaItem("seed")
        val plan =
            buildVoiceRadioMediaPlan(
                seed = seed,
                radioItems = listOf(mediaItem("related-1"), seed, mediaItem("related-2")),
            )

        assertEquals(0, plan.startIndex)
        assertEquals(
            listOf("seed", "related-1", "related-2"),
            plan.items.map(MediaItem::mediaId),
        )
    }

    private fun song(
        id: String,
        title: String = id,
        artist: String = "artist",
        isEpisode: Boolean = false,
        musicVideoType: String? = null,
    ) = SongItem(
        id = id,
        title = title,
        artists = listOf(Artist(name = artist, id = artist)),
        thumbnail = "https://example.com/$id.jpg",
        isEpisode = isEpisode,
        musicVideoType = musicVideoType,
    )

    private fun metadata(id: String) =
        MediaMetadata(
            id = id,
            title = id,
            artists = listOf(MediaMetadata.Artist(id = "artist", name = "artist")),
            duration = 180,
            thumbnailUrl = null,
        )

    private fun mediaItem(id: String) = MediaItem.Builder().setMediaId(id).build()
}
