package com.nickbevers.iglomusic

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingIntentTest {
    @Test
    fun ignoresLinksFromRecentsOrSavedState() {
        val fresh = Intent.FLAG_ACTIVITY_NEW_TASK
        val fromHistory = fresh or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
        assertTrue(shouldAcceptPairingIntent(fresh, restoring = false))
        assertFalse(shouldAcceptPairingIntent(fromHistory, restoring = false))
        assertFalse(shouldAcceptPairingIntent(fresh, restoring = true))
    }
}
