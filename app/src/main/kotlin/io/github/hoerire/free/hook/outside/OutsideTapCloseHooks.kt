package io.github.hoerire.free.hook.outside

import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.window.OutsideTapCloseModePolicy
import java.util.WeakHashMap
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.ViewConfiguration
import io.github.hoerire.free.gesture.ScreenRect
import io.github.hoerire.free.logic.window.OutsideTapCloseRegionPolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.core.ColorOsDisplayContentImeAccess
import io.github.hoerire.free.platform.coloros.core.ColorOsImeInsetsAccess
import io.github.hoerire.free.platform.coloros.core.ColorOsTaskImeBoundsAccess
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
import android.os.SystemClock
import io.github.hoerire.free.gesture.ImeTransitionGuard
import android.content.ComponentName
import android.content.Intent
import android.view.InputDevice
import io.github.hoerire.free.config.OutsideTapCloseMode
import io.github.hoerire.free.gesture.OutsideTapGestureEngine
import io.github.hoerire.free.logic.window.OutsideTapCloseReleasePolicy
import java.util.IdentityHashMap
import android.graphics.RegionIterator
import io.github.hoerire.free.logic.window.OutsideTapCloseBottomStrip
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.log.VerboseLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.logic.window.OutsideTapCloseEvictionContext
import io.github.hoerire.free.logic.window.OutsideTapCloseEvictionOrder
import io.github.hoerire.free.logic.window.OutsideTapDockSwipePolicy
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFlexibleWindowState
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformTaskReader
import io.github.hoerire.free.platform.coloros.freeform.ColorOsFreeformWindowActions
import io.github.hoerire.free.hook.float.PendingDock
import io.github.hoerire.free.logic.window.FloatKeepAlivePolicy
import io.github.hoerire.free.logic.radial.CloseDecision
import io.github.hoerire.free.logic.radial.ClosePolicy
import io.github.hoerire.free.logic.window.OutsideTapCloseExitVerdict
import io.github.hoerire.free.platform.coloros.freeform.BubbleDemotionGuard
import io.github.hoerire.free.platform.coloros.freeform.WindowMuteEvents
import java.lang.reflect.Constructor
import io.github.hoerire.free.hook.system.TaskCloseGuard

// 合并自：OutsideTapCloseRuntime、OutsideTapCloseState、OutsideTapCloseHostAccess、OutsideTapCloseReflection、OutsideTapCloseImeGuard、OutsideTapCloseTaskAccess



/** 当前配置快照的来源；安装时注入，运行时无需持有安装器。 */
@Volatile
internal var outsideTapSettingsSource: (() -> ModuleSettingsSnapshot?)? = null

/** 底部横条点击与关窗复核用的配置快照；尚未注入时不处理（返回 null）。 */
internal fun outsideTapSettings(): ModuleSettingsSnapshot? = outsideTapSettingsSource?.invoke()

/**
 * 关闭小窗的运行时入口：构造各司其职的协作者，并把挂钩的调用转给对应协作者。
 *
 * - [OutsideTapCloseRegionPlanner]：触摸区规划与保护标记；
 * - [OutsideTapCloseStripTap]：底部横条点击；
 * - [OutsideTapClosePointerTracker]：窗外点击手势跟踪；
 * - [OutsideTapCloseWindowCloser]：关窗动作。
 *
 * 协作者共享同一份 [OutsideTapCloseState]。操作都发生在宿主输入线程或主线程上，
 * 跨线程访问的状态由各自容器的锁保护。
 */
internal class OutsideTapCloseRuntime(
    members: OutsideTapCloseMembers,
    onFailure: (String, Throwable) -> Unit,
    private val environmentActive: () -> Boolean,
) {
    private val state = OutsideTapCloseState()
    private val host = OutsideTapCloseHostAccess(members)
    private val ime = OutsideTapCloseImeGuard(members)
    private val closer = OutsideTapCloseWindowCloser(members, host, state, environmentActive)
    private val regions =
        OutsideTapCloseRegionPlanner(members, host, ime, state, environmentActive, onFailure)
    private val strip = OutsideTapCloseStripTap(members, host, environmentActive, closer)
    private val pointers =
        OutsideTapClosePointerTracker(members, host, ime, state, environmentActive)

    /** 配置或环境变化：中止进行中的手势，并按新快照重算所有已知 caption 的触摸区。 */
    fun onSettingsChanged(settings: ModuleSettingsSnapshot) {
        pointers.interruptAll()
        for (caption in state.captionSnapshot()) {
            // 回调线程不定（设置推送/环境兜底在调用方线程同步派发）；
            // caption 属 android.ui 线程，必须 post 回其自身 Handler 重算（与贴边白条同范式）。
            val handler = (caption as? View)?.handler
            if (handler == null) {
                // 未附着窗口：无触摸区可重算；重新附着时宿主会再次触发 updateTouchRegion。
                continue
            }
            handler.post { regions.refreshAfterChange(caption) }
        }
        val protectionWanted =
            OutsideTapCloseModePolicy.protectionWanted(
                environmentActive = environmentActive(),
                moduleActive = settings.enabled,
                configured = settings.outsideTapCloseMode,
            )
        if (!protectionWanted) {
            state.clearProtection()
        }
    }

    /** 「底部横条」档：处理 FlexibleCaptionView 的触摸分发。 */
    fun handleCaptionTouch(caption: Any, event: MotionEvent) {
        strip.handleCaptionTouch(caption, event)
    }

    /** 记录宿主这次传进来的原始触摸区，后续刷新时用它重新触发计算。 */
    fun rememberIncoming(caption: Any, region: Region) {
        regions.rememberIncoming(caption, region)
    }

    /** 计算本次要写回宿主的触摸区；返回 null 表示这次不改写。 */
    fun planRegion(
        caption: Any,
        incoming: Region,
        settings: ModuleSettingsSnapshot,
    ): OutsideTapCloseTouchPlan? = regions.planRegion(caption, incoming, settings)

    /** 异常兜底：撤销该 caption 的保护标记。 */
    fun dropProtection(caption: Any) {
        regions.dropProtection(caption)
    }

    /** 触摸区已成功写回宿主。 */
    fun confirmProtected(caption: Any, task: Any) {
        regions.confirmProtected(caption, task)
    }

    /** 小窗尺寸稳定后补算一次触摸区。 */
    fun refreshCaptionRegion(controller: Any, task: Any) {
        regions.refreshCaptionRegion(controller, task)
    }

    /** 处理一次全局指针事件；返回确认的窗外动作（关闭/收贴边浮标），不触发时为 null。 */
    fun handleBeforePointer(
        listener: Any,
        event: MotionEvent,
        settings: ModuleSettingsSnapshot,
    ): OutsideTapActionRequest? = pointers.handleBeforePointer(listener, event, settings)

    /** 异常兜底：中止该监听器上进行中的手势。 */
    fun interrupt(listener: Any) {
        pointers.interrupt(listener)
    }

    /** 窗外点击确认后关闭该任务；调用方已做过去抖。 */
    fun handleOutsideTapClose(listener: Any, task: Any) {
        closer.handleOutsideTapClose(listener, task)
    }

    /** 窗外点击确认后把该自由浮窗收成贴边浮标；调用方已做过去抖。 */
    fun handleOutsideTapDock(listener: Any, task: Any, tapX: Float) {
        closer.handleOutsideTapDock(listener, task, tapX)
    }
}


/**
 * 关闭小窗的运行时状态：已知的 caption、受保护的任务与记录的原始触摸区。
 *
 * 容器一律用弱引用：caption 与任务对象由宿主管理生命周期，强引用会让已销毁的窗口对象
 * 随模块长期驻留。状态可能在输入线程与主线程上被访问，每个容器用自身的锁保护。
 */
internal class OutsideTapCloseState {

    /** 已知的 caption；配置变化时逐个重算触摸区。 */
    private val captions = WeakHashMap<Any, Unit>()

    /** 触摸区已并入窗外区域的任务。 */
    private val protectedTasks = WeakHashMap<Any, Unit>()

    /** 每个 caption 最近一次由宿主传入的原始触摸区；刷新时用它重新触发计算。 */
    private val captionRegions = WeakHashMap<Any, Region>()

    fun rememberCaption(caption: Any) {
        synchronized(captions) { captions[caption] = Unit }
    }

    fun captionSnapshot(): List<Any> = synchronized(captions) { captions.keys.toList() }

    fun isProtected(task: Any): Boolean =
        synchronized(protectedTasks) { protectedTasks.containsKey(task) }

    fun protect(task: Any) {
        synchronized(protectedTasks) { protectedTasks[task] = Unit }
    }

    fun unprotect(task: Any) {
        synchronized(protectedTasks) { protectedTasks.remove(task) }
    }

    fun clearProtection() {
        synchronized(protectedTasks) { protectedTasks.clear() }
    }

    /** 记录宿主这次传入的原始触摸区（副本）。 */
    fun rememberRegion(caption: Any, region: Region) {
        synchronized(captionRegions) { captionRegions[caption] = Region(region) }
    }

    /** 已记录的原始触摸区副本；未记录时为 null。 */
    fun recordedRegion(caption: Any): Region? =
        synchronized(captionRegions) { captionRegions[caption]?.let(::Region) }

    /**
     * 按任务反查已记录的 caption；没有对应记录时为 null。
     *
     * 先在锁内取出 caption 快照，再在锁外逐个读取任务。
     */
    fun captionForTask(task: Any, taskOfCaption: (Any) -> Any?): Any? {
        val known = synchronized(captionRegions) { captionRegions.keys.toList() }
        return known.firstOrNull { caption -> taskOfCaption(caption) === task }
    }
}


/** 诊断日志的固定标签：与宿主日志混排时靠它过滤。 */
private const val DIAG_TAG = "FFOUT"

/** 普通小窗在宿主里的柔性状态值；其余状态由宿主自己管。 */
private const val ORDINARY_ZOOM_STATE = 1

/** 排障日志：诊断模式关闭时，连字符串拼接一起跳过。 */
internal fun outsideTapDiag(message: () -> String) {
    ModuleLog.debug(DIAG_TAG, message)
}

/** 屏幕坐标矩形在宿主类型与纯逻辑类型之间转换；两者都按左闭右开表达，转换不改变数值。 */
internal fun Rect.toScreenRect(): ScreenRect = ScreenRect(left, top, right, bottom)

internal fun ScreenRect.toRect(): Rect = Rect(left, top, right, bottom)

/**
 * 宿主状态读取：只通过反射取值并归一结果，不做判断。
 *
 * 取不到值时返回 null 或否定值（false、空列表），是否降级由调用方决定。
 * 宿主返回的对象一律不修改：参与区域运算的窗口可见边界取副本，其余边界先转换为纯逻辑类型。
 */
internal class OutsideTapCloseHostAccess(private val members: OutsideTapCloseMembers) {

    /** caption 所属的任务；caption 未关联任务时为 null。 */
    fun captionTask(caption: Any): Any? = members.captionTask.get(caption)

    /** caption 所属的小窗控制器；未关联时为 null。 */
    fun captionController(caption: Any): Any? = members.captionController.get(caption)

    /** 小窗控制器持有的上下文；取不到时为 null。 */
    fun contextOf(controller: Any): Context? = members.controllerContext.get(controller) as? Context

    /** 显示密度；上下文不可用时按 1 处理。 */
    fun densityOf(controller: Any): Float =
        contextOf(controller)?.resources?.displayMetrics?.density ?: 1f

