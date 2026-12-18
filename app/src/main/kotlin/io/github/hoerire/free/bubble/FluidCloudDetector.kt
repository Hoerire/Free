package io.github.hoerire.free.bubble

import android.content.res.Resources
import android.graphics.Rect
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import java.util.Locale

/**
 * 查找当前可见的 ColorOS 流体云（胶囊/实时活动）屏幕边界。
 *
 * ColorOS 的流体云实现随版本与插件而变，但它们都以可见的 SystemUI 视图存在，
 * 名字里带 capsule / fluid / seedling，因此用它们的真实屏幕边界，
 * 而不是写死一个刘海高度；隐藏或过小的辅助视图一律忽略。
 *
 * 注意：状态栏里常驻的 `CapsulePluginContainer`（tag=status_bar_capsule_container）
 * 是铺满整条状态栏的容器，不是流体云本体；具体候选规则见 [FluidCloudRules]，
 * 容器会被跳过但继续向下遍历其子视图。
 *
 * 状态栏滚动条（判断短消息是否被流体云盖住）与通知内容卡避让共用这一份检测。
 */
internal object FluidCloudDetector {
    private const val MAX_CAPSULE_HEIGHT_DP = 180f

    fun find(
        resources: Resources,
        exclude: View? = null,
        windowRoot: View? = null,
    ): Rect? {
        val maxHeightPx =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                MAX_CAPSULE_HEIGHT_DP,
                resources.displayMetrics,
            )
        var best: Rect? = null
        val restrictRoot = windowRoot?.rootView
        try {
            val globalClass = Class.forName("android.view.WindowManagerGlobal")
            val getInstance = globalClass.getMethod("getInstance")
            val getWindowViews = globalClass.getMethod("getWindowViews")
            val global = getInstance.invoke(null)
            val roots = if (global == null) null else getWindowViews.invoke(global)
            if (roots !is List<*>) return null
            for (root in roots) {
                if (root !is View) continue
                if (restrictRoot != null && root !== restrictRoot) continue
                val found = findInView(root, exclude, maxHeightPx, root.width)
                if (found != null && (best == null ||
                        found.width() * found.height() > best.width() * best.height())
                ) {
                    best = found
                }
            }
        } catch (ignored: Throwable) {
            return null
        }
        return best?.let { Rect(it) }
    }

    private fun findInView(
        view: View?,
        exclude: View?,
        maxHeightPx: Float,
        rootWidth: Int,
    ): Rect? {
        if (view == null || view === exclude) return null
        if (!FluidCloudRules.isActuallyDisplayed(
                attachedToWindow = view.isAttachedToWindow,
                shown = view.isShown,
                windowVisible = view.windowVisibility == View.VISIBLE,
                viewVisible = view.visibility == View.VISIBLE,
                alpha = view.alpha,
                width = view.width,
                height = view.height,
            )
        ) {
            return null
        }
        var own: Rect? = null
        var identity = view.javaClass.name.lowercase(Locale.ROOT)
        try {
            val id = view.id
            if (id != View.NO_ID && id != 0) {
                val entry = view.resources.getResourceEntryName(id)
                if (entry != null) identity += " " + entry.lowercase(Locale.ROOT)
            }
        } catch (ignored: Throwable) {
        }
        val tag = view.tag
        if (tag != null) identity += " " + tag.toString().lowercase(Locale.ROOT)
        val description = view.contentDescription
        if (description != null) {
            identity += " " + description.toString().lowercase(Locale.ROOT)
        }
        if (FluidCloudRules.isCapsuleCandidate(
                identity = identity,
                width = view.width,
                height = view.height,
                maxHeightPx = maxHeightPx,
                rootWidth = rootWidth,
            )
        ) {
            // 采用实际可见区域（考虑祖先裁剪、平移/缩放/离屏），而非原始 layout 宽高；
            // 避免动画中、被裁剪或不可见的胶囊仍按逻辑尺寸参与相交判定。
            val visible = Rect()
            if (view.getGlobalVisibleRect(visible) && !visible.isEmpty) {
                own = visible
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = findInView(view.getChildAt(i), exclude, maxHeightPx, rootWidth)
                val best = own
                if (child != null && (best == null ||
                        child.width() * child.height() > best.width() * best.height())
                ) {
                    own = child
                }
            }
        }
        return own
    }
}