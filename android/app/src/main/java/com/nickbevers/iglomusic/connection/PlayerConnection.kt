package com.nickbevers.iglomusic.connection

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.library.tls.probeFingerprint
import com.nickbevers.iglomusic.playback.remote.HttpPlayerTransport
import com.nickbevers.iglomusic.secure.KeystoreTokenStore
import com.nickbevers.iglomusic.secure.TokenStore
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class PlayerConnection(
    private val preferences: SharedPreferences,
    private val legacy: SharedPreferences,
    private val tokenStore: TokenStore,
) {
    constructor(
        context: Context,
        tokenStore: TokenStore = KeystoreTokenStore(
            context, "player_token", "iglo_music_player_token", "player token",
        ),
    ) : this(
        context.getSharedPreferences("player_connection", Context.MODE_PRIVATE),
        context.getSharedPreferences(
            LEGACY_LAUNCHER_CLASS.removePrefix("${context.packageName}."),
            Context.MODE_PRIVATE,
        ),
        tokenStore,
    )

    private val target = MutableStateFlow<PlayerTarget?>(null)
    private var loaded = false

    internal val targets = flow {
        load()
        emitAll(target.map { it?.takeIf { it.fingerprint != null } }.distinctUntilChanged())
    }

    data class Settings(val origin: PlayerOrigin?, val fingerprint: String?) {
        val needsPairing: Boolean get() = origin != null && fingerprint == null
    }

    suspend fun settings(): Settings {
        load()
        val current = target.value
        return Settings(current?.origin, current?.fingerprint)
    }

    private suspend fun load() = withContext(Dispatchers.IO) {
        synchronized(lock) { loadSettings() }
    }

    private fun loadSettings() {
        if (loaded) return
        migrate()
        target.value = readTarget()
        loaded = true
    }

    sealed interface TestResult {
        data object Ok : TestResult
        data object Unauthorized : TestResult
        data object Unreachable : TestResult
        data class Other(val code: Int) : TestResult
    }

    suspend fun save(origin: PlayerOrigin, token: String? = null, fingerprint: String? = null) =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                require(origin.isHttps) { "Use HTTPS to pair with the player." }
                val approvedPin = fingerprint?.let(::normalizePlayerPin)
                if (!token.isNullOrEmpty()) {
                    require(validPlayerToken(token)) { "Enter a player token of at least 16 characters on one line." }
                }
                loadSettings()
                val current = target.value
                val samePairing = current != null && current.origin == origin && current.fingerprint != null
                val pin = approvedPin ?: current?.fingerprint?.takeIf { samePairing }
                requireNotNull(pin) { "Trust the player key before saving the address." }
                try {
                    if (!samePairing || token == "") tokenStore.remove()
                    if (!samePairing || pin != preferences.getString(PIN, null) || !token.isNullOrEmpty()) {
                        check(preferences.edit().putString(ORIGIN, origin.url).putString(PIN, pin).commit()) {
                            "Could not save the player address."
                        }
                    }
                    if (!token.isNullOrEmpty()) tokenStore.write(token)
                } finally {
                    val saved = readTarget()
                    if (current?.sameSettingsAs(saved) != true) target.value = saved
                }
            }
        }

    /** Reads the key for user approval without sending a token or an HTTP request. */
    suspend fun probeKey(origin: PlayerOrigin): String? = withContext(Dispatchers.IO) {
        if (!origin.isHttps) return@withContext null
        val address = LibraryAddress.parse(origin.url)
        try {
            probeFingerprint(address, HttpPlayerTransport.TIMEOUT_MS)
        } catch (_: IOException) {
            null
        }
    }

    suspend fun exchangePairingCode(origin: PlayerOrigin, pin: String, code: String): PairingReply =
        HttpPlayerTransport(origin, token = null, tls = PinnedTls(pin)).exchangePairingCode(code)

    suspend fun test(
        origin: PlayerOrigin? = null,
        token: String? = null,
        fingerprint: String? = null,
    ): TestResult {
        if (origin?.isHttps == false) return TestResult.Unreachable
        val pin = fingerprint?.let { readPlayerPin(it) ?: return TestResult.Unreachable }
        if (!token.isNullOrEmpty() && !validPlayerToken(token)) return TestResult.Unauthorized
        load()
        val address = origin ?: target.value?.origin ?: return TestResult.Unreachable
        val current = target.value?.takeIf { it.origin == address }
        val transport = (current ?: PlayerTarget(address, null, null)).transport(token, pin)
        val code = try {
            withTimeoutOrNull(HttpPlayerTransport.TIMEOUT_MS.toLong()) { transport.stateStatus() }
        } catch (_: IOException) {
            null
        }
        return when (code) {
            null -> TestResult.Unreachable
            in 200..299 -> TestResult.Ok
            401 -> TestResult.Unauthorized
            else -> TestResult.Other(code)
        }
    }

    private fun readTarget(): PlayerTarget? {
        val origin = parseSavedOrigin(preferences.getString(ORIGIN, null)) ?: return null
        if (!origin.isHttps) return PlayerTarget(PlayerOrigin.parseForPairing(origin.host), null, null)
        val pin = preferences.getString(PIN, null)?.let(::readPlayerPin)
        return PlayerTarget(origin, pin, pin?.let { tokenStore.read() })
    }

    private fun migrate() {
        if (preferences.getBoolean(MIGRATED, false)) return
        val saved = preferences.getString(ORIGIN, null)
        val origin = migratePlayerOrigin(saved, legacy.getString(ORIGIN, null))
        if (origin?.url != saved && !preferences.edit().putString(ORIGIN, origin?.url).commit()) return
        if (legacy.contains(ORIGIN) || legacy.contains(SIGNED_OUT)) {
            if (!legacy.edit().remove(ORIGIN).remove(SIGNED_OUT).commit()) return
        }
        preferences.edit().putBoolean(MIGRATED, true).apply()
    }

    private companion object {
        val lock = Any()
        // Activity preferences used the launcher class name minus the application ID prefix.
        const val LEGACY_LAUNCHER_CLASS = "com.nickbevers.iglomusic.MainActivity"
        const val ORIGIN = "player_origin"
        const val SIGNED_OUT = "signed_out"
        const val PIN = "player_pin"
        const val MIGRATED = "migrated_origin"
    }
}

