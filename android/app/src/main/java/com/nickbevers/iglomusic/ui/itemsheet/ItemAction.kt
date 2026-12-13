package com.nickbevers.iglomusic.ui.itemsheet

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R

internal data class ItemAction(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    val detail: String? = null,
    val destructive: Boolean = false,
    val run: (() -> Unit)?,
)

internal fun queueAddActions(onAdd: ((Boolean) -> Unit)?): List<ItemAction> {
    if (onAdd == null) return emptyList()
    return listOf(
        ItemAction(R.string.local_play_next, R.drawable.ic_item_play_next, run = { onAdd(true) }),
        ItemAction(R.string.local_add_to_queue, R.drawable.ic_item_queue, run = { onAdd(false) }),
    )
}

internal fun saveToPlaylistAction(onSave: (() -> Unit)?) =
    ItemAction(R.string.item_save_to_playlist, R.drawable.ic_sheet_playlist_add, run = onSave)

internal fun songDetailActions(onAlbum: (() -> Unit)?, onArtist: (() -> Unit)?) = buildList {
    if (onAlbum != null) add(ItemAction(R.string.item_go_to_album, R.drawable.ic_download_album, run = onAlbum))
    if (onArtist != null) add(ItemAction(R.string.item_go_to_artist, R.drawable.ic_menu_avatar, run = onArtist))
}
