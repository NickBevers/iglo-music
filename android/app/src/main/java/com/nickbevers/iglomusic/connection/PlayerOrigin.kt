package com.nickbevers.iglomusic.connection

import java.net.URI
import java.util.Locale

/** A player origin. Only this public address is kept between app launches. */
@ConsistentCopyVisibility
data class PlayerOrigin private constructor(val url: String) {
    private val uri get() = URI(url)

    /** The host alone, without the scheme or the port. */
    val host: String get() = uri.host

    val isHttps: Boolean get() = url.startsWith("https://")

    fun contains(address: String): Boolean = runCatching {
        val candidate = URI(address)
        candidate.rawUserInfo == null &&
            candidate.scheme.equals(uri.scheme, ignoreCase = true) &&
            candidate.host.equals(uri.host, ignoreCase = true) &&
            effectivePort(candidate) == effectivePort(uri)
    }.getOrDefault(false)

    companion object {
        fun parseForPairing(input: String): PlayerOrigin =
            parse(input, bareHostPort = 8793, bareHostScheme = "https").also {
                require(it.isHttps) { "Use HTTPS to pair with the player." }
            }

        fun parse(input: String, bareHostPort: Int = 8791, bareHostScheme: String = "http"): PlayerOrigin {
            val value = input.trim()
            require(value.isNotEmpty()) { "Enter the address of your player." }
            require(value.none { it.isWhitespace() || it == '\\' || it == '%' }) {
                "Use a host name or IP address without spaces or encoded characters."
            }
            val explicitScheme = value.contains("://")
            val uri = try {
                URI(if (explicitScheme) value else "$bareHostScheme://$value")
            } catch (_: Exception) {
                throw IllegalArgumentException("Enter a valid address. Put IPv6 addresses in square brackets.")
            }
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            require(scheme == "http" || scheme == "https") { "Use HTTP or HTTPS." }
            require(uri.rawUserInfo == null && !uri.rawAuthority.orEmpty().contains('@')) {
                "Leave usernames and passwords out of the address. Enter a player token on the music page."
            }
            require(uri.rawQuery == null && uri.rawFragment == null && uri.rawPath.orEmpty() in listOf("", "/")) {
                "Enter only the player address and optional port, without a path, query or fragment."
            }
            val host = uri.host?.lowercase(Locale.ROOT)
            require(!host.isNullOrEmpty()) { "Enter a valid host name or IP address." }
            require(host.startsWith('[') || host.matches(Regex("[a-z0-9](?:[a-z0-9.-]*[a-z0-9.])?"))) {
                "Enter a valid host name or IP address."
            }
            require(!uri.rawAuthority.orEmpty().endsWith(':') && (uri.port == -1 || uri.port in 1..65535)) {
                "Use a port between 1 and 65535."
            }
            val port = if (uri.port == -1 && !explicitScheme) bareHostPort else uri.port
            val defaultPort = if (scheme == "https") 443 else 80
            val suffix = if (port == -1 || port == defaultPort) "" else ":$port"
            return PlayerOrigin("$scheme://$host$suffix/")
        }

        private fun effectivePort(uri: URI): Int =
            if (uri.port != -1) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
    }
}
