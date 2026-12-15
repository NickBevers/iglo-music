package com.nickbevers.iglomusic.offline.phone

import com.nickbevers.iglomusic.library.UploadState
import com.nickbevers.iglomusic.offline.DownloadedLibrary
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneScanTest {
    private val dao = MemoryDao()
    private val tree = Tree()
    private val nested = Document("nested", "dir", "Music", "vnd.android.document/directory", null, null)
    private val first = Document("a", "uri-a", "First.FLAC", "application/octet-stream", 20, 1)
    private val second = Document("b", "uri-b", "Second", "audio/mp4", 15, 2)

    @Test
    fun walksNestedFoldersAndOnlyReadsNewOrChangedAudio() = runTest {
        tree.files["root"] = listOf(nested, first.copy(name = "notes.txt"))
        tree.files["nested"] = listOf(first, second)
        tree.scan(dao, 10)
        assertEquals(listOf(first.uri, second.uri), tree.reads)
        assertEquals(listOf("First", "Second"), dao.songs().map { it.title })
        tree.scan(dao, 20)
        assertEquals(2, tree.reads.size)
        tree.files["nested"] = listOf(first.copy(size = 21), second.copy(modified = 3))
        tree.scan(dao, 30)
        assertEquals(4, tree.reads.size)
        tree.files["nested"] = listOf(second.copy(modified = 3))
        tree.scan(dao, 40)
        assertEquals(second.uri, dao.songs().single().uri)
        assertEquals(4, tree.reads.size)
    }

    @Test
    fun rescansKeepTheLibraryLinkOnlyForUnchangedFiles() = runTest {
        tree.files["root"] = listOf(first)
        tree.scan(dao, 1)
        val song = dao.songs().single()
        val saved = song.copy(uploadState = UploadState.DUPLICATE, uploadPin = "pin", libraryId = "saved")
        dao.save(saved)
        tree.scan(dao, 2)
        assertEquals(saved, dao.songs().single())
        tree.files["root"] = listOf(first.copy(modified = 5))
        tree.scan(dao, 3)
        assertEquals(song.copy(modified = 5), dao.songs().single())
    }

    @Test
    fun documentIdentitySurvivesTagChangesAndIsScopedToTheTree() = runTest {
        tree.files["root"] = listOf(first)
        tree.metadata = Tags("A", "Singer", "Owner", "Record", 2, 1, 2025, "Pop", 91.5)
        tree.scan(dao, 1)
        val before = dao.songs().single()
        tree.files["root"] = listOf(first.copy(modified = 2))
        tree.metadata = tree.metadata.copy(title = "B", owner = "OWNER", album = "record")
        tree.scan(dao, 2)
        val after = dao.songs().single()
        assertTrue(after.id.startsWith("local:"))
        assertEquals(before.copy(title = "B", owner = "OWNER", album = "record", modified = 2), after)
        tree.tree = "other"
        tree.scan(dao, 3)
        assertNotEquals(before.id, dao.songs().last().id)
        assertEquals(before.albumId, dao.songs().last().albumId)
    }

    @Test
    fun mixedCatalogKeepsNamesSeparateAndFiltersEveryCategory() = runTest {
        tree.files["root"] = listOf(first, second)
        tree.metadata = Tags("Alpha", "Artist", album = "Album", genre = "Pop")
        tree.scan(dao, 1)
        val songs = dao.songs().map { it.track() }
        val phone = DownloadedLibrary.phone(songs)
        val other = songs.first().copy(id = "server", albumId = "album", artistId = "artist", title = "Zulu")
        val library = DownloadedLibrary.phone(listOf(other))
        val mixed = library.withPhone(phone)
        assertEquals(listOf("Alpha", "Alpha", "Zulu"), mixed.tracks().map { it.title })
        assertEquals(2, mixed.artists().size)
        assertEquals(2, mixed.albums().size)
        assertEquals(2, mixed.album(songs.first().albumId)?.tracks)
        assertEquals(3, mixed.search("Artist").tracks.size)
        assertEquals(2, mixed.search("Album").albums.size)
        val filtered = library.withPhone(phone, onlyPhone = true)
        assertEquals(2, filtered.tracks().size)
        assertEquals(1, filtered.albums().size)
        assertEquals(1, filtered.artists().size)
        assertEquals(2, filtered.genreTracks(filtered.genres().single().id).size)
    }

    @Test
    fun offlineAndUnpairedCatalogsKeepPhoneSongsSearchable() = runTest {
        tree.files["root"] = listOf(first)
        tree.scan(dao, 1)
        val phone = DownloadedLibrary.phone(dao.songs().map { it.track() })
        val downloads = DownloadedLibrary.phone(emptyList())
        for (catalog in listOf(downloads.withPhone(phone), null.withPhone(phone))) {
            assertEquals(phone.tracks(), catalog.search("first").tracks)
        }
    }

    private class Tree : PhoneTree {
        override var tree = "tree"
        override val root = "root"
        val files = mutableMapOf<String, List<Document>>()
        var metadata = Tags()
        val reads = mutableListOf<String>()
        override suspend fun children(parent: String, visit: suspend (Document) -> Unit) {
            for (file in files.getValue(parent)) visit(file)
        }
        override fun tags(uri: String): Tags {
            reads.add(uri)
            return metadata
        }
    }

    private class MemoryDao : PhoneDao {
        val rows = mutableMapOf<String, PhoneSong>()
        override suspend fun find(id: String) = rows[id]
        override suspend fun ids(tree: String) = rows.values.filter { it.tree == tree }.map { it.id }
        fun songs() = rows.values.toList()
        override suspend fun page(after: String) = songs().filter { it.id > after }.sortedBy { it.id }.take(256)
        override suspend fun artwork(album: String) = rows.values.filter { it.albumId == album }.map { it.uri }
        override suspend fun save(song: PhoneSong) { rows[song.id] = song }
        override suspend fun delete(ids: List<String>) { ids.forEach(rows::remove) }
        override suspend fun remove(tree: String) = delete(ids(tree))
    }
}
