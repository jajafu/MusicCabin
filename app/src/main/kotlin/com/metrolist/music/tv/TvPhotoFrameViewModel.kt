package com.metrolist.music.tv

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.music.constants.VideoSongsOnlyKey
import com.metrolist.music.photo.FrameError
import com.metrolist.music.photo.FrameSelectionType
import com.metrolist.music.photo.FrameSettings
import com.metrolist.music.photo.PhotoCatalog
import com.metrolist.music.photo.FramePhotoReceiver
import com.metrolist.music.photo.FrameSongRequestController
import com.metrolist.music.photo.isFileWithinRoot
import com.metrolist.music.photo.v2.LocalPhotoCatalog
import com.metrolist.music.playback.PlayerConnection
import com.metrolist.music.utils.dataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** How long an unreadable-photos alarm must persist before the UI may show it. */
const val FRAME_ERROR_GRACE_MILLIS = 5_000L

/**
 * Gates what the UI may show: an UNREADABLE alarm is usually transient (the USB
 * stick has not finished mounting yet), so it passes through only after it has
 * persisted for the whole grace window; any newer emission cancels the pending
 * one and the alarm is dropped without ever surfacing. Every other error passes
 * at once. [wait] is an injection point for deterministic tests.
 */
internal fun Flow<FrameError?>.shownAfterGrace(
    graceMillis: Long,
    wait: suspend (Long) -> Unit = { delay(it) },
): Flow<FrameError?> = transformLatest { error ->
    if (error != FrameError.UNREADABLE) emit(error)
    else {
        wait(graceMillis)
        emit(error)
    }
}

