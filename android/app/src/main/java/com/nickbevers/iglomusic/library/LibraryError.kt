package com.nickbevers.iglomusic.library

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R

sealed class LibraryError(message: String) : Exception(message) {
    class Unreachable : LibraryError("Could not reach the library.")
    class NotALibrary : LibraryError("The address did not return library data.")
    class WrongToken : LibraryError("The library token was rejected.")
    class Server(val code: Int) : LibraryError("The library returned HTTP $code.")

    @StringRes
    fun stringRes(): Int = when (this) {
        is Unreachable -> R.string.library_unreachable
        is NotALibrary -> R.string.library_not_a_library
        is WrongToken -> R.string.library_wrong_token
        is Server -> R.string.library_server_error
    }
}
