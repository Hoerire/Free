package io.github.hoerire.free.hook.fluidcloud

import android.graphics.Rect
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.runtime.OemReflection
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * 本模块发布的胶囊只读：不响应点击、长按，手指落在胶囊上时这次触摸原样交给下层；
 * 系统自己的流体云胶囊（音乐、导航、充电等）照常交互。
 *
 * 像滚动通知一样，胶囊只是给用户读几秒钟的展示，看过就消失，没有可以点开的内容。
 *
 * 原生把胶囊的手势做在胶囊根布局 [CONTAINER_ROOT] 上（本机插件反编译）：
 * [CONTAINER_ROOT] 的 onInterceptTouchEvent 在有胶囊时一律拦截，onTouchEvent 自己判定点击、长按与滑动，
 * 点击经视图模型发出「展开卡片」的事件；[CAPSULE_VIEW] 只在构造时 setClickable(true)，从不挂点击监听，
 * 也不处理触摸。所以只把胶囊视图改成不可点击挡不住点击，触摸要在根布局上放行：
 *
 * - 触摸穿透：挂在 [CONTAINER_ROOT] 自己声明的 dispatchTouchEvent 上。按下时落点在本模块胶囊的点击区里
 *   （见 [pressedModuleCapsule]），这次触摸直接返回 false、不执行原生：根布局不拦截、不处理，也不分发给
 *   里面的视图，触摸交回宿主状态栏，由状态栏自己决定（如下拉通知栏）；
 * - 兜底：插件以后的版本若不再重写 dispatchTouchEvent，改在 onInterceptTouchEvent / onTouchEvent 上放行
 *   （不拦截、不处理），这时靠下面的标志让胶囊视图自己也不吃触摸；
 * - 点击、长按、焦点：本模块的 [CAPSULE_VIEW] 清掉点击、长按、触摸监听，并置为不可点击、不可长按、
 *   不可获取焦点。在胶囊挂上窗口、每次显示（原生切换可见性都走 setHidden）之后各校正一次，按下时再校正一次。
 *
 * 只处理本模块发布的胶囊：只问 [FluidCloudCapsuleLayoutHook.isShownByModule]（登记表，加上已收回但还在退场动画里的页面），
 * 这里不另行登记。
 * 按下时根布局里可见的胶囊只要有一个不是本模块的（切换动画里本模块的与系统的可能同时可见），或没有可见的
 * 胶囊（例如收成迷你小圆点），这次触摸就按原生处理；落点不在点击区里（根布局两侧的空白）也按原生处理，
 * 系统在空白处的滑动切换照常可用。
 *
 * 显示、进场与退场动画、文字滚动、自动消失都不经过这里。钩子只挂在插件类自己声明的方法上，
 * 不挂所有视图共用的 View / ViewGroup 触摸方法。所有入口都不向宿主抛异常。
 */
internal class FluidCloudCapsuleReadonlyHook(private val module: XposedModule) {

    /** 每个胶囊根布局当前这一轮触摸是否放行；按下时重新判定。只在主线程读写，键是弱引用。 */
    private val passing = WeakHashMap<View, Boolean>()

    /** 点击区的范围换算，逐次复用；只在主线程使用。 */
    private val area = Rect()

    /** 在插件类加载器就绪后安装，与胶囊尺寸、文字滚动钩子同批；插件重新加载后对新类再次安装。 */
    fun install(pluginLoader: ClassLoader) {
        installTouchHooks(pluginLoader)
        installFlagHooks(pluginLoader)
    }

    /**
     * 触摸穿透：挂在 [CONTAINER_ROOT] 自己声明的三个触摸方法上，各自独立安装。
     *
     * dispatchTouchEvent 是主入口：本模块胶囊上的触摸不交给原生，直接返回 false。
     * 另外两个是兜底，供插件以后的版本不再重写 dispatchTouchEvent 时使用：不拦截、不处理。
     * 三个方法都只认插件类自己声明的：沿继承链去找会落到所有视图共用的 View / ViewGroup 方法上。
     */
    private fun installTouchHooks(pluginLoader: ClassLoader) {
        val rootClass =
            OemReflection.loadOrNull(pluginLoader, CONTAINER_ROOT) ?: return skipped("CONTAINER_ROOT")
        val motionEvent = MotionEvent::class.java
        var passthrough = false
        var fallback = 0

        fun attach(method: Method?, part: String) {
            if (method == null) {
                skipped(part)
                return
            }
            val hooked =
                runCatching {
                    method.isAccessible = true
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId(HOOK_ID + "." + part)
                        .intercept { hookCall ->
                            if (passThrough(hookCall)) {
                                // 已放行：不执行原生，按「没有拦截、没有处理」返回。
                                false
                            } else {
                                hookCall.proceed()
                            }
                        }
                    true
                }
                    .onFailure { failed(part, it) }
                    .getOrDefault(false)
            if (!hooked) return
            if (part == DISPATCH) {
                passthrough = true
            } else {
                fallback++
            }
        }

        attach(declared(rootClass, "dispatchTouchEvent", motionEvent), DISPATCH)
        attach(declared(rootClass, "onInterceptTouchEvent", motionEvent), INTERCEPT)
        attach(declared(rootClass, "onTouchEvent", motionEvent), TOUCH)
        when {
            passthrough -> ModuleLog.info("FLUID_CAPSULE_READONLY_INSTALLED")
            fallback > 0 -> ModuleLog.info("FLUID_CAPSULE_READONLY_INSTALLED_FALLBACK")
        }
    }

