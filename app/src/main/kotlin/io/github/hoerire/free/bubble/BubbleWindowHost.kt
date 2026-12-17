package io.github.hoerire.free.bubble

import android.graphics.Rect

/**
 * 窗口宿主：**唯一**持有三类浮层引用的地方。
 *
 * 职责只有“同一时刻每类窗口最多一个”和“任何 WMS 异常不外抛”。气泡的显示时机、
 * 队列语义、点击行为都在 Coordinator 里——这里不判断业务，只保证装/卸幂等。
 */
internal class BubbleWindowHost(private val logger: (code: String, throwable: Throwable?) -> Unit) {
    private var bubbleView: BubbleSurfaceView? = null
    private val stackSlot = BubbleOverlaySlot<BubbleStackOverlay>()
    private var previewView: NotificationPreviewView? = null

    val bubble: BubbleSurfaceView? get() = bubbleView
    val stack: BubbleStackOverlay? get() = stackSlot.current
    val preview: NotificationPreviewView? get() = previewView

    fun showBubble(
        view: BubbleSurfaceView,
        timeoutSeconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean,
        noticeOnly: Boolean,
    ): Boolean {
        if (bubbleView != null && bubbleView !== view) {
            runCatching { bubbleView?.dismiss() }
        }
        val shown =
            runCatching {
                view.show(timeoutSeconds, dimOnTimeout, dismissOnTimeout, noticeOnly)
            }.getOrElse {
                logger("BUBBLE_WINDOW_ADD_FAILED", it)
                false
            }
        bubbleView = if (shown) view else null
        return shown
    }

    fun forgetBubble(view: BubbleSurfaceView) {
        if (bubbleView === view) bubbleView = null
    }

    fun showStack(overlay: BubbleStackOverlay): Boolean {
        val existing = stackSlot.remove()
        if (existing != null && existing !== overlay) {
            runCatching { existing.dismiss() }
        }
        val shown =
            runCatching { overlay.show() }.getOrElse {
                logger("BUBBLE_STACK_SHOW_FAILED", it)
                false
            }
        if (shown) stackSlot.install(overlay)
        return shown
    }

    /** 展开列表里被打开的那一颗：从这一排里拿掉，剩下的重新排位。 */
    fun removeStackItem(index: Int) {
        stackSlot.current?.removeItem(index)
    }

    /** 堆叠行自行收起后清掉宿主引用；只有仍是当前视图（或已由 dismissStack 清空）才处理。 */
    fun acceptsStackCollapse(overlay: BubbleStackOverlay): Boolean =
        stackSlot.acceptsCollapse(overlay)

    fun forgetStack(overlay: BubbleStackOverlay) {
        stackSlot.forget(overlay)
    }

    fun dismissStack() {
        val overlay = stackSlot.remove() ?: return
        runCatching { overlay.dismiss() }
    }

    fun showPreview(overlay: NotificationPreviewView, anchor: Rect, position: Int): Boolean {
        val shown =
            runCatching { overlay.show(anchor, position) }.getOrElse {
                logger("BUBBLE_PREVIEW_SHOW_FAILED", it)
                false
            }
        previewView = if (shown) overlay else null
        return shown
    }

    fun forgetPreview(overlay: NotificationPreviewView) {
        if (previewView === overlay) previewView = null
    }

    fun dismissPreview(animated: Boolean) {
        val overlay = previewView ?: return
        previewView = null
        runCatching {
            if (animated) overlay.dismiss() else overlay.removeImmediately()
        }
    }
}
