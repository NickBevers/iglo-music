package com.nickbevers.iglomusic.library

import android.content.Context
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import android.content.SharedPreferences
import android.net.Network
import com.nickbevers.iglomusic.connection.PairedLibrary
import com.nickbevers.iglomusic.library.model.Status
import com.nickbevers.iglomusic.library.tls.PinStore
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.secure.KeystoreTokenStore
import com.nickbevers.iglomusic.secure.TokenStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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

    internal fun replacedHome(pairing: PairedLibrary): LibraryAddress? = synchronized(lock) {
        readAddress(HOME)?.takeIf { it != pairing.address || pins.fingerprint() != pairing.fingerprint }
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
                saveLocked(home, away, token, fingerprint)
            }
        }
    }

    internal suspend fun savePairing(pairing: PairedLibrary, draftAway: String?) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            ensureActive()
            // An empty draft clears the away address. A missing draft keeps the saved one.
            val away = if (draftAway == null) readAddress(AWAY) else LibraryAddress.parseOrNull(draftAway)
            // A library offer without a token removes the saved library token.
            saveLocked(pairing.address, away, pairing.token, pairing.fingerprint)
        }
    }

    private fun saveLocked(home: LibraryAddress, away: LibraryAddress?, token: String?, fingerprint: String?) {
        val addressesChanged = addresses() != Addresses(home, away)
        val pinChanged = fingerprint != null && fingerprint != pins.fingerprint()
        if (addressesChanged || pinChanged || token != null) {
            val edit = preferences.edit()
            if (addressesChanged) edit.putString(HOME, home.url).putString(AWAY, away?.url)
            if (pinChanged) pins.stage(edit, checkNotNull(fingerprint))
            if (addressesChanged || pinChanged) edit.remove(LAST_ANSWER)
            // Persist the address and pin before the token, including on retry after a failed commit.
            check(edit.commit()) { "Could not save the library connection." }
        }
        if (token != null) {
            if (token.isEmpty()) tokenStore.remove() else tokenStore.write(token)
        }
    }

    suspend fun removeToken() = withContext(Dispatchers.IO) {
        synchronized(lock) { tokenStore.remove() }
    }

    internal fun uploadPin(): String? = synchronized(lock) {
        pins.fingerprint()?.takeIf { readAddress(HOME)?.isEncrypted == true }
    }

    /** A direct, pinned library connection with a token can upload and delete. */
    internal fun canWrite(): Boolean = synchronized(lock) { uploadPin() != null && tokenStore.has() }

    internal fun uploadPins() = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(uploadPin()) }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(uploadPin())
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    internal fun uploadClient(address: LibraryAddress, pin: String) = LibraryClient(
        address,
        readToken = {
            synchronized(lock) {
                if (uploadPin() != pin) throw LibraryError.TrustRequired()
                tokenStore.read()
            }
        },
        pinnedTls = { synchronized(lock) { pins.tls()?.takeIf { uploadPin() == pin } } },
    )

    fun client(address: LibraryAddress): LibraryClient = LibraryClient(address, tokenStore::read, pins::tls)

    internal fun client(address: LibraryAddress, network: Network): LibraryClient =
        LibraryClient(address, tokenStore::read, pins::tls, network)

    suspend fun resolve(): Result = resolve(homeFirst = false)

    internal suspend fun resolve(homeFirst: Boolean): Result = resolve(homeFirst, null)

    internal suspend fun resolveForPlayback(network: Network): Result {
        if (pins.tls() == null) return Result.Failed(LibraryError.TrustRequired(), null)
        return resolve(homeFirst = false, playbackNetwork = network)
    }

    internal suspend fun resolveUpload(pin: String): Result =
        resolve(homeFirst = true, playbackNetwork = null, uploadPin = pin)

    private suspend fun resolve(
        homeFirst: Boolean, playbackNetwork: Network?, uploadPin: String? = null,
    ): Result = withContext(Dispatchers.IO) {
        val (savedAddresses, awayFirst) = synchronized(lock) {
            addresses() to (!homeFirst && preferences.getString(LAST_ANSWER, null) == Location.AWAY.name)
        }
        val endpoints = if (playbackNetwork != null || uploadPin != null) {
            Addresses(savedAddresses.home?.takeIf { it.isEncrypted }, savedAddresses.away?.takeIf { it.isEncrypted })
        } else savedAddresses
        val result = raceEndpoints(endpoints, awayFirst) { address ->
            when {
                uploadPin != null -> uploadClient(address, uploadPin)
                playbackNetwork != null -> client(address, playbackNetwork)
                else -> client(address)
            }
        }
        if (result is Result.Connected) {
            synchronized(lock) {
                ensureActive()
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
        return testEndpoints(Addresses(home, away), awayFirst = first == Location.AWAY) { address ->
            LibraryClient(address, { token ?: tokenStore.read() }, { tls })
        }
    }

    private suspend fun raceEndpoints(
        addresses: Addresses,
        awayFirst: Boolean,
        createClient: (LibraryAddress) -> LibraryClient,
    ): Result = coroutineScope {
        val endpoints = endpoints(addresses, awayFirst).filter { it.second != null }
        val answers = Channel<Result>(endpoints.size)
        val probes = endpoints.map { (location, address) ->
            launch(start = CoroutineStart.UNDISPATCHED) {
                val target = checkNotNull(address)
                val result = try {
                    val (fingerprint, status) = createClient(target).probeForResolution()
                    if (fingerprint != null) Result.NeedsTrust(location, target, fingerprint)
                    else Result.Connected(location, target, checkNotNull(status))
                } catch (error: LibraryError) {
                    if (location == Location.HOME) Result.Failed(error, null) else Result.Failed(null, error)
                }
                answers.send(result)
            }
        }
        try {
            var home: LibraryError? = null
            var away: LibraryError? = null
            repeat(endpoints.size) {
                val result = answers.receive()
                if (result !is Result.Failed) return@coroutineScope result
                home = result.home ?: home
                away = result.away ?: away
            }
            Result.Failed(home, away)
        } finally {
            probes.forEach { it.cancel() }
        }
    }

    private fun endpoints(addresses: Addresses, awayFirst: Boolean): List<Pair<Location, LibraryAddress?>> {
        val homeAndAway = listOf(Location.HOME to addresses.home, Location.AWAY to addresses.away)
        return if (awayFirst) homeAndAway.asReversed() else homeAndAway
    }

    private suspend fun testEndpoints(
        addresses: Addresses,
        awayFirst: Boolean,
        createClient: (LibraryAddress) -> LibraryClient,
    ): Result {
        var homeError: LibraryError? = null
        var awayError: LibraryError? = null
        for ((location, address) in endpoints(addresses, awayFirst)) {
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
