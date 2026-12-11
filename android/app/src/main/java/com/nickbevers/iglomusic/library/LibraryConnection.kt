package com.nickbevers.iglomusic.library

import android.content.Context
import android.content.SharedPreferences
import android.net.Network
import com.nickbevers.iglomusic.library.model.Status
import com.nickbevers.iglomusic.library.tls.PinStore
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.secure.KeystoreTokenStore
import com.nickbevers.iglomusic.secure.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class LibraryConnection internal constructor(
    private val preferences: SharedPreferences,
    private val tokenStore: TokenStore,
) {
    constructor(context: Context, tokenStore: TokenStore = KeystoreTokenStore(context)) :
        this(context.getSharedPreferences("library_connection", Context.MODE_PRIVATE), tokenStore)

    private val pins = PinStore(preferences)

    data class Addresses(val home: LibraryAddress?, val away: LibraryAddress?)

    enum class Location { HOME, AWAY }

    sealed interface Result {
        data class Connected(
            val location: Location,
            val address: LibraryAddress,
            val status: Status,
        ) : Result

        data class NeedsTrust(
            val location: Location,
            val address: LibraryAddress,
            val fingerprint: String,
        ) : Result

        data class Failed(val home: LibraryError?, val away: LibraryError?) : Result
    }

    fun addresses(): Addresses = synchronized(lock) {
        Addresses(readAddress(HOME), readAddress(AWAY))
    }

    suspend fun save(
        home: LibraryAddress,
        away: LibraryAddress?,
        token: String? = null,
        fingerprint: String? = null,
    ) {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                ensureActive()
                if (token != null) {
                    if (token.isEmpty()) tokenStore.remove() else tokenStore.write(token)
                }
                val edit = preferences.edit().putString(HOME, home.url).putString(AWAY, away?.url)
                if (fingerprint != null) pins.stage(edit, fingerprint)
                if (addresses() != Addresses(home, away)) edit.remove(LAST_ANSWER)
                edit.apply()
            }
        }
    }

    suspend fun removeToken() = withContext(Dispatchers.IO) {
        synchronized(lock) { tokenStore.remove() }
    }

    fun client(address: LibraryAddress): LibraryClient = LibraryClient(address, tokenStore::read, pins::tls)

    internal fun client(address: LibraryAddress, network: Network): LibraryClient =
        LibraryClient(address, tokenStore::read, pins::tls, network)

    suspend fun resolve(): Result = resolve(homeFirst = false)

    internal suspend fun resolve(homeFirst: Boolean): Result = resolve(homeFirst, null)

    internal suspend fun resolveForPlayback(network: Network): Result {
        if (pins.tls() == null) return Result.Failed(LibraryError.TrustRequired(), null)
        return resolve(homeFirst = false, playbackNetwork = network)
    }

    private suspend fun resolve(homeFirst: Boolean, playbackNetwork: Network?): Result = withContext(Dispatchers.IO) {
        val (savedAddresses, awayFirst) = synchronized(lock) {
            addresses() to (!homeFirst && preferences.getString(LAST_ANSWER, null) == Location.AWAY.name)
        }
        val endpoints = if (playbackNetwork != null) {
            Addresses(savedAddresses.home?.takeIf { it.isEncrypted }, savedAddresses.away?.takeIf { it.isEncrypted })
        } else savedAddresses
        val result = probe(endpoints, awayFirst) { address ->
            if (playbackNetwork == null) client(address) else client(address, playbackNetwork)
        }
        if (result is Result.Connected) {
            synchronized(lock) {
                val answered = result.location.name
                if (addresses() == savedAddresses && preferences.getString(LAST_ANSWER, null) != answered) {
                    preferences.edit().putString(LAST_ANSWER, answered).apply()
                }
            }
        }
        result
    }

    suspend fun test(
        home: LibraryAddress,
        away: LibraryAddress?,
        token: String? = null,
        first: Location = Location.HOME,
        fingerprint: String? = null,
    ): Result {
        val tls by lazy { fingerprint?.let(::PinnedTls) ?: pins.tls() }
        return probe(Addresses(home, away), awayFirst = first == Location.AWAY) { address ->
            LibraryClient(address, { token ?: tokenStore.read() }, { tls })
        }
    }

    private suspend fun probe(
        addresses: Addresses,
        awayFirst: Boolean,
        createClient: (LibraryAddress) -> LibraryClient,
    ): Result {
        val endpoints = listOf(Location.HOME to addresses.home, Location.AWAY to addresses.away)
        var homeError: LibraryError? = null
        var awayError: LibraryError? = null
        for ((location, address) in if (awayFirst) endpoints.asReversed() else endpoints) {
            if (address == null) continue
            try {
                val client = createClient(address)
                val fingerprint = client.probeKey()
                if (fingerprint != null) return Result.NeedsTrust(location, address, fingerprint)
                return Result.Connected(location, address, client.status())
            } catch (error: LibraryError) {
                when (location) {
                    Location.HOME -> homeError = error
                    Location.AWAY -> awayError = error
                }
                if (error is LibraryError.KeyChanged) break
            }
        }
        return Result.Failed(homeError, awayError)
    }

    private fun readAddress(key: String): LibraryAddress? {
        val value = preferences.getString(key, null) ?: return null
        return LibraryAddress.parseOrNull(value)
    }

    private companion object {
        val lock = Any()
        const val HOME = "home"
        const val AWAY = "away"
        const val LAST_ANSWER = "last_answer"
    }
}
