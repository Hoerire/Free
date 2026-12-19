package io.github.hoerire.free.logic

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.abs
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 贴边白条的几何：只做纯数值换算，方便在 JVM 单测里覆盖横竖屏与左右两侧。
 *
 * 白条替代的是系统贴边浮标**收成半隐藏态**的外观。宽度与距边距离都是固定 dp：
 * 4dp 宽的胶囊、离屏幕边缘 8dp，不随图标尺寸或屏幕方向变化。
 */
object FloatHandleBarGeometry {

    /** 白条宽度（dp）：再宽就不像一条线了。 */
    const val WIDTH_DP = 4f

    /** 白条到屏幕边缘的距离（dp）。 */
    const val EDGE_DP = 8f

    /** 4dp 在指定密度下的像素宽度，至少 1px，避免低密度下被取整成 0。 */
    fun barWidthPx(density: Float): Int = max(1, (WIDTH_DP * density).roundToInt())

    /** 8dp 在指定密度下的像素距离；密度非法时退回 8px。 */
    fun edgePx(density: Float): Int =
        max(0, (EDGE_DP * (if (density > 0f) density else 1f)).roundToInt())

    /**
     * 白条容器的 translationX。
     *
     * @param side 0 = 左侧停靠，其它值 = 右侧停靠（系统只用 0/1）。
     * @param screenWidthPx 当前屏幕宽度（px）。
     */
    fun x(side: Int, screenWidthPx: Int, barWidthPx: Int, edgePx: Int): Int =
        if (side == 0) {
            edgePx
        } else {
            screenWidthPx - edgePx - barWidthPx
        }
}

/** 一次空闲淡出的起止 alpha。 */
internal data class FloatHandleWhiteBarFadeRange(val from: Float, val to: Float)

/**
 * 贴边白条的透明度判定：各模式下容器的 alpha、空闲淡出的执行条件与起止值。
 *
 * 贴边白条生效时，半隐藏态容器的 alpha 只由空闲淡出负责：刚出现时为不透明，空闲一段时间后淡到「透明程度」设置值。
 * 系统按模式算出的 alpha（半隐藏态为 50%）在这一形态被替换为不透明，否则两处会交替写入同一个值。
 */
internal object FloatHandleWhiteBarFadeRules {
    /** 不透明：白条刚出现或刚刷新时的 alpha。 */
    const val ALPHA_OPAQUE = 1.0f

    /** 系统半隐藏态的 alpha：贴边白条未生效、恢复原生外观时写入。 */
    const val ALPHA_HALF_MODE = 0.5f

    /** 白条出现后保持不透明的时长（毫秒）：用于确认贴边浮标刚落在屏幕边缘。 */
    const val FADE_DELAY_MS = 2000L

    /** 从不透明淡到「透明程度」设置值的时长（毫秒）。 */
    const val FADE_DURATION_MS = 350L

    /**
     * 系统按模式计算 alpha 的结果在贴边白条下的取值：半隐藏态为不透明，其余模式沿用系统返回值。
     *
     * @param mode 系统传入的模式；读取不到时沿用系统返回值。
     */
    fun alphaByMode(mode: Int?, systemAlpha: Any?): Any? =
        if (mode == FloatHandleWhiteBarRules.MODE_HALF) ALPHA_OPAQUE else systemAlpha

    /**
     * 空闲淡出是否执行：贴边白条生效、未在拖动、且贴边浮标处于半隐藏态。
     *
     * 三个条件依次判定，前一个不成立时后一个不读取。
     *
     * @param dragging 是否正在拖动；贴边白条生效时才读取。
     * @param mode 贴边浮标当前所处的系统模式；未在拖动时才读取。
     */
    fun shouldFade(active: Boolean, dragging: () -> Boolean, mode: () -> Int): Boolean =
        active && !dragging() && mode() == FloatHandleWhiteBarRules.MODE_HALF

    /**
     * 淡出的起止 alpha：从容器当前值淡到「透明程度」设置值。
     *
     * 当前值不高于设置值时返回 null：淡出只让白条变得更透明，当前值已经等于或低于设置值时不需要淡出。
     */
    fun range(from: Float, restAlpha: Float): FloatHandleWhiteBarFadeRange? =
        if (from <= restAlpha) null else FloatHandleWhiteBarFadeRange(from, restAlpha)
}

/**
 * 贴边白条的尺寸取值：恢复原生外观时用哪个宽度、收起位置用哪个屏幕宽度。
 *
 * 白条宽度、距边距离与收起位置的换算见 [FloatHandleBarGeometry]。
 * 容器宽度与屏幕宽度各有两个来源，顺序固定：布局参数或控制器给出的值优先，读不到可用值时才退回下一个来源。
 * 退回来源以 lambda 传入，前一来源可用时不读取。
 */
internal object FloatHandleWhiteBarGeometry {

