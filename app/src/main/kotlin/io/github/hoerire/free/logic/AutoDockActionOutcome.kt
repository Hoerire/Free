package io.github.hoerire.free.logic

/**
 * 自动贴边直建贴边浮标时，任务状态迁移失败后的处置。
 *
 * 贴边浮标已加入列表而任务没有迁进贴边浮标态时，窗口与贴边浮标可能同时存在。
 * 处置只看任务此刻是否仍可见，可见性只在迁移失败后读取。
 */
internal object AutoDockActionOutcome {

    /** 任务状态迁移失败后的处置。 */
    enum class FailedMigration {
        /** 撤掉刚加入的贴边浮标，回退「全屏 → 小窗 → 贴边浮标」。 */
        RemoveHandleAndFallBack,

        /** 保留贴边浮标，并按直建成功处理。 */
        KeepHandle,
    }

    /**
     * 任务仍可见说明迁移没有生效：贴边浮标与全屏窗口同时存在，撤掉贴边浮标并回退两步转换。
     * 任务已不可见说明迁移只完成了一半（surface 已隐藏）：贴边浮标是回到该应用的唯一入口，
     * 撤掉后应用无法再次进入，因此保留贴边浮标。
     */
    fun afterMigrationFailed(taskVisible: () -> Boolean): FailedMigration =
        if (taskVisible()) FailedMigration.RemoveHandleAndFallBack else FailedMigration.KeepHandle
}
