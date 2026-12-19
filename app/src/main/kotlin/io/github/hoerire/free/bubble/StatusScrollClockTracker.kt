package io.github.hoerire.free.bubble

import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Typeface
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.StatusScrollForeground
import io.github.hoerire.free.logic.StatusScrollGeometry
import io.github.hoerire.free.runtime.NotificationIconMonoBridge
import java.util.Locale

/**
 * 状态栏时钟的定位与样式跟随：滚动通知使用时钟本身的字体与颜色，并随时钟的着色联动变化。
 *
 * 本类持有当前时钟实例，只在同一个实例上挂一次 preDraw 监听，并把时钟的颜色、字号、字体
 * 同步到滚动通知的画笔；样式值没有变化时不重设画笔，避免逐帧 measureText。
 * 前景色的取色顺序在这里统一给出，文字与单色图标共用。
 *
 * @param paint 滚动通知的文字画笔（与时钟同色、同字体）。
 * @param isStyleSyncNeeded 每帧绘制前是否需要同步样式：只在滚动通知显示且未被面板暂停时为 true。
 * @param onIconRefresh 单色图标可能需要按当前前景色重新上色时回调。
 * @param onStyleApplied 样式确实变化并已写入画笔后回调：文本宽度与滚动上限需要重算。
 */
