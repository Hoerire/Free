package io.github.hoerire.free.hook

import android.graphics.Rect
import android.graphics.Region
import android.view.MotionEvent
import io.github.hoerire.free.platform.coloros.ColorOsDisplayContentImeAccess
import io.github.hoerire.free.platform.coloros.ColorOsImeInsetsAccess
import io.github.hoerire.free.platform.coloros.ColorOsTaskImeBoundsAccess
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses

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
