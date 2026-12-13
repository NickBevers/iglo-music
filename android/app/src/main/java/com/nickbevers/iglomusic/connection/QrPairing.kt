package com.nickbevers.iglomusic.connection

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

internal class QrPairing private constructor(
    val origin: PlayerOrigin,
    val hostPort: String,
    val fingerprint: String,
    val code: String,
) {
    companion object {
        private val fields = setOf("v", "origin", "fp", "code")
        private val hex = Regex("[0-9A-Fa-f]{64}")
        private val crockford = Regex("[0-9A-HJKMNP-TV-Za-hjkmnp-tv-z]{16}")

        fun parse(text: String): QrPairing? = try {
            parseLink(text)
        } catch (_: Exception) {
            null
        }

        private fun parseLink(text: String): QrPairing? {
            val link = URI(text)
            if (link.scheme != "iglomusic" || link.rawAuthority != "pair" ||
                link.rawPath != "" || link.rawFragment != null
            ) return null
            val query = link.rawQuery ?: return null
            val params = mutableMapOf<String, String>()
            for (part in query.split('&')) {
                val name = decode(part.substringBefore('='))
                if (name !in fields) continue
                if (params.put(name, decode(part.substringAfter('=', ""))) != null) return null
            }
            if (params["v"] != "1") return null
            val address = params["origin"] ?: return null
            val target = URI(address)
            if (!target.scheme.equals("https", ignoreCase = true) || target.host == null ||
                target.port !in 1..65535 || target.rawUserInfo != null || target.rawPath != "" ||
                target.rawQuery != null || target.rawFragment != null
            ) return null
            val origin = PlayerOrigin.parseForPairing(address)
            val pin = params["fp"]?.takeIf(hex::matches) ?: return null
            val code = params["code"]?.takeIf(crockford::matches) ?: return null
            return QrPairing(origin, "${origin.host}:${target.port}", normalizePlayerPin(pin), code.uppercase(Locale.ROOT))
        }

        private fun decode(value: String): String = URLDecoder.decode(value, "UTF-8")
    }
}
