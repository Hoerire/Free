package io.github.hoerire.free.hook.fluidcloud

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsulePlaceholder
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsulePlaceholder.Plan
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.OemReflection
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * 本模块灵动通知胶囊显示期间，宿主状态栏避让区不得覆盖时钟分钟区。
 *
 * 本机 SystemUI 反编译结论：
 * - CapsulePluginContainerController.notifyRect 按 capsuleWithMap[location] 算出
 *   Rect((screenWidth - width) / 2, 0, (screenWidth + width) / 2, statusBarHeight)，并 post 给 HiddenIconDispatcher；
 * - 时钟可见性看 HOME 位置的 hiddenAreas 与 StatClock 分钟区 (getLocationOnScreen()[0],
 *   getLocationOnScreen()[0] + cachedMinutesLayoutWidth) 是否相交：分钟区左缘或右缘落在非空避让区开区间内即隐藏整个时钟；
 * - 插件上报的 placeholder_width 来自 CapsuleContainer.getMeasuredWidth()（含挖孔两侧月亮留白与非 GONE 的其它胶囊宽度，
 *   收缩动画还叠加 blankWidth），大于本模块 CapsuleView 宽度，不能作为避让区安全上限。
 *
 * 因此上限直接取避让矩形左缘不小于分钟区右缘（再留 1px 余量）的最大占位宽度 screenWidth - 2*(minRight + 1)；
 * 找不到时钟时按 0 限幅（空避让区），避免插件宽占位误隐藏时钟。
 * 在 notifyRect 执行原生之前把超限的占位宽度换成上限、原生返回后放回插件值：原生这一次只 post 收窄后的避让区，不闪一次宽避让区；
 * capsuleWithMap 始终保留插件原值。本模块胶囊不在该控制器下显示时不做任何改写，系统行为与原生一致。
 * 规则在 [FluidCloudCapsulePlaceholder]；防重入由 correcting 保证。
 */
internal class FluidCloudCapsulePlaceholderHook(private val module: XposedModule) {

    private val main = Handler(Looper.getMainLooper())

    /** 宿主控制器 → 各位置此前由本模块限幅并生效的宽度。只在主线程读写，键是弱引用。 */
    private val applied = WeakHashMap<Any, HashMap<Any, Int>>()

    /** 已挂上布局监听的时钟视图。只在主线程读写，键是弱引用。 */
    private val clockListened = WeakHashMap<View, Boolean>()

    /** 正在由本钩子重算的控制器。只在主线程读写。 */
    private var correcting: Any? = null

    private var minutesFieldClass: Class<*>? = null
    private var minutesField: Field? = null

    /** 找不到时钟视图只记一次诊断：此时不放大避让区，避免误隐藏时钟。 */
    private var clockMissingReported: Boolean = false

    /** 上次记录的时钟限幅输入，用来去重诊断日志。 */
    private var clockReported: IntArray? = null

    private lateinit var notifyRect: Method
    private lateinit var widths: Field
    private lateinit var screenWidthField: Field