    /** 白条胶囊的圆角半径：取宽度的一半，两端为半圆。 */
    fun cornerRadiusPx(barWidthPx: Int): Float = barWidthPx / 2f

    /**
     * 首次套白条之前容器的宽度，恢复原生外观时使用。
     *
     * @param layoutWidth 容器布局参数里的宽度；为正数时直接采用。
     * @param controllerWidth 浮标控制器给出的容器宽度；布局宽度不可用时才读取。
     * @param barWidthPx 前两个来源都不可用时的取值。此时原生宽度无从得知，恢复后容器保持白条宽度。
     */
    fun originalWidthPx(layoutWidth: Int?, controllerWidth: () -> Int?, barWidthPx: Int): Int =
        layoutWidth?.takeIf { it > 0 } ?: controllerWidth() ?: barWidthPx

    /**
     * 恢复原生外观时的目标宽度：浮标控制器给出的容器宽度优先，其次是首次套白条之前记下的宽度。
     *
     * 优先取控制器给出的当前值，它是宿主此刻计算的容器宽度；首次记下的宽度是控制器取不到值时的退回来源。
     * 两者都取不到时返回 null，容器宽度保持不变。
     */
    fun restoreWidthPx(controllerWidth: Int?, rememberedWidth: Int?): Int? =
        controllerWidth ?: rememberedWidth

    /**
     * 需要写回容器的宽度；目标宽度缺失、不为正数、或与当前宽度相同时返回 null。
     *
     * 宽度相同不写回：宿主高频调用外观处理，每次都提交布局参数会反复触发布局。
     *
     * @param currentWidth 容器当前布局参数里的宽度；布局参数缺失时为 null。
     */
    fun widthToWrite(currentWidth: Int?, targetWidth: Int?): Int? =
        targetWidth?.takeIf { it > 0 && it != currentWidth }

    /**
     * 收起位置所用的屏幕宽度。
     *
     * @param controllerWidth 浮标控制器给出的屏幕宽度；为正数时直接采用。
     * @param displayWidth 容器所在显示的宽度；控制器没有给出可用值时才读取，同样须为正数。
     */
    fun screenWidthPx(controllerWidth: Int?, displayWidth: () -> Int?): Int? =
        controllerWidth?.takeIf { it > 0 } ?: displayWidth()?.takeIf { it > 0 }
}

/**
 * 一次外观切换的动作：套白条、恢复原生外观，或不处理。
 */
internal sealed class FloatHandleWhiteBarAction {
    /** 不处理：拖动中外观交给系统自己的动画，或目标状态不需要切换外观。 */
    object None : FloatHandleWhiteBarAction()

    /**
     * 套白条。
     *
     * @property reposition 是否同时把容器摆到距边 8dp 的位置。收起动画开始时为 false：
     *   位置由系统的 spring 动画负责，不在动画开始时改写 translationX。
     */
    data class Apply(val reposition: Boolean) : FloatHandleWhiteBarAction()

    /**
     * 恢复原生外观。
     *
     * @property mode 贴边浮标所处的系统模式。半隐藏态同时回到原生的位置与透明度，其余模式只恢复宽度、背景与图标。
     * @property clear 是否清除「已套白条」的登记。清除后外观不再由贴边白条接管，后续的恢复直接跳过该贴边浮标。
     */
    data class Restore(val mode: Int, val clear: Boolean) : FloatHandleWhiteBarAction()
}

/**
 * 贴边白条的外观切换判定：宿主的各个入口执行到模块侧时，决定套白条、恢复原生外观，还是不处理。
 *
 * 贴边白条只替换贴边浮标收起态（半隐藏态）的外观，交互沿用系统逻辑，判定因此遵循三条：
 * - 只在半隐藏态套白条，其余模式恢复原生外观。展开过程使用容器宽度与图标列表布局，
 *   保持 4dp 宽的容器会让整个展开过程被裁切，表现为点击没有响应；
 * - 拖动中不处理：长按拖动的外观由系统的自由态动画负责，松手后模式回到半隐藏态时再收成白条；
 * - 贴边白条未生效时恢复原生外观并清除登记，设置持续关闭时模块不再改动贴边浮标的外观。
 *
 * 宿主状态以值或 lambda 传入；lambda 只在判定需要时求值，宿主读取因此保持按需执行。
 */
internal object FloatHandleWhiteBarRules {
    /** 系统模式：1/8 = 不可见，2 = 展开（图标列表），4 = 半隐藏（收起），16 = 长按拖动自由态。 */
    const val MODE_NONE = 8
    const val MODE_FULL = 2
    const val MODE_HALF = 4
    const val MODE_FREE = 16

    /** doScrollHandleView 的滚动状态：置为该值后由厂商代码继续执行位移与边界钳位。 */
    const val SCROLL_STATE_SCROLLING = 1

