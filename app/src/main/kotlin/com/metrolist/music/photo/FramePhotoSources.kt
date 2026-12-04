package com.metrolist.music.photo

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

internal data class FrameDocument(val uri: String, val name: String, val mimeType: String) {
    val isDirectory: Boolean get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
    val isImage: Boolean get() = mimeType.startsWith("image/", ignoreCase = true)
}

internal data class FrameValidatedDocument(
    val uri: String,
    val name: String,
    val width: Int = 0,
    val height: Int = 0,
)

internal class InvalidFrameImageException : IOException()

internal interface FrameDocumentAccess {
    fun hasPersistedRead(uri: Uri): Boolean
    fun persistRead(uri: Uri): Boolean
    suspend fun picked(uri: Uri): FrameDocument
    suspend fun folder(uri: Uri): FrameDocument
    suspend fun children(treeUri: Uri, directoryUri: String): List<FrameDocument>
    suspend fun batchValidateMediaStore(uris: List<Uri>): Map<String, FrameValidatedDocument> = emptyMap()
}

internal class AndroidFrameDocumentAccess(
    private val context: Context,
    private val allowReceivedImports: Boolean = false,
) : FrameDocumentAccess {
    private val resolver = context.contentResolver
    private val directRootsLock = Any()
    @Volatile private var directRoots = emptyList<File>()
    @Volatile private var directRootsExpiresAt = 0L

    override fun hasPersistedRead(uri: Uri): Boolean = uri.scheme == ContentResolver.SCHEME_FILE ||
        resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    override fun persistRead(uri: Uri): Boolean = if (uri.scheme == ContentResolver.SCHEME_FILE) true else try {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    override suspend fun picked(uri: Uri): FrameDocument {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return pickedDirectFile(uri)
        requireContentUri(uri)
        val type = resolver.getType(uri) ?: throw InvalidFrameImageException()
        if (!type.startsWith("image/", ignoreCase = true)) throw InvalidFrameImageException()
        return queryCancellable { signal ->
            resolver.openAssetFileDescriptor(uri, "r", signal)?.use { } ?: throw FileNotFoundException()
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null, signal)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            FrameDocument(uri.toString(), name ?: uri.lastPathSegment.orEmpty(), type)
        }
    }

    override suspend fun folder(uri: Uri): FrameDocument {
        requireContentUri(uri)
        if (!DocumentsContract.isTreeUri(uri)) throw IllegalArgumentException("Not a tree URI")
        val document = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        return queryCancellable { signal ->
            resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null, signal)?.use { cursor ->
                if (!cursor.moveToFirst()) throw FileNotFoundException()
                FrameDocument(document.toString(), cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty())
                    .also { if (!it.isDirectory) throw IOException("Selected document is not a folder") }
            } ?: throw FileNotFoundException()
        }
    }

    override suspend fun children(treeUri: Uri, directoryUri: String): List<FrameDocument> {
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getDocumentId(directoryUri.toUri()),
        )
        return queryCancellable { signal ->
            resolver.query(
                childUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
                null,
                null,
                null,
                signal,
            )?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        signal.throwIfCanceled()
                        val documentId = cursor.getString(0) ?: continue
                        add(
                            FrameDocument(
                                DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId).toString(),
                                cursor.getString(1).orEmpty(),
                                cursor.getString(2).orEmpty(),
                            ),
                        )
                    }
                }
            } ?: throw FileNotFoundException()
        }
    }

    override suspend fun batchValidateMediaStore(uris: List<Uri>): Map<String, FrameValidatedDocument> {
        if (uris.isEmpty() || !hasMediaStorePhotoAccess(context)) return emptyMap()
        // Batch MediaStore image checks into one SQL query per collection so
        // hundreds of picked photos do not incur 3 Binder IPCs + FUSE opens each.
        val grouped = linkedMapOf<Uri, MutableList<Pair<Long, String>>>()
        for (uri in uris) {
            if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != MediaStore.AUTHORITY) continue
            val segments = uri.pathSegments
            if (segments.size < 4 || segments[segments.size - 3] != "images" || segments[segments.size - 2] != "media") {
                continue
            }
            val id = runCatching { ContentUris.parseId(uri) }.getOrNull()?.takeIf { it >= 0L } ?: continue
            val path = uri.path ?: continue
            val collection = uri.buildUpon().path(path.substringBeforeLast('/')).build()
            grouped.getOrPut(collection) { mutableListOf() }.add(id to uri.toString())
        }
        if (grouped.isEmpty()) return emptyMap()
        val results = hashMapOf<String, FrameValidatedDocument>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
        )
        for ((collection, entries) in grouped) {
            for (chunk in entries.chunked(MediaStoreBatchChunkSize)) {
                currentCoroutineContext().ensureActive()
                val byId = chunk.associate { (id, uriString) -> id to uriString }
                val placeholders = chunk.joinToString(",") { "?" }
                val selection = "${MediaStore.Images.Media._ID} IN ($placeholders)"
                val args = chunk.map { it.first.toString() }.toTypedArray()
                try {
                    queryCancellable { signal ->
                        resolver.query(collection, projection, selection, args, null, signal)?.use { cursor ->
                            val idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                            val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                            val mimeCol = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                            val widthCol = cursor.getColumnIndex(MediaStore.Images.Media.WIDTH)
                            val heightCol = cursor.getColumnIndex(MediaStore.Images.Media.HEIGHT)
                            if (idCol < 0) return@use
                            while (cursor.moveToNext()) {
                                signal.throwIfCanceled()
                                val id = cursor.getLong(idCol)
                                val uriString = byId[id] ?: continue
                                val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                                if (!mime.startsWith("image/", ignoreCase = true)) continue
                                val name = (if (nameCol >= 0) cursor.getString(nameCol) else null)
                                    ?.takeIf(String::isNotBlank)
                                    ?: id.toString()
                                val width = if (widthCol >= 0) cursor.getInt(widthCol).coerceAtLeast(0) else 0
                                val height = if (heightCol >= 0) cursor.getInt(heightCol).coerceAtLeast(0) else 0
                                results[uriString] = FrameValidatedDocument(uriString, name, width, height)
                            }
                        }
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    // Fall back to per-URI validation if a provider rejects IN queries.
                }
            }
        }
        return results
    }

    private fun requireContentUri(uri: Uri) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Photo selection must use a content URI" }
    }

    private fun pickedDirectFile(uri: Uri): FrameDocument {
        val file = uri.path?.let(::File)?.canonicalFile ?: throw InvalidFrameImageException()
        val roots = currentDirectRoots()
        val allowed = roots.any { root -> isFileWithinCanonicalRoot(file, root) }
        if (!allowed || !file.isFile || !file.canRead() || !isSupportedDirectImage(file)) {
            throw FileNotFoundException()
        }
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?.takeIf { it.startsWith("image/", ignoreCase = true) }
            ?: "image/${file.extension.lowercase()}"
        return FrameDocument(uri.toString(), file.name, mimeType)
    }

    private fun currentDirectRoots(): List<File> {
        val now = SystemClock.elapsedRealtime()
        if (now < directRootsExpiresAt) return directRoots
        return synchronized(directRootsLock) {
            val refreshedNow = SystemClock.elapsedRealtime()
            if (refreshedNow < directRootsExpiresAt) return@synchronized directRoots
            val canonicalMounted = mountedDirectStorageRoots(context).mapNotNull { root ->
                runCatching { root.canonicalFile }.getOrNull()
            }
            val combined = if (allowReceivedImports) {
                canonicalMounted + FramePhotoReceiver.canonicalImportsRoot(context)
            } else {
                canonicalMounted
            }
            directRoots = combined
            directRootsExpiresAt = refreshedNow + DirectRootCacheMillis
            combined
        }
    }

    private suspend fun <T> queryCancellable(block: (CancellationSignal) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                val result = block(signal)
                if (continuation.isActive) continuation.resume(result)
            } catch (error: Exception) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }
}

