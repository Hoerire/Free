package io.github.hoerire.free.bubble

import android.os.Handler
import android.view.View
import io.github.hoerire.free.logic.BubbleTimeoutRules

/**
 * 气泡视图的事件接线：把 [BubbleSurfaceView] 的点击、滑动、拖动、位置与屏幕方向变化
 * 接到队首状态机、堆叠与内容卡。
 *
 * 回调只在视图仍然是当前的气泡窗口时生效，已经被替换或卸下的旧视图不得再改动状态。
 * 视图自身的到点收起由 [BubbleSurfaceView] 执行，这里只提供到点校验与收起通知的接线。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorViewCallbacks(private val access: BubbleCoordinatorAccess) {
    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val handler: Handler get() = access.handler
    private val settings: BubbleSettings get() = access.currentSettings
    private val placement: BubblePlacementStore get() = access.placement

    /** 挂上气泡视图的全部回调。 */
    fun wire(bubble: BubbleSurfaceView) {
        // 「只通知」模式下到点必须照常生效：该气泡既不接收触摸也无法拖动，一旦错过到点就再也无法收回，
        // 因此校验只看「屏幕是否可用」。这里按队首实时求值，设置中途切换也能跟上。
        bubble.setAutoDismissValidator {
            BubbleTimeoutRules.autoDismissAllowed(
                autoDismiss = settings.autoDismiss,
                headNoticeOnly = access.noticeOnlyFor(queue.head),
                screenSuspended = access.isScreenSuspended,
            )
        }
        bubble.setOnClickAction {
            if (windows.bubble !== bubble) return@setOnClickAction
            // 存在多个气泡时，点按先原地展开堆叠供用户选择；只有一个时直接打开。
            if (queue.size > 1) access.expandStack() else access.activateHead(burst = true)
        }
        bubble.setOnSwipeListener { up ->
            if (windows.bubble !== bubble) return@setOnSwipeListener
            if (up) {
                access.expandStack()
            } else {
                access.dismissHeadBySwipe()
            }
        }
        bubble.setOnLongPressAction {
            if (windows.bubble === bubble) access.expandStack()
        }
        bubble.setOnExpandGestureAction {
            if (windows.bubble === bubble) access.expandStack()
        }
        bubble.setOnDismissingAction { access.onBubbleDismissing(bubble) }
        bubble.setOnDismissedAction { access.onBubbleDismissed(bubble) }
        bubble.setOnPositionChangedListener { isLandscapeNow, x, y, dock ->
            // 只有浮动位置才作为下一条气泡的落点；贴边收起、拖到边缘不覆盖它。
            if (dock == 0) {
                // 回调里的 x、y 是百分比，只能写入落点存储；运行位置必须是像素，
                // 统一从 getWindowBounds() 取，不得把百分比当作像素使用。
                placement.persist(isLandscapeNow, x, y)
                access.rememberPosition(bubble)
            }
            if (windows.bubble === bubble &&
                BubblePreviewPolicy.shouldReplayWhenDocked(
                    edgeOnly = settings.previewEdgeOnly,
                    docked = dock != 0,
                    previewVisible = windows.preview != null,
                    previewEligible = queue.head?.previewEligible == true,
                )
            ) {
                // 「贴边浮层」只在气泡进入贴边时补弹内容卡；离开贴边不收回正在展示的内容卡。
                access.showPreview()
            }
        }
        bubble.setOnDragStartedAction {
            access.dismissStack()
            bubble.setStackExpanded(false)
            bubble.visibility = View.VISIBLE
            access.dismissPreview(animated = true)
        }
        bubble.setOnBottomDismissAction { access.dismissForBottomDrop() }
        bubble.setOnConfigurationChangedAction {
            // 旧方向的运行位置作废：新方向读取落点存储里的默认位置。
            access.forgetRuntimePosition()
            val current = queue.head
            access.dismissPreview(animated = false)
            if (current != null && windows.bubble === bubble && !access.isScreenSuspended &&
                !access.isTransitioning
            ) {
                handler.postDelayed({
                    if (windows.bubble === bubble && queue.head?.identity == current.identity &&
                        windows.preview == null
                    ) {
                        access.showPreview()
                    }
                }, ROTATE_PREVIEW_DELAY_MS)
            }
        }
        bubble.setOnLayoutChangedAction {
            windows.preview?.let { preview ->
                if (windows.bubble === bubble) {
                    runCatching { preview.updateAnchor(bubble.previewAnchorBounds()) }
                }
            }
        }
    }

    private companion object {
        /** 屏幕方向切换后到重新尝试展示内容卡的延迟。 */
        const val ROTATE_PREVIEW_DELAY_MS = 110L
    }
}
