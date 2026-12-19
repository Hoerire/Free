package io.github.hoerire.free.hook

import android.graphics.Canvas
import android.graphics.RectF
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.logic.StatusIconSlotMatch
import io.github.hoerire.free.logic.StatusIconSlotMatch.CaptureBranch

/**
 * 隐藏图标：绘制层。
 *
 * 逻辑仅一条：**收起态不绘制选中的图标；下拉、面板展开、锁屏时不接管。**
 * （收起/展开的判定在 [StatusIconHider.drawReveal]，此处仅查询结果。）
 *
 * 不在视图上设 GONE 的原因：ColorOS 17 的无缝镜像复用原视图的 display list；
 * 原视图 GONE 不影响镜像层，因此选择在绘制时不画。
 *
 * 状态翻转时标脏的原因：alpha=0 这一层被录进**父容器 display list**。
 * 下拉时虽已不接管，但面板会继续复用该旧录制，日志显示表现为「下拉也不显示」。
 * 因此仅在收起 ↔ 展开的瞬间执行一次 invalidate，使缓存按当前状态重录。
 *
 * 参考 ColorOS-Enhance（MIT, Copyright (c) 2026 Howard）的
 * `icons/StatusIconsModule.installSeamless` 中 drawChild + 镜像帧重录的写法，
 * 许可声明见 THIRD_PARTY_NOTICES.md。
 */
