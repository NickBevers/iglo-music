package com.nickbevers.iglomusic.playback

import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

@UnstableApi
internal class QueueTrackMoves(private val player: Player) {
    private data class Deferred(val slot: Int, val oldId: String, val newId: String)

    @Volatile private var deferred: Deferred? = null

    fun remap(ids: Map<String, String>) {
        val previous = deferred
        var waiting: Deferred? = null
        for (index in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(index)
            val slot = item.queueSlot()
            val old = item.mediaId
            val persisted = previous?.takeIf { it.slot == slot && it.oldId == old }?.newId ?: old
            val new = ids[persisted] ?: persisted
            if (new == old) continue
            if (index == player.currentMediaItemIndex) {
                waiting = Deferred(slot, old, new)
            } else {
                player.replaceMediaItem(index, item.playbackTrack().copy(id = new).mediaItem(slot))
            }
        }
        deferred = waiting
    }

    fun readyToReplace(): Boolean {
        val move = deferred ?: return false
        return player.currentMediaItem?.queueSlot() != move.slot
    }

    fun savedId(slot: Int, id: String): String =
        deferred?.takeIf { it.slot == slot && it.oldId == id }?.newId ?: id

    fun replacementSource(id: String): String? = deferred?.takeIf { it.oldId == id }?.newId
}
