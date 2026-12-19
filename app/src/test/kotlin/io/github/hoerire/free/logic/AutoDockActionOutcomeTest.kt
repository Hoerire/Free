package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.window.AutoDockActionOutcome.FailedMigration
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.window.AutoDockActionOutcome

class AutoDockActionOutcomeTest {

    @Test
    fun visibleTaskLosesItsFloatHandleAndFallsBack() {
        // 窗口仍可见：贴边浮标与全屏窗口同时存在，撤掉贴边浮标并回退两步转换。
        assertEquals(
            FailedMigration.RemoveHandleAndFallBack,
            AutoDockActionOutcome.afterMigrationFailed { true },
        )
    }

    @Test
    fun hiddenTaskKeepsItsFloatHandle() {
        // 迁移只完成了一半：贴边浮标是回到该应用的唯一入口，不能撤。
        assertEquals(
            FailedMigration.KeepHandle,
            AutoDockActionOutcome.afterMigrationFailed { false },
        )
    }

    @Test
    fun visibilityIsReadExactlyOnce() {
        var reads = 0
        AutoDockActionOutcome.afterMigrationFailed {
            reads++
            false
        }
        assertEquals(1, reads)
    }
}