internal fun migratePlayerOrigin(saved: String?, legacy: String?): PlayerOrigin? =
    parseSavedOrigin(saved) ?: parseSavedOrigin(legacy)

private fun parseSavedOrigin(value: String?): PlayerOrigin? =
    value?.let { runCatching { PlayerOrigin.parse(it) }.getOrNull() }

internal fun normalizePlayerPin(input: String): String {
    val digits = input.filterNot { it == ' ' || it == ':' }
    require(digits.length == 64 && digits.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }) {
        "Enter the 64 hex digits of the player key fingerprint."
    }
    return digits.uppercase(Locale.ROOT).chunked(4).joinToString(" ")
}

private fun readPlayerPin(input: String): String? =
    runCatching { normalizePlayerPin(input) }.getOrNull()

private fun validPlayerToken(token: String): Boolean =
    token.length >= 16 && token.all { it in ' '..'~' }

internal class PlayerTarget(
    val origin: PlayerOrigin,
    val fingerprint: String?,
    private val token: String?,
) {
    fun transport(tokenOverride: String? = null, fingerprintOverride: String? = null): HttpPlayerTransport {
        val pin = fingerprintOverride ?: fingerprint
        val bearer = tokenOverride ?: token.takeIf { pin == fingerprint }
        return HttpPlayerTransport(origin, bearer, pin?.let(::PinnedTls))
    }

    fun sameSettingsAs(other: PlayerTarget?) =
        other != null && origin == other.origin && fingerprint == other.fingerprint &&
            token.orEmpty() == other.token.orEmpty()
}

internal fun defaultPlayerNetworkChanges(connectivity: ConnectivityManager) = callbackFlow<Network?> {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            trySend(network)
        }

        override fun onLost(network: Network) {
            trySend(null)
        }
    }
    trySend(connectivity.activeNetwork)
    connectivity.registerDefaultNetworkCallback(callback)
    awaitClose { connectivity.unregisterNetworkCallback(callback) }
}.buffer(Channel.CONFLATED).distinctUntilChanged().map { Unit }
