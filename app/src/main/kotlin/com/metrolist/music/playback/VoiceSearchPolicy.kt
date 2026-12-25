package com.metrolist.music.playback

import android.content.Context
import androidx.media3.common.MediaItem
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.filterExplicit
import com.metrolist.innertube.models.filterVideoSongs
import com.metrolist.innertube.pages.SearchSummary
import com.metrolist.music.constants.HideExplicitKey
import com.metrolist.music.constants.HideVideoSongsKey
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get

internal suspend fun searchOnlineVoiceSongs(
    context: Context,
    query: String,
): List<SongItem> {
    val hideExplicit = context.dataStore.get(HideExplicitKey, false)
    val hideVideoSongs = context.dataStore.get(HideVideoSongsKey, false)

    val songSearchResult = YouTube.search(query, YouTube.SearchFilter.FILTER_SONG)
    val filteredSongs =
        songSearchResult
            .getOrNull()
            ?.items
            ?.filterIsInstance<SongItem>()
            ?.filterNot(SongItem::isEpisode)
            ?.distinctBy(SongItem::id)
            ?.filterExplicit(hideExplicit)
            ?.filterVideoSongs(hideVideoSongs)
            .orEmpty()
    if (filteredSongs.isNotEmpty()) {
        return rankVoiceQuerySongs(filteredSongs, query)
    }

    val summaryResult = YouTube.searchSummary(query)
    val summarySongs =
        summaryResult
            .getOrNull()
            ?.summaries
            ?.let { summaries ->
                rankVoiceSearchSongs(
                    summaries = summaries,
                    query = query,
                )
                    .filterExplicit(hideExplicit)
                    .filterVideoSongs(hideVideoSongs)
            }
            .orEmpty()
    if (summarySongs.isNotEmpty()) {
        return summarySongs
    }

    if (songSearchResult.isFailure && summaryResult.isFailure) {
        throw songSearchResult.exceptionOrNull()
            ?: summaryResult.exceptionOrNull()
            ?: IllegalStateException("Online voice search failed")
    }
    return emptyList()
}

internal fun rankVoiceSearchSongs(
    summaries: List<SearchSummary>,
    query: String = "",
): List<SongItem> {
    val songs =
        summaries
            .asSequence()
            .flatMap { it.items.asSequence() }
            .filterIsInstance<SongItem>()
            .filterNot(SongItem::isEpisode)
            .distinctBy(SongItem::id)
            .toList()
    return rankVoiceQuerySongs(songs, query)
}

internal fun rankVoiceQuerySongs(
    songs: List<SongItem>,
    query: String,
): List<SongItem> {
    if (songs.size <= 1) return songs
    val normQuery = normalizeVoiceText(query)
    if (normQuery.isEmpty()) {
        return songs.sortedBy { it.isVideoSong }
    }
    val queryTokens = normQuery.split(' ').filter { it.isNotEmpty() }
    return songs.sortedWith(
        compareByDescending<SongItem> { song ->
            voiceSongRelevanceTier(
                title = song.title,
                artistNames = song.artists.map { it.name },
                normQuery = normQuery,
                queryTokens = queryTokens,
            )
        }.thenBy { it.isVideoSong },
    )
}

private val VOICE_BRACKET_SUFFIX = Regex("""[\(\（\[【][^\)\）\]】]*[\)\）\]】]""")
private val VOICE_NON_WORD = Regex("""[^\p{L}\p{N}]+""")
private val VOICE_WHITESPACE = Regex("""\s+""")

private fun normalizeVoiceText(text: String): String =
    VOICE_NON_WORD
        .replace(text.lowercase(), " ")
        .let { VOICE_WHITESPACE.replace(it, " ") }
        .trim()

private fun stripVoiceBrackets(text: String): String =
    VOICE_BRACKET_SUFFIX.replace(text, " ").trim()

private fun isAsciiWordChar(ch: Char): Boolean =
    (ch in 'a'..'z') || (ch in '0'..'9')

private fun findWholeTermRange(haystack: String, needle: String): IntRange? {
    if (needle.isEmpty() || needle.length > haystack.length) return null
    val checkStartBoundary = isAsciiWordChar(needle.first())
    val checkEndBoundary = isAsciiWordChar(needle.last())
    var fromIndex = 0
    while (fromIndex <= haystack.length - needle.length) {
        val index = haystack.indexOf(needle, fromIndex)
        if (index < 0) return null
        val endIndex = index + needle.length
        val startOk = !checkStartBoundary || index == 0 || !isAsciiWordChar(haystack[index - 1])
        val endOk = !checkEndBoundary || endIndex == haystack.length || !isAsciiWordChar(haystack[endIndex])
        if (startOk && endOk) {
            return index until endIndex
        }
        fromIndex = index + 1
    }
    return null
}