    /**
     * 贴边白条的生效条件：系统为 ColorOS 17 及以上，且「贴边白条」开关打开。
     *
     * 两个条件缺一则不生效，与设置界面的置灰条件一致：不受支持的系统版本上，已保存的开关状态不生效。
     *
     * @param settingOn 「贴边白条」开关是否打开；系统版本受支持时才读取。
     */
    fun active(supported: Boolean, settingOn: () -> Boolean): Boolean = supported && settingOn()

    /** 贴边浮标是否处于半隐藏态（收起）：白条只在这一形态接管外观与收起位置。 */
    fun isHalfHidden(mode: Int?): Boolean = mode == MODE_HALF

    /**
     * 模式已经确定之后的外观：setCurrentMode 与 updateIconStyle 执行之后共用。
     *
     * - 拖动中不处理；
     * - 贴边白条未生效时恢复原生外观并清除登记：设置变更的通知可能晚于这次模式变化，
     *   不恢复会让贴边浮标停留在白条外观；
     * - 半隐藏态套白条，并摆到距边 8dp 的位置；
     * - 其余模式恢复原生外观并保留登记。
     */
    fun settle(active: Boolean, dragging: Boolean, mode: Int): FloatHandleWhiteBarAction = when {
        dragging -> FloatHandleWhiteBarAction.None
        !active -> FloatHandleWhiteBarAction.Restore(mode, clear = true)
        isHalfHidden(mode) -> FloatHandleWhiteBarAction.Apply(reposition = true)
        else -> FloatHandleWhiteBarAction.Restore(mode, clear = false)
    }

    /**
     * 设置变更投递到贴边浮标视图之后的外观。
     *
     * 贴边白条未生效时恢复原生外观并清除登记，拖动中同样恢复：设置持续关闭时模块不得改动贴边浮标的外观。
     * 贴边白条生效时只处理已收起（半隐藏态）的贴边浮标，让它立刻换成白条，不必等到下一次交互。
     *
     * @param mode 贴边浮标当前所处的系统模式。
     * @param dragging 是否正在拖动；贴边白条生效且处于半隐藏态时才读取。
     */
    fun onSettingChanged(active: Boolean, mode: Int, dragging: () -> Boolean): FloatHandleWhiteBarAction = when {
        !active -> FloatHandleWhiteBarAction.Restore(mode, clear = true)
        isHalfHidden(mode) && !dragging() -> FloatHandleWhiteBarAction.Apply(reposition = true)
        else -> FloatHandleWhiteBarAction.None
    }

    /**
     * 展开或收起动画开始之前的外观；贴边白条生效时才会进入。
     *
     * 容器几何必须在动画开始前切到目标形态：展开动画使用容器宽度与图标列表布局，
     * 动画结束后才恢复会让整个展开过程被 4dp 宽的容器裁切。
     * 收起动画开始时只套白条，位置交给系统的 spring 动画。
     *
     * @param toMode 动画的目标模式。
     * @param dragging 是否正在拖动；目标为半隐藏态时才读取。
     */
    fun beforeAnimateToMode(toMode: Int, dragging: () -> Boolean): FloatHandleWhiteBarAction = when {
        toMode == MODE_FULL -> FloatHandleWhiteBarAction.Restore(MODE_FULL, clear = false)
        isHalfHidden(toMode) && !dragging() -> FloatHandleWhiteBarAction.Apply(reposition = false)
        else -> FloatHandleWhiteBarAction.None
    }

    /**
     * 刷新入口 exeRefreshOption 执行之后的外观；贴边白条生效时才会进入。
     *
     * 刷新入口在 updateIconStyle 之后把容器背景写回系统颜色，半隐藏态因此要补一次白条，否则转屏后白条变回色块。
     * 拖动中不处理。
     *
     * @param dragging 是否正在拖动；先读取，正在拖动时不读取模式。
     * @param mode 贴边浮标当前所处的系统模式；不在拖动时才读取。
     */
    fun afterOptionRefreshed(dragging: () -> Boolean, mode: () -> Int): FloatHandleWhiteBarAction =
        if (dragging() || !isHalfHidden(mode())) FloatHandleWhiteBarAction.None
        else FloatHandleWhiteBarAction.Apply(reposition = true)

    /**
     * 位移是否以竖向为主：|dy| >= |dx| 且 dy 不为 0。
     *
     * 厂商 doScrollHandleView 要求整段位移与竖直方向的夹角不超过约 20°（SCROLL_MIN_ANGEL = 0.363）。
     * 白条只有 4dp 宽，沿白条上下滑动时总带一点向内位移，首个 MOVE 就被判为「向内拉」，mScrollState 被置 0，
     * 整段手势作废（日志：right side over min angel），表现为必须先长按才能拖动。
     * 以竖向为主的位移由模块侧提前置为滚动状态，厂商代码随后继续执行位移与边界钳位；
     * 横向内拉不满足该条件，仍按厂商行为不响应。
     */
    fun isVerticalScroll(dx: Float, dy: Float): Boolean = abs(dy) >= abs(dx) && abs(dy) > 0f

