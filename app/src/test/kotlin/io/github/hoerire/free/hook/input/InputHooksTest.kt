package io.github.hoerire.free.hook.input

import org.junit.Assert.*
import org.junit.Test
import io.github.hoerire.free.hook.input.InputEventCompletionGuard

// ==== 来源：hook/InputEventCompletionGuardTest.kt ====
class InputEventCompletionGuardTest {
    @Test fun successfulCompletionAllowsSuppressionOncePerEvent() {
        val guard = InputEventCompletionGuard { fail("Unexpected completion failure") }
        var finished = 0
        repeat(3) { assertTrue(guard.tryFinish { finished++ }) }
        assertEquals(3, finished)
        assertFalse(guard.disabled)
    }

    @Test fun runtimeFailureReturnsEventToSystemAndDisablesFurtherCompletion() {
        verifyFailure(IllegalStateException("Receiver unavailable"))
    }

    @Test fun missingRuntimeApiReturnsEventToSystemAndDisablesFurtherCompletion() {
        verifyFailure(NoSuchMethodError("finishInputEvent"))
    }

    private fun verifyFailure(error: Throwable) {
        var reported: Throwable? = null
        var attempts = 0
        val guard = InputEventCompletionGuard { reported = it }
        assertFalse(guard.tryFinish { attempts++; throw error })
        assertTrue(guard.disabled)
        assertSame(error, reported)
        // 失败事件与后续事件都必须走系统回调，不能再次吞掉或重复结算。
        assertFalse(guard.tryFinish { attempts++ })
        assertEquals(1, attempts)
    }
}