    /**
     * 窗口是否为普通小窗：只有柔性状态为 [ORDINARY_ZOOM_STATE] 的窗口参与关闭小窗，
     * 游戏助手自己管理的窗口不在其列。
     */
    fun isOrdinaryZoom(controller: Any, task: Any): Boolean =
        members.taskFlexibleState.invokeOutsideTap(controller, task, ORDINARY_ZOOM_STATE) == true

    /** 小窗菜单是否正在显示。 */
    fun menuShowing(controller: Any): Boolean =
        members.menuShowing.invokeOutsideTap(controller) == true

    /** 宿主是否声明当前忽略触摸区扩展。 */
    fun ignoresExpandRegion(controller: Any, displayContent: Any): Boolean =
        members.ignoreExpandRegion.invokeOutsideTap(controller, displayContent) == true

    /** 宿主当前是否响应小窗的输入事件。 */
    fun canRespondEvent(controller: Any): Boolean =
        members.canRespondEvent.invokeOutsideTap(controller) == true

    /** 顶层小窗任务；没有小窗时为 null。 */
    fun topZoomTask(controller: Any): Any? =
        members.topZoomTask.invokeOutsideTap(controller)

    /** 任务所在的显示内容；任务未挂到显示上时为 null。 */
    fun displayContentOf(task: Any): Any? =
        members.taskDisplayContent.invokeOutsideTap(task)

    /** 显示内容的边界；取不到时为 null。 */
    fun displayBoundsOf(displayContent: Any): Rect? =
        members.displayBounds.invokeOutsideTap(displayContent) as? Rect

    /** 宿主划出的点击排除区；没有时为 null。 */
    fun tapExcludedRegion(controller: Any, displayContent: Any): Region? =
        members.tapExcludeRegion.invokeOutsideTap(controller, displayContent, null) as? Region

    /** 落点是否落在任意一个可点击的小窗区域内。 */
    fun hitsTouchableRegion(controller: Any, x: Int, y: Int): Boolean =
        members.touchableRegionHit.invokeOutsideTap(controller, x, y) == true

    /**
     * 窗口可见边界的副本：输入法避让后的边界非空时优先采用，否则取普通可见边界。
     * 输入法避让会平移、裁短小窗，普通可见边界不能代表避让状态。
     */
    fun visibleTaskBounds(controller: Any, task: Any): Rect? {
        val imeAdjusted = (members.imeTaskBounds.get(task) as? Rect)?.let(::Rect)?.toScreenRect()
        val visible =
            OutsideTapCloseRegionPolicy.visibleBounds(imeAdjusted) {
                (members.visibleTaskBoundsGetter.invokeOutsideTap(controller, task) as? Rect)
                    ?.let(::Rect)
                    ?.toScreenRect()
            }
        return visible?.toRect()
    }

    /** 所有浮动窗口的可见边界（空边界已剔除），用于把它们从「窗外区域」里挖掉。 */
    fun siblingBounds(controller: Any): List<Rect> {
        val raw = members.flexibleTasks.get(controller) ?: return emptyList()
        val snapshot =
            synchronized(raw) {
                (raw as? Iterable<*>)?.filterNotNull()?.toList().orEmpty()
            }
        return snapshot.mapNotNull { sibling ->
            visibleTaskBounds(controller, sibling)?.takeUnless { it.isEmpty }
        }
    }

    /** 小窗控制器的触摸阈值配置；上下文不可用时抛出 IllegalStateException。 */
    fun viewConfiguration(controller: Any): ViewConfiguration {
        val context = contextOf(controller)
        checkNotNull(context) { "Flexible task context unavailable" }
        return ViewConfiguration.get(context)
    }

    /** 小窗控制器的状态栏高度；上下文不可用时为 null。 */
    fun statusBarHeight(controller: Any): Int? {
        val context = contextOf(controller) ?: return null
        return statusBarHeight(context)
    }

    /**
     * 状态栏高度；宿主未提供该尺寸资源时为 0。
     * 读取发生在宿主的输入回调里，没有附着的 View，只能读取宿主的状态栏尺寸资源作为顶部排除区。
     */
    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    fun statusBarHeight(host: Context): Int {
        val id = host.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id == 0) return 0
        return host.resources.getDimensionPixelSize(id)
    }
}


/** TouchListener 是内部类，只能按二进制名加载。 */
internal const val OUTSIDE_TAP_TOUCH_LISTENER_CLASS =
    "com.android.server.wm.FlexibleTaskController\$TouchListener"

/** 安装这套 hook 需要的宿主类，以及两个必须「只在本类声明」的入口方法。 */
internal class OutsideTapCloseSystemEntries(
    val listenerClass: Class<*>,
    val controllerClass: Class<*>,
    val taskClass: Class<*>,
    val taskExtClass: Class<*>,
    val displayContentClass: Class<*>,
    val windowStateClass: Class<*>,
    val captionClass: Class<*>,
    val pointerEntry: Method,
    val regionEntry: Method,
) {
    companion object {
        /**
         * 两个入口用 getDeclaredMethod 取：它们必须挂在 TouchListener / FlexibleCaptionView
         * 自己身上；沿继承链回退会落到全机共用的方法上（等于给每个 View 插一层）。
         */
        fun load(loader: ClassLoader): OutsideTapCloseSystemEntries {
            val listenerClass = loader.loadClass(OUTSIDE_TAP_TOUCH_LISTENER_CLASS)
            val controllerClass = loader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
            val taskClass = loader.loadClass(OemClasses.TASK)
            val displayContentClass = loader.loadClass(OemClasses.DISPLAY_CONTENT)
            val windowStateClass = loader.loadClass(OemClasses.WINDOW_STATE)
            val captionClass = loader.loadClass(OemClasses.FLEXIBLE_CAPTION_VIEW)
            return OutsideTapCloseSystemEntries(
                listenerClass = listenerClass,
                controllerClass = controllerClass,
                taskClass = taskClass,
                taskExtClass = loader.loadClass(OemClasses.TASK_EXT_IMPL),
                displayContentClass = displayContentClass,
                windowStateClass = windowStateClass,
                captionClass = captionClass,
                pointerEntry = listenerClass.getDeclaredMethod("onPointerEvent", MotionEvent::class.java),
                regionEntry = captionClass.getDeclaredMethod("updateTouchableRegion", Region::class.java),
            )
        }
    }
}

/**
 * 宿主侧反射成员的集中缓存。
 *
 * 字段与方法一律沿继承链向上找（厂商常把访问器放在父类），找不到直接抛异常：
 * 缺任何一项这套 hook 都失去意义，早失败比半残好排查。
 */
internal class OutsideTapCloseMembers(
    listenerClass: Class<*>,
    controllerClass: Class<*>,
    taskClass: Class<*>,
    taskExtClass: Class<*>,
    displayContentClass: Class<*>,
    windowStateClass: Class<*>,
    captionClass: Class<*>,
) {
    /** 监听器的外部字段，指向 FlexibleTaskController。 */
    val listenerController: Field = listenerClass.requireOutsideTapField("this\$0")

    val controllerContext: Field = controllerClass.requireOutsideTapField("mContext")
    val flexibleTasks: Field = controllerClass.requireOutsideTapField("mFlexibleTasks")
    val captionTask: Field = captionClass.requireOutsideTapField("mTask")
    val captionController: Field = captionClass.requireOutsideTapField("mFlexibleTaskController")

    /** caption 自己重算触摸区；以「同样的原始参数」再触发一次，走到模块侧的写入点。 */
    val refreshTouchRegion: Method = captionClass.requireOutsideTapMethod("updateTouchRegion")

    val flexibleCaptionView: Method =
        controllerClass.requireOutsideTapMethod("getFlexibleCaptionView", taskClass, String::class.java)
    val topZoomTask: Method = controllerClass.requireOutsideTapMethod("getTopZoomTask")
    val canRespondEvent: Method = controllerClass.requireOutsideTapMethod("isCanRespondEvent")
    val taskFlexibleState: Method = controllerClass.requireOutsideTapArity("isTaskInFlexibleState", 2)
    val visibleTaskBoundsGetter: Method =
        controllerClass.requireOutsideTapMethod("getFlexibleTaskVisibleBounds", taskClass)
    val touchableRegionHit: Method =
        controllerClass.requireOutsideTapArity("hasFlexibleTaskInTouchableRegion", 2)
    val menuShowing: Method = controllerClass.requireOutsideTapMethod("hasFlexibleTaskMenuShow")
    val tapExcludeRegion: Method =
        controllerClass.requireOutsideTapMethod(
            "updateWindowTapExcludeRegion",
            displayContentClass,
            Region::class.java,
        )
    val ignoreExpandRegion: Method = controllerClass.requireOutsideTapArity("isIgnoreExpandRegion", 1)

    val taskDisplayContent: Method = taskClass.requireOutsideTapMethod("getDisplayContent")
    val displayBounds: Method = displayContentClass.requireOutsideTapMethod("getBounds")
    val windowVisible: Method = windowStateClass.requireOutsideTapMethod("isVisible")
    val windowTouchableRegion: Method =
        windowStateClass.requireOutsideTapMethod("getTouchableRegion", Region::class.java)

    /** 输入法窗口、输入法 Insets 与任务避让边界的专用访问器。 */
    val imeWindowAccess = ColorOsDisplayContentImeAccess(displayContentClass, windowStateClass)
    val imeInsetsAccess = ColorOsImeInsetsAccess(displayContentClass)
    val imeTaskBounds = ColorOsTaskImeBoundsAccess(taskClass, taskExtClass, Rect::class.java)

    companion object {
        fun from(entries: OutsideTapCloseSystemEntries): OutsideTapCloseMembers =
            OutsideTapCloseMembers(
                listenerClass = entries.listenerClass,
                controllerClass = entries.controllerClass,
                taskClass = entries.taskClass,
                taskExtClass = entries.taskExtClass,
                displayContentClass = entries.displayContentClass,
                windowStateClass = entries.windowStateClass,
                captionClass = entries.captionClass,
            )
    }
}

/** 一次「窗外区域已并入」的结果：目标任务与要交给宿主的触摸区。 */
internal class OutsideTapCloseTouchPlan(val task: Any, val region: Region)

/** 一次窗外点击确认后的动作请求：目标任务、动作（关闭/收贴边浮标）与落点横坐标。 */
internal class OutsideTapActionRequest(
    val task: Any,
    val action: OutsideTapCloseModePolicy.Action,
    val tapX: Float = 0f,
)

// ---- 反射工具 ----
// 查找语义保持固定：沿继承链向上，只缓存命中结果。按精确参数类型查找时不回退到接口方法，
// 与 OemReflection.findMethod 的回退行为不同，两者不可互换。

/** 字段查找缓存：键是「类名#字段名」，只缓存命中结果。 */
private val hierarchyFieldCache = ConcurrentHashMap<String, Field>()

/** 沿继承链找字段；找不到为 null。 */
internal fun outsideTapField(start: Class<*>, name: String): Field? {
    val cacheKey = start.name + "#" + name
    hierarchyFieldCache[cacheKey]?.let { return it }
    var cursor: Class<*>? = start
    while (cursor != null) {
        val current: Class<*> = cursor
        val declared =
            try {
                current.getDeclaredField(name)
            } catch (_: NoSuchFieldException) {
                null
            }
        if (declared != null) {
            declared.apply { isAccessible = true }
            hierarchyFieldCache[cacheKey] = declared
            return declared
        }
        cursor = current.superclass
    }
    return null
}

