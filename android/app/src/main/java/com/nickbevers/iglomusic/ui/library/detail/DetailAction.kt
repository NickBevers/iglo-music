package com.nickbevers.iglomusic.ui.library.detail

internal fun detailAction(
    onDetail: ((DetailKind, String) -> Unit)?,
    kind: DetailKind,
    id: String?,
): (() -> Unit)? {
    if (onDetail == null || id.isNullOrBlank()) return null
    return { onDetail(kind, id) }
}