@HiltViewModel
class TvPhotoFrameViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalog: PhotoCatalog,
    private val previousTvCatalog: LocalPhotoCatalog,
) : ViewModel() {
    data class TransferState(val url: String? = null, val count: Int = 0, val error: Boolean = false)
    enum class Source { LOCAL, TRANSFER }

    val state = catalog.state
    private val mutableSource = MutableStateFlow(Source.LOCAL)
    val source = mutableSource.asStateFlow()
    private var sourceLoaded = false
    private val mutableError = MutableStateFlow<FrameError?>(null)
    val error = mutableError.asStateFlow()
    // What the UI may show: UNREADABLE waits out the grace window (a USB stick
    // that is still mounting must not flash a false alarm), everything else
    // surfaces at once.
    private val mutableDisplayError = MutableStateFlow<FrameError?>(null)
    val displayError = mutableDisplayError.asStateFlow()
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutableGeneration = MutableStateFlow(0)
    val generation = mutableGeneration.asStateFlow()
    private val mutableTransfer = MutableStateFlow(TransferState())
    val transfer = mutableTransfer.asStateFlow()
    private var initJob: Job? = null
    private var operation: Job? = null
    private var settingsOperation: Job? = null
    private var receiverJob: Job? = null
    private var receiver: FramePhotoReceiver? = null
    private var receiverGeneration = 0
    private var receiving = false
    private var receiverRequested = false

    // Attached by the frame screen from LocalPlayerConnection; the song request
    // controller reads it from the receiver's background threads.
    @Volatile private var playerConnection: PlayerConnection? = null
    @Volatile private var listenTogetherGuest = false
    @Volatile private var videoSongsOnly = false
    private val songRequests = FrameSongRequestController(
        playerProvider = { playerConnection },
        guestProvider = { listenTogetherGuest },
        videoSongsOnlyProvider = { videoSongsOnly },
    )

    fun attachPlayer(connection: PlayerConnection?) {
        playerConnection = connection
    }

    fun attachGuestRole(isGuest: Boolean) {
        listenTogetherGuest = isGuest
    }

    init {
        context.dataStore.data
            .map { it[VideoSongsOnlyKey] ?: false }
            .distinctUntilChanged()
            .onEach { videoSongsOnly = it }
            .launchIn(viewModelScope)
        // UNREADABLE is often transient (USB not ready yet on entry): hold it for
        // the grace window and show it only if it still persists afterwards. Any
        // other error is actionable and surfaces immediately.
        combine(error, state.map { it.error }) { action, catalogError -> action ?: catalogError }
            .distinctUntilChanged()
            .shownAfterGrace(FRAME_ERROR_GRACE_MILLIS)
            .onEach { mutableDisplayError.value = it }
            .launchIn(viewModelScope)
    }

    fun initialize() {
        if (initJob?.isActive == true || operation?.isActive == true) return
        // Do not flip busy during startup validation: PhotoCatalog publishes the
        // stored index immediately and releases its lock before validating, so
        // remote navigation and settings stay interactive while checks finish.
        initJob = viewModelScope.launch {
            try {
                val saved = context.dataStore.data.first()
                if (!sourceLoaded) {
                    // Apply a saved source before validation so first paint isn't
                    // gated on it: the trusted index published mid-initialize can
                    // already feed playback while checks continue in background.
                    Source.entries.firstOrNull { it.name == saved[SourceKey] }?.let {
                        mutableSource.value = it
                        sourceLoaded = true
                    }
                }
                catalog.initialize()
                migratePreviousTvPhotos(saved)
                if (!sourceLoaded) {
                    mutableSource.value = when {
                        saved[PreviousSourceKey] == "DRIVE" -> Source.TRANSFER
                        else -> {
                            var hasImported = false
                            var hasLocal = false
                            for (source in state.value.sources) {
                                if (FramePhotoReceiver.isImportedUri(context, source.uri)) hasImported = true
                                else hasLocal = true
                                if (hasImported && hasLocal) break
                            }
                            if (!hasLocal && hasImported) Source.TRANSFER else Source.LOCAL
                        }
                    }
                    sourceLoaded = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableError.value = FrameError.STORAGE
            }
        }
    }

    fun selectSource(source: Source) {
        mutableSource.value = source
        viewModelScope.launch {
            try { context.dataStore.edit { it[SourceKey] = source.name } }
            catch (_: IOException) { mutableError.value = FrameError.STORAGE }
        }
    }

    private suspend fun migratePreviousTvPhotos(saved: Preferences) {
        if (saved[MigratedKey] == true) return
        previousTvCatalog.initialize()
        val legacy = previousTvCatalog.state.value
        if (!legacy.initialized) return
        val received = FramePhotoReceiver.importsDirectory(context).listFiles().orEmpty()
            .filter { it.isFile && it.extension.equals("jpg", ignoreCase = true) }
            .map { it.toUri() }
        if (legacy.sources.isEmpty() && received.isEmpty()) {
            // Nothing to migrate: record that so every cold start doesn't
            // retry the whole import. Uninitialized legacy keeps retrying,
            // which costs only one failed read and never abandons data.
            context.dataStore.edit { it[MigratedKey] = true }
            return
        }
        val empty = state.value.sources.isEmpty()
        catalog.importSources(legacy.sources)
        val alreadyHave = state.value.sources.mapTo(hashSetOf()) { it.uri }
        val newReceived = received.filter { it.toString() !in alreadyHave }
        if (newReceived.isNotEmpty()) catalog.addPhotos(newReceived)
        // Received files are best-effort: a permanently unreadable copy must
        // not block the flag forever. Legacy entries must all land, so a
        // transient failure can still be retried on the next start.
        if (!legacy.sources.all { legacySource -> state.value.sources.any { it.uri == legacySource.uri } }) return
        if (empty && legacy.sources.isNotEmpty()) catalog.updateSettings(legacy.settings)
        // Folder children only materialize through a scan; picked photos are
        // already validated above, so skip the redundant full rescan otherwise.
        if (legacy.sources.any { it.type == FrameSelectionType.FOLDER }) catalog.rescan()
        context.dataStore.edit { it[MigratedKey] = true }
        mutableGeneration.value++
    }

    fun addPhotos(uris: List<Uri>) = runOperation { catalog.addPhotos(uris); mutableGeneration.value++ }
    fun rescan() = runOperation { catalog.rescan(); mutableGeneration.value++ }
    fun removeSource(uri: String) = runOperation {
        catalog.removeSource(uri)
        if (state.value.sources.none { it.uri == uri }) deleteImportedCopy(uri)
        mutableGeneration.value++
    }
    fun clearLocal() = runOperation {
        val selected = state.value.sources.map { it.uri }
            .filterNot { FramePhotoReceiver.isImportedUri(context, it) }.toSet()
        catalog.removeSources(selected)
        mutableGeneration.value++
    }
    fun clearImported() = runOperation {
        closeReceiver()
        try {
            val selected = state.value.sources.map { it.uri }
                .filter { FramePhotoReceiver.isImportedUri(context, it) }.toSet()
            catalog.removeSources(selected)
            if (state.value.sources.any { it.uri in selected }) throw IOException("Cannot clear imported photos")
            FramePhotoReceiver.importsDirectory(context).listFiles()?.forEach { file ->
                if (file.isFile && !file.delete()) throw IOException("Cannot delete imported photo")
            }
            mutableGeneration.value++
        } finally {
            if (receiverRequested) startReceiver()
        }
    }

    private fun deleteImportedCopy(uri: String) {
        if (!FramePhotoReceiver.isImportedUri(context, uri)) return
        val file = uri.toUri().path?.let { java.io.File(it) } ?: return
        if (isFileWithinRoot(file, FramePhotoReceiver.importsDirectory(context))) file.delete()
    }

    fun updateSettings(settings: FrameSettings) {
        settingsOperation?.cancel()
        settingsOperation = viewModelScope.launch {
            try { catalog.updateSettings(settings) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableError.value = FrameError.STORAGE }
        }
    }

    fun startReceiver() {
        receiverRequested = true
        if (receiving) return
        receiving = true
        val current = ++receiverGeneration
        mutableTransfer.value = TransferState()
        receiverJob = viewModelScope.launch {
            val server = FramePhotoReceiver(
                context,
                onPhoto = { file ->
                    runBlocking { catalog.addPhotos(listOf(file.toUri())) }
                    if (state.value.sources.none { it.uri == file.toUri().toString() }) {
                        throw IOException("Cannot add TV photo")
                    }
                    mutableGeneration.value++
                    mutableTransfer.value = mutableTransfer.value.copy(count = mutableTransfer.value.count + 1)
                },
                songRequests = songRequests,
            )
            try {
                val url = withContext(Dispatchers.IO) { server.start() }
                if (receiving && receiverGeneration == current) {
                    receiver = server
                    mutableTransfer.value = mutableTransfer.value.copy(url = url)
                } else server.close()
            } catch (cancelled: CancellationException) {
                server.close()
                throw cancelled
            } catch (_: Exception) {
                server.close()
                if (receiving && receiverGeneration == current) mutableTransfer.value = TransferState(error = true)
            }
        }
    }

    fun stopReceiver() {
        receiverRequested = false
        closeReceiver()
    }

    private fun closeReceiver() {
        receiving = false
        receiverGeneration++
        receiverJob?.cancel()
        receiverJob = null
        receiver?.close()
        receiver = null
        mutableTransfer.value = TransferState()
    }

    fun cancelOperation() {
        initJob?.cancel()
        operation?.cancel()
    }
    fun dismissError() { mutableError.value = null; catalog.clearError() }

    /**
     * Photos are visibly on screen, so a lingering unreadable-photos alarm is
     * stale. Only the catalog error clears here: action errors (e.g. storage
     * failures of explicit operations) stay until the user dismisses them.
     */
    fun onSlideDisplayed() {
        if (state.value.error == FrameError.UNREADABLE) catalog.clearError()
    }

    suspend fun markUnreadable(uri: String) = catalog.markUnreadable(uri)

    fun unavailableUris(): Set<String> {
        val snapshot = state.value
        val unavailable = snapshot.sources.filter { it.needsPermission || it.unavailable }.mapTo(hashSetOf()) { it.uri }
        return snapshot.photos.filter { it.sourceUri in unavailable }.mapTo(hashSetOf()) { it.uri }
    }

    private fun runOperation(block: suspend () -> Unit) {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch {
            mutableBusy.value = true
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableError.value = FrameError.STORAGE }
            finally { mutableBusy.value = false }
        }
    }

    override fun onCleared() {
        // Vocal reduction is NOT ended here: this view model is activity-scoped
        // and outlives frame page switches, so its clear time has nothing to do
        // with leaving the frame. TvPhotoFrameScreen's onDispose owns that.
        stopReceiver()
        songRequests.close()
        super.onCleared()
    }

    private companion object {
        val MigratedKey = booleanPreferencesKey("tv_photo_frame_v1_migrated")
        val SourceKey = stringPreferencesKey("tv_photo_frame_v1_source")
        val PreviousSourceKey = stringPreferencesKey("photo_frame_v2_source")
    }
}