/** 沿继承链按参数个数找方法；找不到为 null。 */
internal fun outsideTapMethod(start: Class<*>, name: String, parameterCount: Int): Method? {
    var cursor: Class<*>? = start
    while (cursor != null) {
        val current: Class<*> = cursor
        val declared =
            current.declaredMethods.firstOrNull {
                it.name == name && it.parameterCount == parameterCount
            }
        if (declared != null) {
            declared.apply { isAccessible = true }
            return declared
        }
        cursor = current.superclass
    }
    return null
}

/** 沿继承链按精确参数类型找方法；找不到为 null。 */
internal fun outsideTapMethod(start: Class<*>, name: String, types: List<Class<*>>): Method? {
    val arguments = types.toTypedArray()
    var cursor: Class<*>? = start
    while (cursor != null) {
        val current: Class<*> = cursor
        val declared =
            try {
                current.getDeclaredMethod(name, *arguments)
            } catch (_: NoSuchMethodException) {
                null
            }
        if (declared != null) {
            declared.apply { isAccessible = true }
            return declared
        }
        cursor = current.superclass
    }
    return null
}

internal fun Class<*>.requireOutsideTapField(name: String): Field =
    outsideTapField(this, name) ?: throw NoSuchFieldException(name)

internal fun Class<*>.requireOutsideTapMethod(name: String, vararg parameterTypes: Class<*>): Method =
    outsideTapMethod(this, name, parameterTypes.toList())
        ?: throw NoSuchMethodException(name)

internal fun Class<*>.requireOutsideTapArity(name: String, parameterCount: Int): Method =
    outsideTapMethod(this, name, parameterCount)
        ?: throw NoSuchMethodException(name + "/" + parameterCount)

/** 调用反射方法并还原目标异常：上层才能按真实异常类型分别处理。 */
internal fun Method.invokeOutsideTap(receiver: Any?, vararg arguments: Any?): Any? =
    try {
        invoke(receiver, *arguments)
    } catch (caught: InvocationTargetException) {
        throw caught.targetException
    }


/**
 * 输入法信号汇总与过渡闸门：每个显示内容一个闸门。
 *
 * 输入法弹出、收起、切换或高度变化时，输入法窗口的可见性、触摸区与小窗避让边界并不同步更新，
 * 只看某一帧的输入法窗口会把键盘上的点按误判成窗外点击。因此每次读取都先汇总全部可用信号
 * 传入闸门，由闸门决定落点是否放行。触摸区不挖除输入法区域：输入法窗口的层级高于标题层，
 * 键盘区域内的点按优先由输入法接收，动画期间的落点仍由闸门保守拦截。
 */
internal class OutsideTapCloseImeGuard(private val members: OutsideTapCloseMembers) {

    /** 每个显示内容的输入法过渡闸门：记住最近的输入法区域并覆盖切换动画。 */
    private val guards = WeakHashMap<Any, ImeTransitionGuard>()

    /**
     * 汇总一次输入法状态并传入闸门；不在此处从触摸区挖除输入法区域。
     * 输入法窗口层级高于标题层，键盘区域内的点按优先由输入法接收；动画期间闸门仍保守拦截窗外点击。
     */
    fun observeIme(displayContent: Any, task: Any?) {
        val now = SystemClock.uptimeMillis()
        val reading = read(displayContent, task)
        guardFor(displayContent).observe(now, reading.visible, reading.region?.toScreenRect(), reading.taskImeActive)
    }

    /** 落点是否被输入法覆盖，或正处于输入法过渡/窗口信息缺失的保守窗口内。 */
    fun blocksPoint(displayContent: Any, task: Any, x: Int, y: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val reading = read(displayContent, task)
        val guard = guardFor(displayContent)
        guard.observe(now, reading.visible, reading.region?.toScreenRect(), reading.taskImeActive)
        return guard.blocks(x, y, now)
    }

    private fun guardFor(displayContent: Any): ImeTransitionGuard =
        synchronized(guards) {
            guards.getOrPut(displayContent) { ImeTransitionGuard() }
        }

    /** 一次输入法读取的结果：是否可见、屏幕坐标下的触摸区、小窗任务是否仍处于避让状态。 */
    private class ImeObservation(
        val visible: Boolean,
        val region: Rect?,
        val taskImeActive: Boolean,
    )

    /**
     * 汇总所有可用的输入法信号，避免单一信号在过渡期失真：
     * 1. 输入法窗口（访问器与旧字段都看）的可见性与触摸区；
     * 2. InsetsStateController 的 IME 源（显示状态与屏幕边界，可选兜底）；
     * 3. 小窗任务的输入法避让边界（非空说明输入法仍介入该窗口）。
     */
    private fun read(displayContent: Any, task: Any?): ImeObservation {
        var visible = false
        var region: Rect? = null
        for (imeWindow in members.imeWindowAccess.getAll(displayContent)) {
            if (members.windowVisible.invokeOutsideTap(imeWindow) != true) continue
            visible = true
            val touchRegion = Region()
            members.windowTouchableRegion.invokeOutsideTap(imeWindow, touchRegion)
            if (!touchRegion.isEmpty) {
                val bounds = touchRegion.bounds
                region = region?.let { unionRects(it, bounds) } ?: Rect(bounds)
            }
        }
        val insets = members.imeInsetsAccess.read(displayContent)
        if (insets != null) {
            if (insets.showing) visible = true
            val frame = insets.frame as? Rect
            if (insets.showing && frame != null && !frame.isEmpty) {
                region = region?.let { unionRects(it, frame) } ?: Rect(frame)
            }
        }
        val imeTaskActive =
            task != null && (members.imeTaskBounds.get(task) as? Rect)?.isEmpty == false
        return ImeObservation(visible, region, imeTaskActive)
    }

    private fun unionRects(first: Rect, second: Rect): Rect = Rect(first).apply { union(second) }
}


/**
 * 任务与退场策略字段的只读访问。
 *
 * 只读取并归一结果，不做判断：取不到字段或读取失败时返回兜底值（任务号为 -1、包名为 null、
 * 任务为 null），由调用方决定是否继续。
 */
internal object OutsideTapCloseTaskAccess {

    /** 宿主任务号；取不到为 -1。 */
    fun taskIdOf(task: Any?): Int {
        val type = task?.javaClass ?: return -1
        val field = outsideTapField(type, "mTaskId") ?: return -1
        return runCatching { field.getInt(task) }.getOrDefault(-1)
    }

    /** 浮动任务所属包名；取不到为 null。 */
    fun packageOfTask(task: Any): String? =
        runCatching {
            (outsideTapField(task.javaClass, "realActivity")?.get(task) as? ComponentName)
                ?.packageName
        }.getOrNull()

    /** 退出策略持有的 Task。 */
    fun taskOfStrategy(strategy: Any?): Any? {
        val source = strategy ?: return null
        return runCatching { outsideTapField(source.javaClass, "mTask")?.get(source) }.getOrNull()
    }

    /** 退出策略里的任务号；取不到为 -1。 */
    fun taskIdOfStrategy(strategy: Any?): Int = taskIdOf(taskOfStrategy(strategy))

    /** 退出策略里的任务包名，用于气泡退场判定与关窗记录。 */
    fun packageOfStrategy(strategy: Any?): String? {
        val task = taskOfStrategy(strategy) ?: return null
        val intent =
            runCatching {
                task.javaClass.methods
                    .firstOrNull { it.name == "getBaseIntent" && it.parameterCount == 0 }
                    ?.apply { isAccessible = true }
                    ?.invoke(task)
            }.getOrNull() as? Intent
        return intent?.component?.packageName
    }
}

// 合并自：OutsideTapClosePointerTracker、OutsideTapCloseRegionPlanner、OutsideTapCloseStripTap



/**
 * 窗外点击手势跟踪：接收宿主的全局指针事件，判定本次是否为「窗外点击」。
 *
 * 点击分类由 OutsideTapGestureEngine 完成，落点放行条件由 [OutsideTapCloseReleasePolicy] 决定；
 * 本类只读取事件与宿主状态，并返回确认的窗外动作（关闭任务或收成贴边浮标）。
 * 返回非 null 表示「本次为窗外点击，需执行该动作」；调用方会先放行原始事件，再执行动作。
 */
