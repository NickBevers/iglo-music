package com.nickbevers.iglomusic.ui.playerconnect

import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.connection.PlayerConnectionTest.MemoryPreferences
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.secure.FakeTokenStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerConnectViewModelTest {
    @Test
    fun savesOnlyWhenTheTestSucceeds() = runTest {
        val rig = Rig(this)
        rig.test()
        assertEquals(PlayerConnectViewModel.State.Saved, rig.model.state.value)
        assertEquals(listOf("https://pi.local:8793/" to LIBRARY_PIN), rig.saved)
    }

    @Test
    fun mapsUnauthorizedAndTimeoutToTheirOwnErrors() = runTest {
        val denied = Rig(this, result = PlayerConnection.TestResult.Unauthorized)
        denied.test()
        assertEquals(PlayerConnectViewModel.State.Error(PlayerConnectViewModel.Problem.TOKEN), denied.model.state.value)
        assertTrue(denied.saved.isEmpty())

        val unreachable = Rig(this, result = PlayerConnection.TestResult.Unreachable, presented = null)
        unreachable.test()
        assertEquals(
            PlayerConnectViewModel.State.Error(PlayerConnectViewModel.Problem.UNREACHABLE),
            unreachable.model.state.value,
        )
        assertTrue(unreachable.saved.isEmpty())
    }

    @Test
    fun aDifferentKeyNeedsConfirmationAndFirstSeenKeyIsTestedOnlyAfterConfirmation() = runTest {
        val key = "BBBB ".repeat(16).trim()
        val origin = PlayerOrigin.parseForPairing("pi.local")
        val mismatch = Rig(
            this, settings = PlayerConnection.Settings(origin, LIBRARY_PIN),
            result = PlayerConnection.TestResult.Unreachable, presented = key,
        )
        mismatch.test(pin = "")
        val change = mismatch.model.state.value as PlayerConnectViewModel.State.NeedsTrust
        assertTrue(change.changed)
        assertEquals(key, change.pin)
        assertTrue(mismatch.saved.isEmpty())

        val firstSeen = Rig(this)
        firstSeen.test(pin = "")
        val trust = firstSeen.model.state.value as PlayerConnectViewModel.State.NeedsTrust
        assertEquals(false, trust.changed)
        assertTrue(firstSeen.tests.isEmpty())
        firstSeen.model.trustKey()
        runCurrent()
        assertEquals(PlayerConnectViewModel.State.Saved, firstSeen.model.state.value)
        assertEquals(listOf(LIBRARY_PIN), firstSeen.tests)
    }

    @Test
    fun aMismatchedTypedFingerprintCannotBeOverridden() = runTest {
        val key = "BBBB ".repeat(16).trim()
        val origin = PlayerOrigin.parseForPairing("pi.local")
        val rig = Rig(
            this, settings = PlayerConnection.Settings(origin, LIBRARY_PIN),
            result = PlayerConnection.TestResult.Unreachable, presented = key,
        )
        rig.test(pin = LIBRARY_PIN)
        val mismatch = PlayerConnectViewModel.State.Error(PlayerConnectViewModel.Problem.PIN_MISMATCH)
        assertEquals(mismatch, rig.model.state.value)
        rig.model.trustKey()
        runCurrent()
        assertEquals(mismatch, rig.model.state.value)
        assertEquals(listOf(LIBRARY_PIN), rig.tests)
        assertTrue(rig.saved.isEmpty())
    }

    @Test
    fun prefillsTheMigratedHttpsAddressAndLeavesPinEmpty() = runTest {
        val address = PlayerOrigin.parseForPairing("old-pi.local")
        val rig = Rig(this, settings = PlayerConnection.Settings(address, null))
        runCurrent()
        assertEquals("https://old-pi.local:8793/", rig.model.settings.value?.origin?.url)
        assertNull(rig.model.settings.value?.fingerprint)
        assertEquals(true, rig.model.settings.value?.needsPairing)
    }

    private class Rig(
        private val scope: TestScope,
        settings: PlayerConnection.Settings = PlayerConnection.Settings(null, null),
        result: PlayerConnection.TestResult = PlayerConnection.TestResult.Ok,
        presented: String? = LIBRARY_PIN,
    ) {
        val saved = mutableListOf<Pair<String, String?>>()
        val tests = mutableListOf<String?>()
        val model = PlayerConnectViewModel(
            { settings }, { presented }, { _, _, pin -> tests.add(pin); result },
            { origin, _, pin -> saved.add(origin.url to pin) }, scope.backgroundScope,
            library = LibraryConnection(MemoryPreferences().prefs, FakeTokenStore()),
            exchangeCode = { _, _, _ -> error("Unexpected QR exchange") },
        )

        fun test(pin: String = LIBRARY_PIN) {
            scope.runCurrent()
            model.test("pi.local", null, pin)
            scope.runCurrent()
        }
    }
}
