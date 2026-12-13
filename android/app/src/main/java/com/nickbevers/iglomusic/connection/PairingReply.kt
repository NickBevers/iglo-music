package com.nickbevers.iglomusic.connection

import com.nickbevers.iglomusic.library.LibraryAddress
import org.json.JSONObject

internal class PairingReply(val token: String, val library: PairedLibrary? = null)

internal class PairedLibrary(val address: LibraryAddress, val fingerprint: String, val token: String) {
    companion object {
        fun parseOrNull(json: JSONObject): PairedLibrary? = try {
            parse(json)
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun parse(json: JSONObject): PairedLibrary {
            val origin = json.opt("origin") as? String
            require(origin != null && origin.startsWith("https://", ignoreCase = true))
            val address = LibraryAddress.parse(origin)
            val fingerprint = normalizePlayerPin(json.opt("fingerprint") as? String ?: "")
            val token = if (json.has("token")) json.opt("token") as? String else ""
            require(token != null && token.all { it in ' '..'~' })
            return PairedLibrary(address, fingerprint, token)
        }
    }
}