internal class OutsideTapClosePointerTracker(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val ime: OutsideTapCloseImeGuard,
    private val state: OutsideTapCloseState,
    private val environmentActive: () -> Boolean,
) {
    /** 每个指针监听器的手势状态机，以监听器实例为键；整段处理都在该容器的锁内。 */
    private val engines = IdentityHashMap<Any, OutsideTapGestureEngine>()

    /** 处理一次指针事件；未确认窗外动作时返回 null。 */
    fun handleBeforePointer(
        listener: Any,
        event: MotionEvent,
        settings: ModuleSettingsSnapshot,
    ): OutsideTapActionRequest? =
        synchronized(engines) {
            val engine = engines.getOrPut(listener) { OutsideTapGestureEngine() }
            val mode =
                OutsideTapCloseModePolicy.activeMode(
                    moduleActive = settings.enabled,
                    environmentActive = { environmentActive() },
                    configured = settings.outsideTapCloseMode,
                )
            engine.updateMode(mode)
            val action = OutsideTapCloseModePolicy.actionFor(mode)
            if (action == null) {
                null
            } else {
                stepGesture(engine, listener, event, mode, action)
            }
        }

    /** 异常兜底：中止该监听器上进行中的手势。 */
    fun interrupt(listener: Any) {
        synchronized(engines) { engines[listener]?.interrupt() }
    }

    fun interruptAll() {
        synchronized(engines) { engines.values.forEach(OutsideTapGestureEngine::interrupt) }
    }

    private fun stepGesture(
        engine: OutsideTapGestureEngine,
        listener: Any,
        event: MotionEvent,
        mode: OutsideTapCloseMode,
        action: OutsideTapCloseModePolicy.Action,
    ): OutsideTapActionRequest? =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                controllerOf(listener, engine)?.let { controller ->
                    beginOutsideTap(engine, controller, event, mode)
                }

            MotionEvent.ACTION_MOVE ->
                if (!engine.isTracking) {
                    null
                } else {
                    controllerOf(listener, engine)?.let { controller ->
                        updateOutsideTap(engine, controller, event)
                    }
                }

            MotionEvent.ACTION_UP ->
                if (!engine.isTracking) {
                    engine.interrupt()
                    null
                } else {
                    controllerOf(listener, engine)?.let { controller ->
                        finishOutsideTap(engine, controller, event, action)
                    }
                }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                engine.interrupt()
                null
            }

            else -> null
        }

    /** 监听器的外部控制器；取不到就把手势状态清掉，避免跨事件残留。 */
    private fun controllerOf(listener: Any, engine: OutsideTapGestureEngine): Any? {
        val controller = members.listenerController.get(listener)
        if (controller == null) engine.interrupt()
        return controller
    }

    /** 只有单指、触摸屏、且落点确实在窗外时才开始跟踪。 */
    private fun beginOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
        mode: OutsideTapCloseMode,
    ): OutsideTapActionRequest? {
        val acceptable =
            OutsideTapCloseReleasePolicy.pressTrackable(
                mode,
                canRespondEvent = { host.canRespondEvent(controller) },
                singleFinger = {
                    event.pointerCount == 1 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
                },
                fromTouchscreen = { event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) },
            )
        if (!acceptable) {
            engine.interrupt()
            return null
        }
        val task =
            host.topZoomTask(controller)
                ?: run {
                    engine.interrupt()
                    return null
                }
        if (!host.isOrdinaryZoom(controller, task) || !releasePointEligible(controller, task, event)) {
            engine.interrupt()
            return null
        }
        // 未标记保护的小窗同样允许窗外关闭：防穿透靠触摸区扩展本身，
        // 与这里的标记无关，所以 captured 一律为 true。
        outsideTapDiag { "OUTSIDE_TAP_DOWN_protected_" + state.isProtected(task) }
        engine.begin(task, event.getPointerId(0), event.rawX, event.rawY, event.eventTime, true)
        return null
    }

    private fun updateOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
    ): OutsideTapActionRequest? {
        val task = topOrdinaryZoomTask(controller, engine) ?: return null
        val slop = host.viewConfiguration(controller).scaledTouchSlop.toFloat()
        engine.move(
            task = task,
            pointerId = event.getPointerId(0),
            pointers = event.pointerCount,
            x = event.getRawX(0),
            y = event.getRawY(0),
            slop = slop,
        )
        return null
    }

    private fun finishOutsideTap(
        engine: OutsideTapGestureEngine,
        controller: Any,
        event: MotionEvent,
        action: OutsideTapCloseModePolicy.Action,
    ): OutsideTapActionRequest? {
        if (event.pointerCount == 0) return interruptAndAbort(engine)
        val task = topOrdinaryZoomTask(controller, engine) ?: return null
        // 抬手时按当前状态重新核对一次：按下之后键盘可能刚弹出/收起，小窗可能正被
        // 输入法避让挪动，菜单也可能刚展开；按下那一刻的资格不能代表整段手势。
        if (!releasePointEligible(controller, task, event)) {
            outsideTapDiag { "OUTSIDE_TAP_UP_REJECTED" }
            engine.interrupt()
            return null
        }
        val config = host.viewConfiguration(controller)
        val index = event.actionIndex
        // 参数顺序：task, pointerId, x, y, eventTime, 长按阈值, touchSlop, 双击窗口, 双击容差。
        val triggered =
            engine.finish(
                task,
                event.getPointerId(index),
                event.getRawX(index),
                event.getRawY(index),
                event.eventTime,
                ViewConfiguration.getLongPressTimeout().toLong(),
                config.scaledTouchSlop.toFloat(),
                ViewConfiguration.getDoubleTapTimeout().toLong(),
                config.scaledDoubleTapSlop.toFloat(),
            )
        return if (triggered) OutsideTapActionRequest(task, action, event.getRawX(index)) else null
    }

    /** 顶层窗口；它不是普通小窗时中止手势并返回 null。 */
    private fun topOrdinaryZoomTask(controller: Any, engine: OutsideTapGestureEngine): Any? {
        val task = host.topZoomTask(controller)?.takeIf { host.isOrdinaryZoom(controller, it) }
        if (task == null) engine.interrupt()
        return task
    }

    private fun interruptAndAbort(engine: OutsideTapGestureEngine): OutsideTapActionRequest? {
        engine.interrupt()
        return null
    }

    /**
     * 落点本身是否属于「窗外」。
     * 每次核对都会读取一遍宿主状态并更新输入法过渡闸门；条件与顺序由放行规则固定。
     */
    private fun releasePointEligible(controller: Any, task: Any, event: MotionEvent): Boolean {
        val x = event.rawX.toInt()
        val y = event.rawY.toInt()
        return OutsideTapCloseReleasePolicy.pointOutside(x, y, ReleaseReads(controller, task, x, y))
    }

    /** 一次落点核对用到的宿主读取；显示内容在轮到时读出，并由放行规则回传给后续依赖它的读取。 */
    private inner class ReleaseReads(
        private val controller: Any,
        private val task: Any,
        private val x: Int,
        private val y: Int,
    ) : OutsideTapCloseReleasePolicy.Reads {
        override fun statusBarHeight(): Int? = host.statusBarHeight(controller)

        override fun displayContent(): Any? = host.displayContentOf(task)

        override fun ignoreExpandRegion(displayContent: Any): Boolean =
            host.ignoresExpandRegion(controller, displayContent)

        override fun menuShowing(): Boolean = host.menuShowing(controller)

        override fun imeBlocks(displayContent: Any): Boolean =
            ime.blocksPoint(displayContent, task, x, y)

        override fun insideTapExcluded(displayContent: Any): Boolean =
            host.tapExcludedRegion(controller, displayContent)?.contains(x, y) == true

        override fun insideOtherTouchableRegion(): Boolean = host.hitsTouchableRegion(controller, x, y)

        override fun visibleBounds(): ScreenRect? =
            host.visibleTaskBounds(controller, task)?.toScreenRect()
    }
}


/**
 * 触摸区规划：决定是否把窗外区域并入 caption 的触摸区，并维护保护标记。
 *
 * 放行闸门与坐标换算在 [OutsideTapCloseRegionPolicy]；本类只读取宿主状态、执行区域运算。
 * 改写触摸区是为了把「窗口之外、显示区之内的区域」并进触摸区，这样点在窗外的事件也会先送到
 * 标题输入层，模块才有机会判定要不要关窗。
 */
internal class OutsideTapCloseRegionPlanner(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val ime: OutsideTapCloseImeGuard,
    private val state: OutsideTapCloseState,
    private val environmentActive: () -> Boolean,
    private val onFailure: (String, Throwable) -> Unit,
) {
    /**
     * 计算本次要写回宿主的触摸区。
     *
     * 返回值里的 region 已经包含原触摸区与「窗外区域」的并集；返回 null 表示这次不改写。
     */
    fun planRegion(
        caption: Any,
        incoming: Region,
        settings: ModuleSettingsSnapshot,
    ): OutsideTapCloseTouchPlan? {
        state.rememberCaption(caption)
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                moduleActive = settings.enabled,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        val verdict = OutsideTapCloseRegionPolicy.evaluate(mode, readsFor(caption))
        return when (verdict) {
            is OutsideTapCloseRegionPolicy.Verdict.Skip -> {
                if (verdict.reason == OutsideTapCloseRegionPolicy.Reason.SCALE_MISMATCH) {
                    outsideTapDiag { "REGION_SCALE_MISMATCH_" + verdict.detail }
                }
                abandon(caption, verdict.reason)
            }

            is OutsideTapCloseRegionPolicy.Verdict.Expand ->
                compose(caption, incoming, verdict.window)
        }
    }

    /** 闸门所需的宿主读取；调用时机与顺序由 [OutsideTapCloseRegionPolicy.evaluate] 决定。 */
    private fun readsFor(caption: Any) =
        OutsideTapCloseRegionPolicy.Reads(
            task = { host.captionTask(caption) },
            controller = { host.captionController(caption) },
            isOrdinaryZoom = { task, controller -> host.isOrdinaryZoom(controller, task) },
            menuShowing = { controller -> host.menuShowing(controller) },
            displayContent = { task -> host.displayContentOf(task) },
            ignoreExpandRegion = { controller, displayContent ->
                host.ignoresExpandRegion(controller, displayContent)
            },
            captionSize = {
                (caption as? View)?.let { view ->
                    OutsideTapCloseRegionPolicy.CaptionSize(view.width, view.height)
                }
            },
            visibleBounds = { controller, task ->
                host.visibleTaskBounds(controller, task)?.toScreenRect()
            },
            displayBounds = { displayContent ->
                host.displayBoundsOf(displayContent)?.toScreenRect()
            },
        )

    /**
     * 拼出窗外区域并换算回 caption 坐标系。
     *
     * 状态栏、宿主排除区与其它小窗从窗外区域中挖除：这些区域仍须走宿主原有的输入通道，
     * 不能并入标题输入层。输入法区域不挖除：输入法窗口层级高于标题层，键盘区域内的点按优先由输入法接收；
     * 动画期间的保守拦截与落点放行由 [OutsideTapCloseImeGuard] 负责。
     */
    private fun compose(
        caption: Any,
        incoming: Region,
        window: OutsideTapCloseRegionPolicy.Window,
    ): OutsideTapCloseTouchPlan? {
        val visible = window.visible.toRect()
        val display = window.display.toRect()
        val outside = Region(display)
        outside.op(visible, Region.Op.DIFFERENCE)
        host.siblingBounds(window.controller).forEach { sibling ->
            outside.op(sibling, Region.Op.DIFFERENCE)
        }
        val context = host.contextOf(window.controller) ?: return abandon(caption)
        excludeStatusBar(outside, display, context)
        excludeTapExcludedRegion(outside, window.controller, window.displayContent)
        ime.observeIme(window.displayContent, window.task)
        if (outside.isEmpty) return abandon(caption, OutsideTapCloseRegionPolicy.Reason.OUTSIDE_EMPTY)

        val local = toCaptionSpace(outside, visible, window.scaleX, window.scaleY)
        if (local.isEmpty) {
            return abandon(caption, OutsideTapCloseRegionPolicy.Reason.LOCAL_OUTSIDE_EMPTY)
        }
        val combined = Region(incoming)
        combined.op(local, Region.Op.UNION)
        outsideTapDiag { "REGION_OK" }
        return OutsideTapCloseTouchPlan(window.task, combined)
    }

    /** 放弃这次保护：清掉任务标记，并留下放弃原因（仅诊断模式）。 */
    private fun abandon(
        caption: Any,
        reason: OutsideTapCloseRegionPolicy.Reason? = null,
    ): OutsideTapCloseTouchPlan? {
        if (reason != null) outsideTapDiag { "REGION_FAIL_" + reason.name }
        val task = host.captionTask(caption)
        if (task != null) {
            state.unprotect(task)
        }
        return null
    }

    /** 异常兜底：只清标记，不写原因。 */
    fun dropProtection(caption: Any) {
        abandon(caption)
    }

    /** 触摸区已成功写回：记下这个任务处于保护态。 */
    fun confirmProtected(caption: Any, task: Any) {
        state.rememberCaption(caption)
        state.protect(task)
    }

    /** 记录宿主这次传进来的原始触摸区，后续刷新时用它重新触发计算。 */
    fun rememberIncoming(caption: Any, region: Region) {
        state.rememberRegion(caption, region)
    }

    /**
     * 窗口尺寸稳定后重新触发一次触摸区计算。
     *
     * 通知中心、通知横幅、控制中心拉起的小窗，首次更新触摸区时窗口还没缩到小窗尺寸，
     * 窗外区域为空、不会产生保护标记，点击窗外就会穿透到下层应用；窗口尺寸稳定后补算一次，
     * 把窗外区域补上。
     */
    fun refreshCaptionRegion(controller: Any, task: Any) {
        if (state.isProtected(task)) {
            outsideTapDiag { "REFRESH_SKIP_protected" }
            return
        }
        val caption = captionForTask(task) ?: captionViewFallback(controller, task)
        outsideTapDiag { "REFRESH_caption_" + (if (caption != null) "ok" else "null") }
        if (caption == null) return
        recallRegion(caption)
        outsideTapDiag { "REFRESH_after_protected_" + state.isProtected(task) }
    }

    /** 配置变化后重算 caption 的触摸区；失败时撤销保护标记并上报。 */
    fun refreshAfterChange(caption: Any) {
        try {
            members.refreshTouchRegion.invokeOutsideTap(caption)
        } catch (caught: ReflectiveOperationException) {
            dropProtection(caption)
            onFailure("OUTSIDE_TAP_REGION_REFRESH_REFLECTION_FAILED", caught)
        } catch (caught: RuntimeException) {
            dropProtection(caption)
            onFailure("OUTSIDE_TAP_REGION_REFRESH_FAILED", caught)
        }
    }

    /** getFlexibleCaptionView 需要一个 tag 参数，实际常返回 null；两种参数都试一次。 */
    private fun captionViewFallback(controller: Any, task: Any): Any? =
        runCatching { members.flexibleCaptionView.invokeOutsideTap(controller, task, null) }.getOrNull()
            ?: runCatching { members.flexibleCaptionView.invokeOutsideTap(controller, task, "") }.getOrNull()

    /** 按任务反查已记录的 caption。 */
    private fun captionForTask(task: Any): Any? =
        state.captionForTask(task) { caption -> host.captionTask(caption) }

    /**
     * 重新触发一次 caption 的触摸区计算：宿主会再次回调模块侧的写入点，由模块重新并入窗外区域。
     * 没有记录过原始触摸区时无从重算。
     */
    private fun recallRegion(caption: Any) {
        val saved = state.recordedRegion(caption)
        outsideTapDiag { "REFRESH_region_" + (if (saved == null) "null" else "ok") }
        if (saved == null) return
        runCatching { members.refreshTouchRegion.invokeOutsideTap(caption) }
            .onFailure { failure -> onFailure("OUTSIDE_TAP_REFRESH_FAILED", failure) }
    }

    private fun excludeStatusBar(region: Region, display: Rect, context: Context) {
        val exclusion =
            OutsideTapCloseRegionPolicy.statusBarExclusion(
                display.toScreenRect(),
                host.statusBarHeight(context),
            )
        if (exclusion != null) region.op(exclusion.toRect(), Region.Op.DIFFERENCE)
    }

    private fun excludeTapExcludedRegion(region: Region, controller: Any, displayContent: Any) {
        val excluded = host.tapExcludedRegion(controller, displayContent) ?: return
        if (excluded.isEmpty) return
        region.op(excluded, Region.Op.DIFFERENCE)
    }

    /**
     * 把屏幕坐标的「窗外区域」映射回 caption 自己的坐标系。
     * 逐个矩形格子换算后取并集；取整规则见 [OutsideTapCloseRegionPolicy.toCaptionSpace]。
     */
    private fun toCaptionSpace(
        source: Region,
        visible: Rect,
        scaleX: Float,
        scaleY: Float,
    ): Region {
        val mapped = Region()
        val cells = RegionIterator(source)
        val cell = Rect()
        val frame = visible.toScreenRect()
        while (cells.next(cell)) {
            val local =
                OutsideTapCloseRegionPolicy.toCaptionSpace(
                    cell.toScreenRect(),
                    frame,
                    scaleX,
                    scaleY,
                )
            if (local != null) mapped.op(local.toRect(), Region.Op.UNION)
        }
        return mapped
    }
}


