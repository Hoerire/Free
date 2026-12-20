package io.github.hoerire.free.log

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// ==== 来源：log/LogPolicyTest.kt ====
/** 本地诊断日志闸门：只有诊断模式开启时才采集/落盘，关闭时不保存任何日志，开启→关闭时清空历史。 */
class LogPolicyTest {
    @Test
    fun 诊断模式开启时正常采集落盘() {
        assertTrue(LogPolicy.shouldStore(verboseEnabled = true))
    }

    @Test
    fun 诊断模式关闭时完全不落盘() {
        assertFalse(LogPolicy.shouldStore(verboseEnabled = false))
    }

    @Test
    fun 仅在诊断模式开启切到关闭时清空历史日志() {
        assertTrue(LogPolicy.shouldClearHistory(verboseBefore = true, verboseAfter = false))
        assertFalse(LogPolicy.shouldClearHistory(verboseBefore = false, verboseAfter = false))
        assertFalse(LogPolicy.shouldClearHistory(verboseBefore = true, verboseAfter = true))
        assertFalse(LogPolicy.shouldClearHistory(verboseBefore = false, verboseAfter = true))
    }
}