private fun containsWholeTerm(haystack: String, needle: String): Boolean =
    findWholeTermRange(haystack, needle) != null

/**
 * Removes matched artist names (plus an adjacent Chinese possessive "的" when
 * attached, as in "梁靜茹的如果有一天") so the leftover text can be compared
 * directly against the song title.
 */
private fun removeMatchedArtists(
    normQuery: String,
    queryTokens: List<String>,
    normArtists: List<String>,
): Pair<Boolean, String> {
    var remaining = normQuery
    var matchedAny = false
    for (artist in normArtists.sortedByDescending { it.length }) {
        val range =
            if (artist.length >= 2) {
                findWholeTermRange(remaining, artist)
            } else if (artist == remaining || artist in queryTokens) {
                findWholeTermRange(remaining, artist)
            } else {
                null
            }
        if (range != null) {
            matchedAny = true
            val before = remaining.substring(0, range.first).trimEnd()
            var after = remaining.substring(range.last + 1).trimStart()
            // Strip a Chinese possessive particle immediately following the artist ("梁靜茹的如果有一天").
            if (after.startsWith("的") && after.length > 1) {
                after = after.removePrefix("的").trimStart()
            }
            remaining = listOf(before, after).filter { it.isNotEmpty() }.joinToString(" ")
        }
    }
    return matchedAny to remaining
}

private fun isTokenSpanMatch(normQuery: String, phrase: String): Boolean {
    if (phrase.isEmpty() || phrase.length > normQuery.length) return false
    var fromIndex = 0
    while (fromIndex <= normQuery.length - phrase.length) {
        val index = normQuery.indexOf(phrase, fromIndex)
        if (index < 0) return false
        val endIndex = index + phrase.length
        val startOk = index == 0 || normQuery[index - 1] == ' '
        val endOk = endIndex == normQuery.length || normQuery[endIndex] == ' '
        if (startOk && endOk) return true
        fromIndex = index + 1
    }
    return false
}

private fun isWholeSegmentTitleMatch(
    normTitle: String,
    normQuery: String,
    queryTokens: List<String>,
): Boolean {
    if (normTitle.isEmpty()) return false
    if (normTitle in queryTokens) return true
    if (normTitle.length < 2) return false
    if (normQuery.endsWith("的$normTitle")) return true
    // Multi-word title inside a longer query (e.g. "bohemian rhapsody" in "queen bohemian rhapsody").
    return queryTokens.size > 1 && isTokenSpanMatch(normQuery, normTitle)
}

private fun isStrongTitleMatch(
    normBaseTitle: String,
    target: String,
): Boolean {
    if (normBaseTitle.isEmpty() || target.isEmpty()) return false
    if (target.length >= 2 && containsWholeTerm(normBaseTitle, target)) return true
    if (normBaseTitle.length >= 2 && containsWholeTerm(target, normBaseTitle)) return true
    return false
}

private fun hasPartialTokenTitleMatch(
    normTitle: String,
    target: String,
): Boolean {
    if (normTitle.isEmpty() || target.isEmpty()) return false
    val targetTokens = target.split(' ').filter { it.length >= 2 }
    if (targetTokens.isEmpty()) return false
    return targetTokens.any { token -> containsWholeTerm(normTitle, token) }
}

internal fun voiceSongRelevanceTier(
    title: String,
    artistNames: List<String>,
    normQuery: String,
    queryTokens: List<String>,
): Int {
    val normTitle = normalizeVoiceText(title)
    val normBaseTitle = normalizeVoiceText(stripVoiceBrackets(title)).ifEmpty { normTitle }
    val normArtists = artistNames.map(::normalizeVoiceText).filter { it.isNotEmpty() }.distinct()
    val (artistMatched, remainingQuery) = removeMatchedArtists(normQuery, queryTokens, normArtists)

    return when {
        artistMatched && remainingQuery.isNotEmpty() && normTitle == remainingQuery -> 6
        artistMatched && remainingQuery.isNotEmpty() && normBaseTitle == remainingQuery -> 5
        artistMatched && remainingQuery.isNotEmpty() && isStrongTitleMatch(normBaseTitle, remainingQuery) -> 4
        !artistMatched && normTitle == normQuery -> 4
        artistMatched && remainingQuery.isEmpty() -> 4
        !artistMatched && normBaseTitle == normQuery -> 3
        !artistMatched && isWholeSegmentTitleMatch(normTitle, normQuery, queryTokens) -> 3
        !artistMatched && isWholeSegmentTitleMatch(normBaseTitle, normQuery, queryTokens) -> 2
        !artistMatched && isStrongTitleMatch(normBaseTitle, normQuery) -> 2
        artistMatched && remainingQuery.isNotEmpty() && hasPartialTokenTitleMatch(normTitle, remainingQuery) -> 2
        artistMatched -> 1
        hasPartialTokenTitleMatch(normTitle, normQuery) -> 1
        else -> 0
    }
}

