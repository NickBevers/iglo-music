package com.nickbevers.iglomusic.playback

import androidx.media3.common.Player

internal const val MAX_QUEUE_TRACKS = 10_000

internal class QueueLimitExceeded : IllegalArgumentException()

internal class QueueEditor(
    private val player: Player,
    private val order: QueueOrder,
    private val skippedSlots: MutableSet<Int>,
    private val failedSlots: MutableSet<Int>,
    private val slotAt: (Int) -> Int,
    private val playAt: (Int) -> Unit,
    private val markStopped: () -> Unit,
) {
    fun checkCapacity(edit: QueueEdit, added: Int) {
        val retained = if (edit == QueueEdit.ADD) player.mediaItemCount else 0
        if (added > MAX_QUEUE_TRACKS - retained) throw QueueLimitExceeded()
    }

    fun removeAt(index: Int) {
        val current = player.currentMediaItemIndex
        val count = player.mediaItemCount
        require(index in 0 until count)
        val selection = selectionAfterRemoval(index, current, count, player.repeatMode == Player.REPEAT_MODE_ALL)
        val slot = slotAt(index)
        order.remove(slot)
        skippedSlots.remove(slot)
        failedSlots.remove(slot)
        if (index == current && !selection.play) player.pause()
        player.removeMediaItem(index)
        if (index != current) return
        if (selection.play) {
            playAt(selection.index)
        } else {
            markStopped()
            player.stop()
            if (selection.index >= 0) player.seekToDefaultPosition(selection.index)
        }
    }

    fun clear() {
        player.pause()
        player.stop()
        player.clearMediaItems()
        markStopped()
        order.clear()
        skippedSlots.clear()
        failedSlots.clear()
    }
}
