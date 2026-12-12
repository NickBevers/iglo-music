package com.nickbevers.iglomusic.offline.sync

import androidx.work.WorkInfo.State
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncNowQueueTest {
    @Test
    fun queuedWorkCoalescesEditsAndRunningWorkGetsOneFollowUp() = runBlocking {
        val states = mutableListOf(State.ENQUEUED)
        val enqueues = mutableListOf<Boolean>()
        val queue = SyncNowQueue(states = { states.toList() }) { waitForNetwork ->
            enqueues.add(waitForNetwork)
            states.add(if (State.RUNNING in states) State.BLOCKED else State.ENQUEUED)
        }

        repeat(5) { queue.request(waitForNetwork = true) }
        assertEquals(emptyList<Boolean>(), enqueues)
        states[0] = State.RUNNING
        val requests = List(5) { launch { queue.request(waitForNetwork = true) } }
        requests.forEach { it.join() }
        assertEquals(listOf(true), enqueues)
        assertEquals(listOf(State.RUNNING, State.BLOCKED), states)
    }

    @Test
    fun finishedWorkDoesNotPreventARequest() = runBlocking {
        val checks = mutableListOf<Boolean>()
        val queue = SyncNowQueue(states = { listOf(State.SUCCEEDED, State.CANCELLED) }) { checks.add(it) }
        queue.request(waitForNetwork = true)
        queue.request(waitForNetwork = false)
        assertEquals(listOf(true, false), checks)
    }
}
