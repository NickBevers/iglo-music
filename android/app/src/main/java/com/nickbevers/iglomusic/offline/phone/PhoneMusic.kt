package com.nickbevers.iglomusic.offline.phone

import com.nickbevers.iglomusic.library.model.Track
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document as Column
import com.nickbevers.iglomusic.offline.DownloadedLibrary
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class Folder(val tree: String, val count: Int, val lost: Boolean, val failed: Boolean)

internal class PhoneMusic(private val context: Context, private val dao: PhoneDao, private val scope: CoroutineScope) {
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("phone_music", Context.MODE_PRIVATE)
    private val lock = Mutex()
    val folders = MutableStateFlow(emptyList<Folder>())
    val catalog = MutableStateFlow(DownloadedLibrary.phone(emptyList()))
    val scanning = MutableStateFlow(false)
    val failed = MutableStateFlow(false)

    fun scan(add: Uri? = null, remove: String? = null) {
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                scanning.value = true
                failed.value = false
                try {
                    val trees = prefs.getStringSet("trees", emptySet()).orEmpty().toMutableSet()
                    if (remove != null) {
                        dao.remove(remove)
                        trees.remove(remove)
                        try {
                            resolver.releasePersistableUriPermission(Uri.parse(remove), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        } catch (_: SecurityException) {
                            // The user may already have revoked access.
                        }
                    }
                    if (add != null) {
                        resolver.takePersistableUriPermission(add, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        trees.add(add.toString())
                    }
                    if (remove != null || add != null) prefs.edit().putStringSet("trees", trees).apply()
                    val grants = resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }
                    val lost = (trees - grants.toSet()).toMutableSet()
                    val errors = mutableSetOf<String>()
                    suspend fun publish() {
                        val counts = mutableMapOf<String, Int>()
                        val tracks = mutableListOf<Track>()
                        var after = ""
                        while (true) {
                            val page = dao.page(after)
                            if (page.isEmpty()) break
                            for (song in page) {
                                counts[song.tree] = (counts[song.tree] ?: 0) + 1
                                if (song.tree in trees && song.tree !in lost) tracks.add(song.track())
                            }
                            after = page.last().id
                        }
                        folders.value = trees.map { Folder(it, counts[it] ?: 0, it in lost, it in errors) }
                        val updated = DownloadedLibrary.phone(tracks)
                        if (catalog.value.tracks() != updated.tracks()) catalog.value = updated
                    }
                    if (trees.isEmpty()) {
                        folders.value = emptyList()
                        if (catalog.value.tracks().isNotEmpty()) catalog.value = DownloadedLibrary.phone(emptyList())
                        return@withLock
                    }
                    publish()
                    var changed = false
                    for (tree in trees) {
                        if (tree in lost) continue
                        try {
                            if (AndroidTree(context, tree).scan(dao, System.currentTimeMillis())) changed = true
                        } catch (_: SecurityException) {
                            lost.add(tree)
                            changed = true
                        } catch (_: IOException) {
                            errors.add(tree)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: RuntimeException) {
                            errors.add(tree)
                        }
                    }
                    if (changed || errors.isNotEmpty()) publish()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed.value = true
                } finally {
                    scanning.value = false
                }
            }
        }
    }

    suspend fun uri(id: String) = dao.find(id)?.uri?.let(Uri::parse)

    suspend fun cover(album: String): ByteArray? = withContext(Dispatchers.IO) {
        dao.artwork(album).firstNotNullOfOrNull { context.readMedia(it) { embeddedPicture } }
    }
}

private class AndroidTree(private val context: Context, override val tree: String) : PhoneTree {
    private val base = Uri.parse(tree)
    override val root: String = DocumentsContract.getTreeDocumentId(base)

    override suspend fun children(parent: String, visit: suspend (Document) -> Unit) {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(base, parent)
        val columns = arrayOf(Column.COLUMN_DOCUMENT_ID, Column.COLUMN_DISPLAY_NAME, Column.COLUMN_MIME_TYPE,
            Column.COLUMN_SIZE, Column.COLUMN_LAST_MODIFIED)
        val cursor = context.contentResolver.query(uri, columns, null, null, null) ?: throw IOException()
        cursor.use {
            if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) throw IOException()
            while (it.moveToNext()) {
                val id = it.getString(0)
                visit(Document(id, DocumentsContract.buildDocumentUriUsingTree(base, id).toString(),
                    it.getString(1).orEmpty(), it.getString(2).orEmpty(),
                    if (it.isNull(3)) null else it.getLong(3), if (it.isNull(4)) null else it.getLong(4)))
            }
        }
    }

    override fun tags(uri: String): Tags = context.readMedia(uri) {
        fun text(key: Int) = extractMetadata(key).orEmpty().trim()
        fun number(key: Int) = text(key).substringBefore('/').toIntOrNull() ?: 0
        Tags(
            text(MediaMetadataRetriever.METADATA_KEY_TITLE), text(MediaMetadataRetriever.METADATA_KEY_ARTIST),
            text(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST), text(MediaMetadataRetriever.METADATA_KEY_ALBUM),
            number(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER), number(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
            number(MediaMetadataRetriever.METADATA_KEY_YEAR), text(MediaMetadataRetriever.METADATA_KEY_GENRE),
            number(MediaMetadataRetriever.METADATA_KEY_DURATION) / 1000.0,
        )
    } ?: Tags()
}

private fun <T> Context.readMedia(uri: String, read: MediaMetadataRetriever.() -> T): T? = try {
    val media = MediaMetadataRetriever()
    try {
        media.setDataSource(this, Uri.parse(uri))
        media.read()
    } finally {
        media.release()
    }
} catch (_: RuntimeException) {
    null
} catch (_: IOException) {
    null
}
