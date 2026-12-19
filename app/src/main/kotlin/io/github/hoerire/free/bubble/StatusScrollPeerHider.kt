package io.github.hoerire.free.bubble

import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.logic.StatusScrollDisplay
import io.github.hoerire.free.logic.StatusScrollGeometry

/**
 * 滚动期间状态栏邻居（时钟、通知图标组）的隐藏与恢复。
 *
 * 邻居直接原地隐藏，不做上移/回位动画：位移动画的回位依赖属性动画，被 SystemUI 重建、
 * 属性动画取消或宿主重排打断时，位移会停在负值，表现为「时间停留在上方，直到下一次滚动才恢复」。
 * 只修改可见性则布局位置不变、恢复是同步的，不存在动画中途被打断的中间状态。
 * 用 INVISIBLE 而不是 GONE：保留时钟/通知区占位，避免状态栏重排后滚动通知锚点漂移。
 */
internal class StatusScrollPeerHider(
    /** 滚动通知本身：查找通知图标组时跳过它。 */
    private val overlay: View,
    private val clock: StatusScrollClockTracker,
) {
    /** 滚动期间被临时隐藏的邻居及其原始可见性。 */
    private val hiddenPeers = ArrayList<HiddenPeer>()

    /** 通知图标组缓存，避免保活时反复扫整棵状态栏。 */
    private var notificationIconsView: View? = null

    /** 是否还有邻居处于隐藏状态。 */
    val hasHiddenPeers: Boolean get() = hiddenPeers.isNotEmpty()

    /**
     * 把当前可见的时钟与通知图标组藏起来。
     *
     * @param verify 为 true 时忽略缓存、在当前视图树里重新定位时钟与图标组，覆盖被 SystemUI 换掉的实例。
     */
    fun hide(parent: ViewGroup, verify: Boolean = false) {
        val clockView = clock.refreshBinding(parent, verify)
        // 时钟只要又被 SystemUI 点亮，就重新藏回去：这是「时钟可见 ⇔ 滚动通知不可见」
        // 的兜底，不依赖隐藏动作只发生在显示通知的那一刻。
        if (clockView != null && isPeerVisible(clockView)) hidePeerInPlace(clockView)
        val icons = findNotificationIcons(parent, verify)
        if (icons != null && icons !== overlay && icons !== clockView && isPeerVisible(icons)) {
            hidePeerInPlace(icons)
        }
    }

    /**
     * 每一帧状态栏绘制前复核一次「时钟可见 ⇔ 滚动通知不可见」。
     *
     * 不依赖隐藏动作只发生在显示通知的那一刻：SystemUI 收起面板/重建状态栏时
     * 会把时钟重新点亮，这里当帧就把它藏回去。
     *
     * @param showing 滚动通知是否正在显示。
     * @param host 宿主容器；只在滚动通知显示时读取。
     * @param onPanelExpanding 面板正在展开时回调：先停止绘制，再做完整清理。
     */
    fun enforceBeforeDraw(
        showing: Boolean,
        panelSuspended: Boolean,
        panelExpanded: Boolean,
        host: () -> ViewGroup?,
        onPanelExpanding: () -> Unit,
    ) {
        if (!showing) {
            // 反向约束：滚动通知没在显示时，时钟/图标不能被留在隐藏状态，
            // 否则就是「状态栏空白」。面板暂停期间例外（收起时统一恢复）。
            val restore =
                StatusScrollDisplay.shouldRestoreHiddenPeers(
                    hasText = showing,
                    panelSuspended = panelSuspended,
                    panelExpanded = panelExpanded,
                    hasHiddenPeers = hasHiddenPeers,
                )
            if (restore) restore()
            return
        }
        val currentHost = host() ?: return
        if (panelExpanded) {
            onPanelExpanding()
            return
        }
        hide(currentHost)
    }

    /** 把隐藏的邻居恢复到隐藏前的可见性；恢复是同步的。 */
    fun restore() {
        if (hiddenPeers.isEmpty()) return
        for (peer in hiddenPeers) {
            val view = peer.view
            view.animate().cancel()
            view.translationY = 0f
            // 隐藏期间可能有 SystemUI 自己的淡入淡出；恢复时直接给满 alpha，
            // 保证时钟/通知区回来就是完整可见，不依赖被打断的动画继续跑。
            view.alpha = 1f
            view.visibility = peer.visibility
        }
        hiddenPeers.clear()
    }

    private fun isPeerVisible(view: View): Boolean =
        StatusScrollGeometry.isPeerVisible(
            visible = view.visibility == View.VISIBLE,
            alpha = view.alpha,
        )

    private fun isPeerHidden(view: View): Boolean = hiddenPeers.any { it.view === view }

    private fun hidePeerInPlace(view: View) {
        // 同一个视图被 SystemUI 重新点亮时，不能重复记录原始状态（会记成隐藏后的值）。
        if (!isPeerHidden(view)) hiddenPeers.add(HiddenPeer(view, view.visibility))
        view.animate().cancel()
        // 复位位移：残留的上移会让时钟显示成「卡在上面」。
        view.translationY = 0f
        view.alpha = 0f
        view.visibility = View.INVISIBLE
    }

    private class HiddenPeer(val view: View, val visibility: Int)

    private fun findNotificationIcons(view: View?, verify: Boolean = false): View? {
        if (verify) notificationIconsView = null
        val cached = notificationIconsView
        if (cached != null && cached.parent != null) return cached
        notificationIconsView = null
        val found = searchNotificationIcons(view)
        if (found != null) notificationIconsView = found
        return found
    }

    /** 按 id 名查找通知图标组：命中 notificationIcons 或含 notification_icon_area 的视图。 */
    private fun searchNotificationIcons(view: View?): View? {
        if (view == null || view === overlay || view === clock.current) return null
        try {
            if (view.id != View.NO_ID) {
                val idName = view.resources.getResourceEntryName(view.id)
                if (idName == "notificationIcons" ||
                    idName.contains("notification_icon_area")
                ) {
                    return view
                }
            }
        } catch (ignored: Throwable) {
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = searchNotificationIcons(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
