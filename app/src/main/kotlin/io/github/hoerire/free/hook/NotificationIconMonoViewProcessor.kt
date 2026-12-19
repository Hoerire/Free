package io.github.hoerire.free.hook

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.MonoIconGeometry
import io.github.hoerire.free.logic.MonoIconLogic
import io.github.hoerire.free.logic.MonoIconViewRules
import io.github.hoerire.free.logic.NotificationIconScope
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.OemReflection

/**
 * 通知图标视图（ImageView）的替换：为命中作用域的视图渲染单色位图并换上，开关切换时
 * 整体刷新或恢复。状态栏通知图标与锁屏 / 息屏显示图标共用这一套处理。
 *
 * 只在主线程触碰视图树；视图是否属于处理范围由 [NotificationIconMonoScope] 判定，
 * 位图由 [NotificationIconMonoRenderer] 渲染。滚动通知与息屏显示图标行不经过这里。
 */
internal class NotificationIconMonoViewProcessor(
    private val looper: Looper,
    private val handler: Handler,
    private val state: NotificationIconMonoState,
    private val scope: NotificationIconMonoScope,
    private val renderer: NotificationIconMonoRenderer,
    private val bitmaps: NotificationIconMonoBitmaps,
) {
    private var drawingSize = -1
    private var scaleField: java.lang.reflect.Field? = null
    private var scaleFieldResolved = false

    /** 息屏显示开关：只影响锁屏 / 息屏显示图标，与状态栏开关互不连带。 */
    fun setAodEnabled(next: Boolean) {
        if (next == state.aodEnabled) return
        state.aodEnabled = next
        val action =
            Runnable {
                if (state.aodEnabled) {
                    refreshIcons()
                } else {
                    restoreReplacements(keyguard = true)
                }
            }
        if (Looper.myLooper() === looper) action.run() else handler.post(action)
        ModuleLog.info(if (next) "MONO_ICON_AOD_ON" else "MONO_ICON_AOD_OFF")
    }

    /** 状态栏开关：打开时整体补刷，关闭时只恢复状态栏名下的替换。 */
    fun setEnabled(next: Boolean) {
        if (next == state.enabled) return
        state.enabled = next
        val action =
            Runnable {
                if (state.enabled) {
                    refreshIcons()
                } else {
                    restoreReplacements(keyguard = false)
                    state.report("MONO_ICON_RESTORE")
                }
            }
        if (Looper.myLooper() === looper) action.run() else handler.post(action)
    }

    /** 重新处理当前记住的全部图标：onView 会按各自开关（状态栏 / 锁屏）自行筛选。 */
    private fun refreshIcons() {
        val views = ArrayList<ImageView>(state.lastColors.size + state.candidateIcons.size)
        // 同步包装的集合迭代期间可能被钩子线程写入，须持锁取快照。
        synchronized(state.lastColors) { views.addAll(state.lastColors.keys) }
        synchronized(state.candidateIcons) { views.addAll(state.candidateIcons) }
        for (view in views) onView(view)
    }

    /** 只恢复指定开关名下的替换，保留另一项设置的已替换图标。 */
    private fun restoreReplacements(keyguard: Boolean) {
        // 持锁取快照、锁外恢复（与 refreshIcons 同范式）：恢复触发的 setImageDrawable 钩子
        // 可能重入 onView 写回 replacements，而 WeakHashMap.put 会顺带清除 GC 陈旧项
        // （结构变更），边迭代边恢复会撞 CME 中断恢复。
        val ledger = state.replacements
        val pending = ArrayList<Pair<ImageView, NotificationIconMonoState.Replacement>>()
        synchronized(ledger) {
            for ((view, replacement) in ledger) {
                if (replacement.keyguard == keyguard) pending.add(view to replacement)
            }
        }
        for ((view, replacement) in pending) {
            runCatching {
                if (view.drawable === replacement.drawable) view.setImageDrawable(replacement.source)
            }
            // 只删除本次恢复的那条台账（值仍为同一实例才删）：重入 onView 若已写入新 Replacement
            // （归属漂移且目标 scope 仍开启），保留新台账，避免视图显单色却无台账、
            // tint 抑制失效至下次 onView。显式持锁 check-and-remove：两参 remove 可能
            // 退化为 get→remove 各自加锁，间隙被其它线程 put 新台账会误删。
            synchronized(ledger) {
                if (ledger[view] === replacement) ledger.remove(view)
            }
        }
    }

    /**
     * 状态栏图标色下发（StatusBarIconView.setDecorColor，或息屏显示的 setIconColor /
     * setStaticDrawableColor）后的处理：记下颜色并重新处理该视图。
     *
     * 只有挂在主状态栏根下的图标才更新 [NotificationIconMonoState.lastStatusBarColor]：
     * 滚动通知需要与状态栏图标完全同源的颜色，息屏显示的颜色不能混入。
     */
    fun onDecorColor(view: ImageView, color: Int) {
        if (!MonoIconViewRules.hasAlpha(color)) return
        state.lastColors[view] = color
        if (!scope.isKeyguardIcon(view) &&
            NotificationIconScope.isMainStatusBarRoot(view.rootView.javaClass.name)
        ) {
            state.lastStatusBarColor = color
        }
        onView(view)
    }

    /**
     * 图标设置后的统一入口（setImageDrawable / setImageResource 都走这里）。
     *
     * - 开关打开且作用域命中：立即 onView；
     * - 开关打开但当前未命中：对 StatusBarIconView 系视图在挂载后补一次（View.post 在
     *   未挂载时会排到 attach 之后），覆盖“先设图、后挂进通知区”的绑定顺序；
     * - 开关关闭：仍把 StatusBarIconView 系视图记入候选表，开关打开时整体补刷。
     */
    fun onImageChanged(view: ImageView) {
        val isBarIcon = scope.isStatusBarIconView(view)
        if (scope.isMonoEnabledFor(view)) {
            if (scope.isNotificationIcon(view)) {
                state.candidateIcons.add(view)
                if (Looper.myLooper() === looper) onView(view) else handler.post { onView(view) }
            } else if (isBarIcon) {
                scheduleAfterAttach(view)
            }
        } else if (isBarIcon) {
            state.candidateIcons.add(view)
        }
    }

    /** 挂载后再判一次作用域并替换（只在主线程安全地触碰视图树）。 */
    private fun scheduleAfterAttach(view: ImageView) {
        view.post {
            if (!scope.isMonoEnabledFor(view)) {
                state.candidateIcons.add(view)
                return@post
            }
            if (scope.isNotificationIcon(view)) {
                state.candidateIcons.add(view)
                onView(view)
            }
        }
    }

    /**
     * 为一个通知图标视图渲染并换上单色位图。
     *
     * 与滚动通知 / 息屏显示共用 renderMonoIcon：同一套应用图标来源、包名适配、
     * 超采样 + 预乘 alpha 方框下采样（视图画布按系统绘制尺寸，而不是把超采样位图
     * 直接交给系统做多次双线性缩小）。
     *
     * 只解析应用包名（通知的 packageName 优先，其次图标视图 mSlot 的包名）以及手绘字形表
     * 识别未接来电所需的 category / tag / channel（不读通知正文）；普通应用不读
     * smallIcon / 通知图标像素，系统 / Shell / 框架通知才用视图原始 drawable 作单色来源。
     */
    fun onView(view: ImageView) {
        if (!scope.isMonoEnabledFor(view) || !scope.isNotificationIcon(view)) return
        val current = view.drawable ?: run {
            scope.noteSkip(view, "no_drawable")
            return
        }
        val color = colorOf(view) ?: mainStatusBarFallbackColor(view) ?: run {
            scope.noteSkip(view, "no_color")
            return
        }
        state.lastColors[view] = color
        state.candidateIcons.add(view)
        val previous = state.replacements[view]
        val source = if (previous != null && current === previous.drawable) previous.source else current
        if (previous != null && current === previous.drawable && previous.color == color) {
            // 同色早退也要刷新锁屏归属：视图可能已跨根迁移（状态栏 ↔ 锁屏/息屏显示），
            // 归属停留在迁移前的根会让 restoreReplacements 按错误的开关恢复。
            previous.keyguard = scope.isKeyguardIcon(view)
            return
        }
        val baseCanvas = targetCanvas(view)
        val targetHeight = targetHeightPx(view, baseCanvas)
        val pkg = scope.packageOf(view)
        val useNotificationIcon =
            MonoIconLogic.usesNotificationIconSource(pkg, renderer.isSystemNotificationPackage(view.context, pkg))
        val bitmap =
            runCatching {
                renderer.renderMonoIcon(
                    view.context,
                    source,
                    pkg,
                    color,
                    baseCanvas,
                    targetHeight,
                    notification = state.boundNotifications[view] ?: NotificationIconMonoNotificationReader.of(view),
                )
            }.getOrNull() ?: run {
                scope.noteSkip(view, "render_null:" + (pkg ?: "?"))
                return
            }
        replace(view, source, color, bitmap)
        val diagPkg = pkg ?: "?"
        if (state.diagSeen.add(diagKey(view, diagPkg))) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_SRC pkg=" + diagPkg +
                    " root=" + view.rootView.javaClass.simpleName +
                    " src=" + (if (useNotificationIcon) "notificationIcon" else "appIcon") +
                    " canvas=" + (baseCanvas * MonoIconLogic.SUPERSAMPLE) +
                    " ink=" + bitmaps.inkPercent(bitmap) + "%"
            }
        }
    }

    /**
     * 诊断日志的去重键。
     *
     * 同一个包在状态栏和息屏显示各出一条，避免状态栏先记过之后息屏显示这条再也看不到；
     * 排查「息屏显示没变」时首先要确认的正是息屏显示究竟有没有走到这里。
     */
    private fun diagKey(view: ImageView, pkg: String): String =
        (if (scope.isKeyguardIcon(view)) "kg:" else "sb:") + pkg

    private fun replace(view: ImageView, source: Drawable, color: Int, bitmap: Bitmap) {
        val replacement =
            NotificationIconMonoBitmaps.SizedBitmapDrawable(view.resources, bitmap, bitmap.width, bitmap.height)
        state.replacements[view] =
            NotificationIconMonoState.Replacement(source, color, replacement, scope.isKeyguardIcon(view))
        view.imageTintList = null
        view.colorFilter = null
        view.setImageDrawable(replacement)
    }

    /** 状态栏通知图标的画布边长：系统的图标绘制尺寸除以图标缩放系数。 */
    private fun targetCanvas(view: ImageView): Int =
        MonoIconGeometry.viewCanvasPx(drawingSizePx(view), iconScale(view))

    /** 系统的状态栏图标绘制尺寸（status_bar_icon_drawing_size，像素），首次读取后缓存。 */
    private fun drawingSizePx(view: ImageView): Int {
        if (drawingSize > 0) return drawingSize
        val value =
            runCatching {
                val resources = view.resources
                val id =
                    resources.getIdentifier(
                        "status_bar_icon_drawing_size",
                        "dimen",
                        KnownPackages.SYSTEM_UI,
                    )
                if (id == 0) 0 else resources.getDimensionPixelSize(id)
            }.getOrDefault(0)
        if (value > 0) drawingSize = value
        return if (value > 0) value else MonoIconGeometry.DEFAULT_DRAWING_SIZE_PX
    }

    /**
     * 目标字形高度（画布像素）：直接用系统自己的 status_bar_icon_drawing_size。
     *
     * 系统就是按这个尺寸画通知图标的，它本身已经和时钟对齐；模块只是不额外放大
     * （按画布 92% 铺满会把它再放大一截），换分辨率 / 密度时跟着系统一起缩放。
     */
    private fun targetHeightPx(view: ImageView, canvas: Int): Int =
        MonoIconGeometry.viewTargetHeightPx(drawingSizePx(view), canvas)

    /** StatusBarIconView 的图标缩放系数（mIconScale）；字段不存在或取值无效时按 1 处理。 */
    private fun iconScale(view: ImageView): Float {
        if (!scaleFieldResolved) {
            scaleFieldResolved = true
            var type: Class<*>? = view.javaClass
            while (type != null && type != View::class.java) {
                val field = runCatching { type.getDeclaredField("mIconScale") }.getOrNull()
                if (field != null) {
                    field.apply { isAccessible = true }
                    scaleField = field
                    break
                }
                type = type.superclass
            }
        }
        return MonoIconGeometry.validIconScale(runCatching { scaleField?.getFloat(view) }.getOrNull())
    }

    /**
     * 当前图标该用的颜色。
     *
     * 状态栏由系统通过 setDecorColor 给（lastColors）；息屏显示不给，颜色落在
     * StatusBarIconView 的 mIconColor 上（doze 时是白色）。字段都读不到、但确实是
     * 锁屏 / 息屏显示图标时用纯白：息屏显示本来就是黑底浅色字。
     */
    private fun colorOf(view: ImageView): Int? {
        state.lastColors[view]?.let { return it }
        for (name in MonoIconViewRules.COLOR_FIELDS) {
            val value = OemReflection.readField(view, name) as? Int ?: continue
            if (MonoIconViewRules.hasAlpha(value)) return value
        }
        return if (scope.isKeyguardIcon(view)) android.graphics.Color.WHITE else null
    }

    /**
     * 主状态栏通知图标颜色兜底：个别图标只绑了图、还没收到 setDecorColor（或走的是
     * 未挂钩的颜色入口）时，使用最近一次主状态栏下发的图标色，保证仍能替换成单色。
     * 锁屏 / 息屏显示保持「只认自身字段 / 纯白」的语义，不借用状态栏颜色。
     */
    private fun mainStatusBarFallbackColor(view: View): Int? {
        if (scope.isKeyguardIcon(view)) return null
        if (!NotificationIconScope.isMainStatusBarRoot(view.rootView.javaClass.name)) return null
        val color = state.lastStatusBarColor
        return color.takeIf { MonoIconViewRules.hasStatusBarColor(it) }
    }
}