/**
 * 底部横条点击：处理 FlexibleCaptionView 的触摸分发，识别「点小窗底部横条」并触发关闭。
 *
 * 只在档位为底部横条、窗口为普通小窗时跟踪按下状态。点击是否成立由
 * [OutsideTapCloseBottomStrip] 判定；上滑（变迷你窗）与长按必须放行，否则会拦截宿主自身的横条手势。
 */
internal class OutsideTapCloseStripTap(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val environmentActive: () -> Boolean,
    private val closer: OutsideTapCloseWindowCloser,
) {
    /** 底部横条的按下状态，只在 caption 的触摸分发里维护。 */
    private var stripTask: Any? = null
    private var stripDownX = 0f
    private var stripDownY = 0f
    private var stripDownAt = 0L

    fun handleCaptionTouch(caption: Any, event: MotionEvent) {
        val settings = outsideTapSettings() ?: return
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                moduleActive = settings.enabled,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        if (mode != OutsideTapCloseMode.BottomTap) {
            stripTask = null
            return
        }
        val task = members.captionTask.get(caption) ?: return
        val controller = members.captionController.get(caption) ?: return
        if (!host.isOrdinaryZoom(controller, task)) {
            stripTask = null
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> recordStripPress(task, event)
            MotionEvent.ACTION_UP -> finishStripPress(controller, task, caption, event)
            MotionEvent.ACTION_CANCEL -> stripTask = null
        }
    }

    private fun recordStripPress(task: Any, event: MotionEvent) {
        stripTask = task
        stripDownX = event.rawX
        stripDownY = event.rawY
        stripDownAt = event.eventTime
    }

    /** 抬手时按在同一个窗口的横条上、时长与位移都符合点击，才投递一次关闭。 */
    private fun finishStripPress(controller: Any, task: Any, caption: Any, event: MotionEvent) {
        val pressed = stripTask
        stripTask = null
        val tapped =
            OutsideTapCloseBottomStrip.isTap(
                sameWindow = pressed === task,
                heldMs = event.eventTime - stripDownAt,
                downX = stripDownX,
                downY = stripDownY,
                upX = event.rawX,
                upY = event.rawY,
                window = { host.visibleTaskBounds(controller, task)?.toScreenRect() },
                density = { host.densityOf(controller) },
            )
        if (!tapped) return
        ModuleLog.info("BOTTOM_CLOSE_TAP")
        closer.postClose(controller, task, caption)
    }
}

// 合并自：OutsideTapCloseHookInstaller、OutsideTapCloseEvictionHook、OutsideTapCloseExitHook、OutsideTapCloseWindowCloser



/** 关闭后暂缓改写触摸区：这段空档留给宿主重排剩余贴边浮标。 */
private const val REGION_SETTLE_MS = 900L

/** 反射失败的日志最小间隔，避免热路径刷屏。 */
private const val FAILURE_LOG_GAP_MS = 10_000L

/** 小窗创建后重新触发触摸区计算的时刻。 */
private val REGION_REFRESH_DELAYS = longArrayOf(500L, 1000L, 1600L, 2600L)

/**
 * 「关闭小窗」的 hook 安装器：窗外点击关闭与底部横条关闭。
 *
 * 两组挂钩各自独立安装：任意一组搭不上（类不存在、方法签名变了）只影响它自己，
 * 其余照常工作。所有反射目标都是 system_server 内部实现，因此每个入口都走
 * 「找不到就降级、找到了才装」的路径，而不是让整个安装过程一起失败。
 * 「自动收窗」的退场入口挂钩由 [OutsideTapCloseExitHook] 单独安装，不在这里的安装范围内。
 */
