package com.metrolist.music.photo

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.constants.PhotoFrameMvModeKey
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.safeDataStoreEdit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class PhotoFrameMvModeState(
    val loaded: Boolean,
    val mvMode: Boolean,
    val setMvMode: (Boolean) -> Unit,
)

/**
 * Coordinates the persisted Photo / MV mode toggle across Photo Frame KTV screens.
 *
 * Updates the in-memory [mvMode] state synchronously so re-entering the frame within the same
 * process renders the remembered mode on the first frame without flashing photo playback, while
 * serializing DataStore writes on an application-lifetime scope so exiting immediately after
 * toggling never cancels persistence.
 */
internal class PhotoFrameMvModeRepository(
    private val readPersisted: suspend () -> Boolean,
    private val writePersisted: suspend (Boolean) -> Unit,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private val writeMutex = Mutex()
    private val mutableMvMode = MutableStateFlow<Boolean?>(null)
    val mvMode: StateFlow<Boolean?> = mutableMvMode.asStateFlow()

    @Volatile
    private var mutationVersion = 0L

    suspend fun ensureLoaded(): Boolean {
        mutableMvMode.value?.let { return it }
        val startVersion = mutationVersion
        val persisted = try {
            readPersisted()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        synchronized(lock) {
            mutableMvMode.value?.let { return it }
            if (mutationVersion == startVersion) {
                mutableMvMode.value = persisted
                return persisted
            }
            return mutableMvMode.value ?: persisted
        }
    }

    fun set(enabled: Boolean): Job {
        val targetVersion = synchronized(lock) {
            val next = ++mutationVersion
            mutableMvMode.value = enabled
            next
        }
        return scope.launch {
            writeMutex.withLock {
                val latestToPersist = synchronized(lock) {
                    if (mutationVersion != targetVersion) return@withLock
                    mutableMvMode.value ?: enabled
                }
                writePersisted(latestToPersist)
            }
        }
    }
}

internal object PhotoFrameMvModeStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContextRef: Context? = null

    private val repository = PhotoFrameMvModeRepository(
        readPersisted = {
            val context = appContextRef ?: return@PhotoFrameMvModeRepository false
            context.dataStore.data.first()[PhotoFrameMvModeKey] ?: false
        },
        writePersisted = { enabled ->
            val context = appContextRef ?: return@PhotoFrameMvModeRepository
            context.safeDataStoreEdit { prefs ->
                prefs[PhotoFrameMvModeKey] = enabled
            }
        },
        scope = scope,
    )

    val mvMode: StateFlow<Boolean?> get() = repository.mvMode

    suspend fun ensureLoaded(context: Context): Boolean {
        appContextRef = context.applicationContext
        return repository.ensureLoaded()
    }

    fun set(context: Context, enabled: Boolean): Job {
        appContextRef = context.applicationContext
        return repository.set(enabled)
    }
}

@Composable
internal fun rememberPhotoFrameMvMode(): PhotoFrameMvModeState {
    val appContext = LocalContext.current.applicationContext
    val rawMvMode by PhotoFrameMvModeStore.mvMode.collectAsStateWithLifecycle()
    LaunchedEffect(appContext) {
        PhotoFrameMvModeStore.ensureLoaded(appContext)
    }
    val setMvMode = remember(appContext) {
        { enabled: Boolean ->
            PhotoFrameMvModeStore.set(appContext, enabled)
            Unit
        }
    }
    return PhotoFrameMvModeState(
        loaded = rawMvMode != null,
        mvMode = rawMvMode == true,
        setMvMode = setMvMode,
    )
}
