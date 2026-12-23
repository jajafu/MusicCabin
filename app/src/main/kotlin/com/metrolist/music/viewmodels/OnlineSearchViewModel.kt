/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.viewmodels

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.filterExplicit
import com.metrolist.innertube.models.filterVideoSongs
import com.metrolist.innertube.models.filterVideoSongsOnly
import com.metrolist.innertube.models.filterYoutubeShorts
import com.metrolist.innertube.models.filterAiArtists
import com.metrolist.innertube.models.filterHiddenArtists
import com.metrolist.innertube.models.filterPodcasts
import com.metrolist.innertube.pages.SearchSummaryPage
import com.metrolist.music.constants.HideExplicitKey
import com.metrolist.music.constants.HideYoutubeShortsKey
import com.metrolist.music.constants.BlockAiArtistsKey
import com.metrolist.music.constants.HidePodcastsKey
import com.metrolist.music.constants.HiddenArtistIdsKey
import com.metrolist.music.constants.VideoSongsOnlyKey
import com.metrolist.music.models.ItemsPage
import com.metrolist.music.utils.SearchRoutes
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.get
import com.metrolist.music.utils.reportException
import com.metrolist.music.utils.shouldHideVideoSongsInApp
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class OnlineSearchViewModel
@Inject
constructor(
    @ApplicationContext val context: Context,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private data class SearchFilterPrefs(
        val hideExplicit: Boolean,
        val hideVideoSongs: Boolean,
        val videoSongsOnly: Boolean,
        val hideYoutubeShorts: Boolean,
        val blockAiArtists: Boolean,
        val hidePodcasts: Boolean,
        val hiddenArtistIds: Set<String>,
    )

    val query = SearchRoutes.decodeQuery(savedStateHandle.get<String>("query").orEmpty())
    val filter = MutableStateFlow<YouTube.SearchFilter?>(null)
    var summaryPage by mutableStateOf<SearchSummaryPage?>(null)
    val viewStateMap = mutableStateMapOf<String, ItemsPage?>()
    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private val seenContinuationsByFilter = mutableMapOf<String, MutableSet<String>>()

    private suspend fun readFilterPrefs(): SearchFilterPrefs =
        SearchFilterPrefs(
            hideExplicit = context.dataStore.get(HideExplicitKey, false),
            hideVideoSongs = context.dataStore.shouldHideVideoSongsInApp(),
            videoSongsOnly = context.dataStore.get(VideoSongsOnlyKey, false),
            hideYoutubeShorts = context.dataStore.get(HideYoutubeShortsKey, false),
            blockAiArtists = context.dataStore.get(BlockAiArtistsKey, false),
            hidePodcasts = context.dataStore.get(HidePodcastsKey, false),
            hiddenArtistIds = context.dataStore.get(HiddenArtistIdsKey, emptySet()),
        )

    private suspend fun filterAndResolveItems(
        items: List<com.metrolist.innertube.models.YTItem>,
        prefs: SearchFilterPrefs,
    ): List<com.metrolist.innertube.models.YTItem> {
        val preFiltered =
            items
                .distinctBy { it.id }
                .filterExplicit(prefs.hideExplicit)
                .filterVideoSongs(prefs.hideVideoSongs)
                .filterVideoSongsOnly(prefs.videoSongsOnly)
                .filterYoutubeShorts(prefs.hideYoutubeShorts)
                .filterPodcasts(prefs.hidePodcasts)
                .filterAiArtists(prefs.blockAiArtists)
        if (preFiltered.isEmpty()) return emptyList()
        return YouTube.resolveArtistIds(preFiltered).filterHiddenArtists(prefs.hiddenArtistIds)
    }

    private suspend fun loadSummaryPage() {
        if (summaryPage == null) {
            YouTube
                .searchSummary(query)
                .onSuccess { page ->
                    val prefs = readFilterPrefs()
                    val filteredSummaries =
                        page.summaries.mapNotNull { summary ->
                            val items = filterAndResolveItems(summary.items, prefs)
                            if (items.isEmpty()) null else summary.copy(items = items)
                        }
                    currentCoroutineContext().ensureActive()
                    summaryPage = page.copy(summaries = filteredSummaries)
                }.onFailure {
                    if (it is CancellationException) throw it
                    reportException(it)
                    currentCoroutineContext().ensureActive()
                    summaryPage = SearchSummaryPage(emptyList())
                }
        }
    }

    private fun startLoad(activeFilter: YouTube.SearchFilter?) {
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadJob = viewModelScope.launch {
            if (activeFilter == null) {
                loadSummaryPage()
            } else if (activeFilter == YouTube.SearchFilter.FILTER_EPISODE) {
                // The FILTER_EPISODE API returns episodes in a format that differs from the
                // summary search: playlistItemData is absent and the subtitle structure is
                // different, making reliable isEpisode detection fail for many items.
                // Reuse the "Episodes" section from the summary page instead — it is already
                // parsed correctly by fromMusicResponsiveListItemRenderer and guaranteed to
                // show the same results as the episodes section in the "All" filter.
                if (viewStateMap[activeFilter.value] == null) {
                    loadSummaryPage()
                    if (!isActive) return@launch
                    summaryPage?.let { page ->
                        val episodes = page.summaries
                            .firstOrNull { it.title == "Episodes" }
                            ?.items
                            .orEmpty()
                        viewStateMap[activeFilter.value] = ItemsPage(episodes, null)
                    }
                }
            } else {
                if (viewStateMap[activeFilter.value] == null) {
                    YouTube
                        .search(query, activeFilter)
                        .onSuccess { result ->
                            val prefs = readFilterPrefs()
                            val filtered = filterAndResolveItems(result.items, prefs)
                            if (!isActive) return@launch
                            seenContinuationsByFilter[activeFilter.value] = mutableSetOf()
                            viewStateMap[activeFilter.value] = ItemsPage(filtered, result.continuation)
                        }.onFailure {
                            if (it is CancellationException) throw it
                            reportException(it)
                            if (!isActive) return@launch
                            viewStateMap[activeFilter.value] = ItemsPage(emptyList(), null)
                        }
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            context.dataStore.data
                .map { it[VideoSongsOnlyKey] ?: false }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    summaryPage = null
                    viewStateMap.clear()
                    seenContinuationsByFilter.clear()
                    startLoad(filter.value)
                }
        }
        viewModelScope.launch {
            filter.collect { activeFilter ->
                startLoad(activeFilter)
            }
        }
    }

    fun loadMore() {
        val currentFilter = filter.value
        val filterValue = currentFilter?.value ?: return
        if (loadMoreJob?.isActive == true) return
        loadMoreJob = viewModelScope.launch {
            val initialState = viewStateMap[filterValue] ?: return@launch
            var currentItems = initialState.items
            var nextContinuation = initialState.continuation ?: return@launch
            val seenContinuations = seenContinuationsByFilter.getOrPut(filterValue) { mutableSetOf() }
            val existingIds = currentItems.mapTo(HashSet()) { it.id }
            val prefs = readFilterPrefs()
            var emptyPages = 0

            while (true) {
                if (!seenContinuations.add(nextContinuation)) {
                    viewStateMap[filterValue] = ItemsPage(currentItems, null)
                    return@launch
                }
                val searchResult = YouTube.searchContinuation(nextContinuation).getOrNull()
                if (!isActive) return@launch
                if (searchResult == null) {
                    viewStateMap[filterValue] = ItemsPage(currentItems, null)
                    return@launch
                }
                val newItems =
                    filterAndResolveItems(searchResult.items, prefs)
                        .filter { existingIds.add(it.id) }
                if (!isActive) return@launch
                val trailingContinuation =
                    searchResult.continuation?.takeUnless { it in seenContinuations }

                if (newItems.isNotEmpty()) {
                    currentItems = currentItems + newItems
                    viewStateMap[filterValue] = ItemsPage(currentItems, trailingContinuation)
                    return@launch
                }

                emptyPages++
                if (trailingContinuation == null || emptyPages >= MAX_EMPTY_CONTINUATION_PAGES) {
                    viewStateMap[filterValue] = ItemsPage(currentItems, null)
                    return@launch
                }
                nextContinuation = trailingContinuation
            }
        }
    }

    companion object {
        private const val MAX_EMPTY_CONTINUATION_PAGES = 2
    }
}
