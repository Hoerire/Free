package io.github.hoerire.free.hook.fluidcloud

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.OemReflection
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier
import java.util.WeakHashMap

/**
 * 系统自己的流体云胶囊与灵动通知的先后顺序：灵动通知到达即顶替，收起后系统胶囊由原生恢复。
 *
 * 显示点（本机插件反编译）：
 * - 插件胶囊容器 CapsuleContainer 的状态应用入口（handleUiStateChanged，即方法 h(uiState, keepCurrent)）
 *   按 uiState 增删 CapsuleView，并对每个条目执行 setHidden(条目不是当前 key，或内容状态不是 NORMAL)；
 * - CapsuleView.setHidden(boolean) 是每个胶囊可见性的唯一收口（状态应用、展开与收起动画都经过它）：
 *   隐藏即 setVisibility(INVISIBLE) 并向模型注销视图状态监听，可见时原样还原；
 * - 系统胶囊与本模块胶囊同在插件仓库的同一个入口列表里，谁可见由原生当前的 currentKey 决定。
 *
 * 机制：挂在 CapsuleView.setHidden 上，仅当「本模块的胶囊正在这个容器里显示，且容器内容状态是 NORMAL」时
 * 改写参数——本模块的胶囊一律可见，其余（系统自己的）胶囊一律隐藏；其余情况（容器里没有本模块的胶囊、
 * 内容状态 MIN/HIDE、不在主线程）一律放行原生值。只动可见性：胶囊视图与它的内容都留在容器里，
 * 不增删、不改内容，原生对胶囊的一切管理照旧。
 *
 * 恢复不经过这里，也不需要单独的恢复代码：本模块胶囊收起时控制器向原生发空列表，同一次状态应用里原生
 * 把它从容器移除并对余下的系统胶囊执行 setHidden——此刻容器里已经没有本模块胶囊，钩子放行原生值，
 * 系统胶囊按原生规则恢复。发布失败等异常路径下本模块模型仍在原生列表里、胶囊仍在屏幕上，系统胶囊继续
 * 保持隐藏，与屏幕上的实际状态一致；控制器下一次重算发出空列表后照常恢复。钩子自身出错只记录、
 * 当次放行原生，不自禁用、不计数熔断。
 *
 * 防重入：改写不直接改参数，而是补正——钩子在原生 setHidden 之后、返回之前，对需要改写的胶囊经反射
 * 再调一次 setHidden；这次调用再次进入本钩子，由 correcting 认出并只执行原生，每层只跑一次，
 * 不会无限递归（此前分段绘制钩子因无限递归让 SystemUI 反复重启，ANR 记录在 /data/anr/）。
 * 钩子体内不调用任何会回到 setHidden 的模块代码。
 *
 * 顶替开始、结束以及顶替中容器量出新的宽度时，通知 [FluidCloudCapsulePlaceholderHook] 刷新宿主的状态栏避让区。
 *
 * 「本模块的胶囊」按布局钩子的通知 key 登记表判定（FluidCloudCapsuleLayoutHook.isModuleCapsule，
 * 与页面识别、宽度限幅同一份登记表），这里不另行登记。没有插件合同解析：容器类、内容状态枚举、
 * 状态字段按类型特征解析，任一项缺失即不安装并记一条 warn（FLUID_CAPSULE_PREEMPT_SKIPPED_原因）。
 */
internal class FluidCloudCapsulePreemptHook(private val module: XposedModule) {

    /** 正在由钩子补正可见性的胶囊视图；补正调用的重入据此识别。只在主线程读写。 */
    @Volatile
    private var correcting: View? = null

    /** 被顶替隐藏过的系统胶囊视图 → 是否仍被这里强制隐藏；原生恢复时清除。只在主线程读写，键是弱引用。 */
    private val lastForced = WeakHashMap<View, Boolean>()

    /** 正在顶替的胶囊容器；顶替结束后为 null。只在主线程读写。 */
    private var active: WeakReference<ViewGroup>? = null

    /** 已挂上宽度变化监听的容器；每个容器只挂一次。只在主线程读写，键是弱引用。 */
    private val listened = WeakHashMap<ViewGroup, Boolean>()

    /** 容器的内容状态字段与 NORMAL 常量，安装时解析。 */
    private var stateField: Field? = null
    private var normal: Any? = null