    /**
     * 是否需要模块侧写入滚动状态：当前不是滚动状态时才写入，已是滚动状态时不重复写入、不输出日志。
     */
    fun needsScrollStart(scrollState: Int?): Boolean = scrollState != SCROLL_STATE_SCROLLING
}

/**
 * 贴边挂机期间的后台运行保障判定：让贴边浮标里的应用按「仍在前台工作」运行。
 *
 * 两部分：向保活应用代答电源、锁屏与广播查询的条件；省电白名单与 Hans 白名单的同步条件。
 * 现场状态由调用方读入后传入，本文件不读反射、不读系统状态，可在 JVM 单测中直接验证。
 */
internal object FloatKeepAliveBackgroundPolicy {

    /** 调用方是否属于正在接管的贴边浮标应用：是则由模块侧代答，否则按原样执行。 */
    fun isKeptCaller(keptTaskId: Int): Boolean = keptTaskId > 0

    /**
     * 是否需要把显示状态改报为亮屏：读到了显示信息，且当前状态不是亮屏。
     * 读不到显示信息时不改写，按宿主原结果返回。
     */
    fun needsDisplayStatePatch(hasDisplayInfo: Boolean, state: Int, screenOnState: Int): Boolean =
        hasDisplayInfo && state >= 0 && state != screenOnState

    /**
     * 宿主广播分发方法里 excludedPackages 参数的下标：第三个 String[] 参数。
     * 找不到返回 -1，调用方据此放弃这条守卫。
     */
    fun excludedPackagesIndex(parameterTypes: List<Class<*>>): Int {
        var seen = 0
        parameterTypes.forEachIndexed { index, type ->
            if (type == Array<String>::class.java) {
                seen++
                if (seen == 3) return index
            }
        }
        return -1
    }

    /** 合并宿主原有的排除名单与保活应用，保持原有顺序并去重。 */
    fun mergeExcludedPackages(existing: List<String>, kept: List<String>): Array<String> =
        (existing + kept).distinct().toTypedArray()

    /**
     * 仍然有效的保活应用包名缓存：超过有效时长或尚未建立时返回 null，由调用方重新收集。
     * 窗口可见性回调很频繁，每次都遍历任务会产生大量查询。
     */
    fun usablePackageCache(cached: Set<String>?, ageMs: Long, ttlMs: Long): Set<String>? =
        if (cached != null && ageMs < ttlMs) cached else null

    /** 需要撤销省电豁免的包：已登记豁免，但已经没有任务留在贴边浮标列表里。 */
    fun releasedPackages(exempted: Set<String>, stillFloating: Set<String>): List<String> =
        exempted.filter { it !in stillFloating }

    /** Hans 白名单方法是否接受集合参数。 */
    fun acceptsCollection(parameterType: Class<*>): Boolean =
        parameterType.isAssignableFrom(ArrayList::class.java)

    /** Hans 白名单方法是否接受 String[] 参数。 */
    fun acceptsStringArray(parameterType: Class<*>): Boolean =
        parameterType.isArray && parameterType.componentType == String::class.java
}

/**
 * 冻结调用的识别与匹配：宿主要冻结进程时，判断这是不是冻结入口、参数里有没有保活应用。
 *
 * 贴边加息屏后宿主仍可能带着应用走 `LcdOff` 场景冻结。本文件只做匹配，
 * 保活应用的 uid、pid 与包名由调用方读入后传入，可在 JVM 单测中直接验证。
 */
internal object FloatKeepAliveFreezeMatch {

    /**
     * 是否为最终执行冻结的底层入口：方法名（小写）含以下任一片段。
     * 方法名分布在 `android.os.Process` 与 `CachedAppOptimizer` 两个类里，按名字片段匹配以覆盖不同 ROM 版本。
     */
    fun isLowLevelFreezeMethod(lowerName: String): Boolean =
        lowerName.contains("freezeprocess") ||
            lowerName.contains("setprocessfrozen") ||
            lowerName.contains("freezeapp")

    /**
     * 底层入口的返回类型是否可接管：只有 void 与 boolean。
     * 返回其它类型的方法无法用「跳过」表达结果，不挂钩。
     */
    fun isGuardableReturnType(returnType: Class<*>): Boolean =
        returnType == Void.TYPE || returnType == Boolean::class.javaPrimitiveType

    /** 是否为宿主 Hans 管理器里的冻结入口：方法名（小写）含 freeze，且不是解冻。 */
    fun isHansFreezeMethod(lowerName: String): Boolean =
        lowerName.contains("freeze") && !lowerName.contains("unfreeze")

    /**
     * 是否为 Hans 的「持有 wakelock 即免冻」判定入口。
     * 返回 boolean 且至少带一个参数（第一个是 uid）的方法才可以代答。
     */
    fun isHansWakelockExemptMethod(name: String, returnsBoolean: Boolean, parameterCount: Int): Boolean =
        name.contains("isExemptFreezeImAppByWakelock") && returnsBoolean && parameterCount >= 1

