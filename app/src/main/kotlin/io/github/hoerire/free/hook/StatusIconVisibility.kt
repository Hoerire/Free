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

/**
 * 隐藏图标：绘制层。
 *
 * 逻辑仅一条：**收起态不绘制选中的图标；下拉、面板展开、锁屏时不接管。**
 * （收起/展开的判定在 [StatusIconHider.drawReveal]，此处仅查询结果。）
 *
 * 不在视图上设 GONE 的原因：ColorOS 17 的无缝镜像复用原视图的 display list；
 * 原视图 GONE 不影响镜像层，因此改为绘制时不画。
 *
 * 状态翻转时标脏的原因：alpha=0 这一层被录进**父容器 display list**。
 * 下拉时虽已不接管，但面板会继续复用该旧录制，表现为「下拉也不显示」（r39 实测）。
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
     * StatusIconContainer 采用固定槽位布局，图标 GONE 后其它图标不会自动回填（实测收起后
     * 网速与电池之间仍留有信号空档）。此处按「被隐藏单元格的宽度」将右侧图标右移补位，
     * 视觉上合上空档；展开时 gate=false，此处直接返回 0，不参与绘制。
     */
    private fun offsetFor(parent: ViewGroup, child: View): Float {
        // 新补位走容器 onLayout 的真实 translationX（镜像能吃到），这里不再重复平移。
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