private const val DirectRootCacheMillis = 5_000L
private const val MediaStoreBatchChunkSize = 200

internal fun isFileWithinRoot(file: File, root: File): Boolean {
    val checkedFile = runCatching { file.canonicalFile }.getOrNull() ?: return false
    val checkedRoot = runCatching { root.canonicalFile }.getOrNull() ?: return false
    return isFileWithinCanonicalRoot(checkedFile, checkedRoot)
}

internal fun isFileWithinCanonicalRoot(canonicalFile: File, canonicalRoot: File): Boolean =
    canonicalFile == canonicalRoot || canonicalFile.path.startsWith(canonicalRoot.path + File.separator)

// Keep the existing directory so TV upgrades can reuse received photos without copying them.
internal fun framePhotoImportsDirectory(context: Context) = File(context.filesDir, "photo_frame_v2/tv_imports")

internal suspend fun scanFrameFolder(
    sourceUri: String,
    rootDocumentUri: String,
    children: suspend (String) -> List<FrameDocument>,
    progress: (Int) -> Unit,
): List<FramePhoto> {
    val directories = ArrayDeque<String>().apply { add(rootDocumentUri) }
    val visited = hashSetOf<String>()
    val photos = linkedMapOf<String, FramePhoto>()
    while (directories.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val directory = directories.removeFirst()
        if (!visited.add(directory)) continue
        for (document in children(directory)) {
            currentCoroutineContext().ensureActive()
            when {
                document.isDirectory -> directories.addLast(document.uri)
                document.isImage -> photos.putIfAbsent(document.uri, FramePhoto(document.uri, sourceUri))
            }
            if (photos.isNotEmpty() && photos.size % 100 == 0) progress(photos.size)
        }
        progress(photos.size)
    }
    return photos.values.toList()
}