    /** 底层冻结调用的参数是否命中保活应用：参数里只可能出现单个 Int 或 IntArray 的 uid、pid。 */
    fun hitsLowLevelArgument(argument: Any?, kept: Set<Int>): Boolean =
        when (argument) {
            is Int -> argument in kept
            is IntArray -> argument.any { it in kept }
            else -> false
        }

    /**
     * Hans 冻结调用的参数是否命中保活应用。
     * 参数可能是 uid、pid、它们的数组或集合，也可能是包名；数组与集合逐层展开查找。
     */
    fun hitsHansArgument(argument: Any?, kept: Set<Int>, packages: Set<String>): Boolean =
        when (argument) {
            null -> false
            is Int -> argument in kept
            is IntArray -> argument.any { it in kept }
            is Array<*> -> argument.any { hitsHansArgument(it, kept, packages) }
            is Iterable<*> -> argument.any { hitsHansArgument(it, kept, packages) }
            is String -> argument in packages
            else -> false
        }

    /** 冻结调用的参数摘要（日志用）：数组与集合只记规模或前几项，避免整表输出。 */
    fun summarize(arguments: List<Any?>): String =
        arguments.joinToString(",") { argument ->
            when (argument) {
                is Int -> argument.toString()
                is IntArray -> argument.take(6).joinToString(";")
                is Array<*> -> "array" + argument.size
                is Iterable<*> -> "list" + argument.count()
                is String -> argument
                null -> "null"
                else -> argument.javaClass.simpleName
            }
        }
}

/**
 * 游戏应用识别：按应用类别判断，不维护包名表。
 *
 * 贴边挂机对游戏应用保持窗口可见，对非游戏应用只拦暂停与停止，因此需要先分清应用类别。
 */
internal object FloatKeepAliveGamePolicy {

    /** ApplicationInfo.CATEGORY_UNDEFINED：未声明 appCategory。 */
    const val CATEGORY_UNDEFINED = -1

    /** 游戏分类：ApplicationInfo.CATEGORY_GAME。 */
    const val CATEGORY_GAME = 0

    /**
     * 是否游戏：类别声明为游戏，或 APK 自带游戏引擎库。
     *
     * 引擎库只在类别不是游戏时才检查，避免对已判定的应用再做一次目录读取。
     */
    fun isGame(category: Int, hasEngineLibrary: () -> Boolean): Boolean =
        category == CATEGORY_GAME || hasEngineLibrary()

    /**
     * 游戏引擎的 native 库。
     *
     * ColorOS 的游戏识别（云端包名表）与 appCategory 都判不出来时用它兜底：大量小游戏既不声明
     * appCategory，也不在厂商云表里，会被判成普通应用；贴边后按非游戏处理，窗口被拒绝抬成可见，
     * 画面停住。Unity（Mono / IL2CPP）、UE、Cocos 的产物必有其中之一，普通应用几乎不带。
     */
    val GAME_ENGINE_LIBS =
        setOf(
            "libunity.so",
            "libil2cpp.so",
            "libmonobdwgc-2.0.so",
            "libUE4.so",
            "libUnreal.so",
            "libcocos2djs.so",
            "libcocos2d.so",
            "libcocos.so",
        )
}

/**
 * 贴边挂机的可见性放行窗：记下「用户点开或摘掉贴边浮标」「自动贴边名单应用回到前台」的时刻，
 * 其后短时内的可见性请求放行。
 *
 * 展开贴边浮标与应用自己起新页面走的是同一个 `setVisibleRequested(true)`，单看请求无法区分。
 * 贴边浮标里非游戏应用的可见性请求平时一律拒绝；拒绝展开那一次会让窗口停在 always_hidden
 * 与贴边浮标坐标上，屏幕上只剩任务快照。拒绝回到前台那一次，应用已恢复到前台却只剩黑屏
 * （日志显示：自动贴边后切到别的应用再切回来时窗口黑屏）。
 *
 * 放行窗只覆盖「刚点开贴边浮标」「刚回到前台」这几秒，短剧换集引起的请求不在窗内，仍被拒绝。
 * 纯时间窗状态：时刻由调用方传入，可在 JVM 单测中直接验证。
 */
internal class FloatKeepAlivePermitWindows {

    /** 最近「用户点开贴边浮标」的任务号 → 时刻。 */
    private val unfloatAt = ConcurrentHashMap<Int, Long>()

    /** 最近一次「点开或摘掉贴边浮标」的时刻：拿不到任务号时按它整段放行。 */
    private val unfloatAllAt = AtomicLong(0)

    /** 自动贴边名单应用回到前台的时刻，按任务号记录。 */
    private val foregroundAllowAt = ConcurrentHashMap<Int, Long>()