    /** 在插件类加载器就绪后安装，与只读钩子同批；插件重新加载后对新类再次安装。 */
    fun install(pluginLoader: ClassLoader) {
        val capsuleClass =
            OemReflection.loadOrNull(pluginLoader, CAPSULE_VIEW) ?: return skipped("CAPSULE_VIEW")
        val containerClass =
            OemReflection.loadOrNull(pluginLoader, CAPSULE_CONTAINER) ?: return skipped("CAPSULE_CONTAINER")
        val stateType =
            OemReflection.loadOrNull(pluginLoader, CONTENT_STATE) ?: return skipped("CONTENT_STATE")
        val hidden =
            declared(capsuleClass, "setHidden", Boolean::class.javaPrimitiveType!!) ?: return skipped("SET_HIDDEN")
        val stateField = stateFieldOf(containerClass, stateType) ?: return skipped("STATE_FIELD")
        val normal = normalStateOf(stateType) ?: return skipped("NORMAL_STATE")
        val hooked =
            runCatching {
                hidden.isAccessible = true
                module
                    .hook(hidden)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId(HOOK_ID)
                    .intercept { hookCall -> interceptHidden(hookCall, hidden, stateField, normal) }
                true
            }.onFailure { failed("HOOK", it) }.getOrDefault(false)
        if (hooked) {
            current = this
            this.stateField = stateField
            this.normal = normal
            ModuleLog.info("FLUID_CAPSULE_PREEMPT_INSTALLED")
        }
    }

    /** setHidden 的钩子体：先执行原生，再按需补正一次可见性。 */
    private fun interceptHidden(
        hookCall: XposedInterface.Chain,
        hidden: Method,
        stateField: Field,
        normal: Any,
    ): Any? {
        val view = hookCall.thisObject as? View
        val native = hookCall.getArg(0) as? Boolean
        if (view != null && correcting === view) {
            // 重入：这次调用是钩子自己的补正，只执行原生。
            return hookCall.proceed()
        }
        val proceeded = hookCall.proceed()
        if (view == null || native == null) return proceeded
        val intended =
            runCatching { intendedHidden(view, native, stateField, normal) }
                .onFailure { ModuleLog.warn("FLUID_CAPSULE_PREEMPT_DECIDE_FAILED", it) }
                .getOrNull()
        if (intended == null || intended == native) return proceeded
        correcting = view
        try {
            runCatching { hidden.invoke(view, intended) }
                .onFailure { ModuleLog.warn("FLUID_CAPSULE_PREEMPT_CORRECT_FAILED", it) }
        } finally {
            correcting = null
        }
        return proceeded
    }

    /**
     * 这个胶囊此刻应有的隐藏值；放行原生时为 null。
     *
     * 顶替不生效（容器里没有本模块的胶囊）时放行原生；此前被这里隐藏过的系统胶囊此刻原生要它可见，
     * 就是恢复完成的那一刻，记一条 info（与 FLUID_CAPSULE_PREEMPT_FOREIGN_HIDDEN 配对，便于真机核对）。
     */
    private fun intendedHidden(view: View, native: Boolean, stateField: Field, normal: Any): Boolean? {
        if (Looper.myLooper() != Looper.getMainLooper()) return null
        val container = view.parent as? ViewGroup ?: return null
        val moduleOwned = moduleCapsule(view)
        val preempting = preempting(container, stateField, normal)
        track(container, preempting)
        if (!preempting) {
            if (!moduleOwned && !native && lastForced[view] == true) {
                lastForced.remove(view)
                ModuleLog.info("FLUID_CAPSULE_PREEMPT_FOREIGN_RESTORED")
            FluidCloudCapsulePlaceholderHook.onPreemptionChanged()
            }
            return null
        }
        if (moduleOwned) return false
        if (lastForced[view] != true) {
            lastForced[view] = true
            ModuleLog.info("FLUID_CAPSULE_PREEMPT_FOREIGN_HIDDEN")
            FluidCloudCapsulePlaceholderHook.onPreemptionChanged()
        }
        return true
    }

    /**
     * 记录顶替的开始与结束：两种变化都让占位钩子按新状态刷新状态栏避让区；
     * 顶替中容器每次量出新的宽度也刷新一次（开始顶替的那一拍容器还没按新内容重新量）。
     */
    private fun track(container: ViewGroup, preempting: Boolean) {
        val current = active?.get()
        if (preempting) {
            if (current === container) return
            active = WeakReference(container)
            if (listened.put(container, true) == null) {
                container.addOnLayoutChangeListener { view, _, _, _, _, oldLeft, _, oldRight, _ ->
                    if (view.right - view.left != oldRight - oldLeft) {
                        FluidCloudCapsulePlaceholderHook.onPreemptionChanged()
                    }
                }
            }
        } else if (current === container) {
            active = null
        } else {
            return
        }
        FluidCloudCapsulePlaceholderHook.onPreemptionChanged()
    }

    /**
     * 正在藏着系统胶囊的顶替容器：登记的容器此刻仍在顶替，并且里面确有系统胶囊被这里隐藏时返回它。
     * 没有系统胶囊可顶替时为 null（此时插件只按本模块的胶囊上报，不需要改写）。
     */
    private fun occupiedContainerOrNull(): ViewGroup? {
        val container = active?.get() ?: return null
        val field = stateField ?: return null
        val state = normal ?: return null
        if (!preempting(container, field, state)) {
            active = null
            return null
        }
        for (index in 0 until container.childCount) {
            val child = container.getChildAt(index)
            if (child.javaClass.name == CAPSULE_VIEW && !moduleCapsule(child) && lastForced[child] == true) {
                return container
            }
        }
        return null
    }