internal class StatusIconVisibility(
    private val module: XposedModule,
    private val state: StatusIconHider,
) {
    private val installed = AtomicBoolean()
    private val mainLooper = Looper.getMainLooper()
    private val reported = Collections.synchronizedSet(HashSet<String>())

    /** 套过 alpha=0 的父容器；状态翻转时统一标脏。 */
    private val groups = Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    /** 三个无缝镜像帧：翻转时一起标脏。 */
    private val mirrors = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 镜像源视图 → 图标 key（按源视图缓存，避免每帧扫子树）。 */
    private val sourceKeys = Collections.synchronizedMap(WeakHashMap<View, String>())

    /** 每一帧、每个图标容器要补偿的位移（隐藏图标留下的空档）。 */
    private val frames = Collections.synchronizedMap(WeakHashMap<ViewGroup, Frame>())

    private val compactParents = Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    /** 每个容器打一次子视图几何（排查补位为什么没算到）。 */
    private val offsetDumped = Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    /** 每个已布局状态栏容器各抓一次子视图清单（含 slot），定位制式文字/指示器挂在哪。 */
    private val visibleContainerDumped =
        Collections.synchronizedMap(WeakHashMap<ViewGroup, Boolean>())

    private class Frame(val time: Long, val dx: IdentityHashMap<View, Float>)

    fun install(classLoader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        state.setPresentationListener { invalidatePresentation() }
        runCatching { hookDrawChild() }
            .onFailure { ModuleLog.warn("HIDE_ICON_DRAW_CHILD_FAILED", it) }
        runCatching { hookMirrorFrames(classLoader) }
            .onFailure { ModuleLog.warn("HIDE_ICON_DRAW_MIRROR_FAILED", it) }
        ModuleLog.info("HIDE_ICON_DRAW_INSTALLED")
    }

    /**
     * 每个子视图绘制前查一次「视图 → 图标 key」的预计算表。
     * 命中且当前是收起态就包一层 alpha=0；否则原样放行（下拉/锁屏走的就是这条）。
     */
    private fun hookDrawChild() {
        val method =
            ViewGroup::class.java.getDeclaredMethod(
                "drawChild",
                Canvas::class.java,
                View::class.java,
                Long::class.javaPrimitiveType,
            )
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.draw_child")
            .intercept { hookCall ->
                if (Looper.myLooper() !== mainLooper) return@intercept hookCall.proceed()
                val child = hookCall.args?.getOrNull(1) as? View
                val key = child?.let { state.drawKeyOf(it) }
                val drawParent = hookCall.thisObject as? ViewGroup
                if (VerboseLog.enabled && child != null && key != null && drawParent != null &&
                    drawParent.width > 0 &&
                    drawParent.javaClass.name.contains("StatusIconContainer") &&
                    visibleContainerDumped.put(drawParent, true) == null
                ) {
                    dumpContainer(drawParent)
                }
                val reveal = key?.let { state.drawReveal(it) } ?: 1f
                if (key == null || reveal >= 0.999f) {
                    // 需要隐藏的不是它：按「隐藏图标留下的空档」为相邻图标补位（随 reveal 收放）。
                    val parent = hookCall.thisObject as? ViewGroup
                    val dx = if (parent != null && child != null) offsetFor(parent, child) else 0f
                    if (dx == 0f) return@intercept hookCall.proceed()
                    val shiftCanvas = hookCall.args?.getOrNull(0) as? Canvas
                        ?: return@intercept hookCall.proceed()
                    val shiftSave = shiftCanvas.save()
                    shiftCanvas.translate(dx, 0f)
                    try {
                        return@intercept hookCall.proceed()
                    } finally {
                        shiftCanvas.restoreToCount(shiftSave)
                    }
                }
                report("HIDE_ICON_DRAW_HIT_$key")
                (hookCall.thisObject as? ViewGroup)?.let { groups[it] = true }
                val canvas = hookCall.args?.getOrNull(0) as? Canvas
                    ?: return@intercept hookCall.proceed()
                val checkpoint = canvas.save()
                canvas.saveLayerAlpha(null as RectF?, Math.round(255f * reveal))
                try {
                    hookCall.proceed()
                } finally {
                    canvas.restoreToCount(checkpoint)
                }
            }
    }

    /**
     * 三个无缝镜像帧。
     *
     * 镜像帧直接绘制源视图（getMView），绕过源视图父容器的 drawChild，因此视图级隐藏对其无效。
     * 此处按**源视图子树**中唯一的已登记 slot 判断：收起态命中即整帧 alpha=0（下拉/锁屏时 gate=false，直接放行）。
     */
    private fun hookMirrorFrames(classLoader: ClassLoader) {
        for (name in MIRROR_FRAMES) {
            val type = runCatching { classLoader.loadClass(MIRROR_PACKAGE + name) }.getOrNull()
                ?: continue
            val dispatch = findMethod(type, "dispatchDraw", Canvas::class.java)
                ?: continue
            val sourceGetter = findMethod(type, "getMView")
            dispatch.apply { isAccessible = true }
            var logged = false
            module
                .hook(dispatch)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.mirror_$name")
                .intercept { hookCall ->
                    val frame = hookCall.thisObject as? View
                    if (frame == null || Looper.myLooper() !== mainLooper) {
                        return@intercept hookCall.proceed()
                    }
                    mirrors[frame] = true
                    val source = runCatching { sourceGetter?.invoke(frame) as? View }.getOrNull()
                    val key = sourceKey(source)
                    if (!logged) {
                        logged = true
                        ModuleLog.info(
                            "HIDE_ICON_MIRROR_" + name + "_" +
                                (source?.javaClass?.simpleName ?: "null") + "_" + (key ?: "none"),
                        )
                    }
                    val reveal = key?.let { state.drawReveal(it) } ?: 1f
                    if (key == null || reveal >= 0.999f) {
                        return@intercept hookCall.proceed()
                    }
                    val canvas = hookCall.args?.getOrNull(0) as? Canvas
                        ?: return@intercept hookCall.proceed()
                    val checkpoint = canvas.save()
                    canvas.saveLayerAlpha(null as RectF?, Math.round(255f * reveal))
                    try {
                        hookCall.proceed()
                    } finally {
                        canvas.restoreToCount(checkpoint)
                    }
                }
        }
    }

    /** 镜像源视图对应哪个图标：先看自身，再看子树里唯一的已登记 slot。 */
    private fun sourceKey(source: View?): String? {
        if (source == null) return null
        state.drawKeyOf(source)?.let { return it }
        sourceKeys[source]?.let { return it }
        val key = findSingleKey(source) ?: return null
        sourceKeys[source] = key
        return key
    }

    private fun findSingleKey(root: View): String? {
        var found: String? = null
        val queue = ArrayDeque<View>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 64) {
            val view = queue.removeFirst()
            visited++
            val key = state.drawKeyOf(view)
            if (key != null) {
                if (found == null) {
                    found = key
                } else if (found != key) {
                    // 一帧里混了多个图标，不能整帧隐藏。
                    return null
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
        return found
    }

    private fun findMethod(type: Class<*>, name: String, vararg params: Class<*>): Method? {
        var current: Class<*>? = type
        while (current != null) {
            runCatching { current.getDeclaredMethod(name, *params) }
                .getOrNull()
                ?.let { return it }
            current = current.superclass
        }
        return null
    }

    /**
     * 隐藏图标留下的空档补偿。
     *
     * StatusIconContainer 采用固定槽位布局，图标 GONE 后其它图标不会自动回填（收起后
     * 网速与电池之间仍留有信号空档）。此处按「被隐藏单元格的宽度」将右侧图标右移补位，
     * 视觉上合上空档；展开时 gate=false，此处直接返回 0，不参与绘制。
     */
    private fun offsetFor(parent: ViewGroup, child: View): Float {
        // 新补位走容器 onLayout 的真实 translationX（镜像能吃到），这里不重复平移。
        if (state.layoutShiftActive()) return 0f
        if (!state.isHidingAnything() || !isCompactParent(parent)) return 0f
        val time = parent.drawingTime
        val cached = frames[parent]
        if (cached != null && cached.time == time) return cached.dx[child] ?: 0f
        val map = IdentityHashMap<View, Float>()
        val hidden = ArrayList<FloatArray>()
        // 补位随显现程度一起收放：完全收起时合上，下拉过程中逐步让回空间。
        val factor = 1f - state.revealProgress()
        for (index in 0 until parent.childCount) {
            val candidate = parent.getChildAt(index)
            // 仅统计实际占据空间的图标：宿主自行收起的槽位（GONE / 宽 0）已不占位，
            // 再次补位会导致重叠，此为「部分图标堆叠」的来源。
            if (candidate.visibility == View.GONE || candidate.width <= 0) continue
            val key = state.drawKeyOf(candidate) ?: continue
            if (!state.selectedForHide(key)) continue
            hidden.add(floatArrayOf(candidate.x, candidate.width.toFloat()))
        }
        if (hidden.isNotEmpty() && factor > 0.001f) {
            for (index in 0 until parent.childCount) {
                val candidate = parent.getChildAt(index)
                if (candidate.visibility == View.GONE || candidate.width <= 0) continue
                val key = state.drawKeyOf(candidate)
                if (key != null && state.selectedForHide(key)) continue
                var shift = 0f
                // 右对齐容器：当前位置右侧被隐藏的宽度，就是自己该往右补的位移。
                for (hole in hidden) {
                    if (hole[0] > candidate.x) shift += hole[1]
                }
                if (shift != 0f) map[candidate] = shift * factor
            }
        }
        if (VerboseLog.enabled && hidden.isNotEmpty() && offsetDumped.put(parent, true) == null) {
            ModuleLog.info(
                "HIDE_ICON_PARENT_" + parent.javaClass.simpleName + "_w" + parent.width +
                    "_l" + parent.left + "_n" + parent.childCount,
            )
            for (index in 0 until parent.childCount) {
                val candidate = parent.getChildAt(index)
                val key = state.drawKeyOf(candidate)
                ModuleLog.info(
                    "HIDE_ICON_OFFSET_" + index + "_" + candidate.javaClass.simpleName +
                        "_x" + candidate.x.toInt() + "_w" + candidate.width +
                        "_v" + candidate.visibility +
                        "_k" + (key ?: "-") +
                        (if (key != null && state.selectedForHide(key)) "_h" else "_v") +
                        "_dx" + (map[candidate] ?: 0f).toInt(),
                )
            }
        }
        frames[parent] = Frame(time, map)
        return map[child] ?: 0f
    }

    private fun isCompactParent(parent: ViewGroup): Boolean =
        compactParents.getOrPut(parent) {
            parent.javaClass.name.contains("StatusIconContainer")
        }

    /** 收起 ↔ 展开的瞬间调用：把已缓存的父容器和镜像帧标脏，下一帧按当前状态重录。 */
    private fun invalidatePresentation() {
        for (group in ArrayList(groups.keys)) {
            runCatching { group.invalidate() }
        }
        for (mirror in ArrayList(mirrors.keys)) {
            runCatching { mirror.invalidate() }
        }
        report("HIDE_ICON_DRAW_INVALIDATE")
    }

    private fun dumpContainer(container: ViewGroup) {
        if (!VerboseLog.enabled) return
        val chain = StringBuilder()
        var parent: ViewParent? = container.parent
        var depth = 0
        while (parent is View && depth < 3) {
            chain.append('/').append(parent.javaClass.simpleName)
            parent = parent.parent
            depth++
        }
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_VISIBLE_" + container.javaClass.simpleName + "_w" + container.width +
                "_n" + container.childCount +
                "_root" + container.rootView.javaClass.simpleName +
                "_up" + chain,
            null,
        )
        for (index in 0 until container.childCount) {
            val child = container.getChildAt(index)
            logVisibleView(child, index.toString() + "_")
            if (child is ViewGroup) {
                for (nested in 0 until child.childCount) {
                    logVisibleView(child.getChildAt(nested), index.toString() + "." + nested + "_")
                }
            }
        }
    }

    private fun logVisibleView(view: View, prefix: String) {
        val id =
            if (view.id != View.NO_ID) {
                runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
            } else {
                null
            }
        val slot =
            runCatching { view.javaClass.getMethod("getSlot").invoke(view) as? String }
                .getOrNull()
        val text = (view as? android.widget.TextView)?.text?.toString()?.take(12)
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_VISIBLE_" + prefix + view.javaClass.simpleName + "_" + (id ?: "-") +
                "_s" + (slot ?: "-") + "_v" + view.visibility +
                "_x" + view.x.toInt() + "_w" + view.width +
                (if (text.isNullOrEmpty()) "" else "_t" + text),
            null,
        )
    }

    private fun report(code: String) {
        if (reported.add(code)) ModuleLog.info(code)
    }

    private companion object {
        const val MIRROR_PACKAGE = "com.oplus.systemui.seamless.widget."

        val MIRROR_FRAMES =
            listOf("StatusBarFakeFrame", "NotificationFakeFrame", "SystemIconFakeFrame")
    }
}

