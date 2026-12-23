package com.nickbevers.iglomusic.library

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R

/** The answer to a delete from the library. Only DONE means every file is gone. */
enum class LibraryDeleteResult(@get:StringRes val message: Int) {
    DONE(R.string.library_delete_done),
    MISSING(R.string.library_delete_missing),
    CHANGED(R.string.library_delete_changed),
    ALBUM_CHANGED(R.string.library_delete_album_changed),
    SPLIT_ALBUM(R.string.library_delete_split_album),
    PARTIAL(R.string.library_delete_partial),
    NO_TOKEN(R.string.library_delete_no_token),
    WRONG_TOKEN(R.string.library_delete_wrong_token),
}