    /**
     * 灵动通知的胶囊正在其中显示的容器：登记的容器此刻仍在显示本模块的胶囊时返回它。
     * 与 [occupiedContainerOrNull] 不同，不要求容器里有系统胶囊被隐藏。
     */
    private fun moduleCapsuleContainerOrNull(): ViewGroup? {
        val container = active?.get() ?: return null
        val field = stateField ?: return null
        val state = normal ?: return null
        if (!preempting(container, field, state)) {
            active = null
            return null
        }
        return container
    }

    /** 顶替是否生效：本模块的胶囊正在这个容器里显示，并且容器内容状态是 NORMAL。 */
    private fun preempting(container: ViewGroup, stateField: Field, normal: Any): Boolean {
        val state =
            runCatching { stateField.get(container) }
                .onFailure { ModuleLog.warn("FLUID_CAPSULE_PREEMPT_STATE_UNREADABLE", it) }
                .getOrNull() ?: return false
        if (state !== normal) return false
        for (index in 0 until container.childCount) {
            val child = container.getChildAt(index)
            if (child.javaClass.name == CAPSULE_VIEW && moduleCapsule(child)) return true
        }
        return false
    }

    /** 是否本模块发布的胶囊：只问布局钩子的通知 key 登记表，这里不另行登记。 */
    private fun moduleCapsule(capsuleView: View): Boolean =
        runCatching { FluidCloudCapsuleLayoutHook.isModuleCapsule(capsuleView) }.getOrDefault(false)

    /** 容器里的内容状态字段：类型为内容状态枚举的唯一实例字段（按类型识别，不依赖混淆后的字段名）。 */
    private fun stateFieldOf(containerClass: Class<*>, stateType: Class<*>): Field? =
        runCatching {
            containerClass.declaredFields
                .filter { !Modifier.isStatic(it.modifiers) && it.type == stateType }
                .singleOrNull()
                ?.apply { isAccessible = true }
        }.getOrNull()

    /** 内容状态 NORMAL 常量：按枚举常量名在静态字段里找（字段名被混淆，常量名不变）。 */
    private fun normalStateOf(stateType: Class<*>): Any? =
        runCatching {
            val name = stateType.getMethod("name")
            stateType.declaredFields
                .asSequence()
                .filter { Modifier.isStatic(it.modifiers) && it.type == stateType }
                .mapNotNull { field -> runCatching { field.get(null) }.getOrNull() }
                .firstOrNull { value -> runCatching { name.invoke(value) as? String }.getOrNull() == STATE_NORMAL }
        }.getOrNull()

    /** 插件类自己声明的方法；只查本类，找不到返回 null。 */
    private fun declared(type: Class<*>, name: String, vararg parameters: Class<*>): Method? =
        runCatching { type.getDeclaredMethod(name, *parameters) }.getOrNull()

    private fun failed(part: String, throwable: Throwable) {
        ModuleLog.warn("FLUID_CAPSULE_PREEMPT_FAILED_" + part, throwable)
    }

    private fun skipped(part: String) {
        ModuleLog.warn("FLUID_CAPSULE_PREEMPT_SKIPPED_" + part, null)
    }

    companion object {
        /** 最近一次安装成功的钩子；占位钩子经它询问顶替中的容器。 */
        @Volatile
        private var current: FluidCloudCapsulePreemptHook? = null

        /** 顶替中的胶囊容器；不在顶替时为 null。只在主线程调用。 */
        fun occupiedContainer(): ViewGroup? = current?.occupiedContainerOrNull()

        /**
         * 灵动通知的胶囊正在其中显示的容器，不论有没有系统胶囊被顶替；没有时为 null。只在主线程调用。
         * 状态栏避让区的宽度以它量出的宽度为上限。
         */
        fun moduleCapsuleContainer(): ViewGroup? = current?.moduleCapsuleContainerOrNull()
    }
}

private const val HOOK_ID = "free.systemui.fluid_cloud.capsule_preempt"

/** 插件的胶囊视图。 */
private const val CAPSULE_VIEW =
    "com.oplus.systemui.plugins.seedling.capsule.ui.view.CapsuleView"

/** 插件的胶囊容器：胶囊视图的直接父布局，状态应用入口与内容状态都在它上面。 */
private const val CAPSULE_CONTAINER =
    "com.oplus.systemui.plugins.seedling.capsule.ui.view.CapsuleContainer"

/** 插件的内容状态枚举（未混淆）。 */
private const val CONTENT_STATE =
    "com.oplus.systemui.plugins.seedling.capsule.data.model.ContentState"

/** 内容状态枚举里表示正常展开显示的常量名。 */
private const val STATE_NORMAL = "NORMAL"