/**
 * 隐藏图标的窗口扫描与登记：维护「视图 → 选项 key」登记表，并处理不走绘制层的视图。
 *
 * 登记有两条来源，缺一不可：
 * - setVisibleState 回调：视图在任意窗口绑定 / 更新时即登记，不依赖扫描是否走到该窗口；
 * - 周期扫描：覆盖主状态栏、下拉镜像及重建的实例。
 *
 * 登记只记录归属，不修改 visibility，使补位能取得真实宽度；是否绘制由 [StatusIconVisibility]
 * 按显现程度决定。时钟、电池这类不在 StatusIconContainer 中的独立视图走另一条路：
 * 绘制层 alpha 不会触发宿主重排，空档无法收回，因此按真实可见性隐藏。
 */
internal class StatusIconWindowRegistry(
    private val module: XposedModule,
    private val owner: StatusIconHider,
    private val shift: StatusIconLayoutShift,
) {
    @Volatile
    private var rootView: View? = null

    /** 模块侧主动设为 GONE 的视图；仅恢复这些，不改动宿主自身的隐藏逻辑。 */
    private val hiddenViews = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 整条状态栏用 alpha 隐藏：保留触摸，避免下拉手势被一起藏没。 */
    private val alphaBackup = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /**
     * 时钟 / 电池这类独立视图用真实可见性隐藏。
     *
     * 它们不在 StatusIconContainer 中，绘制层 alpha 不会触发宿主重排，空档无法收回；
     * 系统自身的「时间显示 / 电池样式：不显示」即修改可见性，采用同样做法才能一并收回宽度。
     * 绘制层登记保留：无缝镜像帧仍按 alpha 隐藏。
     */
    private val visibilityBackup = Collections.synchronizedMap(WeakHashMap<View, Int>())

    private val reportedSlots = Collections.synchronizedSet(HashSet<String>())
    private val byIdReported = Collections.synchronizedSet(HashSet<String>())

    /** 是否已见到带 slot 的状态图标。 */
    fun hasReportedSlots(): Boolean = reportedSlots.isNotEmpty()

    /** 捕获每个状态图标视图的 slot：宿主每次更新可见状态后，把视图归属到选项并登记。 */
    internal fun hookIconView(classLoader: ClassLoader) {
        val type =
            runCatching { classLoader.loadClass("com.android.systemui.statusbar.StatusBarIconView") }
                .getOrNull() ?: return
        val slotMethod = runCatching { type.getMethod("getSlot") }.getOrNull()
        type.declaredMethods
            .filter { it.name == "setVisibleState" }
            .forEach { method ->
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.slot")
                        .intercept { hookCall ->
                            val proceeded = hookCall.proceed()
                            val view = hookCall.thisObject as? View
                            if (view != null) {
                                rootView = view.rootView
                                owner.roots[view.rootView] = true
                                val slot =
                                    runCatching { slotMethod?.invoke(view) as? String }
                                        .getOrNull()
                                if (slot != null) {
                                    StatusIconSlotMatch.matchKey(slot)?.let { key ->
                                        owner.registerDrawKey(view, key)
                                        // 信号格这类图标的实际绘制者为外层 Compose 包装；
                                        // 此处按内层 dot 的 slot 一并登记包装层，
                                        // 不依赖扫描是否走到当前窗口（否则偶发暴露）。
                                        val parent = view.parent
                                        if (parent is View &&
                                            parent.javaClass.name.contains("ComposeIconView")
                                        ) {
                                            owner.registerDrawKey(parent, key)
                                        }
                                    }
                                    reportSlot(slot)
                                }
                            }
                            proceeded
                        }
                }.onFailure { ModuleLog.warn("HIDE_ICON_SLOT_HOOK_FAILED", it) }
            }
    }

    /**
     * 绑定图标包装（Compose 信号格 / 非 Compose 的 WiFi 单图标）：它自己是容器的直接
     * 子视图，但内部 dotView 才有 slot。直接挂包装层的 setVisibleState：任意窗口中的
     * 实例都会在绑定 / 更新时登记，不依赖扫描是否恰好走到该窗口。
     *
     * 名单必须包含 WiFi 的非 Compose 包装（SingleBindableStatusBarIconView /
     * ModernStatusBarWifiView）：它们不继承 StatusBarIconView，hookIconView 覆盖不到；
     * 漏掉时勾「信号」只隐藏蜂窝。
     */
    internal fun hookBindableIconViews(classLoader: ClassLoader) {
        var hooked = 0
        for (name in BINDABLE_ICON_VIEW_CLASSES) {
            val type = runCatching { classLoader.loadClass(name) }.getOrNull() ?: continue
            val method =
                runCatching {
                    type.getDeclaredMethod("setVisibleState", Int::class.javaPrimitiveType)
                }.getOrNull() ?: continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.wrapper")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val view = hookCall.thisObject as? View
                    if (view != null) {
                        owner.roots[view.rootView] = true
                        rootView = view.rootView
                        // 先按子树 dotView 的 slot 归属；独立 WiFi 视图无 dot 时回退自身 getSlot。
                        val key = nestedSlotKey(view)
                            ?: slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) }
                        key?.let { owner.registerDrawKey(view, it) }
                    }
                    proceeded
                }
            hooked++
        }
        if (hooked > 0) ModuleLog.info("HIDE_ICON_WRAPPER_HOOKED_" + hooked)
    }

    /** Compose 图标包装：在子树里找一个带 slot 的 StatusBarIconView，返回它对应的 key。 */
    private fun nestedSlotKey(view: View): String? {
        if (view !is android.view.ViewGroup) return null
        val queue = ArrayDeque<View>()
        for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
        var visited = 0
        while (queue.isNotEmpty() && visited < 12) {
            val child = queue.removeFirst()
            visited++
            if (child.javaClass.name.contains("StatusBarIconView")) {
                slotOf(child)?.let { StatusIconSlotMatch.matchKey(it) }?.let { return it }
            }
            if (child is android.view.ViewGroup && visited < 8) {
                for (index in 0 until child.childCount) queue.add(child.getChildAt(index))
            }
        }
        return null
    }

    /** 反射读 slot（StatusBarIconView / NetworkSpeedView 都有 getSlot()）。 */
    private fun slotOf(view: View): String? =
        runCatching {
            view.javaClass.getMethod("getSlot").invoke(view) as? String
        }.getOrNull()

    private fun reportSlot(slot: String) {
        if (reportedSlots.add(slot) && reportedSlots.size <= SLOT_PROBE_LIMIT) {
            ModuleLog.info("HIDE_ICON_SLOT_" + slot)
        }
    }

    /** 独立视图：实时网速。只登记；可见性交给绘制层，宿主自己的 setVisibleState 保持原样。 */
    fun registerNetSpeed(root: View) {
        val speedId =
            runCatching {
                root.rootView.resources.getIdentifier(
                    NET_SPEED_ID,
                    "id",
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        if (speedId != 0) {
            val speed = runCatching { root.rootView.findViewById<View>(speedId) }.getOrNull()
            if (speed != null) {
                owner.registerDrawKey(speed, StatusIconOption.NetSpeed.key)
            }
        }
    }

    /**
     * 遍历窗口里的所有图标视图，按类名归属到选项并登记。
     *
     * 归属分支的顺序见 [StatusIconSlotMatch.captureBranch]；发现图标容器时交给补位挂钩。
     */
    fun sweepWindow(root: View) {
        val window = root.rootView as? android.view.ViewGroup ?: return
        val queue = ArrayDeque<View>()
        queue.add(window)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val view = queue.removeFirst()
            visited++
            // 通知小图标（NotificationIconContainer）归「通知图标」功能管理；
            // 隐藏图标的登记 / 补位不得涉及它们，否则会隐藏 DSH 等通知图标并留下空槽位。
            if (inNotificationIconArea(view)) continue
            val name = view.javaClass.name
            val key =
                when (StatusIconSlotMatch.captureBranch(name)) {
                    CaptureBranch.CLOCK -> StatusIconOption.Clock.key
                    CaptureBranch.NETWORK_SPEED -> StatusIconOption.NetSpeed.key
                    // 非 Compose 绑定包装（WiFi）：先于通用 slot 分流；自身 getSlot 取不到时
                    // 回退子树 dotView 的 slot，否则被通用分支遮蔽、登记不上。
                    CaptureBranch.BINDABLE_WRAPPER ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) } ?: nestedSlotKey(view)
                    CaptureBranch.SLOT_VIEW ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) }
                    CaptureBranch.COMPOSE_WRAPPER -> nestedSlotKey(view)
                    // 图标外层包装（StatIconView 等）本身无 slot，实际的 StatusBarIconView 位于内层。
                    // 容器布局使用包装层，因此必须将包装层一并归属到 slot：否则既无法在绘制层
                    // 隐藏（内层已隐藏），也不会计入补位宽度，被隐藏图标右侧会余出一格空白。
                    CaptureBranch.STAT_ICON_WRAPPER ->
                        slotOf(view)?.let { StatusIconSlotMatch.matchKey(it) } ?: nestedSlotKey(view)
                    CaptureBranch.NONE -> null
                }
            if (key != null) {
                // 仅登记，不修改 visibility，使补位能取得真实宽度。
                owner.registerDrawKey(view, key)
            }
            if (view is android.view.ViewGroup &&
                name.contains("StatusIconContainer")
            ) {
                runCatching { shift.hookContainerLayout(view) }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /**
     * 是否位于通知小图标区域：NotificationIconContainer 之内，或
     * notificationIcons / notification_icon_area 之下。
     */
    private fun inNotificationIconArea(view: View): Boolean {
        var parent: android.view.ViewParent? = view.parent
        var depth = 0
        while (parent is View && depth < 12) {
            val candidate = parent
            if (candidate is android.view.ViewGroup &&
                candidate.javaClass.name.contains("NotificationIconContainer")
            ) {
                return true
            }
            if (candidate.id != View.NO_ID) {
                val name =
                    runCatching { candidate.resources.getResourceEntryName(candidate.id) }
                        .getOrNull()
                if (name == "notificationIcons" || name == "notification_icon_area") {
                    return true
                }
            }
            parent = candidate.parent
            depth++
        }
        return false
    }

    /** 按资源 id 用 alpha 隐藏（整条状态栏）；恢复时还原宿主原本的 alpha。 */
    fun hideByAlpha(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull() ?: return
        if (collapsed && owner.selectedForHide(key) && !owner.isKeyguardLocked()) {
            if (!alphaBackup.containsKey(view)) alphaBackup[view] = view.alpha
            view.alpha = 0f
        } else {
            val previous = alphaBackup.remove(view) ?: return
            view.alpha = previous
        }
    }

    /** 按资源 id 登记一个独立视图；隐藏同样只走绘制层，不改宿主可见性。 */
    fun hideById(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull()
        if (VerboseLog.enabled && byIdReported.add(idName)) {
            ModuleLog.raw(
                android.util.Log.INFO,
                "HIDE_ICON_BYID_" + idName + "_" + (view != null),
                null,
            )
        }
        if (view == null) return
        owner.registerDrawKey(view, key)
    }

    /**
     * 按资源 id 用真实可见性隐藏（时钟 / 电池）。
     *
     * 宿主对可见性变化会重新布局，隐藏项占用的宽度自然收回；
     * 同时仍登记绘制层，镜像帧（复用 display list）继续按 alpha 隐藏。
     * 仅还原模块侧修改过的视图，宿主自身的 GONE（如系统设置中已关闭电池）不会被强制显示。
     */
    fun hideByIdVisibility(root: View, idName: String, key: String, collapsed: Boolean) {
        val id =
            runCatching {
                root.rootView.resources.getIdentifier(idName, "id", KnownPackages.SYSTEM_UI)
            }.getOrDefault(0)
        if (id == 0) return
        val view = runCatching { root.rootView.findViewById<View>(id) }.getOrNull() ?: return
        owner.registerDrawKey(view, key)
        val hide = collapsed && owner.selectedForHide(key) && !owner.isKeyguardLocked()
        if (hide) {
            if (!visibilityBackup.containsKey(view)) visibilityBackup[view] = view.visibility
            if (view.visibility != View.GONE) view.visibility = View.GONE
        } else {
            val previous = visibilityBackup.remove(view) ?: return
            if (view.visibility != previous) view.visibility = previous
        }
    }

    /**
     * 时钟：宿主没有稳定的资源 id（本机 getIdentifier("clock") 为 0），
     * 改按类名（StatClock / ClockTimeView）查找叶子视图，并以真实可见性隐藏。
     *
     * 绘制层仍会标脏 / 隐藏它（扫描时已登记），此处仅负责触发宿主重排、收回宽度。
     */
    fun hideClockVisibility(root: View, collapsed: Boolean) {
        val window = root.rootView
        val hide = collapsed && owner.selectedForHide(StatusIconOption.Clock.key) &&
            !owner.isKeyguardLocked()
        val queue = ArrayDeque<View>()
        queue.add(window)
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val view = queue.removeFirst()
            visited++
            val name = view.javaClass.name
            val idName = idNameOf(view)
            val isClock =
                name.contains("StatClock") ||
                    name.contains("ClockTimeView") ||
                    (idName != null && idName.contains("clock") && !idName.contains("footer"))
            if (isClock) {
                if (hide) {
                    if (!visibilityBackup.containsKey(view)) visibilityBackup[view] = view.visibility
                    if (view.visibility != View.GONE) view.visibility = View.GONE
                } else {
                    val previous = visibilityBackup.remove(view) ?: continue
                    if (view.visibility != previous) view.visibility = previous
                }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /** 资源 id 名（时钟按类名查，电池按 id 查，两处都要用）。 */
    private fun idNameOf(view: View): String? =
        if (view.id == View.NO_ID) {
            null
        } else {
            runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
        }

    /** View 路径（锁屏状态栏）的制式文字：mobile_type_text 直接 GONE。 */
    fun applyTypeText(root: View, collapsed: Boolean) {
        val typeId =
            runCatching {
                root.rootView.resources.getIdentifier(
                    "mobile_type_text",
                    "id",
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        if (typeId == 0) return
        val hide =
            collapsed &&
                owner.selectedForHide(StatusIconOption.NetworkType.key) &&
                !owner.isKeyguardLocked()
        val queue = ArrayDeque<View>()
        queue.add(root.rootView)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val view = queue.removeFirst()
            visited++
            if (view.id == typeId) {
                if (hide) {
                    hiddenViews[view] = true
                    view.visibility = View.GONE
                } else if (hiddenViews.remove(view) != null) {
                    view.visibility = View.VISIBLE
                }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
    }

    /**
     * Compose 内容兜底：直接改「信号」包装里 ComposeView 的 alpha。
     *
     * drawChild 的 alpha 只对走 ViewGroup.drawChild 的子视图有效，Compose 内容走自己的
     * RenderNode，覆盖不到堆叠布局里的制式文字和上下行箭头。改 ComposeView 这个真实
     * View 的 alpha 对整棵 Compose 内容生效；每 200ms 跟随 reveal 连续变化，
     * 不依赖 Compose 重组是否发生。
     */
    fun applyComposeAlpha() {
        for (view in owner.registeredDrawViews()) {
            val key = owner.drawKeyOf(view) ?: continue
            if (!view.javaClass.name.contains("ComposeIconView")) continue
            if (view !is android.view.ViewGroup) continue
            // 取消勾选时须将 alpha 设回 1，否则会停留在 0（表现为「关闭开关也无法恢复」）。
            val reveal = owner.drawReveal(key)
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index)
                if (!child.javaClass.name.contains("ComposeView")) continue
                if (child.alpha != reveal) child.alpha = reveal
            }
        }
    }

    private companion object {
        const val NET_SPEED_ID = "network_speed"
        const val SLOT_PROBE_LIMIT = 40

        /**
         * 绑定图标包装类：Compose 变体（信号格）与非 Compose 变体（WiFi 单图标），
         * 含系统基类与 Oplus 子类。均继承 ModernStatusBarView，内部 dotView 才带 slot。
         */
        val BINDABLE_ICON_VIEW_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarComposeIconView",
                "com.oplus.systemui.statusbar.pipeline.shared.ui.view" +
                    ".OplusSingleBindableStatusBarComposeIconView",
                // 非 Compose 单图标包装：ColorOS 15/16/17 堆叠管线的 WiFi 走这里，
                // 既非老 StatusBarIconView 也不含 Compose：hookIconView 挂不到它，
                // 扫描的通用 slot 分支也不会回退到内层 dot。
                "com.android.systemui.statusbar.pipeline.shared.ui.view" +
                    ".SingleBindableStatusBarIconView",
                // 个别配置改用独立 WiFi 视图（new_status_bar_wifi_group，同样继承 ModernStatusBarView）。
                "com.android.systemui.statusbar.pipeline.wifi.ui.view" +
                    ".ModernStatusBarWifiView",
                "com.oplus.systemui.statusbar.phone.signal.widget" +
                    ".OplusModernStatusBarWifiView",
            )
    }
}
