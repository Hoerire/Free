package io.github.hoerire.free.hook

import android.graphics.Canvas
import android.graphics.RectF
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.log.ModuleLog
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
 * 逻辑只有一句话：**收起态不画选中的图标；下拉、面板展开、锁屏时完全不接管。**
 * （收起/展开的判定在 [StatusIconHider.hideForDraw]，这里只查结果。）
 *
 * 为什么不在视图上 GONE：ColorOS 17 的无缝镜像复用原视图的 display list，
 * 原视图 GONE 不影响镜像层，所以改成绘制时不画。
 *
 * 为什么状态翻转时要标脏：alpha=0 这一层是录进**父容器 display list** 的。
 * 下拉时我们虽然已经不接管，但面板会继续复用那份旧录制，表现为「下拉也不显示」（r39 实测）。
 * 因此只在收起 ↔ 展开的瞬间做一次 invalidate，让缓存按当前状态重录。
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
        method.isAccessible = true
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.draw_child")
            .intercept { chain ->
                if (Looper.myLooper() !== mainLooper) return@intercept chain.proceed()
                val child = chain.args?.getOrNull(1) as? View
                val key = child?.let { state.drawKeyOf(it) }
                if (child != null && key != null) state.rememberGeometry(child)
                if (key == null || !state.hideForDraw(key)) {
                    // 需要藏的不是它：按「隐藏图标留下的空档」把邻居补位。
                    val parent = chain.thisObject as? ViewGroup
                    val dx = if (parent != null && child != null) offsetFor(parent, child) else 0f
                    if (dx == 0f) return@intercept chain.proceed()
                    val shiftCanvas = chain.args?.getOrNull(0) as? Canvas
                        ?: return@intercept chain.proceed()
                    val shiftSave = shiftCanvas.save()
                    shiftCanvas.translate(dx, 0f)
                    try {
                        return@intercept chain.proceed()
                    } finally {
                        shiftCanvas.restoreToCount(shiftSave)
                    }
                }
                report("HIDE_ICON_DRAW_HIT_$key")
                (chain.thisObject as? ViewGroup)?.let { groups[it] = true }
                val canvas = chain.args?.getOrNull(0) as? Canvas
                    ?: return@intercept chain.proceed()
                val save = canvas.save()
                canvas.saveLayerAlpha(null as RectF?, 0)
                try {
                    chain.proceed()
                } finally {
                    canvas.restoreToCount(save)
                }
            }
    }

    /**
     * 三个无缝镜像帧。
     *
     * 镜像帧直接画源视图（getMView），绕过源视图父容器的 drawChild，所以视图级隐藏对它无效。
     * 这里按**源视图子树**里唯一的已登记 slot 判断：收起态命中就整帧 alpha=0（下拉/锁屏时 gate=false，直接放行）。
     */
    private fun hookMirrorFrames(classLoader: ClassLoader) {
        for (name in MIRROR_FRAMES) {
            val type = runCatching { classLoader.loadClass(MIRROR_PACKAGE + name) }.getOrNull()
                ?: continue
            val dispatch = findMethod(type, "dispatchDraw", Canvas::class.java)
                ?: continue
            val sourceGetter = findMethod(type, "getMView")
            dispatch.isAccessible = true
            var logged = false
            module
                .hook(dispatch)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.mirror_$name")
                .intercept { chain ->
                    val frame = chain.thisObject as? View
                    if (frame == null || Looper.myLooper() !== mainLooper) {
                        return@intercept chain.proceed()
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
                    if (key == null || !state.hideForDraw(key)) {
                        return@intercept chain.proceed()
                    }
                    val canvas = chain.args?.getOrNull(0) as? Canvas
                        ?: return@intercept chain.proceed()
                    val save = canvas.save()
                    canvas.saveLayerAlpha(null as RectF?, 0)
                    try {
                        chain.proceed()
                    } finally {
                        canvas.restoreToCount(save)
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
     * StatusIconContainer 用固定槽位布局，图标 GONE 后其它图标不会自动回填（实测收起后
     * 网速与电池之间仍留着信号的空档）。这里按「被隐藏单元格的宽度」把右侧图标往右补，
     * 视觉上把空档合上；展开时 gate=false，这里直接返回 0，不参与绘制。
     */
    private fun offsetFor(parent: ViewGroup, child: View): Float {
        if (!state.isHidingAnything() || !isCompactParent(parent)) return 0f
        val time = parent.drawingTime
        val cached = frames[parent]
        if (cached != null && cached.time == time) return cached.dx[child] ?: 0f
        val map = IdentityHashMap<View, Float>()
        val hidden = ArrayList<FloatArray>()
        for (index in 0 until parent.childCount) {
            val candidate = parent.getChildAt(index)
            val key = state.drawKeyOf(candidate) ?: continue
            if (!state.hideForDraw(key)) continue
            hidden.add(geometry(candidate))
        }
        if (hidden.isNotEmpty()) {
            for (index in 0 until parent.childCount) {
                val candidate = parent.getChildAt(index)
                val key = state.drawKeyOf(candidate)
                if (key != null && state.hideForDraw(key)) continue
                val cell = geometry(candidate)
                var shift = 0f
                // 右对齐容器：当前位置右侧被隐藏的宽度，就是自己该往右补的位移。
                for (hole in hidden) {
                    if (hole[0] > cell[0]) shift += hole[1]
                }
                if (shift != 0f) map[candidate] = shift
            }
        }
        if (hidden.isNotEmpty() && offsetDumped.put(parent, true) == null) {
            ModuleLog.info(
                "HIDE_ICON_PARENT_" + parent.javaClass.simpleName + "_w" + parent.width +
                    "_l" + parent.left + "_n" + parent.childCount,
            )
            for (index in 0 until parent.childCount) {
                val candidate = parent.getChildAt(index)
                val key = state.drawKeyOf(candidate)
                val cell = geometry(candidate)
                ModuleLog.info(
                    "HIDE_ICON_OFFSET_" + index + "_" + candidate.javaClass.simpleName +
                        "_x" + cell[0].toInt() + "_w" + cell[1].toInt() +
                        "_k" + (key ?: "-") +
                        (if (key != null && state.hideForDraw(key)) "_h" else "_v") +
                        "_dx" + (map[candidate] ?: 0f).toInt(),
                )
            }
        }
        frames[parent] = Frame(time, map)
        return map[child] ?: 0f
    }

    /** GONE 之后 getWidth() 为 0，用最后一次正常绘制时的几何兜底。 */
    private fun geometry(view: View): FloatArray {
        if (view.visibility != View.GONE && view.width > 0) {
            return floatArrayOf(view.x, view.width.toFloat())
        }
        val cached = state.cachedGeometry(view)
        val x = cached?.get(0) ?: view.x
        val width = cached?.get(1) ?: view.width.toFloat()
        return floatArrayOf(x, width)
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

    private fun report(code: String) {
        if (reported.add(code)) ModuleLog.info(code)
    }

    private companion object {
        const val MIRROR_PACKAGE = "com.oplus.systemui.seamless.widget."

        val MIRROR_FRAMES =
            listOf("StatusBarFakeFrame", "NotificationFakeFrame", "SystemIconFakeFrame")
    }
}