@SuppressLint("PrivateApi")
internal class OutsideTapCloseHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState,
) {
    /** 失败日志节流：同一个反射失败会在热路径上反复触发。 */
    private val failures = OutsideTapCloseFailureLog()

    /** 上一次真正执行关闭的时刻。 */
    @Volatile
    private var closeFiredAt = 0L

    /** 最近一次 addFlexibleTask 的任务号与时刻（诊断用）。 */
    @Volatile
    private var lastAddedTaskId = -1

    @Volatile
    private var lastAddedAt = 0L

    fun install(classLoader: ClassLoader) {
        try {
            val entries = OutsideTapCloseSystemEntries.load(classLoader)
            val runtime =
                OutsideTapCloseRuntime(
                    members = OutsideTapCloseMembers.from(entries),
                    onFailure = failures::log,
                    environmentActive = ::environmentActive,
                )
            outsideTapSettingsSource = { configuration.snapshot }
            installCaptionTouchHook(entries, runtime)
            installProtectedRegionHook(entries, runtime)
            installCaptionRefreshHook(entries, runtime)
            configuration.observe(runtime::onSettingsChanged)
            environment.observe { runtime.onSettingsChanged(configuration.snapshot) }
            installPointerHook(entries, runtime)
            ModuleLog.info("OUTSIDE_TAP_INPUT_REGION_HOOK_INSTALLED")
        } catch (caught: ReflectiveOperationException) {
            ModuleLog.warn("OUTSIDE_TAP_TARGET_UNAVAILABLE", caught)
        } catch (caught: LinkageError) {
            ModuleLog.warn("OUTSIDE_TAP_TARGET_LINKAGE_FAILED", caught)
        }
        // 「收成贴边浮标改关闭」单独安装：它的失败不能连累窗外关闭。
        runCatching { OutsideTapCloseExitHook(module, configuration).install(classLoader) }
            .onFailure { failure ->
                ModuleLog.warn(
                    "ZOOM_REPLACE_TO_CLOSE_FAILED_" + failure.javaClass.simpleName + "_" + failure.message,
                    failure,
                )
            }
    }

    /**
     * 环境闸门：锁屏、息屏以及前台应用在排除列表内时都不参与。
     *
     * 这几种状态下没有需要关闭的小窗，触摸还可能穿透到下层界面。
     * 横屏与游戏模式不在排除范围内：「关闭小窗」只处理已打开的小窗，不涉及呼出手势。
     */
    private fun environmentActive(): Boolean =
        OutsideTapCloseModePolicy.environmentAllowed(
            moduleActive = environment.isModuleActive(refreshKeyguard = true),
            foregroundExcluded = environment.isForegroundExcluded(),
        )

    // ---- 底部横条关闭 ----

    /**
     * 挂在 FlexibleCaptionView 自己的触摸分发上，宿主自己的关闭逻辑也从这里进。
     *
     * 不能改挂 View#onTouchEvent：那是所有控件共用的方法，等于给整机每个 View
     * 的触摸分发插一层，system_server 会被拖垮。
     */
    private fun installCaptionTouchHook(entries: OutsideTapCloseSystemEntries, runtime: OutsideTapCloseRuntime) {
        runCatching {
            val dispatch = entries.captionClass.requireOutsideTapMethod("dispatchTouchEvent", MotionEvent::class.java)
            module
                .hook(dispatch)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.bottom_close_caption_touch")
                .intercept { hookCall ->
                    val caption = hookCall.thisObject
                    val event = hookCall.getArg(0) as? MotionEvent
                    if (caption != null && event != null) {
                        runCatching { runtime.handleCaptionTouch(caption, event) }
                    }
                    hookCall.proceed()
                }
            ModuleLog.info("BOTTOM_CLOSE_TOUCH_HOOK_INSTALLED")
        }.onFailure { failure -> failures.log("BOTTOM_CLOSE_TOUCH_HOOK_FAILED", failure) }
    }

    // ---- 窗外点击关闭 ----

    /**
     * 改写窗口的触摸区：把「窗口之外、显示区之内的区域」并进触摸区，
     * 这样点在窗外的事件也会先送到标题输入层，模块才有机会判定要不要关窗。
     */
    private fun installProtectedRegionHook(
        entries: OutsideTapCloseSystemEntries,
        runtime: OutsideTapCloseRuntime,
    ) {
        module
            .hook(entries.regionEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.outside_tap_input_region")
            .intercept { hookCall ->
                val caption = hookCall.thisObject ?: return@intercept hookCall.proceed()
                val incoming = hookCall.getArg(0) as? Region ?: return@intercept hookCall.proceed()
                // 刚关过窗口时宿主正在重排剩余贴边浮标；此刻再改触摸区会把重排放大成闪烁。
                if (SystemClock.uptimeMillis() - closeFiredAt < REGION_SETTLE_MS) {
                    return@intercept hookCall.proceed()
                }
                runtime.rememberIncoming(caption, incoming)
                val plan =
                    try {
                        runtime.planRegion(caption, incoming, configuration.snapshot)
                    } catch (caught: ReflectiveOperationException) {
                        runtime.dropProtection(caption)
                        failures.log("OUTSIDE_TAP_REGION_REFLECTION_FAILED", caught)
                        null
                    } catch (caught: RuntimeException) {
                        runtime.dropProtection(caption)
                        failures.log("OUTSIDE_TAP_REGION_FAILED", caught)
                        null
                    }
                if (plan == null) return@intercept hookCall.proceed()
                val result = hookCall.proceed(arrayOf(plan.region))
                runtime.confirmProtected(caption, plan.task)
                result
            }
    }

    /**
     * 小窗刚创建时窗口还是全屏尺寸，算不出窗外区域；等动画走完再触发一次计算。
     *
     * 顺带记下刚创建的任务：驱逐排序要保证它不会被宿主从尾部踢掉，
     * 否则会出现「新窗开出来立刻被自己关掉」。
     */
    private fun installCaptionRefreshHook(
        entries: OutsideTapCloseSystemEntries,
        runtime: OutsideTapCloseRuntime,
    ) {
        runCatching {
            val addTask = entries.controllerClass.requireOutsideTapMethod("addFlexibleTask", entries.taskClass)
            val scheduler = Handler(Looper.getMainLooper())
            module
                .hook(addTask)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.system.caption_region_refresh")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val controller = hookCall.thisObject
                    val added = hookCall.getArg(0)
                    if (controller != null && added != null) {
                        rememberFreshTask(added)
                        REGION_REFRESH_DELAYS.forEach { delay ->
                            scheduler.postDelayed(
                                { runCatching { runtime.refreshCaptionRegion(controller, added) } },
                                delay,
                            )
                        }
                    }
                    proceeded
                }
        }.onFailure { failure -> failures.log("OUTSIDE_TAP_REFRESH_HOOK_FAILED", failure) }
    }

    /**
     * 记下刚创建的小窗任务。
     *
     * 驱逐排序要保证新窗口不会被宿主从尾部踢掉；同时把加入时的 bounds 打成一行日志——
     * 复用小窗任务时不走 calcLaunchBounds，这行是「窗口最终摆在哪」的唯一现场证据。
     */
    private fun rememberFreshTask(task: Any) {
        lastAddedTaskId = OutsideTapCloseTaskAccess.taskIdOf(task)
        lastAddedAt = SystemClock.uptimeMillis()
        if (!VerboseLog.enabled) return
        val bounds = OemReflection.callNoArg(task, "getBounds") as? Rect
        ModuleLog.debug {
            "ZOOM_ADD_task" + lastAddedTaskId + "_" + (OutsideTapCloseTaskAccess.packageOfTask(task) ?: "-") +
                "_" + (bounds?.flattenToString() ?: "-")
        }
    }

    /** 全局指针监听：窗外短点击的判定入口。 */
    private fun installPointerHook(entries: OutsideTapCloseSystemEntries, runtime: OutsideTapCloseRuntime) {
        module
            .hook(entries.pointerEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.outside_tap_close")
            .intercept { hookCall ->
                val listener = hookCall.thisObject
                val event = hookCall.getArg(0) as? MotionEvent
                val candidate = tapStep(runtime, listener, event)
                val proceeded = hookCall.proceed()
                if (listener != null && candidate != null) {
                    fireOutsideAction(runtime, listener, candidate)
                }
                proceeded
            }
    }

    /** 把这次指针事件交给手势状态机；返回确认的窗外动作，不触发时为 null。 */
    private fun tapStep(
        runtime: OutsideTapCloseRuntime,
        listener: Any?,
        event: MotionEvent?,
    ): OutsideTapActionRequest? {
        if (listener == null || event == null) return null
        return try {
            runtime.handleBeforePointer(listener, event, configuration.snapshot)
        } catch (caught: ReflectiveOperationException) {
            runtime.interrupt(listener)
            failures.log("OUTSIDE_TAP_RUNTIME_REFLECTION_FAILED", caught)
            null
        } catch (caught: RuntimeException) {
            runtime.interrupt(listener)
            failures.log("OUTSIDE_TAP_RUNTIME_FAILED", caught)
            null
        }
    }

    /**
     * 执行一次窗外动作（关闭窗口或收成贴边浮标）。
     *
     * 一次窗外点击会连续投递多个 pointer 事件；逐个执行会表现为屏幕连续闪烁/重复收窗，
     * 所以用一个短窗口把同一串事件压成一次。
     */
    private fun fireOutsideAction(
        runtime: OutsideTapCloseRuntime,
        listener: Any,
        request: OutsideTapActionRequest,
    ) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - closeFiredAt < OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS) return
        closeFiredAt = timestamp
        if (VerboseLog.enabled) {
            ModuleLog.debug {
                when (request.action) {
                    OutsideTapCloseModePolicy.Action.Close -> "OUTSIDE_TAP_CLOSE_FIRED"
                    OutsideTapCloseModePolicy.Action.Dock -> "OUTSIDE_TAP_DOCK_FIRED"
                }
            }
        }
        try {
            when (request.action) {
                OutsideTapCloseModePolicy.Action.Close ->
                    runtime.handleOutsideTapClose(listener, request.task)
                OutsideTapCloseModePolicy.Action.Dock ->
                    runtime.handleOutsideTapDock(listener, request.task, request.tapX)
            }
        } catch (caught: ReflectiveOperationException) {
            failures.log(
                when (request.action) {
                    OutsideTapCloseModePolicy.Action.Close -> "OUTSIDE_TAP_CLOSE_REFLECTION_FAILED"
                    OutsideTapCloseModePolicy.Action.Dock -> "OUTSIDE_TAP_DOCK_REFLECTION_FAILED"
                },
                caught,
            )
        } catch (caught: RuntimeException) {
            failures.log(
                when (request.action) {
                    OutsideTapCloseModePolicy.Action.Close -> "OUTSIDE_TAP_CLOSE_FAILED"
                    OutsideTapCloseModePolicy.Action.Dock -> "OUTSIDE_TAP_DOCK_FAILED"
                },
                caught,
            )
        }
    }
}

/**
 * 失败日志节流：同一个反射失败会在热路径上反复触发，按固定间隔只输出一条。
 */
private class OutsideTapCloseFailureLog {
    /** 上一条失败日志的时间；初值取负，保证第一条一定打得出来。 */
    @Volatile
    private var lastAt = -FAILURE_LOG_GAP_MS

    fun log(code: String, throwable: Throwable) {
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastAt < FAILURE_LOG_GAP_MS) return
        lastAt = timestamp
        ModuleLog.warn(code, throwable)
    }
}


/** 宿主「该谁退出」裁决可能出现的两个 determineFlexibleTaskToExit 参数个数。 */
private val DETERMINE_EXIT_ARITIES = intArrayOf(5, 4)

/**
 * 小窗数量超限时的驱逐顺序挂钩：只把待驱逐列表重排成「最旧在尾部」，不改变任何判定。
 *
 * 宿主的超限判定把浮动窗口排成一个列表（头部是最新创建的），再从尾部往前踢，
 * 于是最新的窗口反而最先被收掉。重排后踢谁、怎么踢、动画怎么播全部交回宿主，
 * 关闭与创建仍落在同一次超限处理里。排序规则见 [OutsideTapCloseEvictionOrder]。
 */
internal class OutsideTapCloseEvictionHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    fun install(controllerClass: Class<*>) {
        val budgetEntry = outsideTapMethod(controllerClass, "handleExceedLimitFlexibleTask", 6)
        if (budgetEntry == null) {
            ModuleLog.warn("ZOOM_VICTIM_ORDER_NO_METHOD")
        } else {
            hookEvictionOrder(budgetEntry, "free.system.victim_order.budget", listArgument = 1)
        }
        // 另一条限制驱动入口（非 panoramic 的焦点重算走这里）。日志中尚未出现调用，
        // 但入口存在，排序必须一致；这里只排序、不拦截，判定与时机完全不动。
        for (arity in DETERMINE_EXIT_ARITIES) {
            val entry = outsideTapMethod(controllerClass, "determineFlexibleTaskToExit", arity) ?: continue
            hookEvictionOrder(
                entry,
                "free.system.victim_order.determine_" + entry.parameterCount,
                listArgument = 2,
            )
        }
    }

    /** 只重排列表的 hook；排序失败不得影响宿主自身的驱逐流程，因此整段捕获异常。 */
    private fun hookEvictionOrder(entry: Method, hookId: String, listArgument: Int) {
        module
            .hook(entry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId(hookId)
            .intercept { hookCall ->
                // 只服务「自动收窗」：不关窗时保持宿主原生的驱逐顺序。
                val autoClose = configuration.snapshot.autoCloseWindowEffective
                if (autoClose) {
                    val tasks = hookCall.args.getOrNull(listArgument) as? MutableList<Any?>
                    if (tasks != null) runCatching { reorderForEviction(tasks) }
                }
                if (!autoClose) return@intercept hookCall.proceed()
                // 退场钩子在同一调用栈内同步执行：标记本次退场来自宿主数量上限裁决，
                // 不依赖易受混淆/内联影响的调用栈方法名。
                OutsideTapCloseEvictionContext.enter()
                try {
                    hookCall.proceed()
                } finally {
                    OutsideTapCloseEvictionContext.exit()
                }
            }
    }

    private fun reorderForEviction(tasks: MutableList<Any?>) {
        val verbose = VerboseLog.enabled && tasks.isNotEmpty()
        if (verbose) ModuleLog.debug { "ZOOM_VICTIM_BEFORE_" + joinTaskIds(tasks) }
        val reordered =
            OutsideTapCloseEvictionOrder.reorderOldestLast(
                tasks,
                isMiniWindow = { isMiniZoomTask(it) },
                activeKey = { OutsideTapCloseEvictionOrder.activeKey(lastActiveTimeOf(it)) },
                taskId = { OutsideTapCloseTaskAccess.taskIdOf(it) },
            )
        if (reordered && verbose) ModuleLog.debug { "ZOOM_VICTIM_ORDER_OLDEST_LAST" }
        if (verbose) ModuleLog.debug { "ZOOM_VICTIM_AFTER_" + joinTaskIds(tasks) }
    }

    /** 列表内容转成任务号，仅用于诊断。 */
    private fun joinTaskIds(tasks: List<Any?>): String =
        buildString {
            tasks.forEachIndexed { index, task ->
                if (index > 0) append(',')
                append(OutsideTapCloseTaskAccess.taskIdOf(task))
            }
        }

    /** 迷你窗是收起态，额度裁决不该把它踢掉。 */
    private fun isMiniZoomTask(task: Any?): Boolean =
        task != null &&
            ColorOsFlexibleWindowState.zoomStateOf(task) == ColorOsFlexibleWindowState.MINI

    /**
     * 任务最近一次被激活的时间；字段缺失或读取失败为 null。
     *
     * 宿主的 Task.lastActiveTime 写的是 elapsedRealtime，是判断「哪个窗口最旧」的依据；
     * 任务号只是创建顺序，宿主复用同应用的 task 时编号很旧却刚刚被激活。
     */
    private fun lastActiveTimeOf(task: Any?): Long? {
        val type = task?.javaClass ?: return null
        val stamp = outsideTapField(type, "lastActiveTime") ?: return null
        return runCatching { stamp.getLong(task) }.getOrNull()
    }
}


/** 拦截初期的配置重读配额，用完后只认内存快照。 */
private const val CONFIG_RELOAD_BUDGET = 3