    /**
     * 点击、长按、焦点：在胶囊挂上窗口、每次显示之后各校正一次，这两个时机都在原生绑定内容之后；
     * 按下时 [passThrough] 还会再校正一次。
     */
    private fun installFlagHooks(pluginLoader: ClassLoader) {
        val capsuleClass =
            OemReflection.loadOrNull(pluginLoader, CAPSULE_VIEW) ?: return skipped("CAPSULE_VIEW")

        fun attach(method: Method?, part: String): Boolean {
            if (method == null) {
                skipped(part)
                return false
            }
            return hookAfter(method, part)
        }

        var hooked = 0
        if (attach(declared(capsuleClass, "onAttachedToWindow"), ATTACHED)) hooked++
        if (attach(declared(capsuleClass, "setHidden", Boolean::class.javaPrimitiveType!!), HIDDEN)) hooked++
        if (hooked > 0) ModuleLog.info("FLUID_CAPSULE_READONLY_FLAGS_INSTALLED")
    }

    /**
     * 钩住 [method]：原生执行完之后，如果这个胶囊是本模块发布的，就清掉它的点击能力。
     *
     * @return 是否挂上；挂不上时记 FAILED，不向调用方抛异常。
     */
    private fun hookAfter(method: Method, part: String): Boolean =
        runCatching {
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(HOOK_ID + "." + part)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    runCatching { neutralizeIfPublished(hookCall.thisObject as? View) }
                    proceeded
                }
            true
        }
            .onFailure { failed(part, it) }
            .getOrDefault(false)

    // ---- 触摸 ----------------------------------------------------------------------

    /** 根布局上的这次触摸是否放行（不交给原生）。 */
    private fun passThrough(chain: XposedInterface.Chain): Boolean {
        val root = chain.thisObject as? View
        val event = chain.getArg(0) as? MotionEvent
        if (root == null || event == null) return false
        return passThrough(root, event)
    }

    /**
     * 只在按下（ACTION_DOWN）时判定一次，同一轮触摸的后续事件沿用这个结论。
     *
     * 放行时根布局对按下调用的 dispatchTouchEvent 返回 false，宿主随即不再把这次触摸的后续事件发给它；
     * 兜底的另外两个方法各自也会在按下时问到同一个结论。
     */
    private fun passThrough(root: View, event: MotionEvent): Boolean {
        // 触摸分发与插件视图都只在主线程；其余线程交还原生。
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val pressed = pressedModuleCapsule(root, event)
            passing[root] = pressed != null
            if (pressed != null) {
                neutralize(pressed)
                ModuleLog.info("FLUID_CAPSULE_READONLY_PASSTHROUGH")
            }
        }
        return passing[root] == true
    }

    /**
     * 按下时这次触摸是否落在本模块胶囊的点击区上；是则返回这个胶囊视图，否则返回 null。
     *
     * 点击区取原生判定点击用的范围：胶囊视图的父布局（原生胶囊容器），即胶囊本身加上两侧的留白与
     * 「还有其它胶囊」的小圆点，高度占满。它比胶囊本身略大，手指稍微偏出胶囊也不会点到本模块的胶囊；
     * 它不随胶囊的进场、切换动画移动。落点用事件在根布局里的坐标与这个范围比对。
     */
    private fun pressedModuleCapsule(root: View, event: MotionEvent): View? {
        val capsules = ArrayList<View>(CAPSULES_GUESS)
        collectCapsules(root, SEARCH_DEPTH, capsules)
        var published: View? = null
        for (capsule in capsules) {
            if (capsule.visibility != View.VISIBLE) continue
            // 有系统自己的胶囊同时可见：这次触摸可能是在点它，整体按原生处理。
            if (!publishedByModule(capsule)) return null
            published = capsule
        }
        val shown = published ?: return null
        val container = (shown.parent as? View) ?: shown
        if (!boundsInRoot(root, container, area)) return null
        val inside = event.x >= area.left && event.x < area.right && event.y >= area.top && event.y < area.bottom
        return if (inside) shown else null
    }

    /** [CONTAINER_ROOT] 下几层以内的胶囊视图；找到胶囊视图后不再往它的内容里找。 */
    private fun collectCapsules(view: View, depth: Int, out: MutableList<View>) {
        if (view.javaClass.name == CAPSULE_VIEW) {
            out += view
            return
        }
        if (depth <= 0 || view !is ViewGroup) return
        for (index in 0 until view.childCount) {
            collectCapsules(view.getChildAt(index), depth - 1, out)
        }
    }

    /** 把 [view] 的范围换算到根布局 [root] 的坐标系里，写进 [out]；[view] 不在根布局下面时返回 false。 */
    private fun boundsInRoot(root: View, view: View, out: Rect): Boolean {
        var left = view.left
        var top = view.top
        var current = view
        // 逐层换算：先扣掉上一层布局的滚动，再加上上一层布局自身的位置，直到根布局。
        while (current !== root) {
            val parent = current.parent as? View ?: return false
            left -= parent.scrollX
            top -= parent.scrollY
            if (parent === root) break
            left += parent.left
            top += parent.top
            current = parent
        }
        out.set(left, top, left + view.width, top + view.height)
        return true
    }

    // ---- 点击能力 ------------------------------------------------------------------

    /** 这个胶囊是本模块发布的时，清掉它的点击能力。 */
    private fun neutralizeIfPublished(capsuleView: View?) {
        if (capsuleView == null || !publishedByModule(capsuleView)) return
        neutralize(capsuleView)
        ModuleLog.info("FLUID_CAPSULE_READONLY_NEUTRALIZED")
    }

    /**
     * 让胶囊视图自己也不响应点击、长按，并且不吃触摸。
     *
     * 先清监听、再关标志，顺序不能反：setOnClickListener(null) 这类方法会把对应的标志重新置为 true。
     */
    private fun neutralize(capsuleView: View) {
        capsuleView.setOnClickListener(null)
        capsuleView.setOnLongClickListener(null)
        capsuleView.setOnContextClickListener(null)
        capsuleView.setOnTouchListener(null)
        capsuleView.isClickable = false
        capsuleView.isLongClickable = false
        capsuleView.isContextClickable = false
        capsuleView.isFocusable = false
        capsuleView.isFocusableInTouchMode = false
    }

    /**
     * 是否本模块发布的胶囊：只问登记表。已经收回、还在退场动画里的胶囊在离开窗口之前同样算在内，
     * 它不会在退出途中突然变得可以点击。取不到通知 key 或查询出错时按「不是」处理，保持原生。
     */
    private fun publishedByModule(capsuleView: View): Boolean =
        runCatching { FluidCloudCapsuleLayoutHook.isShownByModule(capsuleView) }.getOrDefault(false)

    // ---- 安装辅助 ------------------------------------------------------------------

    /** 插件类自己声明的方法；只查本类，找不到返回 null。 */
    private fun declared(type: Class<*>, name: String, vararg parameters: Class<*>): Method? =
        runCatching { type.getDeclaredMethod(name, *parameters) }.getOrNull()

    private fun failed(part: String, throwable: Throwable) {
        ModuleLog.warn("FLUID_CAPSULE_READONLY_FAILED_" + part, throwable)
    }

    private fun skipped(part: String) {
        ModuleLog.debug { "FLUID_CAPSULE_READONLY_SKIPPED_$part" }
    }
}

private const val HOOK_ID = "free.systemui.fluid_cloud.capsule_readonly"

/** 根布局上的三个触摸方法，也用作钩子 id 与日志码的后缀。 */
private const val DISPATCH = "DISPATCH"
private const val INTERCEPT = "INTERCEPT"
private const val TOUCH = "TOUCH"

/** 胶囊视图上用来校正点击标志的两个方法，同样用作钩子 id 与日志码的后缀。 */
private const val ATTACHED = "ATTACHED"
private const val HIDDEN = "HIDDEN"

/** 插件的胶囊根布局：胶囊视图的上一层的上一层，原生在这里接管触摸。 */
private const val CONTAINER_ROOT =
    "com.oplus.systemui.plugins.seedling.capsule.ui.view.CapsuleContainerRoot"

/** 插件的胶囊视图。 */
private const val CAPSULE_VIEW =
    "com.oplus.systemui.plugins.seedling.capsule.ui.view.CapsuleView"

/** 在根布局下找胶囊视图的层数：根布局 → 胶囊容器 → 胶囊视图，多留一层。 */
private const val SEARCH_DEPTH = 3

/** 收集胶囊视图时列表的初始容量。 */
private const val CAPSULES_GUESS = 4