    /** 记一次「用户点开或摘掉贴边浮标」的时刻：整段放行窗，任务号有效时另记任务级放行窗。 */
    fun markUnfloating(taskId: Int, nowMs: Long) {
        unfloatAllAt.set(nowMs)
        if (taskId > 0) unfloatAt[taskId] = nowMs
    }

    /** 记一次「应用回到前台」的时刻，只对该任务打开放行窗。 */
    fun markForeground(taskId: Int, nowMs: Long) {
        foregroundAllowAt[taskId] = nowMs
    }

    /** 这个任务是不是刚刚被用户点开或摘掉贴边浮标、或者刚刚回到前台（短时放行窗内）。 */
    fun isUnfloating(taskId: Int, nowMs: Long): Boolean {
        if (nowMs - unfloatAllAt.get() <= UNFLOAT_PERMIT_MS) return true
        if (taskId <= 0) return false
        val foregroundAt = foregroundAllowAt[taskId]
        if (foregroundAt != null) {
            if (nowMs - foregroundAt <= FOREGROUND_PERMIT_MS) return true
            foregroundAllowAt.remove(taskId, foregroundAt)
        }
        val at = unfloatAt[taskId] ?: return false
        if (nowMs - at > UNFLOAT_PERMIT_MS) {
            unfloatAt.remove(taskId)
            return false
        }
        return true
    }

    private companion object {
        /** 点开或摘掉贴边浮标后多久内，展开引起的可见性请求一律放行（毫秒）。 */
        const val UNFLOAT_PERMIT_MS = 3_000L

        /** 自动贴边名单应用经图标、任务栏或最近任务回前台后的可见性放行窗（毫秒）。 */
        const val FOREGROUND_PERMIT_MS = 5_000L
    }
}

/**
 * 贴边挂机的判定：宿主要暂停、停止、收起可见性或把任务移出贴边浮标时，模块侧是否接管、以何种方式接管。
 *
 * 判断所需的现场状态（开关是否生效、任务是否在贴边浮标列表、当前时刻）由调用方读入后传入，
 * 本文件不读反射、不读系统状态，可在 JVM 单测中直接验证。
 * 宿主只在特定分支才读取的状态以 lambda 传入，读取时机与宿主调用链保持一致：
 * 提前读取会给无关应用的每次调用增加反射开销，也会多产生游戏识别日志。
 */
internal object FloatKeepAlivePolicy {

    // ==================== 保活范围 ====================

    /**
     * 开关未生效时是否先重读一次配置：仅「用户离开应用」的暂停、且任务仍在贴边浮标列表里时重读。
     *
     * 设置广播可能尚未同步到 system_server 的快照，界面已开而这里仍是旧值。
     * 不依赖自动贴边名单：名单为空或手动贴边的任务同样需要这一兜底。
     *
     * [floating] 取惰性求值：查询贴边浮标列表要走反射，而本判定位于可见性守卫的调用热路径；
     * 只有 ROM 支持贴边且本次是用户离开应用时才查询。
     */
    fun shouldReloadSnapshot(
        dockingSupported: Boolean,
        userLeaving: Boolean,
        floating: () -> Boolean,
    ): Boolean =
        dockingSupported && userLeaving && floating()

    /** 任务进入贴边浮标列表之前，模块侧接管的依据。 */
    enum class DockBasis {
        /** 不接管。 */
        NONE,

        /** 自动贴边已判定收窗并挂起标记：贴边浮标要等切换转场结束才建立，应用在转场里就已被暂停或停止。 */
        PENDING_MARK,

        /** 自动贴边名单里的应用在用户离开时被暂停：收窗判定晚于暂停，在暂停这一刻直接接管。 */
        PAUSE_OF_LISTED_APP,
    }

    /**
     * 任务尚不在贴边浮标列表里时，按什么依据先行接管。
     *
     * 已挂起的自动贴边标记优先。没有标记时，只有「名单里的应用 + 用户离开」才接管：
     * 应用内跳转时 userLeaving 为 false，接管会拦下应用内打开新页面引起的暂停。
     */
    fun dockBasis(
        pendingMarked: Boolean,
        dockingSupported: Boolean,
        autoDockPackages: Collection<String>,
        packageName: String?,
        userLeaving: Boolean,
    ): DockBasis {
        if (pendingMarked) return DockBasis.PENDING_MARK
        val fromPause =
            dockingSupported &&
                AutoDockPolicy.shouldKeepAliveOnPause(
                    keepAliveEffective = true,
                    packages = autoDockPackages,
                    packageName = packageName,
                    userLeaving = userLeaving,
                )
        return if (fromPause) DockBasis.PAUSE_OF_LISTED_APP else DockBasis.NONE
    }

