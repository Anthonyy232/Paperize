package com.anthonyla.paperize.presentation

import androidx.lifecycle.ViewModelStore
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Runs viewModelScope on a test dispatcher and clears the view models in [store]. */
@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTestRule : TestWatcher() {
    val store = ViewModelStore()

    override fun starting(description: Description) {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    override fun finished(description: Description) {
        store.clear()
        Dispatchers.resetMain()
        unmockkAll()
    }
}
