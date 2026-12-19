// 合并自：OutsideTapCloseRuntime、OutsideTapCloseState、OutsideTapCloseHostAccess、OutsideTapCloseReflection、OutsideTapCloseImeGuard、OutsideTapCloseTaskAccess

package io.github.hoerire.free.hook

import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.logic.OutsideTapCloseModePolicy
import java.util.WeakHashMap
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.ViewConfiguration
import io.github.hoerire.free.gesture.ScreenRect
import io.github.hoerire.free.logic.OutsideTapCloseRegionPolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.ColorOsDisplayContentImeAccess
import io.github.hoerire.free.platform.coloros.ColorOsImeInsetsAccess
import io.github.hoerire.free.platform.coloros.ColorOsTaskImeBoundsAccess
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
                zoomInteractionActive = settings.zoomInteractionActive,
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

    /** 处理一次全局指针事件；返回「该关哪个任务」，不关时为 null。 */
    fun handleBeforePointer(
        listener: Any,
        event: MotionEvent,
        settings: ModuleSettingsSnapshot,
    ): Any? = pointers.handleBeforePointer(listener, event, settings)

    /** 异常兜底：中止该监听器上进行中的手势。 */
    fun interrupt(listener: Any) {
        pointers.interrupt(listener)
    }

    /** 窗外点击确认后关闭该任务；调用方已做过去抖。 */
    fun handleOutsideTapClose(listener: Any, task: Any) {
        closer.handleOutsideTapClose(listener, task)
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
 * 喂给闸门，再由闸门决定落点是否放行、哪些区域要从窗外区域里挖掉。
 */
internal class OutsideTapCloseImeGuard(private val members: OutsideTapCloseMembers) {

    /** 每个显示内容的输入法过渡闸门：记住最近的输入法区域并熬过切换动画。 */
    private val guards = WeakHashMap<Any, ImeTransitionGuard>()

    /** 从「窗外区域」里挖掉输入法区域：当前区域与闸门记住的最近区域取并集。 */
    fun subtractFrom(region: Region, displayContent: Any, task: Any) {
        val now = SystemClock.uptimeMillis()
        val reading = read(displayContent, task)
        val guard = guardFor(displayContent)
        guard.observe(now, reading.visible, reading.region?.toScreenRect(), reading.taskImeActive)
        val exclusion =
            OutsideTapCloseRegionPolicy.imeExclusion(
                reading.region?.toScreenRect(),
                guard.rememberedRegion(now),
            )
        if (exclusion != null) region.op(exclusion.toRect(), Region.Op.DIFFERENCE)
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

    /** 退出策略里的任务包名，用于关窗后挡住自动贴边的误判。 */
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