    /**
     * 任务是否由贴边挂机负责：仍在贴边浮标列表里，或本轮接管过。
     *
     * 宿主可能先摘掉贴边浮标再执行后续动作，只看贴边浮标列表会让这些动作漏过拦截。
     * 用户主动关窗期间不算：关闭是用户的明确意图，优先于保活。
     *
     * [floating] 取惰性求值：查询贴边浮标列表要走反射，任务号无效或处于关窗期间时不查询。
     */
    fun isKeptFloat(
        taskId: Int,
        closing: Boolean,
        floating: () -> Boolean,
        tracked: Boolean,
    ): Boolean =
        taskId > 0 && !closing && (floating() || tracked)

    /**
     * 可见性守卫是否生效：接管的任务保持可见，宿主做整屏重排时放行。
     *
     * 整屏重排（横竖屏切换、解锁过渡）时宿主按「任务是否可见」重新提交浮动窗口，
     * 仍按成可见会让贴边浮标里的窗口重新出现。暂停与停止的拦截不受重排影响。
     * 锁屏与息屏期间同样保持可见：应用在窗口不可见时会自行停止播放；
     * 窗口由宿主压在锁屏之下，用户只看到贴边浮标。
     */
    fun shouldKeepVisible(kept: Boolean, relayouting: Boolean): Boolean = kept && !relayouting

    // ==================== 可见性请求的处置 ====================

    /** 一次可见性请求的处置。 */
    enum class VisibilityAction {
        /** 与贴边挂机无关：按原参数执行。 */
        PROCEED,

        /** 用户刚点开贴边浮标，这次可见性是展开窗口：按原参数执行。 */
        PROCEED_UNFLOATING,

        /** 贴边浮标里的非游戏应用请求可见：改为不可见后执行。 */
        DENY_RAISE,

        /** 游戏应用请求不可见：改为可见后执行。 */
        KEEP_VISIBLE,

        /** 保活任务被放开可见：按原参数执行，调用方留一行放行记录。 */
        PROCEED_RELEASED,

        /** 保活任务被抬成可见：按原参数执行，调用方留一行记录。 */
        PROCEED_RAISED,
    }

    /**
     * `makeInvisible` 的处置：接管的贴边浮标任务属于游戏应用时跳过，否则按原样执行。
     *
     * 只对游戏应用保持可见。非游戏应用（视频、短剧）不保持可见：保持可见时换集会把窗口弹出来，
     * 这类应用只拦暂停与停止。
     */
    fun makeInvisible(keepVisible: () -> Boolean, game: () -> Boolean): VisibilityAction =
        if (keepVisible() && game()) VisibilityAction.KEEP_VISIBLE else VisibilityAction.PROCEED

    /**
     * `setVisibleRequested` 的处置。
     *
     * - 非游戏应用请求可见：只有「用户刚点开贴边浮标」的那一次放行，其余改为不可见。
     *   展开贴边浮标依赖这一次可见性请求，一并拒绝会让窗口停在 always_hidden 与贴边浮标坐标上，
     *   屏幕上只剩任务快照。
     * - 游戏应用请求不可见：改为可见，维持「可见但未置顶」。
     * - 其余请求按原样执行；涉及保活任务时由调用方留一行记录，用于确认是谁把窗口放开或顶出来。
     */
    fun visibleRequested(
        visible: Boolean?,
        keep: Boolean,
        game: Boolean,
        keepVisible: () -> Boolean,
        stillKept: () -> Boolean,
        unfloating: () -> Boolean,
    ): VisibilityAction {
        if (keep && !game && visible == true) {
            return if (unfloating()) VisibilityAction.PROCEED_UNFLOATING else VisibilityAction.DENY_RAISE
        }
        if (visible == false && keepVisible() && game) return VisibilityAction.KEEP_VISIBLE
        if (visible == false && stillKept()) return VisibilityAction.PROCEED_RELEASED
        if (visible == true && stillKept()) return VisibilityAction.PROCEED_RAISED
        return VisibilityAction.PROCEED
    }

    /**
     * `setVisibility` 的处置：解锁与应用切换流程直接写这一通道，不经过 `setVisibleRequested`。
     * 贴边浮标里的非游戏应用请求可见时同样拒绝，只有「用户刚点开贴边浮标」的那一次放行。
     */
    fun visibilitySet(
        visible: Boolean?,
        keep: Boolean,
        game: () -> Boolean,
        unfloating: () -> Boolean,
    ): VisibilityAction {
        if (visible == true && keep && !game()) {
            return if (unfloating()) VisibilityAction.PROCEED_UNFLOATING else VisibilityAction.DENY_RAISE
        }
        return VisibilityAction.PROCEED
    }

    // ==================== 状态迁移与暂停的处置 ====================

    /** 进入这些状态即视为任务已停止：贴边浮标任务不得迁移过去。 */
    val STOP_STATES: Set<String> = setOf("STOPPING", "STOPPED")

    /** `setState` 的处置。 */
    enum class StateAction {
        /** 与贴边挂机无关：按原样执行。 */
        PROCEED,

