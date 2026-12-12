package com.nickbevers.iglomusic.offline

import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files

// Keep committed moves until the playback queue has saved them.
internal class PendingQueueMoves(
    private val file: File,
    private val warnCorrupt: () -> Unit = {
        Log.w("PendingQueueMoves", "Discarding an invalid playback queue move file.")
    },
) {
    private var pending: Map<String, String>? = null

    @Synchronized
    fun snapshot(): Map<String, String> = pending ?: read().also { pending = it }

    private fun read(): Map<String, String> {
        if (!file.isRegularFile()) return emptyMap()
        val lines = file.readLines()
        return try {
            lines.associate { line ->
                val fields = line.split(' ', limit = 3)
                require(fields.size == 2)
                val (old, new) = fields
                requireSafeFileId(old)
                requireSafeFileId(new)
                old to new
            }
        } catch (_: IllegalArgumentException) {
            try {
                deleteFile()
            } catch (_: IOException) {
                // A later save can still replace the file.
            }
            warnCorrupt()
            emptyMap()
        }
    }

    @Synchronized
    fun add(moves: Map<String, String>) {
        val updated = snapshot().toMutableMap()
        for ((old, new) in moves) {
            updated.replaceAll { _, id -> if (id == old) new else id }
            updated[old] = new
            updated.entries.removeAll { (from, to) -> from == to }
        }
        write(updated)
    }

    @Synchronized
    fun acknowledge(moves: Map<String, String>) {
        val outstanding = snapshot().filterNot { (old, new) -> moves[old] == new }
        write(outstanding)
    }

    private fun write(moves: Map<String, String>) {
        if (moves == pending) return
        if (moves.isEmpty()) {
            deleteFile()
        } else {
            writeMoveFile(file, moves.entries.joinToString("\n") { (old, new) -> "$old $new" })
        }
        pending = moves
    }

    private fun deleteFile() {
        if (Files.deleteIfExists(file.toPath())) syncDirectory(file.parentFile!!)
    }
}