internal data class VoicePlayRequest(
    val songId: String,
    val buildRadio: Boolean,
)

private const val VOICE_PLAY_MODE_RADIO = "radio"
private const val VOICE_PLAY_MODE_QUEUE = "queue"

/**
 * Encodes a pre-resolved voice search selection into a session mediaId so
 * [MediaLibrarySessionCallback.onSetMediaItems] plays the exact chosen song
 * (and seeds radio when online) without running a second YouTube search.
 */
internal fun voicePlayMediaId(songId: String, buildRadio: Boolean): String =
    "${MusicService.VOICE_PLAY}/${if (buildRadio) VOICE_PLAY_MODE_RADIO else VOICE_PLAY_MODE_QUEUE}/$songId"

internal fun parseVoicePlayMediaId(mediaId: String): VoicePlayRequest? {
    val parts = mediaId.split("/")
    if (parts.size != 3 || parts[0] != MusicService.VOICE_PLAY) return null
    val songId = parts[2]
    if (songId.isBlank()) return null
    val buildRadio = when (parts[1]) {
        VOICE_PLAY_MODE_RADIO -> true
        VOICE_PLAY_MODE_QUEUE -> false
        else -> return null
    }
    return VoicePlayRequest(songId = songId, buildRadio = buildRadio)
}

internal fun orderSearchMetadata(
    online: List<MediaMetadata>,
    local: List<MediaMetadata>,
    prioritizeOnline: Boolean,
): List<MediaMetadata> =
    (if (prioritizeOnline) online + local else local + online)
        .distinctBy(MediaMetadata::id)

/**
 * 純字串處理：把「周杰倫的歌」「周杰倫歌」這類結尾清掉，只留歌手名。
 * 放這裡（而不是 Receiver 裡）是為了能寫單元測試。
 */
internal fun cleanVoiceArtistQuery(query: String): String {
    val name = query.trim()
    for (suffix in listOf("的歌曲", "的音樂", "的音乐", "的歌", "歌曲", "音樂", "音乐")) {
        if (name.endsWith(suffix) && name.length > suffix.length) {
            return name.removeSuffix(suffix).trim()
        }
    }
    // 「周杰倫歌」這種少一個「的」的口語也要吃；但像「胡歌」這類兩字且以「歌」結尾的
    // 歌手名不該被砍成單字，因此只在長度大於 2 且未曾去過前綴尾詞時才去掉尾字「歌」。
    if (name.endsWith("歌") && name.length > 2) {
        return name.removeSuffix("歌").trim()
    }
    return name
}

/**
 * Decides whether a voice play request should seed a YouTube radio queue or
 * keep the pre-filtered candidate list as the queue. When `play_artist` finds
 * multiple songs matching the requested artist, keep those matched songs
 * instead of replacing them with a mixed-artist radio queue.
 */
internal fun shouldBuildVoiceRadio(
    firstIsOnline: Boolean,
    artistMode: Boolean,
    artistMatched: Boolean,
    candidateCount: Int,
): Boolean = firstIsOnline && !(artistMode && artistMatched && candidateCount > 1)

/**
 * 從一首歌的歌手名單裡，找出跟 [needle] 對上的那一位。
 * 完全相同優先，其次才接受包含；只有一個字時只接受完全相同，
 * 否則一個字會對上幾乎所有歌手。
 */
internal fun findVoiceArtistMatch(artistNames: List<String>, needle: String): String? {
    val want = needle.trim().lowercase()
    if (want.isEmpty()) return null
    val names = artistNames.map { it.trim() }.filter { it.isNotEmpty() }
    names.firstOrNull { it.lowercase() == want }?.let { return it }
    if (want.length < 2) return null
    return names.firstOrNull { it.lowercase().contains(want) }
}

/**
 * 只留歌手對得上的歌，並把完全相同的排前面；
 * 一首都對不上就回空集合，由呼叫方決定要不要退回全部結果。
 */
internal fun <T> rankVoiceArtistSongs(
    songs: List<T>,
    needle: String,
    artistNamesOf: (T) -> List<String>,
): List<T> =
    songs
        .filter { findVoiceArtistMatch(artistNamesOf(it), needle) != null }
        .sortedByDescending { song ->
            artistNamesOf(song).any { it.trim().lowercase() == needle.trim().lowercase() }
        }

internal data class VoiceRadioMediaPlan(
    val items: List<MediaItem>,
    val startIndex: Int,
)

internal fun buildVoiceRadioMediaPlan(
    seed: MediaItem,
    radioItems: List<MediaItem>,
): VoiceRadioMediaPlan =
    VoiceRadioMediaPlan(
        items = listOf(seed) + radioItems.filterNot { it.mediaId == seed.mediaId },
        startIndex = 0,
    )