        /** 保活任务向停止态迁移：跳过这次调用。 */
        SKIP,

        /** 保活任务的其它状态迁移：按原样执行，调用方按状态留一行记录。 */
        PROCEED_KEPT,
    }

    fun stateChange(stateName: String?, kept: () -> Boolean): StateAction {
        if (stateName != null && stateName in STOP_STATES && kept()) return StateAction.SKIP
        if (stateName != null && kept()) return StateAction.PROCEED_KEPT
        return StateAction.PROCEED
    }

    /**
     * `schedulePauseActivity` 参数里的 userLeaving：取第一个 boolean 参数。
     * true 表示用户离开这个应用（切走或回桌面），false 多为应用内跳转，不得拦截。
     */
    fun userLeavingOf(args: List<Any?>): Boolean = args.firstOrNull { it is Boolean } as? Boolean ?: false

    // ==================== 移出贴边浮标 ====================

    /**
     * 是否拦下把保活任务放回全屏的调用。
     *
     * 三个条件缺一不可：
     * - 开关生效：关闭贴边挂机后不再拦截；
     * - 任务由贴边挂机负责：宿主把普通小窗放回全屏走的是同一个方法，不限定任务会拦下用户的正常操作；
     * - 满足以下任一情形：宿主处于锁屏或息屏（宿主在锁屏状态下会把小窗任务直接放回全屏，
     *   保活中的应用在锁屏期间自己启动新页面就会命中）、调用由应用自己启动新页面引起、
     *   或处于解锁后的过渡窗口内。
     */
    fun shouldSkipFullScreenReset(effective: Boolean, keptFloat: () -> Boolean, guarded: () -> Boolean): Boolean =
        effective && keptFloat() && guarded()

    /**
     * 调用栈是否经过「应用自己启动新页面」的入口。
     * 用户点开贴边浮标时的调用栈不经过这些入口，据此区分「应用内跳转」与「用户操作」。
     */
    fun isAppStartOnStack(stack: Array<StackTraceElement>): Boolean =
        stack.any { frame ->
            val name = frame.methodName
            name.contains("startActivity") ||
                name.contains("moveTaskToFront") ||
                name.contains("resumeFocusedStacksTopActivities")
        }

    /**
     * 是否拦下把任务移出贴边浮标（移回前台）的调用：任务在贴边浮标列表里，
     * 且处于「应用在贴边浮标内自己起新页面」之后的短时窗口内。
     * 不拦时宿主会把任务移回前台并摘掉贴边浮标，这是短剧换集弹窗的根因。
     */
    fun shouldBlockEject(taskId: Int, floating: () -> Boolean, suppressActive: () -> Boolean): Boolean =
        taskId > 0 && floating() && suppressActive()

    /** 「应用在贴边浮标内自己起新页面」之后的拦截窗口是否仍然有效。 */
    fun isEjectSuppressed(nowMs: Long, suppressUntilMs: Long): Boolean = nowMs < suppressUntilMs

    /**
     * 是否为「贴边浮标里的应用自己起新页面」：来源任务在贴边浮标列表里，参数里出现了不止一个页面，
     * 且最后一个页面仍属于来源应用。
     *
     * 只识别、不改宿主的判定结果；命中后由调用方打开 [shouldBlockEject] 使用的拦截窗口。
     * 最后一个页面属于其它应用时不算：那是跳转到别的应用，不属于换集。
     */
    fun isFloatSelfStart(
        sourceTaskId: Int,
        sourcePackage: String?,
        pageCount: Int,
        lastPackage: String?,
    ): Boolean =
        sourceTaskId > 0 && sourcePackage != null && pageCount >= 2 && lastPackage == sourcePackage

    // ==================== 整屏重排的复查时点 ====================

    /**
     * 横竖屏切换后复查「贴边浮标里的窗口是否被重新提交」的时间点（毫秒）。
     * 宿主的旋转过渡可能持续数秒，只在一个时点复查会漏掉过渡结束后才出现的窗口。
     */
    val ROTATION_CHECK_DELAYS_MS: LongArray = longArrayOf(800L, 2000L, 4000L, 8000L)

    /** 旋转过渡结束后的余量（毫秒）：到达这一时点的复查收回守卫。 */
    const val ROTATION_SETTLE_MS = 800L

    /** 这次复查之后是否收回横竖屏切换守卫。 */
    fun dropsRotationGuard(delayMs: Long): Boolean = delayMs >= ROTATION_SETTLE_MS

    /** 解锁过渡期间复查「贴边浮标是否被顶出来」的时间点（毫秒）。 */
    val UNLOCK_CHECK_DELAYS_MS: LongArray = longArrayOf(800L, 1600L, 2600L)

    /** 这次复查之后是否收回解锁守卫：只有最后一个时点收回。 */
    fun dropsUnlockGuard(delayMs: Long): Boolean = delayMs == UNLOCK_CHECK_DELAYS_MS.last()
}
