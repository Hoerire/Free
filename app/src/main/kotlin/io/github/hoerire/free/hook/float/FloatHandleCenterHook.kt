package io.github.hoerire.free.hook.float

import android.graphics.Rect
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.FloatHandleCenterRules
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import kotlin.math.roundToInt
import io.github.libxposed.api.XposedModule

/**
 * 贴边浮标生成时无条件垂直居中（不影响拖动改位置）。
 *
 * 根因（宿主 FloatHandleController / FloatHandleView / ExitFlexibleTaskToFloatStrategy）：
 * - createFloatHandleInfo 用收窗窗口的 y（或已有浮标的 scaleY）作为新浮标位置；
 * - addFloatHandle 在 mRememberPoint 非零时用上次拖动/记忆点覆盖 side 与 scaleY；
 * - getFloatHandleRegionByInfo 用记忆点/scaleY 再经 avoidBarAdjustRect 避让；
 * - FloatHandleView.initState 的 computeCurrentPosition 用 scaleY 并夹到
 *   [getMovingEdgeLimit(), 屏高 - movingEdgeLimit - 容器高]，checkIsNeedToAvoidBar 还会避让
 *   游戏条/安全区。因此生成出来的浮标经常落在底部/上次位置而不是屏幕垂直中点。
 *
 * 纵向取值口径（beta53 修正）：**用模块自己的状态决定，不读宿主 rememberPoint**。
 * 优先级：收起路径待恢复位置（pendingRestore，只在小窗→浮标的收起路径上设置）
 *   → 模块记录的上一次浮标位置（lastHandleY，用户拖动或上次落点）
 *   → 都没有则首次生成：屏幕垂直中点。
 * 宿主 rememberPoint 可能在首次收成浮标时残留上次小窗位置，依赖它就会把首次生成带到底部；
 * 因此首次生成一律居中，并把宿主记忆点一并写成居中值，保持一致。
 *
 * 模块只在「生成/收起」这一刻改写，且只改纵向（贴边侧与横向仍按宿主当前贴边方向）：
 * 1. addFloatHandle（含 addFloatHandleImmediately）前：按上述优先级写 info.scaleY 与控制器记忆点；
 * 2. getFloatHandleRegionByInfo(scene=3)（收窗最小化动画终点 = 小窗→浮标收起路径）：把本次落点
 *    记为 pendingRestore 并返回稳定纵向矩形，动画落点与浮标最终位置一致，不吃点击坐标/窗口 rect；
 * 3. FloatHandleView.initState(op=1 且视图尚未附着，即新建视图首次入列) 之后：把容器
 *    translationY 钉到同一稳定位置，并把 scaleY 与记忆点同步，绕过夹取与避让；
 * 4. FloatHandleView.updateCurrentPosition / updateFloatHandlePosition 之后：记录用户拖动后的位置。
 *
 * 不影响拖动与后续状态：
 * - 视图已附着 / initState 非 ADD 时第三个钩子不改写；
 * - 拖动时宿主照常更新位置、scaleY 与 rememberPoint；刷新、重绘、展开收起只调用
 *   computeCurrentPosition，使用已保存的 scaleY。
 *
 * 线程：addFloatHandle 与 getFloatHandleRegionByInfo 在宿主调用线程（system_server 锁内/动画线程），
 * 只读写浮标信息与记忆点；initState 在 android.ui 线程，只改视图容器位置与浮标状态。
 * 钩子内异常由 PROTECTIVE 模式兜住，不向宿主抛出。
 */
