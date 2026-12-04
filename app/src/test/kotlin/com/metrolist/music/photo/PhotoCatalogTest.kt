package com.metrolist.music.photo

import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class PhotoCatalogTest {
    @get:Rule val temporary = TemporaryFolder()
    private val preferences = MemoryPreferences()
    private val documents = FakeDocuments()
    private val folder = Uri.parse("content://test/tree/folder")
    private val image = Uri.parse("content://test/photo/one")

    @Test
    fun `construction does not access preferences provider or disk`() {
        val catalog = PhotoCatalog(
            { throw AssertionError("Preferences were accessed before entry") },
            { throw AssertionError("Provider was accessed before entry") },
            { throw AssertionError("Manifest was accessed before entry") },
        )
        assertFalse(catalog.state.value.initialized)
        assertTrue(catalog.state.value.photos.isEmpty())
    }

    @Test
    fun `picked photos append deduplicate and retain transient access until revoked`() = runBlocking {
        documents.persistable = false
        val catalog = catalog()
        catalog.addPhotos(listOf(image, image))
        catalog.addPhotos(listOf(Uri.parse("content://test/photo/two")))
        assertEquals(2, catalog.state.value.photos.size)

        documents.readError = SecurityException("Grant revoked")
        val reopened = catalog()
        reopened.initialize()
        assertEquals(2, reopened.state.value.sources.size)
        assertTrue(reopened.state.value.sources.all { it.needsPermission })
        assertTrue(reopened.state.value.photos.isEmpty())
    }

    @Test
    fun `TV migration adds prior frame sources without replacing frame one selections`() = runBlocking {
        val catalog = catalog()
        catalog.addPhotos(listOf(image))
        val importedUri = "content://test/photo/from-old-tv-frame"
        val previous = FrameSource(importedUri, "received", FrameSelectionType.PICKED_PHOTO)

        catalog.importSources(listOf(previous, previous))
        catalog.importSources(listOf(previous))

        assertEquals(setOf(image.toString(), importedUri), catalog.state.value.sources.map { it.uri }.toSet())
        assertEquals(2, catalog.state.value.photos.size)
        catalog.removeSources(setOf(importedUri))
        assertEquals(listOf(image.toString()), catalog.state.value.sources.map { it.uri })
    }

    @Test
    fun `revoked folder grant retains source choice and avoids scan`() = runBlocking {
        val catalog = catalogWithLegacyFolder()
        documents.granted.clear()
        documents.scanCalls = 0

        val reopened = catalog()
        reopened.initialize()
        assertTrue(reopened.state.value.sources.single().needsPermission)
        assertTrue(reopened.state.value.photos.isEmpty())
        assertEquals(0, documents.scanCalls)
        assertEquals(FrameError.PERMISSION, reopened.state.value.error)
    }

    @Test
    fun `failed rescan preserves last complete manifest and can recover`() = runBlocking {
        val catalog = catalogWithLegacyFolder()
        val previous = manifest().read().manifest
        documents.scanError = FileNotFoundException("USB removed")
        catalog.rescan()
        assertEquals(previous, manifest().read().manifest)
        assertFalse(catalog.state.value.scanning)
        assertTrue(catalog.state.value.sources.single().unavailable)

        documents.scanError = null
        catalog.rescan()
        assertEquals(1, catalog.state.value.photos.size)
        assertFalse(catalog.state.value.sources.single().unavailable)
    }

    @Test
    fun `cancelled rescan keeps prior index and always clears scanning state`() = runBlocking {
        val catalog = catalogWithLegacyFolder()
        val previous = manifest().read().manifest
        documents.scanError = CancellationException("cancelled")
        try {
            catalog.rescan()
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(previous, manifest().read().manifest)
            assertFalse(catalog.state.value.scanning)
        }
    }

    @Test
    fun `failed image preserves playback snapshot and source removal does not revoke grants`() = runBlocking {
        val catalog = catalogWithLegacyFolder()
        val photos = catalog.state.value.photos
        catalog.markUnreadable(photos.single().uri)
        assertEquals(photos, catalog.state.value.photos)
        assertTrue(catalog.state.value.sources.single().unavailable)
        assertFalse(catalog.state.value.sources.single().needsPermission)

        catalog.removeSource(folder.toString())
        assertTrue(catalog.state.value.photos.isEmpty())
        assertTrue(documents.hasPersistedRead(folder))
        assertTrue(manifest().read().manifest.photos.isEmpty())
    }

    @Test
    fun `single corrupt image does not disable folder but unplugged root does`() = runBlocking {
        documents.childCount = 3
        val catalog = catalogWithLegacyFolder()
        val photos = catalog.state.value.photos
        catalog.markUnreadable(photos[0].uri)
        assertFalse(catalog.state.value.sources.single().unavailable)
        assertEquals(1, catalog.state.value.sources.single().unreadableCount)

        documents.readError = FileNotFoundException("USB unplugged")
        catalog.markUnreadable(photos[1].uri)
        assertTrue(catalog.state.value.sources.single().unavailable)
        assertEquals(photos, catalog.state.value.photos)

        documents.readError = null
        catalog.rescan()
        assertFalse(catalog.state.value.sources.single().unavailable)
        assertEquals(photos, catalog.state.value.photos)
    }

    @Test
    fun `unreadable photos never raise a catalog-wide error`() = runBlocking {
        documents.childCount = 3
        val catalog = catalogWithLegacyFolder()
        val photos = catalog.state.value.photos
        catalog.markUnreadable(photos[0].uri)
        assertNull(catalog.state.value.error)
        documents.readError = FileNotFoundException("USB unplugged")
        catalog.markUnreadable(photos[1].uri)
        assertNull(catalog.state.value.error)
    }

    @Test
    fun `transfer import records bounds and skips revalidation on reopen`() = runBlocking {
        val uri = deviceFileUri(temporary.newFile("sent.jpg"))
        val catalog = catalog(isTransferImport = { true }, boundsReader = { 800 to 600 })
        catalog.addPhotos(listOf(uri))
        assertEquals(800, catalog.state.value.sources.single().width)
        assertEquals(600, catalog.state.value.sources.single().height)

        // A later start must trust the index: even if documents break, the photo stays.
        documents.readError = IOException("Media provider gone")
        val reopened = catalog(isTransferImport = { true }, boundsReader = { 800 to 600 })
        reopened.initialize()
        assertEquals(800, reopened.state.value.sources.single().width)
        assertEquals(1, reopened.state.value.photos.size)
        assertFalse(reopened.state.value.sources.single().unavailable)
    }

    @Test
    fun `missing transfer file is reported without opening documents`() = runBlocking {
        val file = temporary.newFile("gone.jpg")
        val uri = deviceFileUri(file)
        val catalog = catalog(isTransferImport = { true }, boundsReader = { 800 to 600 })
        catalog.addPhotos(listOf(uri))
        assertTrue(file.delete())

        documents.readError = IOException("Documents must not be consulted")
        val reopened = catalog(isTransferImport = { true }, boundsReader = { error("Bounds must not be re-read") })
        reopened.initialize()
        assertTrue(reopened.state.value.sources.single().unavailable)
        assertTrue(reopened.state.value.photos.isEmpty())
    }

    @Test
    fun `initialize publishes trusted index before validation finishes`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        documents.pickedGate = gate
        preferences.updateData {
            mutablePreferencesOf(
                stringPreferencesKey("photo_frame_sources_v1") to Json.encodeToString(
                    listOf(FrameSource(image.toString(), "one", FrameSelectionType.PICKED_PHOTO)),
                ),
            )
        }
        val catalog = catalog()
        val job = launch { catalog.initialize() }
        try {
            withTimeout(10_000) {
                catalog.state.first { it.initialized && it.photos.isNotEmpty() }
            }
            // Trust first: listed as available before the document probe completes.
            assertFalse(catalog.state.value.sources.single().unavailable)
        } finally {
            gate.complete(Unit)
        }
        job.join()
        // Truth after: probe succeeded, name refreshed, still available.
        assertEquals("photo", catalog.state.value.sources.single().name)
        assertFalse(catalog.state.value.sources.single().unavailable)
    }

    @Test
    fun `updateSettings does not block on in-flight initialize validation and is preserved`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        documents.pickedGate = gate
        preferences.updateData {
            mutablePreferencesOf(
                stringPreferencesKey("photo_frame_sources_v1") to Json.encodeToString(
                    listOf(FrameSource(image.toString(), "one", FrameSelectionType.PICKED_PHOTO)),
                ),
            )
        }
        val catalog = catalog()
        val job = launch { catalog.initialize() }
        try {
            withTimeout(10_000) {
                catalog.state.first { it.initialized }
            }
            withTimeout(5_000) {
                catalog.updateSettings(FrameSettings(intervalSeconds = 30, showClock = false))
            }
            assertEquals(30, catalog.state.value.settings.intervalSeconds)
            assertFalse(catalog.state.value.settings.showClock)
        } finally {
            gate.complete(Unit)
        }
        job.join()
        // Completing validation must not overwrite the settings updated while validation was running.
        assertEquals(30, catalog.state.value.settings.intervalSeconds)
        assertFalse(catalog.state.value.settings.showClock)
        assertEquals("photo", catalog.state.value.sources.single().name)
    }

    @Test
    fun `batch MediaStore validation skips per-photo picked and bounds calls`() = runBlocking {
        val mediaUri = Uri.parse("content://media/external_primary/images/media/42")
        documents.batchedResults[mediaUri.toString()] = FrameValidatedDocument(
            uri = mediaUri.toString(),
            name = "holiday.jpg",
            width = 1920,
            height = 1080,
        )
        documents.readError = IOException("Per-photo picked must not run for batch-validated MediaStore rows")
        preferences.updateData {
            mutablePreferencesOf(
                stringPreferencesKey("photo_frame_sources_v1") to Json.encodeToString(
                    listOf(FrameSource(mediaUri.toString(), "old", FrameSelectionType.PICKED_PHOTO)),
                ),
            )
        }
        val catalog = catalog(boundsReader = { error("Bounds must not be re-read when MediaStore returns dimensions") })
        catalog.initialize()
        val source = catalog.state.value.sources.single()
        assertEquals("holiday.jpg", source.name)
        assertEquals(1920, source.width)
        assertEquals(1080, source.height)
        assertFalse(source.unavailable)
        assertEquals(1, catalog.state.value.photos.size)
    }

    private fun manifest() = PhotoFrameManifest(File(temporary.root, "index.json"))

    // Device-shaped file URI (forward slashes): the app stores file.toUri()
    // strings and re-parses them on later starts, which only round-trips with
    // hierarchical paths. Windows backslash URIs do not survive that trip.
    private fun deviceFileUri(file: File) = Uri.parse("file://" + file.toURI().toString().removePrefix("file:"))
    private fun catalog(
        isTransferImport: (String) -> Boolean = { false },
        boundsReader: (String) -> Pair<Int, Int> = { 0 to 0 },
    ) = PhotoCatalog({ preferences }, { documents }, ::manifest, isTransferImport, boundsReader)

    private suspend fun catalogWithLegacyFolder(): PhotoCatalog {
        documents.granted.add(folder)
        preferences.updateData {
            mutablePreferencesOf(
                stringPreferencesKey("photo_frame_sources_v1") to Json.encodeToString(
                    listOf(FrameSource(folder.toString(), "folder", FrameSelectionType.FOLDER)),
                ),
            )
        }
        return catalog().also {
            it.initialize()
            it.rescan()
        }
    }

    private class MemoryPreferences : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private class FakeDocuments : FrameDocumentAccess {
        val granted = hashSetOf<Uri>()
        var persistable = true
        var readError: Exception? = null
        var scanError: Exception? = null
        var scanCalls = 0
        var childCount = 1
        var pickedGate: CompletableDeferred<Unit>? = null
        val batchedResults = hashMapOf<String, FrameValidatedDocument>()

        override fun hasPersistedRead(uri: Uri) = uri in granted
        override fun persistRead(uri: Uri): Boolean {
            if (persistable) granted.add(uri)
            return persistable
        }

        override suspend fun batchValidateMediaStore(uris: List<Uri>): Map<String, FrameValidatedDocument> =
            uris.mapNotNull { uri -> batchedResults[uri.toString()]?.let { uri.toString() to it } }.toMap()

        override suspend fun picked(uri: Uri): FrameDocument {
            pickedGate?.await()
            readError?.let { throw it }
            return FrameDocument(uri.toString(), "photo", "image/jpeg")
        }

        override suspend fun folder(uri: Uri): FrameDocument {
            readError?.let { throw it }
            return FrameDocument("content://test/tree/folder/document/folder", "folder", "vnd.android.document/directory")
        }

        override suspend fun children(treeUri: Uri, directoryUri: String): List<FrameDocument> {
            scanCalls++
            scanError?.let { throw it }
            return List(childCount) { FrameDocument("content://test/tree/folder/document/$it", "photo", "image/jpeg") }
        }
    }
}
