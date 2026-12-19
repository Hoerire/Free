package io.github.hoerire.free.hook

import android.util.Log
import io.github.hoerire.free.log.ModuleLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.hoerire.free.hook.system.installStep

/**
 * 安装项统一入口的行为：成功时原样执行安装块且不产生日志；失败时只记录失败码与异常，不向外抛出，
 * 也不中断其后的安装项。
 *
 * 日志出口经 [ModuleLog.attach] 注入收集器：`app/build.gradle.kts` 没有开启
 * `unitTests.isReturnDefaultValues`，`android.util.Log` 的方法在 JVM 中抛出「not mocked」异常，
 * 日志不能走到默认出口；注入出口后 [ModuleLog] 不再调用 `android.util.Log`。
 */
class HookInstallStepTest {
    private class Entry(val priority: Int, val code: String, val throwable: Throwable?)

    private val entries = mutableListOf<Entry>()

    @Before
    fun captureLogSink() {
        entries.clear()
        ModuleLog.attach { priority, code, throwable ->
            entries += Entry(priority, code, throwable)
        }
    }

    @Test
    fun 成功路径执行安装块且不产生日志() {
        var installed = false

        installStep("TEST_STEP_INSTALL_FAILED") { installed = true }

        assertTrue(installed)
        assertTrue(entries.isEmpty())
    }

    @Test
    fun 失败路径不抛出并按失败码记录异常() {
        val failure = IllegalStateException("install failed")

        installStep("TEST_STEP_INSTALL_FAILED") { throw failure }

        val entry = entries.single()
        assertEquals(Log.WARN, entry.priority)
        assertEquals("TEST_STEP_INSTALL_FAILED", entry.code)
        assertSame(failure, entry.throwable)
    }

    @Test
    fun 反射异常与链接错误同样只记录不抛出() {
        installStep("TEST_STEP_REFLECTIVE_INSTALL_FAILED") { throw NoSuchMethodException("target") }
        installStep("TEST_STEP_LINKAGE_INSTALL_FAILED") { throw NoSuchMethodError("target") }

        assertEquals(
            listOf("TEST_STEP_REFLECTIVE_INSTALL_FAILED", "TEST_STEP_LINKAGE_INSTALL_FAILED"),
            entries.map { it.code },
        )
    }

    @Test
    fun 一项失败不中断其后的安装项() {
        var installed = false

        installStep("TEST_STEP_FIRST_INSTALL_FAILED") { error("first") }
        installStep("TEST_STEP_SECOND_INSTALL_FAILED") { installed = true }

        assertTrue(installed)
        assertEquals(listOf("TEST_STEP_FIRST_INSTALL_FAILED"), entries.map { it.code })
    }
}
