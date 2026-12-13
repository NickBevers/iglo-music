package com.nickbevers.iglomusic.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
internal fun runViewModelTest(test: suspend ViewModelTestScope.() -> Unit) {
    val dispatcher = StandardTestDispatcher()
    Dispatchers.setMain(dispatcher)
    try {
        runTest(dispatcher) {
            val scope = ViewModelTestScope(this)
            try {
                scope.test()
            } finally {
                scope.cancelAndJoinViewModels()
            }
        }
    } finally {
        Dispatchers.resetMain()
    }
}

internal class ViewModelTestScope(val testScope: TestScope) {
    private val jobs = mutableListOf<Job>()

    fun <T : ViewModel> T.track(): T = apply { jobs.add(viewModelScope.coroutineContext.job) }

    suspend fun cancelAndJoinViewModels() = withContext(NonCancellable) {
        jobs.forEach { it.cancel() }
        jobs.joinAll()
    }
}