    /** 在宿主类加载器下安装；宿主类不随插件重新加载而变，只需安装一次。 */
    fun install(classLoader: ClassLoader) {
        val controller = OemReflection.loadOrNull(classLoader, CONTROLLER) ?: return skipped("CONTROLLER")
        val location = OemReflection.loadOrNull(classLoader, LOCATION) ?: return skipped("LOCATION")
        val notify =
            runCatching { controller.getDeclaredMethod("notifyRect", location) }.getOrNull()
                ?: return skipped("NOTIFY_RECT")
        val map = runCatching { controller.getDeclaredField("capsuleWithMap") }.getOrNull()
            ?: return skipped("WIDTHS")
        val screenWidth = runCatching { controller.getDeclaredField("screenWidth") }.getOrNull()
            ?: return skipped("SCREEN_WIDTH")
        notify.isAccessible = true
        map.isAccessible = true
        screenWidth.isAccessible = true
        notifyRect = notify
        widths = map
        screenWidthField = screenWidth
        val hooked =
            runCatching {
                module
                    .hook(notify)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId(HOOK_ID)
                    .intercept { call -> interceptNotify(call) }
                true
            }.onFailure { ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_HOOK_FAILED", it) }.getOrDefault(false)
        if (!hooked) return
        current = this
        ModuleLog.info("FLUID_CAPSULE_PLACEHOLDER_INSTALLED")
    }

    /** notifyRect 的钩子体：原生读取占位宽度前按需换成上限，原生返回后立即放回插件值。 */
    private fun interceptNotify(call: XposedInterface.Chain): Any? {
        val controller = call.thisObject
        val location = call.getArg(0)
        if (controller == null || location == null || correcting === controller) return call.proceed()
        val map = widthsOf(controller)
        val reported = map?.get(location) as? Int
        val state = applied.getOrPut(controller) { HashMap() }
        val limit = runCatching { narrowingLimit(controller) }
            .onFailure { failed("LIMIT", it) }
            .getOrNull()
        // 本模块胶囊仍在切换/顶替过程中（顶替钩子暂时拿不到容器）时，此前已限幅的位置仍按时钟安全上限收口，
        // 避免系统胶囊与本模块胶囊共存时的旧宽度在空窗期把避让区铺到时钟上。
        val moduleShowingOrGuarded =
            state[location] != null ||
                runCatching { FluidCloudCapsuleLayoutHook.hasPublishedCapsules() }.getOrDefault(false)
        val effectiveLimit =
            if (limit == null && moduleShowingOrGuarded) {
                runCatching { safeRestoreLimit(controller) }
                    .onFailure { failed("LIMIT_FALLBACK", it) }
                    .getOrNull()
            } else {
                limit
            }
        val effective = FluidCloudCapsulePlaceholder.effectiveWidth(reported, effectiveLimit)
        if (map != null && reported != null && effective != reported && map.replace(location, reported, effective)) {
            val hadApplied = state[location] != null
            try {
                call.proceed()
            } finally {
                map.replace(location, effective, reported)
            }
            state[location] = effective
            logCheck(reported, effectiveLimit, if (hadApplied) "Keep" else "Apply")
            if (!hadApplied) ModuleLog.info("FLUID_CAPSULE_PLACEHOLDER_CAPPED")
            ModuleLog.debug("FLUID_CAPSULE_PLACEHOLDER_CAPPED") { "width" + effective }
            return null
        }
        val proceeded = call.proceed()
        val label =
            if (state.remove(location) != null) {
                ModuleLog.info("FLUID_CAPSULE_PLACEHOLDER_RESTORED")
                "Restore"
            } else {
                "Keep"
            }
        logCheck(reported, effectiveLimit, label)
        return proceeded
    }

    /** 刷新已知控制器的全部位置。只在主线程调用。 */
    private fun refreshAll() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { refreshAll() }
            return
        }
        for (controller in ArrayList(applied.keys)) {
            val state = applied[controller] ?: continue
            val locations = (widthsOf(controller)?.keys?.toList() ?: emptyList()) + state.keys
            for (location in locations.distinct()) {
                runCatching { refresh(controller, location) }
                    .onFailure { failed("REFRESH", it) }
            }
        }
    }

    /** 非 notifyRect 触发的刷新（时钟或容器位置宽度变化、模块胶囊出现或收起）：按规则补一次或撤掉重算。 */
    private fun refresh(controller: Any, location: Any) {
        if (correcting === controller) return
        val state = applied.getOrPut(controller) { HashMap() }
        val reported = widthsOf(controller)?.get(location) as? Int
        val limit = narrowingLimit(controller)
        val plan = FluidCloudCapsulePlaceholder.plan(reported, limit, state[location])
        logCheck(reported, limit, labelOf(plan))
        when (plan) {
            Plan.Keep -> Unit
            Plan.Restore -> {
                // 模块胶囊收起后恢复插件宽度：系统胶囊共存/退场动画期间上报值可能仍是旧的宽宽度，
                // 直接恢复会让避让区盖住时钟；先按当前时钟安全上限恢复，等插件下一次真实宽度上报再原样放行。
                val safe =
                    if (limit == null) {
                        runCatching { safeRestoreLimit(controller) }
                            .onFailure { failed("RESTORE_LIMIT", it) }
                            .getOrNull()
                    } else {
                        limit
                    }
                val restore = FluidCloudCapsulePlaceholder.restoreWidth(reported, safe)
                if (reported != null && restore != null && restore != reported) {
                    rerun(controller, location, reported, restore)
                    logCheck(reported, restore, "RestoreSafe")
                    ModuleLog.debug("FLUID_CAPSULE_PLACEHOLDER_RESTORE_CAPPED") {
                        "reported" + reported + " width" + restore
                    }
                    // 保留安全上限作为恢复闸门：动画期间插件若再次上报同一旧宽度仍被收口；
                    // 插件下一次上报不超过安全上限的真实宽度时，由 interceptNotify 清除闸门并原样放行。
                    state[location] = restore
                } else {
                    rerun(controller, location, reported, null)
                    state.remove(location)
                }
                ModuleLog.info("FLUID_CAPSULE_PLACEHOLDER_RESTORED")
            }
            is Plan.Apply -> {
                val hadApplied = state[location] != null
                rerun(controller, location, reported, plan.width)
                state[location] = plan.width
                if (!hadApplied) ModuleLog.info("FLUID_CAPSULE_PLACEHOLDER_CAPPED")
                ModuleLog.debug("FLUID_CAPSULE_PLACEHOLDER_CAPPED") { "width" + plan.width }
            }
        }
    }

    /** 以 [cap] 临时替换插件值（为 null 时不替换），重入一次原生 notifyRect，再把插件值放回。 */
    private fun rerun(controller: Any, location: Any, reported: Int?, cap: Int?) {
        val map = widthsOf(controller) ?: return
        if (cap != null && (reported == null || !map.replace(location, reported, cap))) return
        correcting = controller
        try {
            runCatching { notifyRect.invoke(controller, location) }
                .onFailure { ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_RERUN_FAILED", it) }
        } finally {
            correcting = null
            if (cap != null) map.replace(location, cap, reported)
        }
    }

    /**
     * 本模块胶囊容器挂在该控制器下时，返回避让区不碰时钟分钟区的最大占位宽度；未显示时为 null。
     * 分钟区右缘取 StatClock 的 getLocationOnScreen()[0] + cachedMinutesLayoutWidth，与 StatClock 上报给 ViewModel 的值一致。
     */
    private fun narrowingLimit(controller: Any): Int? {
        val container = FluidCloudCapsulePreemptHook.moduleCapsuleContainer() ?: return null
        val hosting = hostingViews(controller)
        if (!isDescendantOfAny(container, hosting)) return null
        return clockSafeLimit(controller, container, hosting)
    }

    /** 模块胶囊不在显示时（恢复插件占位宽度用）：只按时钟分钟区求安全上限，找不到时钟返回 0。 */
    private fun safeRestoreLimit(controller: Any): Int? {
        val hosting = hostingViews(controller)
        if (hosting.isEmpty()) return null
        return clockSafeLimit(controller, null, hosting)
    }

    /** 按 StatClock 分钟区右缘（再留 1px）求占位宽度上限；[container] 为空时只用于恢复插件宽度。 */
    private fun clockSafeLimit(controller: Any, container: View?, hosting: List<View>): Int? {
        val roots = (listOfNotNull(container?.rootView) + hosting.map { it.rootView }).distinct()
        val clock = roots.firstNotNullOfOrNull { locateClock(it) }
        var screenWidth = runCatching { screenWidthField.getInt(controller) }.getOrDefault(0)
        if (screenWidth <= 0) {
            screenWidth = (container?.rootView ?: roots.firstOrNull())?.width?.coerceAtLeast(1) ?: 0
        }
        if (screenWidth <= 0) return null
        if (clock == null) {
            // 找不到时钟时不能按屏幕宽度放行：插件占位宽度可能很宽，会误隐藏时钟。返回 0（空避让区）最安全。
            if (!clockMissingReported) {
                clockMissingReported = true
                ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_CLOCK_MISSING", null)
            }
            return 0
        }
        if (Looper.myLooper() == Looper.getMainLooper()) listenClock(clock)
        val coords = IntArray(2)
        clock.getLocationOnScreen(coords)
        val clockWidth = minutesLayoutWidth(clock)
        // 分钟区右缘取「StatClock 上报的分钟区宽度」与「时钟视图自身宽度」中较大者；
        // 再留 CLOCK_SAFE_GAP_PX，避免时钟在监听刷新前有 1px 变化就落进避让区开区间。
        val minRight = coords[0] + max(clockWidth, clock.width)
        val limit =
            FluidCloudCapsulePlaceholder.maxPlaceholderWidth(
                screenWidth,
                minRight,
                FluidCloudCapsulePlaceholder.CLOCK_SAFE_GAP_PX,
            )
        logClock(coords[0], minRight, screenWidth, limit)
        return limit
    }

    /** StatClock 的 cachedMinutesLayoutWidth 就是上报给 ViewModel 的分钟区宽度；字段不可读时按当前文字排版宽度补齐内边距。 */
    private fun minutesLayoutWidth(clock: View): Int {
        val cls = clock.javaClass
        if (minutesFieldClass !== cls) {
            minutesField = runCatching {
                cls.getField(MINUTES_WIDTH_FIELD).apply { isAccessible = true }
            }.getOrNull()
            minutesFieldClass = cls
        }
        val cached = minutesField?.let { runCatching { it.getInt(clock) }.getOrDefault(0) } ?: 0
        if (cached > 0) return cached
        val textView = clock as? TextView ?: return clock.width.coerceAtLeast(0)
        return textView.compoundPaddingLeft + textView.compoundPaddingRight +
            textView.paint.measureText(textView.text.toString()).toInt()
    }

    /** 时钟每次排版或移动后，StatClock.onLayout 已更新分钟区范围，这里同步重算避让区上限。 */
    private fun listenClock(clock: View) {
        if (clockListened.put(clock, true) == true) return
        clock.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            runCatching { refreshAll() }.onFailure { failed("CLOCK_LAYOUT", it) }
        }
    }

    private fun locateClock(root: View): View? {
        val group = root as? ViewGroup ?: return null
        for ((name, packageName) in CLOCK_IDS) {
            val id = group.resources.getIdentifier(name, "id", packageName)
            if (id == 0) continue
            val match = group.findViewById<View>(id)
            if (match != null) return match
        }
        return findByClassName(group)
    }

    private fun findByClassName(view: View): View? {
        val cls = view.javaClass
        if (cls.name == STAT_CLOCK_CLASS || cls.simpleName == "StatClock") return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) {
            val found = findByClassName(view.getChildAt(index))
            if (found != null) return found
        }
        return null
    }

    private fun isDescendantOfAny(view: View, ancestors: List<View>): Boolean {
        var current: View? = view
        while (current != null) {
            if (ancestors.any { it === current }) return true
            current = current.parent as? View
        }
        return false
    }

    @Suppress("UNCHECKED_CAST")
    private fun widthsOf(controller: Any): ConcurrentHashMap<Any, Any?>? =
        runCatching { widths.get(controller) as? ConcurrentHashMap<Any, Any?> }.getOrNull()

    /** 控制器持有的视图：沿继承链取所有视图类型的实例字段，插件的胶囊根布局挂在其中之一下面。 */
    private fun hostingViews(controller: Any): List<View> =
        generateSequence(controller.javaClass as Class<*>?) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .filter { !Modifier.isStatic(it.modifiers) && View::class.java.isAssignableFrom(it.type) }
            .mapNotNull { field ->
                runCatching {
                    field.isAccessible = true
                    field.get(controller) as? View
                }.getOrNull()
            }
            .toList()

    private fun labelOf(plan: Plan): String = when (plan) {
        Plan.Keep -> "Keep"
        is Plan.Apply -> "Apply"
        Plan.Restore -> "Restore"
    }

    /** 记录限幅依据（时钟左缘、分钟区右缘、屏宽、上限），同一组数值只记一次。 */
    private fun logClock(clockLeft: Int, minRight: Int, screenWidth: Int, limit: Int) {
        val state = intArrayOf(clockLeft, minRight, screenWidth, limit)
        if (clockReported?.contentEquals(state) == true) return
        clockReported = state
        ModuleLog.debug("FLUID_CAPSULE_PLACEHOLDER_CLOCK") {
            "left" + clockLeft + " right" + minRight + " sw" + screenWidth + " limit" + limit
        }
    }

    /** 上次输出的限幅检查状态与时刻：状态变化才记，相同状态每 30 秒最多一行。 */
    private var lastCheckKey: String? = null
    private var lastCheckAt = 0L

    private fun logCheck(reported: Int?, limit: Int?, label: String) {
        val key = reported.toString() + "|" + limit + "|" + label
        val now = android.os.SystemClock.uptimeMillis()
        if (key == lastCheckKey && now - lastCheckAt < CHECK_LOG_INTERVAL_MS) return
        lastCheckKey = key
        lastCheckAt = now
        ModuleLog.debug("FLUID_CAPSULE_PLACEHOLDER_CHECK") {
            "reported" + reported + " limit" + limit + " " + label
        }
    }

    private fun failed(part: String, throwable: Throwable) {
        ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_FAILED_" + part, throwable)
    }

    private fun skipped(part: String) {
        ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_SKIPPED_" + part, null)
    }

    companion object {
        /** 最近一次安装成功的钩子；顶替钩子经它触发刷新。 */
        @Volatile
        private var current: FluidCloudCapsulePlaceholderHook? = null

        /** 顶替开始、结束或顶替中容器宽度变化后调用。 */
        fun onPreemptionChanged() {
            val hook = current ?: return
            val task = { runCatching { hook.refreshAll() }.onFailure { ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_REFRESH_FAILED", it) } }
            if (Looper.myLooper() == Looper.getMainLooper()) task() else hook.main.post { task() }
        }
    }
}

private const val HOOK_ID = "free.systemui.fluid_cloud.capsule_placeholder"

/** 限幅检查诊断的同状态最小输出间隔（毫秒）：notifyRect 约每秒回调一次，相同状态不再刷屏。 */
private const val CHECK_LOG_INTERVAL_MS = 30_000L

/** 宿主的胶囊插件容器控制器：占位宽度在这里变成状态栏避让区。 */
private const val CONTROLLER = "com.oplus.systemui.statusbar.seeding.CapsulePluginContainerController"

/** 避让区所属的状态栏位置。 */
private const val LOCATION = "com.android.systemui.statusbar.phone.StatusBarLocation"

/** StatClock 保存分钟区布局宽度的公开字段名。 */
private const val MINUTES_WIDTH_FIELD = "cachedMinutesLayoutWidth"

/** 状态栏分钟时钟类名（com.oplus.systemui.statusbar.widget.StatClock）。 */
private const val STAT_CLOCK_CLASS = "com.oplus.systemui.statusbar.widget.StatClock"

/** 状态栏时钟的资源 id 与所在包，顺序即查找顺序。 */
private val CLOCK_IDS =
    listOf(
        "clock" to "com.android.systemui",
        "status_bar_clock" to "com.android.systemui",
        "status_bar_clock" to "android",
        "status_bar_elapsed_time" to "android",
    )
