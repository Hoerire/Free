package io.github.hoerire.free.hook.fluidcloud

import android.os.Handler
import android.os.Looper
import android.view.View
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

/**
 * 灵动通知顶替期间，宿主的状态栏避让区不得宽于胶囊实际占用的宽度（本机 SystemUI 反编译）：
 * - 插件经 onPreChange 报占位宽度，宿主 CapsulePluginContainerController.notifyRect 按它在屏幕水平居中处划一条
 *   全状态栏高的避让区；时钟的分钟区落在区内时，整个时钟被置为不可见（OplusHomeStatusBarViewModelImpl）；
 * - 占位宽度由插件按动画场景上报，顶替期间报来的可能是系统胶囊的宽度或切换瞬间的宽度，
 *   而屏幕上只有本模块的胶囊。
 *
 * 机制：挂在 notifyRect 之后。确有系统胶囊被顶替时（容器由 [FluidCloudCapsulePreemptHook.occupiedContainer] 给出）
 * 且插件值超过胶囊容器量出的宽度时，以容器宽度临时替换插件值、重入一次原生 notifyRect（宿主按自己的算法重算避让区），
 * 随后把插件值放回。插件值不超过容器宽度时、顶替结束后，都按插件原值重算。
 *
 * 刷新时机：每次 notifyRect、顶替开始与结束、顶替中容器宽度变化。规则在 [FluidCloudCapsulePlaceholder]。
 * 只改避让区的宽度，不动插件报的其它内容。防重入：重入的那一次 notifyRect 只执行原生。
 * 钩子自身出错只记录，当次不改写。
 */
internal class FluidCloudCapsulePlaceholderHook(private val module: XposedModule) {

    private val main = Handler(Looper.getMainLooper())

    /** 宿主控制器 → 各位置此前由本模块收窄并生效的宽度。只在主线程读写，键是弱引用。 */
    private val applied = WeakHashMap<Any, HashMap<Any, Int>>()

    /** 正在由本钩子重算的控制器。只在主线程读写。 */
    private var correcting: Any? = null

    private lateinit var notifyRect: Method
    private lateinit var widths: Field

    /** 在宿主类加载器下安装；宿主类不随插件重新加载而变，只需安装一次。 */
    fun install(classLoader: ClassLoader) {
        val controller = OemReflection.loadOrNull(classLoader, CONTROLLER) ?: return skipped("CONTROLLER")
        val location = OemReflection.loadOrNull(classLoader, LOCATION) ?: return skipped("LOCATION")
        val notify =
            runCatching { controller.getDeclaredMethod("notifyRect", location) }.getOrNull()
                ?: return skipped("NOTIFY_RECT")
        val map = runCatching { controller.getDeclaredField("capsuleWithMap") }.getOrNull()
            ?: return skipped("WIDTHS")
        notify.isAccessible = true
        map.isAccessible = true
        notifyRect = notify
        widths = map
        val hooked =
            runCatching {
                module
                    .hook(notify)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId(HOOK_ID)
                    .intercept { call -> afterNotify(call) }
                true
            }.onFailure { ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_HOOK_FAILED", it) }.getOrDefault(false)
        if (!hooked) return
        current = this
        ModuleLog.info("FLUID_CAPSULE_PLACEHOLDER_INSTALLED")
    }

    /** notifyRect 的钩子体：先执行原生，再按当前状态决定是否收窄。不在主线程时转一拍。 */
    private fun afterNotify(call: XposedInterface.Chain): Any? {
        val proceeded = call.proceed()
        val controller = call.thisObject
        val location = call.getArg(0)
        if (controller == null || location == null) return proceeded
        val update = { runCatching { refresh(controller, location) }.onFailure { failed("REFRESH", it) } }
        if (Looper.myLooper() == Looper.getMainLooper()) update() else main.post { update() }
        return proceeded
    }

    /** 刷新已知控制器的全部位置。只在主线程调用。 */
    private fun refreshAll() {
        for (controller in ArrayList(applied.keys)) {
            val locations = widthsOf(controller)?.keys?.toList() ?: continue
            for (location in locations) refresh(controller, location)
        }
    }

    /** 按当前状态刷新一个位置：插件值、顶替中容器的宽度、此前收窄的结果三者交给规则判定。 */
    private fun refresh(controller: Any, location: Any) {
        if (correcting === controller) return
        val state = applied.getOrPut(controller) { HashMap() }
        val reported = widthsOf(controller)?.get(location) as? Int
        val occupied = occupiedWidth(controller)
        val plan = FluidCloudCapsulePlaceholder.plan(reported, occupied, state[location])
        // 判定依据：插件上报的宽度、胶囊的实际宽度、判定结果；同一组数值只记一次。
        ModuleLog.debug("FLUID_CAPSULE_PLACEHOLDER_CHECK") {
            "reported" + reported + " capsule" + occupied + " " + plan.javaClass.simpleName
        }
        when (plan) {
            Plan.Keep -> Unit
            Plan.Restore -> {
                rerun(controller, location, reported, null)
                state.remove(location)
                ModuleLog.info("FLUID_CAPSULE_PLACEHOLDER_RESTORED")
            }
            is Plan.Apply -> {
                rerun(controller, location, reported, plan.width)
                // 只有开始收窄的那一次记 info；顶替中宽度逐帧变化时的更新只记 debug。
                if (state[location] == null) ModuleLog.info("FLUID_CAPSULE_PLACEHOLDER_CAPPED")
                state[location] = plan.width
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
     * 灵动通知的胶囊容器挂在这个控制器持有的视图之下时，返回容器量出的宽度；否则为 null。
     * 不论有没有系统胶囊被顶替：没有系统胶囊时插件也可能在胶囊进场途中报出偏大的宽度，
     * 避让区同样不得宽于胶囊的实际宽度。
     */
    private fun occupiedWidth(controller: Any): Int? {
        val container = FluidCloudCapsulePreemptHook.moduleCapsuleContainer() ?: return null
        val hosting = hostingViews(controller)
        var current: View? = container
        while (current != null) {
            if (hosting.any { it === current }) return container.measuredWidth
            current = current.parent as? View
        }
        return null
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

        /** 顶替开始、结束或顶替中容器宽度变化后调用。只在主线程调用。 */
        fun onPreemptionChanged() {
            runCatching { current?.refreshAll() }.onFailure { ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_REFRESH_FAILED", it) }
        }
    }
}

private const val HOOK_ID = "free.systemui.fluid_cloud.capsule_placeholder"

/** 宿主的胶囊插件容器控制器：占位宽度在这里变成状态栏避让区。 */
private const val CONTROLLER = "com.oplus.systemui.statusbar.seeding.CapsulePluginContainerController"

/** 避让区所属的状态栏位置。 */
private const val LOCATION = "com.android.systemui.statusbar.phone.StatusBarLocation"
