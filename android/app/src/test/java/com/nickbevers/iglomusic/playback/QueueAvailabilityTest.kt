package com.nickbevers.iglomusic.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QueueAvailabilityTest {
    @Test
    fun editsOnlyCheckNewIdsAndDoNotCancelAnInFlightLookup() = runTest {
        val ids = MutableStateFlow(setOf("a", "missing"))
        val downloads = MutableStateFlow(emptySet<String>())
        val ready = MutableStateFlow(true)
        val pending = CompletableDeferred<Set<String>>()
        val requests = mutableListOf<Set<String>>()
        val availability = QueueAvailability({ requested ->
            requests += requested
            if (requests.size == 1) pending.await() else requested
        }, { testScheduler.currentTime })
        var missing: Set<String>? = null
        backgroundScope.launch { availability.observe(ids, downloads, ready).collect { missing = it } }
        runCurrent()
        assertEquals(emptySet<String>(), missing)

        ids.value += "new"
        runCurrent()
        assertEquals(listOf(setOf("a", "missing")), requests)
        pending.complete(setOf("a"))
        runCurrent()
        assertEquals(listOf(setOf("a", "missing"), setOf("new")), requests)
        assertEquals(setOf("missing"), missing)

        ids.value -= "a"
        runCurrent()
        assertEquals(2, requests.size)
        downloads.value = setOf("missing")
        runCurrent()
        assertEquals(emptySet<String>(), missing)
    }

    @Test
    fun failedLookupsKeepTheLastResultAndOnlySuccessfulLookupsDimRows() = runTest {
        val ids = MutableStateFlow(setOf("a", "b"))
        val downloads = MutableStateFlow(emptySet<String>())
        val ready = MutableStateFlow(true)
        var response: Set<String>? = null
        var checks = 0
        val availability = QueueAvailability({
            checks++
            response
        }, { testScheduler.currentTime })
        var missing: Set<String>? = null
        backgroundScope.launch { availability.observe(ids, downloads, ready).collect { missing = it } }
        runCurrent()
        assertEquals(emptySet<String>(), missing)

        response = setOf("a")
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(setOf("b"), missing)

        response = null
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(3, checks)
        assertEquals(setOf("b"), missing)

        response = ids.value
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(emptySet<String>(), missing)
    }
}
