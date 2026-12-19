package io.github.hoerire.free.window

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner

/**
 * 浮层的生命周期与状态保存注册表：Compose 的组合要求视图树里有 LifecycleOwner 与 SavedStateRegistryOwner。
 *
 * 清理按「停止、释放组合、销毁」的顺序执行。某一步抛出异常不中断后续步骤，
 * 全部异常汇总成一个返回给调用方。
 *
 * @param owner 视图；注册表以它作为生命周期与状态保存的持有者。
 */
internal class CornerRadialOverlayLifecycle(
    owner: LifecycleOwner,
    savedStateOwner: SavedStateRegistryOwner,
) {
    private val registry = LifecycleRegistry(owner)
    private val savedStateController = SavedStateRegistryController.create(savedStateOwner)

    val lifecycle: Lifecycle
        get() = registry

    val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    /** 附上状态保存注册表并恢复空状态；在视图把自己登记为视图树的持有者之前调用。 */
    fun attachSavedState() {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
    }

    /** 进入 CREATED；在视图把自己登记为视图树的持有者之后调用。 */
    fun onCreate() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    /** 进入 STARTED；已经处于 STARTED 或更晚的状态时不重复迁移。 */
    fun start() {
        if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    }

    /**
     * 停止、释放组合并销毁。
     *
     * @param releaseComposition 释放 Compose 组合，由视图提供。
     */
    fun dispose(releaseComposition: () -> Unit): Throwable? {
        var failure: Throwable? = null
        fun attempt(step: () -> Unit) {
            try {
                step()
            } catch (caught: RuntimeException) {
                failure = mergeCleanupFailure(failure, caught)
            } catch (error: LinkageError) {
                failure = mergeCleanupFailure(failure, error)
            }
        }
        attempt {
            if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
        }
        attempt(releaseComposition)
        attempt {
            if (registry.currentState != Lifecycle.State.DESTROYED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
        }
        return failure
    }

    /** 合并清理过程中的异常：已有异常时把后来的异常挂为 suppressed。 */
    private fun mergeCleanupFailure(
        current: Throwable?,
        next: Throwable,
    ): Throwable =
        current?.also { previous -> previous.addSuppressed(next) } ?: next
}
