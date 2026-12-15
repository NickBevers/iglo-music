package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.R

internal enum class UploadState(val message: Int) {
    QUEUED(R.string.upload_queued),
    UPLOADING(R.string.upload_busy),
    DONE(R.string.upload_done),
    DUPLICATE(R.string.upload_duplicate),
    BAD_NAME(R.string.upload_bad_name),
    WRONG_TOKEN(R.string.upload_pair),
    NO_TOKEN(R.string.upload_no_token),
    NAME_TAKEN(R.string.upload_name_taken),
    TOO_BIG(R.string.upload_too_big),
    BAD_FORMAT(R.string.upload_format),
    SERVER(R.string.upload_server),
    FILE(R.string.upload_file),
    INVALID_RESPONSE(R.string.library_not_a_library),
}

internal data class UploadResult(val state: UploadState, val trackId: String? = null)