/** 自动收窗把浮动退场替换成退出到后台时的来源值：与窗口关闭路径同口径（底部手势来源）。 */
private const val REPLACE_TO_CLOSE_SOURCE_FROM = 1

/**
 * 「自动收窗」的退场入口挂钩：把「因窗口超过上限被收成贴边浮标」改成「直接关闭」。
 *
 * 判据是调用栈：宿主的超限/统一裁决固定经过 updateTaskMaxNum*、handleFlexibleExChange、
 * determineFlexibleTaskToExit、setLastFlexibleTaskToExit 这几处入口；用户手动拖到边缘
 * 走的是拖拽入口，不经过它们，因此不会被误伤。命中时把 ToFloat（exitTo:5）换成
 * ToBack（exitTo:6）。
 *
 * 与窗外点击关闭分开安装：这里的反射目标缺失时只记录告警，不影响其它挂钩。
 */
internal class OutsideTapCloseExitHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    /** 前几次拦截里允许强制重读磁盘配置的次数。 */
    @Volatile
    private var configReloadsLeft = CONFIG_RELOAD_BUDGET

    /** 宿主「退场入口」与「退出到后台策略」的构造器，留给后续扩展使用。 */
    @Volatile
    private var exitInnerLocked: Method? = null

    @Volatile
    private var exitBackConstructor: Constructor<*>? = null

    fun install(loader: ClassLoader) {
        val controllerClass = loader.loadClass(OemClasses.FLEXIBLE_TASK_CONTROLLER)
        // 基类的存在性先确认：拿不到它，下面的构造器与退场入口都无从校验。
        loader.loadClass(OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY)
        val floatStrategyClass = loader.loadClass(OemClasses.EXIT_FLEXIBLE_TASK_TO_FLOAT_STRATEGY)
        val backStrategyClass = loader.loadClass(OemClasses.EXIT_FLEXIBLE_TASK_TO_BACK_STRATEGY)
        val exitEntry =
            outsideTapMethod(controllerClass, "exitFlexibleTaskWindowInnerLocked", 1)
                ?: run {
                    ModuleLog.warn("ZOOM_REPLACE_TO_CLOSE_NO_METHOD")
                    return
                }
        val taskClass = loader.loadClass(OemClasses.TASK)
        val backConstructor =
            backStrategyClass.declaredConstructors
                .firstOrNull { candidate ->
                    candidate.parameterTypes.size == 2 &&
                        candidate.parameterTypes[0].isAssignableFrom(taskClass) &&
                        candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType
                }
                ?.apply { isAccessible = true }
                ?: run {
                    ModuleLog.warn("ZOOM_REPLACE_TO_CLOSE_NO_CTOR")
                    return
                }
        // 台账超限时要用同一个退场入口关掉最旧的窗口。
        exitInnerLocked = exitEntry
        exitBackConstructor = backConstructor
        OutsideTapCloseEvictionHook(module, configuration).install(controllerClass)
        module
            .hook(exitEntry)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.system.replace_to_close")
            .intercept { hookCall ->
                val settings = configuration.snapshot
                if (!settings.enabled) return@intercept hookCall.proceed()
                val strategy = hookCall.args.getOrNull(0)
                val floatExit = strategy != null && floatStrategyClass.isInstance(strategy)
                // 气泡启动前刚把旧窗口退成迷你窗：只放行宿主数量裁决针对本次相关窗口的
                // 浮动退场，且总闸须生效；用户关窗（ToBack）与其它窗口的退场照常执行。
                if (floatExit && settings.zoomInteractionActive &&
                    BubbleDemotionGuard.windowActive() &&
                    OutsideTapCloseExitVerdict.fromSystem(Throwable().stackTrace) &&
                    BubbleDemotionGuard.consumeFor(
                        OutsideTapCloseTaskAccess.taskIdOfStrategy(strategy),
                        OutsideTapCloseTaskAccess.packageOfStrategy(strategy),
                    )
                ) {
                    ModuleLog.debug { "ZOOM_BUBBLE_EXIT_SKIPPED" }
                    return@intercept null
                }
                // 标题栏 ×、宿主自己的关闭入口也走这里。用户明确关窗时必须先挂「正在关窗」，
                // 否则后台挂机会挡下这轮的隐藏动作：任务回后台了，窗口却还留在屏幕上。
                if (strategy != null && backStrategyClass.isInstance(strategy)) {
                    markUserClosing(strategy)
                }
                // 窗口静音的回收：退成贴边浮标的窗口还有效，静音保持；其余退场就是窗口没了。
                if (!floatExit) {
                    WindowMuteEvents.windowClosed(OutsideTapCloseTaskAccess.taskIdOfStrategy(strategy))
                }
                // 收贴边时交来的策略类偶尔不是浮动策略，只在诊断模式里留痕。
                if (strategy != null && !floatExit && VerboseLog.enabled) {
                    ModuleLog.debug { "ZOOM_EXIT_NOT_FLOAT_" + strategy.javaClass.simpleName }
                }
                if (floatExit) reloadSettingsWhenStale()
                if (floatExit && configuration.snapshot.autoCloseWindowEffective) {
                    // 宿主的「谁该退出」有两条入口：超出数量上限与统一裁决。冷启动新窗口
                    // 走的是后者，只认前者时判据不成立，旧窗口就会被原样收成贴边浮标。
                    val fromSystemVerdict =
                        OutsideTapCloseEvictionContext.active() ||
                            OutsideTapCloseExitVerdict.fromSystem(Throwable().stackTrace)
                    // 应用自己变小窗时，裁决收到的浮动条数不会超过设置值，闸门已经把它
                    // 挡在退场之前；能走到这里的都是真超限的驱逐。
                    val decision =
                        ClosePolicy.decide(
                            autoCloseEnabled = true,
                            isFloatExitStrategy = floatExit,
                            fromSystemVerdict = fromSystemVerdict,
                        )
                    if (VerboseLog.enabled) {
                        ModuleLog.debug {
                            "ZOOM_CLOSE_POLICY_" + decision.name + "_limit" +
                                (if (fromSystemVerdict) 1 else 0)
                        }
                    }
                    if (decision == CloseDecision.ReplaceWithToBack) {
                        val replacement = closeReplacementFor(strategy, backConstructor)
                        if (replacement != null) {
                            val closeId = OutsideTapCloseTaskAccess.taskIdOf(replacement.task)
                            // 替换成 to-back 这条同样要挂标记：否则贴边保活会挡住隐藏，
                            // 表现为关不掉、窗口一直压在最上层。
                            if (closeId > 0) TaskCloseGuard.begin(closeId)
                            if (VerboseLog.enabled) {
                                ModuleLog.debug { "ZOOM_REPLACE_TO_CLOSE_task" + closeId }
                            }
                            // 退场变成了真关窗：窗口确实没了，窗口静音要回收。
                            WindowMuteEvents.windowClosed(closeId)
                            // 同帧换成 ToBack；退场动画仍交给宿主照常播完。
                            return@intercept hookCall.proceed(arrayOf(replacement.strategy))
                        }
                    }
                }
                hookCall.proceed()
            }
        ModuleLog.info("ZOOM_REPLACE_TO_CLOSE_INSTALLED")
    }

    /** 快照里「自动收窗」还没打开时，用一次配额重读磁盘（可能刚在设置里拨开）。 */
    private fun reloadSettingsWhenStale() {
        if (configuration.snapshot.autoCloseWindowEffective) return
        if (configReloadsLeft <= 0) return
        configReloadsLeft--
        configuration.forceReload()
    }

    /** 用同一个退场入口构造「退出到后台」策略；构造不出来时返回 null。 */
    private fun closeReplacementFor(strategy: Any?, constructor: Constructor<*>): OutsideTapCloseReplacement? {
        val source = strategy ?: return null
        val task =
            runCatching { outsideTapField(source.javaClass, "mTask")?.get(source) }
                .getOrNull()
                ?: return null
        val replacement =
            runCatching { constructor.newInstance(task, true) }.getOrNull()
                ?: return null
        // 与底部横条关闭同一来源口径：显式标注 sourceFrom=1，避免落回来源不明的强制退场分支。
        replacement.javaClass.methods
            .firstOrNull { it.name == "setSourceFrom" && it.parameterTypes.size == 1 }
            ?.let { setter ->
                setter.apply { isAccessible = true }
                runCatching { setter.invoke(replacement, REPLACE_TO_CLOSE_SOURCE_FROM) }
            }
        return OutsideTapCloseReplacement(task, replacement)
    }

    /** 用户明确关窗：先挂「正在关窗」，避免后台挂机挡下本次退出。 */
    private fun markUserClosing(strategy: Any) {
        val closingId = OutsideTapCloseTaskAccess.taskIdOfStrategy(strategy)
        if (closingId > 0) TaskCloseGuard.begin(closingId)
    }
}

/** 一次「收贴边浮标 → 关窗」替换：要关闭的任务与交给宿主的退场策略。 */
private class OutsideTapCloseReplacement(val task: Any, val strategy: Any)


/** 同一次点击里重复触发关闭的抑制窗口。 */
internal const val OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS = 400L

/** 提交关闭后多久复核；略长于一次退场动画即可。 */
private const val CLOSE_RECHECK_DELAY_MS = 500L

/** 收成贴边浮标后贴边保活待收标记的延长窗口：覆盖贴边浮标列表跟上之前的收尾。 */
private const val DOCK_KEEP_EXTEND_MS = 15_000L

/**
 * 关窗动作：按宿主自己的链路关闭普通小窗，并复核退出是否生效。
 *
 * 关闭步骤：
 * 1. 去重：同一窗口短时间内只关一次；
 * 2. 先让「轻量打开」状态结清；
 * 3. 构造 ExitFlexibleTaskToBackStrategy(true) 并标注来源，否则会落到强制动画分支；
 * 4. 用同一个退场入口真正退出窗口；
 * 5. 失败时退回 View 层点宿主自己的关闭按钮，再失败就合成一次点击。
 *
 * 缺了 2、3 两步直接调 WMS，窗口状态会和宿主记的不一致，反复关闭会拖垮 system_server。
 */
