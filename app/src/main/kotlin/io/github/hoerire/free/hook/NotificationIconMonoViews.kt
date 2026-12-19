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
import android.graphics.Color
import android.graphics.Paint
import android.view.ViewGroup
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import io.github.hoerire.free.logic.MonoIconGlyphMask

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

/**
 * 息屏显示（AOD）通知图标行的接管：定位图标行并挂钩它的两条取图路径。
 *
 * 息屏内容挂在 NotificationShade 窗口的子树里，根视图既不是 StatusBarWindowView
 * 也不是 KeyguardRootView，所以「通知图标」的视图作用域判定不命中；而且图标行不是
 * ImageView 列表，而是 VariUIEngine 的 NotificationView 自己 onDraw 位图。
 * 它的类由插件 APK 的 ClassLoader 加载，只有一个实例在手才能拿到 Class，
 * 所以在 AOD 根布局创建后延迟几次遍历，找到就挂上。
 *
 * 是否转换由 [NotificationIconMonoState.aodEnabled] 把关，与状态栏开关无关；
 * 取图复用 [NotificationIconMonoRenderer.renderMonoIcon]。
 */
internal class NotificationIconMonoAodHook(
    private val module: XposedModule,
    private val handler: Handler,
    private val state: NotificationIconMonoState,
    private val renderer: NotificationIconMonoRenderer,
    private val bitmaps: NotificationIconMonoBitmaps,
) {
    private companion object {
        /** 息屏显示（AOD）通知图标行：VariUIEngine 里自己 onDraw 位图的自定义 View。 */
        const val EG_NOTIFICATION_VIEW = "com.oplus.egview.widget.NotificationView"

        /** AOD 根布局创建后延迟探测图标行的时刻（毫秒）。 */
        val PROBE_DELAYS_MS = longArrayOf(250L, 700L, 1400L, 2500L, 4000L)

        /** AOD 子树里查找图标行的最大深度。 */
        const val MAX_PROBE_DEPTH = 24
    }

    /** 已挂钩的 AOD 图标行类（由插件 APK 的 ClassLoader 加载，按类名去重）。 */
    private val egHooked = Collections.synchronizedSet(HashSet<String>())

    /**
     * AOD 展示时定位图标行并挂钩。
     *
     * 不论当前是否选了「单色图标」都要把钩子装上：用户可能在本次开机后
     * 才把息屏显示改成单色，而 AOD 根布局通常只创建一次，晚了就再也装不上。
     * 转换本身由 aodEnabled 把关，所以这里只负责定位与挂钩。
     */
    fun hookTreeProbe(classLoader: ClassLoader) {
        val controller =
            OemReflection.loadOrNull(
                classLoader,
                "com.oplus.systemui.aod.controller.BaseAodClockLayoutController",
            ) ?: return
        val method = OemReflection.findMethodByArity(controller, "createAndInitRootView", 0)
            ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.mono_icon.aod_tree")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val target = hookCall.thisObject
                for (delay in PROBE_DELAYS_MS) {
                    handler.postDelayed({ probeTree(target) }, delay)
                }
                proceeded
            }
    }

    private fun probeTree(controller: Any?) {
        if (controller == null) return
        val root = OemReflection.callNoArg(controller, "getRootLayout") as? View ?: return
        if (!root.isAttachedToWindow) return
        findEgNotificationView(root, 0)
    }

    /** 在 AOD 子树里找 VariUIEngine 的 NotificationView；找到就挂一次钩。 */
    private fun findEgNotificationView(view: View, depth: Int) {
        if (depth > MAX_PROBE_DEPTH) return
        if (view.javaClass.name == EG_NOTIFICATION_VIEW) {
            hookEgNotificationView(view)
            return
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findEgNotificationView(view.getChildAt(index), depth + 1)
            }
        }
    }

    /**
     * 接管 AOD 图标行的两条取图路径。
     *
     * 1. getPackageDrawable：状态栏通知 → 应用图标 → 圆角位图，直接把返回值换成单色；
     * 2. updateNotificationView：包名 + 原图（锁屏 / 批量数据路径），换掉 mIconMap 里的值。
     * 两条都写进同一个 mIconMap，onDraw 只认这个 map，所以换完就落屏。
     */
    private fun hookEgNotificationView(view: View) {
        val type = view.javaClass
        if (!egHooked.add(type.name)) return
        ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_AOD_EG_HOOK " + type.name }
        runCatching {
            val method =
                OemReflection.findMethod(
                    type,
                    "getPackageDrawable",
                    List::class.java,
                    String::class.java,
                    android.service.notification.StatusBarNotification::class.java,
                ) ?: throw NoSuchMethodException("getPackageDrawable")
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.eg_package")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? View
                    val pkg = hookCall.args.getOrNull(1) as? String
                    val sbn = hookCall.args.getOrNull(2)
                    val appSource = proceeded as? Drawable
                    if (state.aodEnabled && host != null && pkg != null && appSource != null &&
                        !aodIconRowFull(host)
                    ) {
                        // 系统 / Shell / 框架通知在这个入口拿到的是应用图标（通用系统图标），
                        // 改用 StatusBarNotification 自带的 smallIcon 作单色来源；这里没解析到时，
                        // monoAodDrawable / renderMonoIcon 会用同一个 SBN 再兜底解析一次。
                        val source =
                            if (MonoIconLogic.usesNotificationIconSource(
                                    pkg,
                                    renderer.isSystemNotificationPackage(host.context, pkg),
                                )
                            ) {
                                NotificationIconMonoNotificationReader.smallIconDrawable(host.context, sbn)
                            } else {
                                appSource
                            }
                        val mono =
                            runCatching { monoAodDrawable(host, pkg, source, sbn) }.getOrNull()
                        if (mono != null) return@intercept mono
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_EG_PACKAGE_HOOK_FAILED", it) }
        runCatching {
            val method =
                OemReflection.findMethod(
                    type,
                    "updateNotificationView",
                    String::class.java,
                    Drawable::class.java,
                ) ?: throw NoSuchMethodException("updateNotificationView")
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.eg_update")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? View
                    val pkg = hookCall.args.getOrNull(0) as? String
                    val source = hookCall.args.getOrNull(1) as? Drawable
                    if (state.aodEnabled && host != null && pkg != null && source != null &&
                        !aodIconRowFull(host)
                    ) {
                        runCatching { replaceEgIcon(host, pkg, source, null) }
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_EG_UPDATE_HOOK_FAILED", it) }
    }

    /** 图标行最多 6 个，第 6 个起系统画的是「…」，不转换。 */
    private fun aodIconRowFull(host: View): Boolean {
        val shown =
            OemReflection.readField(host, "mHasShowNotificationList") as? Collection<*> ?: return false
        return MonoIconViewRules.isAodIconRowFull(shown.size)
    }

    private fun replaceEgIcon(host: View, pkg: String, source: Drawable?, notification: Any?) {
        val map = OemReflection.readField(host, "mIconMap") as? MutableMap<Any?, Any?> ?: return
        val mono = monoAodDrawable(host, pkg, source, notification) ?: return
        map[pkg] = mono
        host.postInvalidate()
        if (state.diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_AOD_ICON pkg=" + pkg + " src=update" }
        }
    }

    /**
     * 一条通知的图标 → 单色 Drawable。
     *
     * 尺寸取 NotificationView 自己的 mIconSize（dp_16 对应的像素），颜色取它的
     * 「更多」文字色（AOD 前景色，通常纯白）。普通应用只按包名取应用图标；系统 / Shell /
     * 框架通知用 [source]（通知自带 smallIcon），取图完全复用状态栏 / 滚动通知那一套。
     */
    private fun monoAodDrawable(
        host: View,
        pkg: String,
        source: Drawable?,
        notification: Any? = null,
    ): Drawable? {
        val size =
            MonoIconGeometry.aodIconSizePx(
                density = host.resources.displayMetrics.density,
                fieldSize = (OemReflection.readField(host, "mIconSize") as? Int),
            )
        val color =
            (OemReflection.readField(host, "mMoreTextPaint") as? Paint)?.color
                ?.takeIf { MonoIconViewRules.hasAlpha(it) }
                ?: Color.WHITE
        val bitmap =
            renderer.renderMonoIcon(host.context, source, pkg, color, size, notification = notification)
                ?: return null
        if (state.diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_AOD_ICON pkg=" + pkg +
                    " size=" + size +
                    " color=" + Integer.toHexString(color) +
                    " ink=" + bitmaps.inkPercent(bitmap) + "%"
            }
        }
        return NotificationIconMonoBitmaps.SizedBitmapDrawable(host.resources, bitmap, bitmap.width, bitmap.height)
    }
}

/**
 * 通知图标单色化的位图与 drawable 处理：drawable → 像素、alpha 掩码 → 单色位图、
 * 超采样位图 → 目标画布。
 *
 * 只做图形变换，不选择候选：候选顺序在 [NotificationIconMonoExtractor] 与
 * [NotificationIconMonoAppIconRenderer]，像素级判定在 logic/ 的 MonoIcon* 对象里。
 */
internal class NotificationIconMonoBitmaps {

    /**
     * 把一张 Drawable（完整应用图标 / 自适应前景层）渲染成 canvas×canvas 像素。
     *
     * 先用克隆件清掉 tint / colorFilter 绘制，保证拿到的是原始图案；克隆件画不出可见像素时
     * 直接绘制原图（绘制期间临时改 bounds）。
     */
    fun renderAppIconDrawablePixels(
        context: Context,
        drawable: Drawable,
        canvas: Int,
    ): IntArray? {
        val cloned =
            runCatching { renderDrawable(drawable, context.resources, canvas, canvas) }.getOrNull()
        if (cloned != null && MonoIconGeometry.hasAnyVisiblePixel(cloned)) return cloned
        return runCatching { renderLayer(drawable, canvas) }.getOrNull()
    }

    /** 把给定的 drawable 克隆后画到 width×height 像素数组（清掉 tint/colorFilter）。 */
    private fun renderDrawable(
        source: Drawable,
        resources: Resources,
        width: Int,
        height: Int,
    ): IntArray? {
        val probe =
            runCatching { source.constantState?.newDrawable(resources)?.mutate() }.getOrNull()
                ?: return null
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val targetCanvas = Canvas(bitmap)
        val oldBounds = probe.copyBounds()
        try {
            probe.setTintList(null)
            probe.setTintMode(null)
            probe.setColorFilter(null)
            probe.setBounds(0, 0, width, height)
            probe.draw(targetCanvas)
        } finally {
            probe.bounds = oldBounds
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        return pixels
    }

    /** 直接画一个 drawable（不改它的 tint，只在绘制期间临时设 bounds）。 */
    private fun renderLayer(drawable: Drawable, size: Int): IntArray? {
        if (size <= 0) return null
        return runCatching {
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val oldBounds = drawable.copyBounds()
            try {
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
            } finally {
                drawable.bounds = oldBounds
            }
            val pixels = IntArray(size * size)
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
            bitmap.recycle()
            pixels
        }.getOrNull()
    }

    /**
     * 多色不透明底板前景 → 线稿位图。
     *
     * 只认 [MonoIconLogic.extractPlateInkMask] 判定命中的前景（浅色 / 有彩度的不透明底板 +
     * 深色线稿）；不命中返回 null，QQ / 豆包 / 番茄这类常规 alpha 剪影图标继续走后续候选。
     */
    fun plateInkBitmap(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        val mask = MonoIconLogic.extractPlateInkMask(pixels, width, height) ?: return null
        if (MonoIconLogic.isBackdropPlateMask(mask, width, height)) return null
        val painted = paint(mask, width, height, color, canvas, targetHeight) ?: return null
        return painted.takeIf { hasVisiblePixels(it) }
    }

    /** 区域生长去底后上色；掩码是整块底板或没有墨迹时返回 null。 */
    fun glyph(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        fillHoles: Boolean = false,
        targetHeight: Int = 0,
    ): Bitmap? {
        val mask = MonoIconGlyphMask.glyphMask(pixels, width, height, fillHoles) ?: return null
        if (MonoIconLogic.isBackdropPlateMask(mask, width, height)) return null
        return paint(mask, width, height, color, canvas, targetHeight)
    }

    /**
     * 照片式：去掉近白底板后按亮度映射 alpha，人像 / 照片类图标靠它保住长相。
     *
     * 近白底板的判定在 [MonoIconLogic.extractStencilMask]；这里只负责填孔、
     * 整块底板校验、上色和缩放。
     */
    fun stencil(
        pixels: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        fillHoles: Boolean = false,
        targetHeight: Int = 0,
    ): Bitmap? {
        // 近白底板的判定（只把三个通道都接近纯白的像素当底板，饱和亮色保留）在
        // MonoIconLogic；这里只负责填孔校验、上色和缩放。
        val inkMask = MonoIconLogic.extractStencilMask(pixels, width, height) ?: return null
        if (fillHoles) {
            // 需要实心剪影时：被线条包住的白色细节填实，外部白底（与边缘连通）保持透明。
            MonoIconLogic.fillEnclosedTransparent(inkMask, width, height)
        }
        // 整块底板（圆角方形 / 圆形、横纵铺满画布）转 alpha 后仍是整块图形，必须拦掉；
        // 普通实心图案（盾牌 / 圆徽标）在画布内留有边距，不应被误判为底板。
        if (MonoIconLogic.isBackdropPlateMask(inkMask, width, height)) return null
        val out = IntArray(inkMask.size)
        val colorAlpha = Color.alpha(color)
        val rgb = color and 0x00FFFFFF
        for (index in inkMask.indices) {
            val alpha = inkMask[index]
            if (alpha <= MonoIconLogic.TRANSPARENT_ALPHA) continue
            out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
        }
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
    }

    /** 把 alpha 掩码按目标色上色，并把图形包围盒等比铺进固定画布；掩码没有墨迹时返回 null。 */
    fun paint(
        mask: IntArray,
        width: Int,
        height: Int,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
    ): Bitmap? {
        // 没有墨迹的掩码不出图。
        if (MonoIconGeometry.maskBounds(mask, width, height) == null) return null
        // 统一上色：可见像素 RGB 恒为目标 tint（绝不出灰色 RGB），alpha 保留掩码细节。
        val out = MonoIconLogic.tintMask(mask, color)
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        source.setPixels(out, 0, width, 0, 0, width, height)
        return fit(source, canvas, targetHeight)
    }

    /**
     * 等比铺满固定画布：所有图标落屏大小一致。
     *
     * 图形整体没有可见像素时回收 [source] 并返回 null；缩放与居中的计算见
     * [MonoIconGeometry.planFit]。
     */
    fun fit(source: Bitmap, canvas: Int, targetHeight: Int = 0): Bitmap? {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val bounds = MonoIconGeometry.argbBounds(pixels, width, height, alpha = 0)
        if (bounds == null) {
            source.recycle()
            return null
        }
        val plan = MonoIconGeometry.planFit(bounds.width, bounds.height, canvas, targetHeight)
        val out = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            source,
            Rect(bounds.left, bounds.top, bounds.right + 1, bounds.bottom + 1),
            android.graphics.RectF(
                plan.offsetX,
                plan.offsetY,
                plan.offsetX + plan.drawWidth,
                plan.offsetY + plan.drawHeight,
            ),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )
        source.recycle()
        return out
    }

    /**
     * 把原图标转成单色剪影（亮度映射成 alpha，统一用当前目标 tint 上色），
     * 保留原图长相且不输出灰阶外观：状态栏里所有通知图标都是同一种纯色风格。
     *
     * 抠不到主体的图标（照片式 launcher 图）不逐个适配，直接以中灰为轴拉高对比（1.55）
     * 后按亮度生成掩码：暗色页面（亮 tint）以亮度作 alpha，亮色页面（深 tint）取反作 alpha，
     * 与灰度相对背景的可见度一致；掩码映射见 [MonoIconLogic.grayscaleAlphaMask]。
     */
    fun grayscale(
        pixels: IntArray,
        width: Int,
        height: Int,
        canvas: Int,
        color: Int,
        pkg: String? = null,
        targetHeight: Int = 0,
    ): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val mask = MonoIconLogic.grayscaleAlphaMask(pixels, color, pkg) ?: return null
        return paint(mask, width, height, color, canvas, targetHeight)
    }

    /** 统一占位图形：一个气泡（圆形 + 左下小尾巴）。 */
    fun bubble(color: Int, canvas: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        val path = Path()
        val centerX = canvas * 0.53f
        val centerY = canvas * 0.44f
        val radius = canvas * 0.40f
        path.addCircle(centerX, centerY, radius, Path.Direction.CW)
        val tail = Path()
        tail.moveTo(centerX - radius * 0.62f, centerY + radius * 0.62f)
        tail.lineTo(centerX - radius * 1.05f, centerY + radius * 1.22f)
        tail.lineTo(centerX - radius * 0.10f, centerY + radius * 0.92f)
        tail.close()
        path.op(tail, Path.Op.UNION)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        Canvas(bitmap).drawPath(path, paint)
        return bitmap
    }

    /**
     * 把超采样结果按整数倍做预乘 alpha 方框下采样，并把密度对齐到当前屏幕，避免
     * BitmapDrawable 再做一次密度 / 双线性缩放造成锯齿或发虚。状态栏、滚动通知、息屏显示共用。
     */
    fun downsampleToCanvas(
        source: Bitmap,
        targetCanvas: Int,
        factor: Int,
        resources: Resources,
    ): Bitmap? {
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0) {
            source.recycle()
            return null
        }
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        source.recycle()
        val plan = MonoIconGeometry.planDownsample(width, height, targetCanvas, factor)
        // 尺寸不匹配时 plan 不做方框下采样：renderMonoIcon 总是按 plan 输出 targetCanvas*factor，
        // 不匹配属于异常输入，保持原尺寸比缩放出错更安全。
        val outPixels: IntArray =
            if (plan.boxFilter) {
                MonoIconLogic.downsamplePremultiplied(pixels, width, height, factor)
            } else {
                pixels
            }
        val out = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, plan.width, 0, 0, plan.width, plan.height)
        out.density = resources.displayMetrics.densityDpi
        return out
    }

    /** 读取整张位图的 ARGB 像素。 */
    fun pixels(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    /** 位图上是否有得见图形：可见像素占比达到 [MonoIconGeometry.MIN_VISIBLE_PERCENT]。 */
    fun hasVisiblePixels(bitmap: Bitmap): Boolean = MonoIconGeometry.hasVisiblePixels(pixels(bitmap))

    /** 墨迹包围盒的长边占位图宽度的百分比（诊断日志用）。 */
    fun inkPercent(bitmap: Bitmap): Int =
        MonoIconGeometry.inkPercent(
            MonoIconGeometry.inkMaxDimension(pixels(bitmap), bitmap.width, bitmap.height),
            bitmap.width,
        )

    /**
     * 固有尺寸固定为位图尺寸的 BitmapDrawable。
     *
     * 显式开启滤波 / 抖动，并让 Bitmap 密度与目标屏幕一致，避免系统再按密度做一次
     * 额外缩放导致边缘发虚或锯齿。
     */
    class SizedBitmapDrawable(
        res: Resources,
        bitmap: Bitmap,
        private val fixedWidth: Int,
        private val fixedHeight: Int,
    ) : BitmapDrawable(res, bitmap) {
        init {
            isFilterBitmap = true
            bitmap.density = res.displayMetrics.densityDpi
            setTargetDensity(res.displayMetrics)
        }

        override fun getIntrinsicWidth(): Int = fixedWidth

        override fun getIntrinsicHeight(): Int = fixedHeight
    }
}
