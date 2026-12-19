package io.github.hoerire.free.bubble

import android.content.Context
import android.os.Handler

/**
 * 内容卡：在气泡旁挂载通知内容浮层，并让锚点跟随气泡。
 *
 * 是否展示由 [BubblePreviewPolicy] 的门禁决定，这里只读取运行期状态、构造视图并处理点击与收回。
 *
 * @param access 协调器提供的共享状态与动作入口。
 */
internal class BubbleCoordinatorPreview(
    private val context: Context,
    private val access: BubbleCoordinatorAccess,
) {
    private val handler: Handler get() = access.handler
    private val queue: BubbleQueue get() = access.queue
    private val windows: BubbleWindowHost get() = access.windows
    private val settings: BubbleSettings get() = access.currentSettings
    private val statusTicker: StatusTickerController? get() = access.statusTicker

    /** 内容卡展示期间反复执行：把内容卡的锚点同步到气泡的当前位置。 */
    private val anchorTick =
        object : Runnable {
            override fun run() {
                val preview = windows.preview ?: return
                val bubble = windows.bubble ?: return
                if (!bubble.isAttached()) return
                runCatching { preview.updateAnchor(bubble.previewAnchorBounds()) }
                handler.postDelayed(this, ANCHOR_TICK_MS)
            }
        }

    /** 按内容卡门禁展示队首的内容卡；被门禁跳过时记录门禁对应的日志码。 */
    fun showPreview() {
        // 退场中的窗口不挂内容卡：内容卡会锚在即将消失的气泡上，随动画一起被收掉。
        if (access.isDismissing) return
        val item = queue.head ?: return
        val bubble = windows.bubble ?: return
        // 「贴边浮层」不参与门禁：气泡从浮动位置出现时内容卡也要直接展示。
        val skip =
            BubblePreviewPolicy.skipReason(
                previewActive = settings.previewActiveFor(item.suggestionId != null),
                isCall = item.isCall,
                noticeOnly = access.noticeOnlyFor(item),
                previewExists = windows.preview != null,
                stackOpen = windows.stack != null,
                deviceLocked = access.deviceLocked(),
                hasContent = item.payload.hasContent,
                previewConsumed = !item.previewEligible,
            )
        if (skip != null) {
            access.log(skip.logCode, null)
            return
        }
        val preview =
            NotificationPreviewView(
                context,
                item.payload.appName,
                item.payload.title,
                item.payload.body,
                settings.previewAlpha,
                settings.previewAutoWidth,
                settings.previewWidthDp,
                settings.previewOverlayAlpha,
                settings.statusScrollSpeed,
            )
        preview.setOnPreviewClickListener {
            preview.dismiss()
            // 点内容卡也是点开通知：整队都视为已交互，滚动通知到此为止。
            BubblePreviewPolicy.consumeAfterInteraction(queue.snapshot())
            statusTicker?.stopFor(item.notificationKey)
            if (queue.head?.identity == item.identity) {
                access.activateHead(burst = false)
            } else {
                queue.remove(item.notificationKey)
                access.syncForegroundPolling()
                access.updateChildren()
                access.runItemAction(item)
            }
        }
        preview.setOnDismissedListener {
            // 提前收回（点按、更换队首、气泡被收回）也要恢复气泡计时；已经恢复过则不会重排。
            bubble.resumeTimeout()
            statusTicker?.endPreview(preview)
            windows.forgetPreview(preview)
            val current = windows.bubble
            if (current === bubble) {
                bubble.playPreviewAbsorb()
                bubble.setLandingAnimationSuppressed(false)
                val head = queue.head
                if (head != null && head.identity != item.identity) {
                    bubble.setIconAnimated(head.payload.icon)
                    bubble.setAppBadge(access.payloadBadge(head))
                }
            }
        }
        // 内容卡展开期间气泡不计时；短正文确认后或长正文滚动完毕后由 settled 回调恢复。
        bubble.suspendTimeout()
        preview.setOnContentSettledListener { bubble.resumeTimeout() }
        preview.setKeepAlive(item.isCall)
        bubble.setLandingAnimationSuppressed(true)
        if (!windows.showPreview(preview, bubble.previewAnchorBounds(), settings.previewPosition)) {
            windows.forgetPreview(preview)
            bubble.resumeTimeout()
            bubble.setLandingAnimationSuppressed(false)
            access.log("BUBBLE_PREVIEW_REJECTED", preview.getShowError())
            return
        }
        statusTicker?.beginPreview(preview, item.identity)
        handler.removeCallbacks(anchorTick)
        handler.post(anchorTick)
        access.log(
            "BUBBLE_PREVIEW_SHOWN_" + item.packageName + (if (item.isCall) "_call" else "_dwell3s"),
            null,
        )
    }

    /** 收回内容卡并恢复气泡的落地动画；没有内容卡时不做处理。 */
    fun dismissPreview(animated: Boolean) {
        handler.removeCallbacks(anchorTick)
        windows.dismissPreview(animated)
        windows.bubble?.setLandingAnimationSuppressed(false)
    }

    private companion object {
        /** 内容卡展示期间同步锚点的间隔。 */
        const val ANCHOR_TICK_MS = 150L
    }
}