internal class OutsideTapCloseWindowCloser(
    private val members: OutsideTapCloseMembers,
    private val host: OutsideTapCloseHostAccess,
    private val state: OutsideTapCloseState,
    private val environmentActive: () -> Boolean,
) {
    /** 关窗由输入线程触发，必须回主线程执行，否则会和窗口退出流程抢锁。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 同一窗口短时间内的重复关闭抑制。 */
    private var lastCloseAt = 0L

    /** 同一窗口短时间内的重复收贴边抑制。 */
    private var lastDockAt = 0L

    /** 把关闭投递到主线程；供输入回调上的调用方使用，失败不向输入回调抛出。 */
    fun postClose(controller: Any, task: Any, caption: Any?) {
        mainHandler.post { runCatching { closeZoomWindow(controller, task, caption) } }
    }

    /** 窗外点击确认后走的关闭入口；调用方已做过去抖。 */
    fun handleOutsideTapClose(listener: Any, task: Any) {
        if (!environmentActive()) return
        val controller = members.listenerController.get(listener) ?: return
        closeZoomWindow(controller, task, captionForTask(task))
    }

    /** 窗外点击确认后把当前自由浮窗收成贴边浮标；调用方已做过去抖。 */
    fun handleOutsideTapDock(listener: Any, task: Any, tapX: Float) {
        if (!environmentActive()) return
        val controller = members.listenerController.get(listener) ?: return
        // 输入线程触发，回主线程执行（与底部横条关闭同一投递方式），避免与窗口动画抢状态。
        mainHandler.post {
            runCatching { dockZoomWindow(controller, task, tapX) }
                .onFailure { failure -> ModuleLog.warn("OUTSIDE_TAP_DOCK_FAILED", failure) }
        }
    }

    /**
     * 把当前自由浮窗收成贴边浮标：走系统原生「小窗底部横条左右快速滑动变贴边浮标」同一路径
     * （[ColorOsFreeformWindowActions.dockFlexibleTaskByBottomSwipe]：`ExitFlexibleTaskToFloatStrategy`
     * needExitTask=false + startBounds + side + sourceFrom=1，经 `exitFlexibleTaskWindowInnerLocked`），
     * 不结束应用进程；收窗后后台挂机/白条等行为与手动收成贴边浮标一致。
     */
    private fun dockZoomWindow(controller: Any, task: Any, tapX: Float) {
        val settings = outsideTapSettings() ?: return
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                moduleActive = settings.enabled,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        if (OutsideTapCloseModePolicy.actionFor(mode) != OutsideTapCloseModePolicy.Action.Dock) return
        if (host.topZoomTask(controller) !== task) return
        if (!host.isOrdinaryZoom(controller, task)) return
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastDockAt < OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS) return
        lastDockAt = timestamp
        val context =
            host.contextOf(controller) ?: run {
                ModuleLog.warn("OUTSIDE_TAP_DOCK_NO_CONTEXT", null)
                return
            }
        val taskReader = ColorOsFreeformTaskReader(context, controller)
        val pendingPackage = runCatching { taskReader.packageOfTask(task) }.getOrNull()
        val taskId = runCatching { taskReader.taskIdOf(task) }.getOrDefault(-1)
        val packageName = pendingPackage ?: "-"
        // 原生左右滑动按方向决定贴左/贴右；窗外点击按落点半屏映射同一 side（0 左 / 1 右）。
        val side =
            OutsideTapDockSwipePolicy.sideForTap(
                tapX,
                context.resources.displayMetrics.widthPixels,
            )
        // 收窗动画期间任务可能先被暂停/停止：仅后台挂机开启时挂贴边保活待收标记，
        // 贴边浮标列表建立后由挂机守卫按列表接管；后台挂机关闭时不挂任何保活标记。
        if (pendingPackage != null && taskId > 0) {
            if (FloatKeepAlivePolicy.shouldArmPendingDock(settings.floatKeepAliveEffective)) {
                PendingDock.arm(pendingPackage, taskId)
            } else {
                PendingDock.clear(pendingPackage, taskId)
            }
        }
        outsideTapDiag { "OUTSIDE_TAP_DOCK_START_task" + taskId + "_" + packageName + "_side" + side }
        val docked =
            try {
                val actions =
                    ColorOsFreeformWindowActions(
                        windowController = controller,
                        taskReader = taskReader,
                        logger = { _, code, throwable ->
                            if (throwable != null) {
                                ModuleLog.warn(code, throwable)
                            } else {
                                ModuleLog.debug { code }
                            }
                        },
                        debug = { message -> outsideTapDiag { message } },
                        currentSettings = { outsideTapSettings() ?: settings },
                    )
                actions.dockFlexibleTaskByBottomSwipe(task, side)
            } catch (caught: ReflectiveOperationException) {
                ModuleLog.warn("OUTSIDE_TAP_DOCK_REFLECTION_FAILED", caught)
                false
            } catch (caught: RuntimeException) {
                ModuleLog.warn("OUTSIDE_TAP_DOCK_FAILED", caught)
                false
            }
        if (docked) {
            ModuleLog.infoRepeatable("OUTSIDE_TAP_DOCKED_task" + taskId + "_" + packageName)
            if (pendingPackage != null && taskId > 0) {
                if (FloatKeepAlivePolicy.shouldArmPendingDock(outsideTapSettings()?.floatKeepAliveEffective == true)) {
                    PendingDock.arm(pendingPackage, taskId, DOCK_KEEP_EXTEND_MS)
                } else {
                    PendingDock.clear(pendingPackage, taskId)
                }
            }
        } else {
            if (pendingPackage != null && taskId > 0) PendingDock.clear(pendingPackage, taskId)
            ModuleLog.warn("OUTSIDE_TAP_DOCK_FAILED_task" + taskId + "_" + packageName, null)
        }
    }

    /** 关闭小窗；前置条件在执行时逐项复核，任一不满足即放弃。 */
    fun closeZoomWindow(controller: Any, task: Any, caption: Any?) {
        // 关闭可能经主线程异步执行：按当前快照复核模块总开关与环境，任一关闭则放弃。
        val settings = outsideTapSettings() ?: return
        val mode =
            OutsideTapCloseModePolicy.activeMode(
                moduleActive = settings.enabled,
                environmentActive = { environmentActive() },
                configured = settings.outsideTapCloseMode,
            )
        // 贴边浮标档走收贴边动作，绝不能被关闭链路误当成关窗。
        if (mode == OutsideTapCloseMode.Disabled || mode == OutsideTapCloseMode.Dock) return
        if (host.topZoomTask(controller) !== task) return
        if (!host.isOrdinaryZoom(controller, task)) return
        val timestamp = SystemClock.uptimeMillis()
        if (timestamp - lastCloseAt < OUTSIDE_TAP_CLOSE_REPEAT_WINDOW_MS) return
        lastCloseAt = timestamp
        // 关闭是用户的明确意图：先让后台挂机放开这个任务，否则只会暂停、窗口不消失。
        val taskId = taskIdViaAccessor(task)
        TaskCloseGuard.begin(taskId)
        val throughStrategy = exitThroughStrategy(controller, task, caption)
        ModuleLog.info("BOTTOM_CLOSE_STRATEGY_" + throughStrategy)
        if (throughStrategy) {
            verifyCloseLater(controller, task, caption, taskId)
        } else {
            closeViaCaptionView(caption)
        }
    }

    /** 按任务反查已记录的 caption，用于 View 层回退；查不到时为 null。 */
    private fun captionForTask(task: Any): Any? =
        state.captionForTask(task) { caption -> host.captionTask(caption) }

    /** 走宿主原生退场链路；任一步拿不到就返回 false，交给 View 层兜底。 */
    private fun exitThroughStrategy(controller: Any, task: Any, caption: Any?): Boolean =
        runCatching {
            if (caption != null) settleLightOpen(controller, caption)
            val strategy = buildBackExitStrategy(controller, task) ?: return@runCatching false
            callNativeExit(controller, strategy)
            true
        }.getOrDefault(false)

    /** 让「轻量打开」状态先结清。 */
    private fun settleLightOpen(controller: Any, caption: Any) {
        val settle =
            controller.javaClass.methods.firstOrNull {
                it.name == "handleCloseEventForLightOpenIfNeed" && it.parameterCount == 1
            } ?: return
        settle.apply { isAccessible = true }
        runCatching { settle.invoke(controller, caption) }
    }

    /** 构造 ToBack 退场策略并标注来源（1）；拿不到构造函数时返回 null。 */
    private fun buildBackExitStrategy(controller: Any, task: Any): Any? {
        val loader = controller.javaClass.classLoader
        val strategyClass =
            Class.forName(OemClasses.EXIT_FLEXIBLE_TASK_TO_BACK_STRATEGY, false, loader)
        val constructor =
            strategyClass.declaredConstructors.firstOrNull { candidate ->
                candidate.parameterTypes.size == 2 &&
                    candidate.parameterTypes[1] == Boolean::class.javaPrimitiveType
            } ?: return null
        constructor.apply { isAccessible = true }
        val strategy = constructor.newInstance(task, true)
        strategyClass.methods
            .firstOrNull { it.name == "setSourceFrom" && it.parameterTypes.size == 1 }
            ?.let { setter ->
                setter.apply { isAccessible = true }
                runCatching { setter.invoke(strategy, 1) }
            }
        return strategy
    }

    /** 真正退出窗口：走同一个 innerLocked 入口，参数是策略对象。 */
    private fun callNativeExit(controller: Any, strategy: Any) {
        val baseClass =
            Class.forName(
                OemClasses.ABS_FLEXIBLE_TASK_EXIT_STRATEGY,
                false,
                controller.javaClass.classLoader,
            )
        val inner = controller.javaClass.getMethod("exitFlexibleTaskWindowInnerLocked", baseClass)
        inner.apply { isAccessible = true }
        inner.invoke(controller, strategy)
    }

    /**
     * 复核：从贴边浮标还原、刚转过方向的任务，偶尔会使本次退出被宿主丢弃，
     * 窗口停在原地（表现为「点了横条没反应」）。等退场动画走完再看一眼，
     * 还是同一个顶层普通小窗就退回 View 层点一次关闭按钮。
     */
    private fun verifyCloseLater(controller: Any, task: Any, caption: Any?, taskId: Int) {
        mainHandler.postDelayed(
            {
                runCatching {
                    if (TaskCloseGuard.active(taskId) &&
                        host.topZoomTask(controller) === task &&
                        host.isOrdinaryZoom(controller, task)
                    ) {
                        ModuleLog.warn("BOTTOM_CLOSE_STUCK_task" + taskId, null)
                        closeViaCaptionView(caption)
                    }
                }
            },
            CLOSE_RECHECK_DELAY_MS,
        )
    }

    /**
     * 回退到 View 层关闭：点宿主自己的关闭按钮。
     *
     * 这条路完全不碰 WMS，最安全；performClick 无效时再合成一次 DOWN/UP。
     */
    private fun closeViaCaptionView(caption: Any?) {
        val closeAnchor = captionCloseAnchor(caption) ?: return
        val clicked = runCatching { closeAnchor.performClick() }.getOrDefault(false)
        ModuleLog.info("BOTTOM_CLOSE_PERFORM_CLICK_" + clicked)
        if (clicked) return
        runCatching { sendSyntheticClick(closeAnchor) }
            .onFailure { failure -> ModuleLog.warn("BOTTOM_CLOSE_CLICK_FAILED", failure) }
    }

    /** caption 上的关闭按钮；只查本类声明，不做继承链回退。 */
    private fun captionCloseAnchor(caption: Any?): View? {
        val holder = caption ?: return null
        return runCatching {
            holder.javaClass.getDeclaredField("mCloseView").apply { isAccessible = true }.get(holder) as? View
        }.getOrNull()
    }

    private fun sendSyntheticClick(anchor: View) {
        val location = IntArray(2)
        anchor.getLocationInWindow(location)
        val centerX = location[0] + anchor.width / 2f
        val centerY = location[1] + anchor.height / 2f
        val timestamp = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(timestamp, timestamp, MotionEvent.ACTION_DOWN, centerX, centerY, 0)
        val up = MotionEvent.obtain(timestamp, timestamp + 40, MotionEvent.ACTION_UP, centerX, centerY, 0)
        anchor.dispatchTouchEvent(down)
        anchor.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        ModuleLog.info("BOTTOM_CLOSE_SYNTHETIC_CLICK")
    }

    /** Task.getTaskId()：底部横条关闭这条链路只用公开访问器取任务号；取不到为 -1。 */
    private fun taskIdViaAccessor(task: Any): Int =
        runCatching {
            task.javaClass.methods
                .firstOrNull { it.name == "getTaskId" && it.parameterCount == 0 }
                ?.apply { isAccessible = true }
                ?.invoke(task) as? Int
        }.getOrNull() ?: -1
}