internal class FloatHandleCenterHook(
    private val module: XposedModule,
) {

    /**
     * 模块自己记录的上一次浮标纵向位置（容器中心 y，px）。
     *
     * 来源只有两处：本模块写入浮标位置时、以及用户拖动浮标时（拖动钩子按容器位置记录）。
     * 不读宿主 rememberPoint —— 它可能在首次收成浮标时残留上次小窗的位置。
     */
    @Volatile
    private var lastHandleY: Int? = null

    /** 小窗→浮标收起路径上的待恢复位置（带时间戳，防止操作中断后残留过久）。 */
    private class PendingRestore(val y: Int, val atMs: Long)

    @Volatile
    private var pendingRestore: PendingRestore? = null

    fun install(classLoader: ClassLoader) {
        // 贴边浮标只在 ColorOS 16+ 启用；不支持的 ROM 不装钩子。
        if (!ColorOsPlatform.isDockingSupported) {
            ModuleLog.info("FLOAT_HANDLE_CENTER_SKIPPED_UNSUPPORTED_ROM")
            return
        }
        val controllerType =
            OemReflection.loadOrNull(classLoader, OemClasses.FLOAT_HANDLE_CONTROLLER)
        val viewType = OemReflection.loadOrNull(classLoader, FLOAT_HANDLE_VIEW_CLASS)
        if (controllerType == null) {
            ModuleLog.warn("FLOAT_HANDLE_CENTER_NO_CONTROLLER", null)
        }
        if (viewType == null) {
            ModuleLog.warn("FLOAT_HANDLE_CENTER_NO_VIEW", null)
        }
        val installed =
            hookAddFloatHandle(controllerType) +
                hookRegionByInfo(controllerType) +
                hookInitState(viewType) +
                hookDragPosition(controllerType, viewType)
        if (installed == 0) {
            ModuleLog.warn("FLOAT_HANDLE_CENTER_NO_HOOK", null)
        } else {
            ModuleLog.install("FLOAT_HANDLE_CENTER_INSTALLED_" + installed)
        }
    }

    /**
     * 浮标入列前：把信息纵向比例与控制器记忆点改成稳定纵向位置（记忆点优先，无记忆点才居中）。
     * 覆盖系统 addFloatHandle 内「用小窗窗口 y / 点击位置覆盖 side/scaleY」的分支。
     */
    private fun hookAddFloatHandle(type: Class<*>?): Int {
        if (type == null) return 0
        val methods =
            (
                FloatKeepAliveReflection.declaredMethodsNamed(type, "addFloatHandle") +
                    FloatKeepAliveReflection.declaredMethodsNamed(type, "addFloatHandleImmediately")
            ).distinct()
                .filter { method ->
                    (method.parameterCount == 2 || method.parameterCount == 3) &&
                        isFloatHandleInfoType(method.parameterTypes.firstOrNull())
                }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_HANDLE_CENTER_NO_ADD", null)
            return 0
        }
        var installed = 0
        methods.forEachIndexed { index, method ->
            runCatching {
                method.apply { isAccessible = true }
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_handle.center.add_" + index)
                    .intercept { hookCall ->
                        val controller = hookCall.thisObject
                        val info = hookCall.getArg(0)
                        if (controller != null && info != null) {
                            runCatching { centerBeforeAdd(controller, info) }
                                .onFailure { ModuleLog.warn("FLOAT_HANDLE_CENTER_ADD_FAILED", it) }
                        }
                        hookCall.proceed()
                    }
                installed++
            }.onFailure { ModuleLog.warn("FLOAT_HANDLE_CENTER_ADD_HOOK_FAILED_" + index, it) }
        }
        return installed
    }

    /**
     * 收窗最小化动画终点（scene=3）：生成第一个浮标时返回居中矩形，动画落点与浮标初始位置一致。
     * 场景 3 只被 ExitFlexibleTaskToFloatStrategy 用于收成贴边时的动画终点；其它场景原样放行。
     */
    private fun hookRegionByInfo(type: Class<*>?): Int {
        if (type == null) return 0
        val method =
            FloatKeepAliveReflection.declaredMethodsNamed(type, "getFloatHandleRegionByInfo")
                .firstOrNull { candidate ->
                    candidate.parameterCount in 2..3 &&
                        candidate.parameterTypes.getOrNull(1) == Int::class.javaPrimitiveType
                }
                ?: run {
                    ModuleLog.warn("FLOAT_HANDLE_CENTER_NO_REGION", null)
                    return 0
                }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_handle.center.region")
                .intercept { hookCall ->
                    val controller = hookCall.thisObject
                    val info = hookCall.getArg(0)
                    val scene = hookCall.getArg(1) as? Int
                    if (controller != null && info != null && scene == SCENE_TO_FLOAT) {
                        val centered =
                            runCatching { centeredRegion(controller, info) }
                                .onFailure {
                                    ModuleLog.warn("FLOAT_HANDLE_CENTER_REGION_FAILED", it)
                                }
                                .getOrNull()
                        if (centered != null) return@intercept centered
                    }
                    hookCall.proceed()
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_HANDLE_CENTER_REGION_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 新建浮标视图首次 initState（handleInfoOp=1 且尚未附着窗口）之后，把容器纵向钉到精确居中。
     * 已附着视图的 initState（再收一个应用到已有浮标）与非 ADD 初始化（旋转重建等）一律放行。
     */
    private fun hookInitState(type: Class<*>?): Int {
        if (type == null) return 0
        val method =
            FloatKeepAliveReflection.declaredMethodsNamed(type, "initState")
                .firstOrNull { candidate ->
                    candidate.parameterCount == 3 &&
                        candidate.parameterTypes[2] == Int::class.javaPrimitiveType
                }
                ?: run {
                    ModuleLog.warn("FLOAT_HANDLE_CENTER_NO_INIT", null)
                    return 0
                }
        return runCatching {
            method.apply { isAccessible = true }
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.float_handle.center.init")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val op = hookCall.getArg(2) as? Int
                    if (op == OP_ADD) {
                        val view = hookCall.thisObject
                        if (view != null) {
                            runCatching { centerFreshView(view) }
                                .onFailure { ModuleLog.warn("FLOAT_HANDLE_CENTER_INIT_FAILED", it) }
                        }
                    }
                    proceeded
                }
            1
        }.getOrElse {
            ModuleLog.warn("FLOAT_HANDLE_CENTER_INIT_HOOK_FAILED", it)
            0
        }
    }

    /**
     * 入列前改写：按场景决定纵向位置（收起路径 > 模块记录的上次位置 > 首次居中）。
     *
     * 覆盖系统 addFloatHandle 内「用小窗窗口 y / 点击位置覆盖 side、scaleY」的分支：
     * 这里先写入解析结果，宿主随后的 rememberPoint 覆盖也只会得到同一个位置。
     */
    private fun centerBeforeAdd(controller: Any, info: Any) {
        val metrics = readMetrics(controller) ?: return
        val side = readInfoSide(info)
        val target =
            FloatHandleCenterRules.resolveTargetY(
                pendingRestoreY = takePendingRestore(),
                lastHandleY = lastHandleY,
                screenHeight = metrics.screenHeight,
            )
        val center =
            FloatHandleCenterRules.centerPosition(
                side = side,
                screenWidth = metrics.screenWidth,
                screenHeight = metrics.screenHeight,
                screenMargin = metrics.screenMargin,
                containerWidth = metrics.containerWidth,
                containerHeight = metrics.containerHeight,
                rememberY = target.y,
            ) ?: return
        applyCenter(controller, info, center)
        lastHandleY = center.rememberY
        ModuleLog.infoRepeatable(
            "FLOAT_HANDLE_CENTER_GENERATE_" + target.source +
                "_side" + side + "_top" + center.top,
        )
    }

    /**
     * 场景 3（收窗最小化动画终点 = 小窗→浮标的收起路径）的稳定纵向矩形。
     *
     * 该场景只被 ExitFlexibleTaskToFloatStrategy（点窗外收起小窗 / 收成贴边）使用，
     * 因此在这里把本次落点记为 [pendingRestore]，供随后的 addFloatHandle 与 initState 一致沿用：
     * 有模块记录的上次浮标位置就回到那里，没有（首次收成浮标）就垂直居中。
     * 不再读宿主 rememberPoint，也不再用「浮标列表是否为空」判断。
     */
    private fun centeredRegion(controller: Any, info: Any): Rect? {
        val metrics = readMetrics(controller) ?: return null
        val side = readInfoSide(info)
        val target =
            FloatHandleCenterRules.resolveTargetY(
                pendingRestoreY = null,
                lastHandleY = lastHandleY,
                screenHeight = metrics.screenHeight,
            )
        pendingRestore = PendingRestore(target.y, SystemClock.uptimeMillis())
        val center =
            FloatHandleCenterRules.centerPosition(
                side = side,
                screenWidth = metrics.screenWidth,
                screenHeight = metrics.screenHeight,
                screenMargin = metrics.screenMargin,
                containerWidth = metrics.containerWidth,
                containerHeight = metrics.containerHeight,
                rememberY = target.y,
            ) ?: return null
        applyCenter(controller, info, center)
        lastHandleY = center.rememberY
        ModuleLog.infoRepeatable(
            "FLOAT_HANDLE_CENTER_REGION_" + target.source +
                "_side" + side + "_top" + center.top,
        )
        return Rect(
            center.left,
            center.top,
            center.left + metrics.containerWidth,
            center.top + metrics.containerHeight,
        )
    }

    /** 新建视图首次 initState 后：视图未附着才视为生成，已附着时保持当前（拖动后的）位置。 */
    private fun centerFreshView(view: Any) {
        val target = view as? View ?: return
        if (target.isAttachedToWindow) return
        val controller = OemReflection.readField(target, "mFloatHandleController") ?: return
        val container =
            OemReflection.readField(target, "mFloatHandleViewContainer") as? View ?: return
        val metrics = readMetrics(controller) ?: return
        val side =
            (OemReflection.readField(target, "mCurrentSide") as? Int)
                ?: if (container.translationX < metrics.screenWidth / 2) {
                    FloatHandleCenterRules.LEFT_SIDE
                } else {
                    1
                }
        val resolved =
            FloatHandleCenterRules.resolveTargetY(
                pendingRestoreY = takePendingRestore(),
                lastHandleY = lastHandleY,
                screenHeight = metrics.screenHeight,
            )
        val center =
            FloatHandleCenterRules.centerPosition(
                side = side,
                screenWidth = metrics.screenWidth,
                screenHeight = metrics.screenHeight,
                screenMargin = metrics.screenMargin,
                containerWidth = metrics.containerWidth,
                containerHeight = metrics.containerHeight,
                rememberY = resolved.y,
            ) ?: return
        // 先同步宿主容器比例/浮标信息（刷新、展开收起沿用它），再把纵向钉到稳定位置，
        // 绕过宿主 initState 的 movingEdgeLimit 夹取与 avoid bar 避让。
        OemReflection.call(target, "setContainerScaleY", center.scaleY)
        container.translationY = center.top.toFloat()
        OemReflection.call(
            controller,
            "setRememberPoint",
            container.translationX.toInt(),
            center.rememberY,
        )
        lastHandleY = center.rememberY
        ModuleLog.infoRepeatable(
            "FLOAT_HANDLE_CENTER_APPLIED_" + resolved.source + "_side" + side + "_top" + center.top,
        )
    }

    /** 把信息纵向比例与控制器记忆点写成居中值；宿主后续的 rememberPoint 覆盖也会得到居中。 */
    private fun applyCenter(controller: Any, info: Any, center: FloatHandleCenterRules.CenterPosition) {
        val written = OemReflection.writeField(info, "scaleY", center.scaleY)
        if (!written) OemReflection.call(info, "setScaleY", center.scaleY)
        OemReflection.call(controller, "setRememberPoint", center.left, center.rememberY)
    }

    private fun readInfoSide(info: Any): Int =
        (OemReflection.readField(info, "side") as? Int)
            ?: (OemReflection.callNoArg(info, "getSide") as? Int)
            ?: FloatHandleCenterRules.LEFT_SIDE

    /**
     * 控制器当前记忆点纵坐标（容器中心，宿主 mRememberPoint / getRememberPoint）。
     *
     * 用户拖动浮标、或系统上一次落点都会更新它；返回 null 表示没有任何历史位置
     * （首次生成），此时才允许退回屏幕垂直中点。
     */
    /** 取出收起路径的待恢复位置：超过 [PENDING_RESTORE_TTL_MS] 视为过期；取一次即清除。 */
    private fun takePendingRestore(): Int? {
        val pending = pendingRestore ?: return null
        pendingRestore = null
        val age = SystemClock.uptimeMillis() - pending.atMs
        return if (age in 0L..PENDING_RESTORE_TTL_MS) pending.y else null
    }

    /**
     * 用户拖动浮标：宿主更新位置**之后**按容器实际位置记录模块侧的上次浮标位置，
     * 这样「拖动过再收起」能回到拖动后的位置。收起恢复期间不记录（程序化落位不算拖动）。
     */
    private fun hookDragPosition(controllerType: Class<*>?, viewType: Class<*>?): Int {
        val methods =
            listOfNotNull(viewType, controllerType).flatMap { type ->
                FloatKeepAliveReflection.declaredMethodsNamed(type, "updateCurrentPosition") +
                    FloatKeepAliveReflection.declaredMethodsNamed(type, "updateFloatHandlePosition")
            }.distinct()
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_HANDLE_CENTER_NO_DRAG", null)
            return 0
        }
        var installed = 0
        methods.forEachIndexed { index, method ->
            runCatching {
                method.apply { isAccessible = true }
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.float_handle.center.drag_" + index)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val host = hookCall.thisObject
                        if (host != null) {
                            runCatching { recordHandlePosition(host) }
                                .onFailure { ModuleLog.warn("FLOAT_HANDLE_CENTER_DRAG_FAILED", it) }
                        }
                        proceeded
                    }
                installed++
            }.onFailure { ModuleLog.warn("FLOAT_HANDLE_CENTER_DRAG_HOOK_FAILED_" + index, it) }
        }
        return installed
    }

    /** 记录当前浮标纵向位置（容器中心）；读不到容器/附着状态或收起恢复进行中时跳过。 */
    private fun recordHandlePosition(host: Any) {
        if (pendingRestore != null) return
        val container = OemReflection.readField(host, "mFloatHandleViewContainer") as? View ?: return
        if (!container.isAttachedToWindow) return
        val screenHeight =
            readInt(OemReflection.readField(host, "mFloatHandleController") ?: host, "getScreenHeight")
                ?: readInt(host, "getScreenHeight")
                ?: 0
        if (screenHeight <= 0) return
        val center = container.translationY + container.height / 2f
        if (!center.isFinite()) return
        val y = center.roundToInt()
        if (FloatHandleCenterRules.isUsableY(y, screenHeight)) lastHandleY = y
    }

    private fun readMetrics(controller: Any): Metrics? {
        val screenWidth = readInt(controller, "getScreenWidth") ?: return null
        val screenHeight = readInt(controller, "getScreenHeight") ?: return null
        val screenMargin = readInt(controller, "getHandleViewScreenMargin") ?: return null
        val containerWidth = readInt(controller, "getHandleViewContainerWidth") ?: return null
        val containerHeight = readInt(controller, "getContainerHeight") ?: return null
        return Metrics(screenWidth, screenHeight, screenMargin, containerWidth, containerHeight)
    }

    /** 贴边浮标信息类型（不同 ROM 包名/子类都能命中）。 */
    private fun isFloatHandleInfoType(type: Class<*>?): Boolean {
        if (type == null) return false
        return type.name == FLOAT_HANDLE_INFO_CLASS ||
            type.simpleName == FLOAT_HANDLE_INFO_SIMPLE ||
            type.name.endsWith("." + FLOAT_HANDLE_INFO_SIMPLE)
    }

    private fun readInt(target: Any, name: String): Int? =
        (OemReflection.callNoArg(target, name) as? Int)
            ?: (OemReflection.call(target, name) as? Int)

    private class Metrics(
        val screenWidth: Int,
        val screenHeight: Int,
        val screenMargin: Int,
        val containerWidth: Int,
        val containerHeight: Int,
    )

    private companion object {
        const val FLOAT_HANDLE_VIEW_CLASS = "com.android.server.wm.floathandle.FloatHandleView"
        const val FLOAT_HANDLE_INFO_CLASS = "com.android.server.wm.floathandle.FloatHandleInfo"
        const val FLOAT_HANDLE_INFO_SIMPLE = "FloatHandleInfo"

        /** 收起路径待恢复位置的有效期：操作中断后不把旧值带到下一次生成。 */
        const val PENDING_RESTORE_TTL_MS = 3_000L

        /** FloatHandleView.UPDATE_POSITION_INIT / initState 的 ADD 操作码。 */
        const val OP_ADD = 1

        /** ExitFlexibleTaskToFloatStrategy 收成贴边时查询动画终点用的 scene。 */
        const val SCENE_TO_FLOAT = 3
    }
}
