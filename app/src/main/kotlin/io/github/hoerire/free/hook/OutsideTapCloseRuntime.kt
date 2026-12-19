package io.github.hoerire.free.hook

import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.OutsideTapCloseModePolicy

/** 当前配置快照的来源；安装时注入，运行时无需持有安装器。 */
@Volatile
internal var outsideTapSettingsSource: (() -> ModuleSettingsSnapshot?)? = null

/** 底部横条点击与关窗复核用的配置快照；尚未注入时不处理（返回 null）。 */
internal fun outsideTapSettings(): ModuleSettingsSnapshot? = outsideTapSettingsSource?.invoke()

/**
 * 关闭小窗的运行时入口：构造各司其职的协作者，并把挂钩的调用转给对应协作者。
 *
 * - [OutsideTapCloseRegionPlanner]：触摸区规划与保护标记；
 * - [OutsideTapCloseStripTap]：底部横条点击；
 * - [OutsideTapClosePointerTracker]：窗外点击手势跟踪；
 * - [OutsideTapCloseWindowCloser]：关窗动作。
 *
 * 协作者共享同一份 [OutsideTapCloseState]。操作都发生在宿主输入线程或主线程上，
 * 跨线程访问的状态由各自容器的锁保护。
 */
internal class OutsideTapCloseRuntime(
    members: OutsideTapCloseMembers,
    onFailure: (String, Throwable) -> Unit,
    private val environmentActive: () -> Boolean,
) {
    private val state = OutsideTapCloseState()
    private val host = OutsideTapCloseHostAccess(members)
    private val ime = OutsideTapCloseImeGuard(members)
    private val closer = OutsideTapCloseWindowCloser(members, host, state, environmentActive)
    private val regions =
        OutsideTapCloseRegionPlanner(members, host, ime, state, environmentActive, onFailure)
    private val strip = OutsideTapCloseStripTap(members, host, environmentActive, closer)
    private val pointers =
        OutsideTapClosePointerTracker(members, host, ime, state, environmentActive)

    /** 配置或环境变化：中止进行中的手势，并按新快照重算所有已知 caption 的触摸区。 */
    fun onSettingsChanged(settings: ModuleSettingsSnapshot) {
        pointers.interruptAll()
        for (caption in state.captionSnapshot()) {
            // 回调线程不定（设置推送/环境兜底在调用方线程同步派发）；
            // caption 属 android.ui 线程，必须 post 回其自身 Handler 重算（与贴边白条同范式）。
            val handler = (caption as? View)?.handler
            if (handler == null) {
                // 未附着窗口：无触摸区可重算；重新附着时宿主会再次触发 updateTouchRegion。
                continue
            }
            handler.post { regions.refreshAfterChange(caption) }
        }
        val protectionWanted =
            OutsideTapCloseModePolicy.protectionWanted(
                environmentActive = environmentActive(),
                zoomInteractionActive = settings.zoomInteractionActive,
                configured = settings.outsideTapCloseMode,
            )
        if (!protectionWanted) {
            state.clearProtection()
        }
    }

    /** 「底部横条」档：处理 FlexibleCaptionView 的触摸分发。 */
    fun handleCaptionTouch(caption: Any, event: MotionEvent) {
        strip.handleCaptionTouch(caption, event)
    }

    /** 记录宿主这次传进来的原始触摸区，后续刷新时用它重新触发计算。 */
    fun rememberIncoming(caption: Any, region: Region) {
        regions.rememberIncoming(caption, region)
    }

    /** 计算本次要写回宿主的触摸区；返回 null 表示这次不改写。 */
    fun planRegion(
        caption: Any,
        incoming: Region,
        settings: ModuleSettingsSnapshot,
    ): OutsideTapCloseTouchPlan? = regions.planRegion(caption, incoming, settings)

    /** 异常兜底：撤销该 caption 的保护标记。 */
    fun dropProtection(caption: Any) {
        regions.dropProtection(caption)
    }

    /** 触摸区已成功写回宿主。 */
    fun confirmProtected(caption: Any, task: Any) {
        regions.confirmProtected(caption, task)
    }

    /** 小窗尺寸稳定后补算一次触摸区。 */
    fun refreshCaptionRegion(controller: Any, task: Any) {
        regions.refreshCaptionRegion(controller, task)
    }

    /** 处理一次全局指针事件；返回「该关哪个任务」，不关时为 null。 */
    fun handleBeforePointer(
        listener: Any,
        event: MotionEvent,
        settings: ModuleSettingsSnapshot,
    ): Any? = pointers.handleBeforePointer(listener, event, settings)

    /** 异常兜底：中止该监听器上进行中的手势。 */
    fun interrupt(listener: Any) {
        pointers.interrupt(listener)
    }

    /** 窗外点击确认后关闭该任务；调用方已做过去抖。 */
    fun handleOutsideTapClose(listener: Any, task: Any) {
        closer.handleOutsideTapClose(listener, task)
    }
}
