package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.connection.PlayerOrigin

@ConsistentCopyVisibility
data class LibraryAddress private constructor(val url: String) {
    val isEncrypted: Boolean get() = url.startsWith("https://")

    companion object {
        internal fun parseOrNull(input: String): LibraryAddress? = try {
            parse(input)
        } catch (_: IllegalArgumentException) {
            null
        }

        fun parse(input: String): LibraryAddress = try {
            LibraryAddress(PlayerOrigin.parse(input, bareHostPort = 8792, bareHostScheme = "https").url)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Enter a valid library address.")
        }
    }
}
