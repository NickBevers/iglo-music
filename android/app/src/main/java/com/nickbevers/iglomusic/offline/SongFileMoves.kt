package com.nickbevers.iglomusic.offline

import java.io.File
import java.nio.file.Files

internal data class SongFileMove(val oldId: String, val newId: String, val extension: String)

// The journal lets Room's committed rows decide which name survives an interrupted move.
internal class SongFileMoves(private val files: FileStore) {
    private val journal = files.song("moves", "txt").resolveSibling(".song-moves")
    private var needsRecovery = true

    fun move(moves: List<SongFileMove>) {
        if (moves.isEmpty()) return
        needsRecovery = true
        writeMoveFile(journal, moves.joinToString("\n") { "${it.oldId} ${it.newId} ${it.extension}" })
        for (move in moves) {
            moveFileAtomically(files.song(move.oldId, move.extension), files.song(move.newId, move.extension))
        }
    }

    suspend fun recover(
        oldTrackExists: suspend (String) -> Boolean,
        remember: (Map<String, String>) -> Unit,
    ) {
        if (!needsRecovery) return
        if (journal.isRegularFile()) {
            val renamed = buildMap {
                for (line in journal.readLines()) {
                    val (oldId, newId, extension) = line.split(' ')
                    val old = files.song(oldId, extension)
                    val new = files.song(newId, extension)
                    if (oldTrackExists(oldId)) {
                        if (!old.isRegularFile() && new.isRegularFile()) moveFileAtomically(new, old)
                    } else if (new.isRegularFile()) {
                        put(oldId, newId)
                    }
                }
            }
            if (renamed.isNotEmpty()) remember(renamed)
            Files.delete(journal.toPath())
            syncDirectory(journal.parentFile!!)
        }
        needsRecovery = false
    }
}

internal fun writeMoveFile(file: File, contents: String) {
    val temporary = file.resolveSibling("${file.name}.tmp")
    temporary.outputStream().use {
        it.write(contents.encodeToByteArray())
        it.fd.sync()
    }
    moveFileAtomically(temporary, file)
}