internal class StatusScrollClockTracker(
    private val resources: Resources,
    private val paint: TextPaint,
    private val isStyleSyncNeeded: () -> Boolean,
    private val onIconRefresh: () -> Unit,
    private val onStyleApplied: () -> Unit,
) {
    /** 当前采信的时钟。 */
    var current: TextView? = null
        private set

    /** 已挂 preDraw 监听的时钟；同一个实例只挂一次。 */
    private var styledClock: TextView? = null

    /** 时钟着色/字号缓存：状态栏每帧 preDraw 都同步样式，值没变时不该重排文字。 */
    private var styleColor = StatusScrollForeground.UNSET
    private var styleSize = -1f
    private var styleTypeface: Typeface? = null

    /** 时钟颜色/字号只在变化时才同步，避免逐帧 measureText。 */
    private val clockPreDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (isStyleSyncNeeded()) copyClockStyle()
        true
    }

    /** 把 [clockView] 记为当前时钟；挂 preDraw 监听由 [bind] 负责。 */
    fun adopt(clockView: TextView) {
        current = clockView
    }

    /**
     * 绑定时钟视图（同一个实例只挂一次 preDraw）。
     *
     * 每次挂载或重排都 addOnPreDrawListener 会在同一个时钟上叠多个监听器
     * （SystemUI 每重建一次多一个），每个都做一次 measureText。
     */
    fun bind(found: TextView) {
        current = found
        if (styledClock === found) return
        unregisterStyleListener()
        styledClock = found
        runCatching { found.viewTreeObserver.addOnPreDrawListener(clockPreDrawListener) }
    }

    /** 在 [root] 里重新查找时钟并绑定。 */
    fun bindWithin(root: ViewGroup) {
        val found = find(root)
        if (found is TextView) bind(found)
    }

    fun unregisterStyleListener() {
        val clockView = styledClock ?: return
        styledClock = null
        runCatching {
            clockView.viewTreeObserver.removeOnPreDrawListener(clockPreDrawListener)
        }
    }

    /**
     * 取当前真正在状态栏里的时钟。
     *
     * 缓存引用可能指向 SystemUI 重建前的旧视图：把旧时钟藏起来而新时钟照常显示，
     * 会出现「时钟和滚动通知叠在一起」。因此缓存的时钟不可见或要求核实时，按当前树重新定位。
     */
    fun refreshBinding(parent: ViewGroup, verify: Boolean = false): TextView? {
        val cached = current
        val needSearch =
            verify || cached == null || cached.parent == null ||
                cached.visibility == View.VISIBLE
        if (!needSearch) return cached
        var found = find(parent)
        if (found !is TextView) {
            val root = parent.rootView
            if (root is ViewGroup && root !== parent) found = find(root)
        }
        if (found is TextView) {
            bind(found)
            return found
        }
        return cached
    }

    /** 从状态栏时钟复制字体与颜色；找不到时钟时退回到状态栏前景色。 */
    fun copyClockStyle() {
        // 每帧都会走这里：先用开销最低的属性比较过滤绝大多数调用，
        // 避免逐帧去解析主题前景色。时钟样式真正变化时再走完整路径。
        val quickClock = current
        if (quickClock != null) {
            val quickColor = quickClock.currentTextColor
            val rawSize = quickClock.textSize
            val quickSize = if (rawSize > 0f) clampTextSize(rawSize) else styleSize
            if (StatusScrollForeground.hasAlpha(quickColor) &&
                quickColor == styleColor &&
                quickSize == styleSize &&
                quickClock.typeface === styleTypeface
            ) {
                onIconRefresh()
                return
            }
        }
        var color = statusForeground()
        var size = defaultTextSize()
        var face = paint.typeface
        val clockView = current
        if (clockView != null) {
            color = clockView.currentTextColor
            val clockSize = clockView.textSize
            if (clockSize > 0f) {
                size = clampTextSize(clockSize)
            }
            face = clockView.typeface
        }
        if (!StatusScrollForeground.hasAlpha(color)) color = statusForeground()
        // 单色图标跟着状态栏文字色走：图标和文字必须同源同色，否则会出现
        // 「文字变白、图标还是黑的」。这一步放在样式早退之前：颜色没变也可能
        // 刚换上一条通知（图标还没按当前颜色出过图）。
        onIconRefresh()
        // 状态栏每帧都会走这个 preDraw；值没变就不重设 paint、也不 measureText。
        if (color == styleColor && size == styleSize && face === styleTypeface) return
        styleColor = color
        styleSize = size
        styleTypeface = face
        paint.color = color
        paint.textSize = size
        paint.typeface = face
        onStyleApplied()
    }

    /**
     * 状态栏此刻真正在用的前景色（文字与单色图标共用这一条来源）。
     *
     * 不能只看夜间模式：状态栏明暗由当前窗口与壁纸决定，与系统夜间模式不一定同步，
     * 只按夜间模式取色会出现「文字为白色、滚动通知图标仍为黑色」。
     */
    fun foreground(): Int =
        StatusScrollForeground.resolve(
            clockColor = { current?.currentTextColor },
            styleColor = styleColor,
            statusBarIconColor = {
                NotificationIconMonoBridge.access?.lastStatusBarColor ?: StatusScrollForeground.UNSET
            },
            nightMode = { isNightMode() },
        )

    fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 最后的兜底：时钟和状态栏图标色都拿不到时，按系统夜间模式推测。 */
    private fun statusForeground(): Int = StatusScrollForeground.nightGuess(isNightMode())

    private fun clampTextSize(size: Float): Float =
        StatusScrollGeometry.clampTextSize(
            size = size,
            minSize = resources.statusScrollDp(StatusScrollGeometry.MIN_CLOCK_TEXT_SIZE_DP).toFloat(),
            maxSize = resources.statusScrollDp(StatusScrollGeometry.MAX_CLOCK_TEXT_SIZE_DP).toFloat(),
        )

    /** 时钟取不到时滚动通知使用的默认字号（像素）；容器的初始画笔也用它。 */
    fun defaultTextSize(): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            DEFAULT_TEXT_SIZE_SP,
            resources.displayMetrics,
        )

    /**
     * 在 [root] 的视图树里查找状态栏时钟。
     *
     * 依次按 id（android 与宿主包名下的 status_bar_clock、clock、status_bar_elapsed_time）、
     * 类名、资源名查找；都找不到时返回 null。
     */
    fun find(root: ViewGroup): View? {
        var clockId = resources.getIdentifier("status_bar_clock", "id", "android")
        if (clockId == 0) {
            clockId = resources.getIdentifier("clock", "id", KnownPackages.SYSTEM_UI)
        }
        if (clockId == 0) {
            clockId = resources.getIdentifier("status_bar_clock", "id", KnownPackages.SYSTEM_UI)
        }
        if (clockId == 0) {
            clockId = resources.getIdentifier("status_bar_elapsed_time", "id", "android")
        }
        if (clockId != 0) {
            val match = root.findViewById<View>(clockId)
            if (match is TextView) return match
        }
        val byClass = findClockByClass(root)
        return byClass ?: findClockByResourceName(root)
    }

    private fun findClockByClass(view: View): View? {
        if (view is TextView) {
            val name = view.javaClass.name
            if (name.endsWith("Clock") || name.contains(".ClockController")) return view
        }
        if (view !is ViewGroup) return null
        for (i in 0 until view.childCount) {
            val found = findClockByClass(view.getChildAt(i))
            if (found != null) return found
        }
        return null
    }

    private fun findClockByResourceName(view: View?): View? {
        if (view == null) return null
        try {
            if (view.id != View.NO_ID) {
                val name = view.resources.getResourceEntryName(view.id)
                if (name != null && name.lowercase(Locale.ROOT).contains("clock") &&
                    view is TextView
                ) {
                    return view
                }
            }
        } catch (ignored: Throwable) {
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findClockByResourceName(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private companion object {
        /** 时钟取不到时滚动通知使用的默认字号（sp）。 */
        const val DEFAULT_TEXT_SIZE_SP = 11f
    }
}
