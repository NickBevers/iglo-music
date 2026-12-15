package com.nickbevers.iglomusic.offline.phone

import com.nickbevers.iglomusic.library.UploadState
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.nickbevers.iglomusic.library.foldForSearch
import com.nickbevers.iglomusic.library.model.Track
import java.security.MessageDigest
import java.time.Instant

internal fun String.isPhoneId() = startsWith("local:")

private fun phoneId(vararg parts: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray())
    return "local:" + bytes.take(16).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

@Entity(tableName = "phone_song")
internal data class PhoneSong(
    @PrimaryKey val id: String,
    val tree: String,
    val document: String,
    val uri: String,
    val name: String,
    val size: Long?,
    val modified: Long?,
    val title: String,
    val artist: String,
    val owner: String,
    val album: String,
    val albumId: String,
    val artistId: String,
    val number: Int,
    val disc: Int,
    val year: Int,
    val genre: String,
    val duration: Double,
    val added: Long,
    val uploadPin: String? = null,
    val uploadState: UploadState? = null,
    val libraryId: String? = null,
) {
    fun track() = Track(
        id, name, title, artist, owner, album, albumId, artistId, listOfNotNull(genre.takeIf { it.isNotBlank() }),
        number, disc, year, duration, true, 0.0, size, Instant.ofEpochMilli(added),
    )
}

@Dao
internal interface PhoneDao {
    @Query("SELECT * FROM phone_song WHERE id = :id")
    suspend fun find(id: String): PhoneSong?

    @Query("SELECT id FROM phone_song WHERE tree = :tree")
    suspend fun ids(tree: String): List<String>

    @Query("SELECT * FROM phone_song WHERE id > :after ORDER BY id LIMIT 256")
    suspend fun page(after: String): List<PhoneSong>

    @Query("SELECT uri FROM phone_song WHERE albumId = :album ORDER BY disc, number")
    suspend fun artwork(album: String): List<String>

    @Upsert
    suspend fun save(song: PhoneSong)

    @Query("DELETE FROM phone_song WHERE id IN (:ids)")
    suspend fun delete(ids: List<String>)

    @Query("DELETE FROM phone_song WHERE tree = :tree")
    suspend fun remove(tree: String)
}

internal data class Document(
    val id: String, val uri: String, val name: String, val mime: String, val size: Long?, val modified: Long?,
)

internal data class Tags(
    val title: String = "", val artist: String = "", val owner: String = "", val album: String = "",
    val number: Int = 0, val disc: Int = 0, val year: Int = 0, val genre: String = "", val duration: Double = 0.0,
)

internal interface PhoneTree {
    val tree: String
    val root: String
    suspend fun children(parent: String, visit: suspend (Document) -> Unit)
    fun tags(uri: String): Tags
}

private val audio = setOf("m4a", "mp4", "aac", "opus", "ogg", "oga", "mp3", "flac", "wav", "wma", "aiff", "aif")

internal suspend fun PhoneTree.scan(dao: PhoneDao, now: Long): Boolean {
    var changed = false
    val missing = dao.ids(tree).toMutableSet()
    val pending = ArrayDeque<String>()
    val visited = mutableSetOf<String>()
    pending.add(root)
    while (pending.isNotEmpty()) {
        val parent = pending.removeLast()
        if (!visited.add(parent)) continue
        children(parent) { file ->
            if (file.mime == "vnd.android.document/directory") {
                pending.add(file.id)
                return@children
            }
            if (!file.mime.startsWith("audio/") && file.name.substringAfterLast('.', "").lowercase() !in audio) {
                return@children
            }
            val id = phoneId(tree, file.id)
            missing.remove(id)
            val old = dao.find(id)
            if (old != null && old.size == file.size && old.modified == file.modified && old.name == file.name) {
                return@children
            }
            val tags = tags(file.uri)
            val owner = tags.owner.ifBlank { tags.artist }
            val folded = owner.foldForSearch().trim()
            changed = true
            dao.save(PhoneSong(
                id, tree, file.id, file.uri, file.name, file.size, file.modified,
                tags.title.ifBlank { file.name.substringBeforeLast('.') }, tags.artist, owner, tags.album,
                phoneId("album", folded, tags.album.foldForSearch().trim()), phoneId("artist", folded),
                tags.number, tags.disc, tags.year, tags.genre, tags.duration, old?.added ?: now,
            ))
        }
    }
    // Only prune after every directory returned a complete cursor.
    missing.chunked(500).forEach { dao.delete(it) }
    return changed || missing.isNotEmpty()
}
