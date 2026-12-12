package com.nickbevers.iglomusic.library

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R

sealed class LibraryError(message: String) : Exception(message) {
    class Unreachable : LibraryError("Could not reach the library.")
    class NotALibrary : LibraryError("The address did not return library data.")
    class TrustRequired : LibraryError("Check the library's fingerprint to connect.")
    class KeyChanged(val fingerprint: String) :
        LibraryError("The library's key changed. If you didn't reset the library, don't trust it.")
    class WrongToken : LibraryError("The library token was rejected.")
    class ResponseRead : LibraryError("Could not read the library response.")
    class Server(val code: Int) : LibraryError("The library returned HTTP $code.") {
        internal val retryable: Boolean get() = isRetryableStatus(code)
    }

    @StringRes
    fun stringRes(): Int = when (this) {
        is Unreachable -> R.string.library_unreachable
        is NotALibrary -> R.string.library_not_a_library
        is TrustRequired -> R.string.library_trust_required
        is KeyChanged -> R.string.library_key_changed
        is WrongToken -> R.string.library_wrong_token
        is ResponseRead -> R.string.library_response_read_error
        is Server -> R.string.library_server_error
    }
}

internal fun isRetryableStatus(code: Int): Boolean = code in 500..599 || code == 408 || code == 429
