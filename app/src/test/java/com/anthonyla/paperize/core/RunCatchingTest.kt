package com.anthonyla.paperize.core

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertThrows
import org.junit.Test

class RunCatchingTest {
    @Test
    fun `cancellation propagates instead of becoming a failure`() {
        assertThrows(CancellationException::class.java) {
            runCatchingCancellable { throw CancellationException() }
        }
    }
}
