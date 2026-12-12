package com.nickbevers.iglomusic.offline

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ

interface FileStore {
    // Writers create the parent folder before opening a file.
    fun song(trackId: String, extension: String): File
    fun partialSong(trackId: String, extension: String): File
    fun cover(albumId: String, size: Int): File
    fun spaceUsed(): Long
    suspend fun removeOrphans(
        keepSong: suspend (String) -> Boolean,
        keepCover: suspend (String) -> Boolean,
    ): Boolean
}

class OfflineFileStore(filesDir: File) : FileStore {
    private val songs = filesDir.resolve("songs")
    private val covers = filesDir.resolve("covers")

    override fun song(trackId: String, extension: String): File {
        requireSafeFileId(trackId)
        require(extensionPattern.matches(extension)) { "Invalid song extension." }
        return songs.resolve("$trackId.$extension")
    }

    override fun partialSong(trackId: String, extension: String): File {
        val finalFile = song(trackId, extension)
        return songs.resolve("${finalFile.name}.part")
    }

    override fun cover(albumId: String, size: Int): File {
        requireSafeFileId(albumId)
        require(size in coverSizes) { "Invalid offline cover size." }
        return covers.resolve("$albumId-$size.jpg")
    }

    override fun spaceUsed(): Long = bytesIn(songs) + bytesIn(covers)

    override suspend fun removeOrphans(
        keepSong: suspend (String) -> Boolean,
        keepCover: suspend (String) -> Boolean,
    ): Boolean {
        val songsRemoved = removeOrphans(songs, keepSong)
        val coversRemoved = removeOrphans(covers, keepCover)
        return songsRemoved || coversRemoved
    }

    private suspend fun removeOrphans(folder: File, keep: suspend (String) -> Boolean): Boolean {
        var removed = false
        for (file in folder.listFiles().orEmpty()) {
            val path = file.toPath()
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || keep(file.name)) continue
            try {
                if (Files.deleteIfExists(path)) removed = true
            } catch (_: IOException) {
                // Try again on the next run.
            }
        }
        return removed
    }

    private fun bytesIn(folder: File): Long = folder.listFiles().orEmpty().sumOf { file ->
        if (file.isRegularFile()) file.length() else 0L
    }
}

internal val coverSizes = listOf(320, 600)

private val idPattern = Regex("[A-Za-z0-9_-]{1,200}")
private val extensionPattern = Regex("[A-Za-z0-9]{1,24}")

internal fun requireSafeFileId(id: String) {
    require(idPattern.matches(id)) { "Invalid offline file ID." }
}

internal fun songExtension(path: String): String =
    path.substringAfterLast('/').substringAfterLast('.', "")
        .lowercase().takeIf(extensionPattern::matches) ?: "bin"

internal fun File.isRegularFile(): Boolean =
    Files.isRegularFile(toPath(), LinkOption.NOFOLLOW_LINKS)

internal fun File.coverPartial(): File = resolveSibling("$name.part")

internal fun moveFileAtomically(from: File, to: File) {
    Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    syncDirectory(to.parentFile!!)
}

internal fun syncDirectory(directory: File) {
    try {
        FileChannel.open(directory.toPath(), READ).use { it.force(true) }
    } catch (_: IOException) {
        // Some platforms do not allow syncing a directory.
    }
}
