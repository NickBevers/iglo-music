package com.nickbevers.iglomusic.playback

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

internal class QueueAvailability(
    private val lookup: suspend (Set<String>) -> Set<String>?,
    private val now: () -> Long,
) {
    private data class Check(val present: Boolean, val retryAt: Long)

    private val checks = MutableStateFlow<Map<String, Check>>(emptyMap())

    fun observe(
        supported: Flow<Set<String>>,
        downloads: Flow<Set<String>>,
        streamingReady: Flow<Boolean>,
    ): Flow<Set<String>> = channelFlow {
        launch {
            val ticks = flow {
                while (true) {
                    emit(Unit)
                    delay(REFRESH_MS)
                }
            }
            combine(supported, downloads, streamingReady, ticks) { ids, downloaded, ready, _ ->
                val online: Set<String> = if (ready) {
                    ids.filterTo(mutableSetOf()) { it !in downloaded && !it.isPhoneId() }
                } else emptySet()
                ids to online
            }.conflate().collect { (ids, online) ->
                val previous = checks.value.filterKeys(ids::contains)
                val due = online.filterTo(mutableSetOf()) { id -> (previous[id]?.retryAt ?: 0) <= now() }
                if (due.isEmpty()) {
                    checks.value = previous
                } else {
                    val found = lookup(due)
                    val retryAt = now() + REFRESH_MS
                    checks.value = previous + due.associateWith { id ->
                        Check(found?.contains(id) ?: (previous[id]?.present != false), retryAt)
                    }
                }
            }
        }
        combine(supported, downloads, checks) { ids, downloaded, known ->
            ids.filterTo(mutableSetOf()) { id -> id !in downloaded && (id.isPhoneId() || known[id]?.present == false) }
        }.distinctUntilChanged().collect { send(it) }
    }

    private companion object {
        const val REFRESH_MS = 60_000L
    }
}
