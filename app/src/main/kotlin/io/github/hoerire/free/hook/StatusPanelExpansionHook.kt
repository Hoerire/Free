package io.github.hoerire.free.hook

import android.view.MotionEvent
import io.github.hoerire.free.logic.StatusIconPanelPolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.ShadePanelState

/**
 * 隐藏图标的下拉比例与面板状态：回答「通知中心 / 控制中心是否已下拉」。
 *
 * 四条通道共同接入：
 * 1. 面板交互对象（PanelExpansionInteractor）：手指拖动或面板未完全收起即为已下拉；
 * 2. Oplus 的下拉比例：通知中心、控制中心、锁屏过渡三处发布，取最大值；
 * 3. AOSP 的面板比例（ShadeExpansionStateManager）；
 * 4. 触摸兜底：手指在面板窗口向下移动即记为已下拉，抬手后按真实面板状态校正。
 *
 * 判定按可信度排序（见 [StatusIconPanelPolicy]），安全方向固定为「宁可显示，不可永久隐藏」：
 * 面板交互对象优先；收到过 Oplus 比例后只看比例，第 3、4 条仅在尚未收到 Oplus 比例时参与。
 * ColorOS 17 的手势下拉不一定走 AOSP 的比例回调（日志显示手势下拉时该比例始终为 0），
 * 因此不能只依赖第 3 条。
 */
internal class StatusPanelExpansionHook(
    private val module: XposedModule,
    private val owner: StatusIconHider,
) {
    /** 面板是否已经在下拉 / 展开；入口侧的显现程度与隐藏判定读取该值。 */
    @Volatile
    var shadeOpen = false
        internal set

    /** ColorOS 的通知中心与控制中心各自发布下拉比例，取两者的最大值。 */
    @Volatile
    var shadeFraction = 0f
        private set

    @Volatile
    private var notificationFraction = 0f

    @Volatile
    private var controlsFraction = 0f

    /** 是否已收到 Oplus 的下拉比例；未收到时不以比例作为显现依据。 */
    @Volatile
    var hasFraction = false
        private set

    @Volatile
    private var expansionInteractor: Any? = null

    private var isTrackingMethod: java.lang.reflect.Method? = null
    private var isFullyCollapsedMethod: java.lang.reflect.Method? = null

    private val fractionHooked = AtomicBoolean()
    private val fractionFirst = Collections.synchronizedSet(HashSet<Int>())

    /** 本次触摸的起点（rawY）；-1 表示没有正在跟踪的下拉。 */
    @Volatile
    private var touchDownY = -1f

    /** 记录 AOSP 的面板展开比例：超过阈值视为「已下拉」，全部恢复显示。 */
    internal fun hookShade(classLoader: ClassLoader) {
        val type =
            runCatching { classLoader.loadClass("com.android.systemui.shade.ShadeExpansionStateManager") }
                .getOrNull() ?: return
        val method = type.declaredMethods.firstOrNull { it.name == "onPanelExpansionChanged" } ?: return
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.shade")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val fraction = hookCall.args?.getOrNull(0) as? Float
                if (fraction != null && !hasFraction) {
                    shadeFraction = fraction
                    shadeOpen = fraction > StatusIconPanelPolicy.SHADE_THRESHOLD
                    ShadePanelState.onExpanded(shadeOpen)
                    owner.postApply()
                }
                proceeded
            }
    }

    /**
     * 捕获 PanelExpansionInteractorImpl 实例，用 isTracking / isFullyCollapsed 判断下拉。
     *
     * 不 hook 构造器作为唯一来源：通过其自身 getter 获取实例更稳定（实现类由 Dagger 创建，
     * getter 在 UI 每次刷新时均被调用）。
     */
    internal fun hookPanelExpansion(classLoader: ClassLoader) {
        val type =
            runCatching {
                classLoader.loadClass(
                    "com.android.systemui.shade.domain.interactor.PanelExpansionInteractorImpl",
                )
            }.getOrNull() ?: return
        isTrackingMethod = runCatching { type.getMethod("isTracking") }.getOrNull()
        isFullyCollapsedMethod = runCatching { type.getMethod("isFullyCollapsed") }.getOrNull()
        // 所有无参 getter 都挂上：只要 UI 查过一次状态就能拿到实例。
        type.declaredMethods
            .filter { it.parameterCount == 0 && it.returnType != Void.TYPE }
            .forEach { method ->
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.expansion")
                        .intercept { hookCall ->
                            expansionInteractor = hookCall.thisObject
                            hookCall.proceed()
                        }
                }.onFailure { ModuleLog.warn("HIDE_ICON_EXPANSION_HOOK_FAILED", it) }
            }
        // 构造器也挂一次（不同 ROM 上 getThisObject 语义不同，失败就靠 getter 兜底）。
        type.declaredConstructors.firstOrNull()?.let { constructor ->
            runCatching {
                constructor.apply { isAccessible = true }
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.hide_icons.expansion_ctor")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.thisObject ?: hookCall.args?.getOrNull(0))?.let {
                            if (it.javaClass == type) expansionInteractor = it
                        }
                        proceeded
                    }
            }.onFailure { ModuleLog.warn("HIDE_ICON_EXPANSION_CTOR_FAILED", it) }
        }
    }

    /**
     * ColorOS 17 的下拉进度（参考 ColorOS-Enhance 的 ShadeProgress / installSeamless 思路，
     * 许可声明见 THIRD_PARTY_NOTICES.md）。
     *
     * - 通知中心：OplusPanelAnimationExImpl.PanelExpandedFraction 构造时注册
     *   PanelAnimationEx.ExpandedFractionChangeListener，回调里取 0..1；
     * - 控制中心：OplusSeparateNotificationAndQSExImpl.updateQSExpandFraction(F,F,Z) 的参数 0
     *   （ColorOS 17 为 3 参；ColorOS 15/16 为 4 参 F,F,F,Z，按方法名 + 首参 Float 兼容两种）；
     * - 两者取最大值，任一大于 0 就视为「已下拉 → 显示」。
     */
    internal fun hookOplusFraction(classLoader: ClassLoader) {
        // 1) 通知中心
        runCatching {
            val fractionType =
                classLoader.loadClass(
                    "com.oplus.systemui.panelanimation.OplusPanelAnimationExImpl" +
                        '$' +
                        "PanelExpandedFraction",
                )
            val callbackType =
                classLoader.loadClass(
                    "com.android.systemui.panelanimation.PanelAnimationEx" +
                        '$' +
                        "ExpandedFractionChangeListener",
                )
            val add = fractionType.getMethod("addCallback", callbackType)
            val readRaw = fractionType.getMethod("getRawFraction")
            val listener =
                java.lang.reflect.Proxy.newProxyInstance(
                    callbackType.classLoader,
                    arrayOf(callbackType),
                ) { _, method, args ->
                    if (method.name == "onFractionChanged" &&
                        args != null && args.size == 1 && args[0] is Float
                    ) {
                        updateFraction(SOURCE_NOTIFICATION, args[0] as Float)
                    }
                    null
                }
            fractionType.declaredConstructors.forEach { constructor ->
                constructor.apply { isAccessible = true }
                module
                    .hook(constructor)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.hide_icons.fraction_notification")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val self = hookCall.thisObject
                        if (self != null) {
                            runCatching { add.invoke(self, listener) }
                            runCatching {
                                (readRaw.invoke(self) as? Float)?.let {
                                    updateFraction(SOURCE_NOTIFICATION, it)
                                }
                            }
                            if (fractionHooked.compareAndSet(false, true)) {
                                ModuleLog.info("HIDE_ICON_FRACTION_notification")
                            }
                        }
                        proceeded
                    }
            }
        }.onFailure { ModuleLog.warn("HIDE_ICON_FRACTION_NOTIFICATION_FAILED", it) }

        // 2) 控制中心
        runCatching {
            val separateType =
                classLoader.loadClass(
                    "com.oplus.systemui.separate.OplusSeparateNotificationAndQSExImpl",
                )
            // 不可按固定 4 参 getMethod 定位：ColorOS 17 的签名是 (F,F,Z)，固定签名会抛
            // NoSuchMethodException，控制中心比例因此不上报，展开控制中心时主状态栏仍按收起态隐藏。
            // 按方法名 + 首参 Float 匹配全部重载，两种版本都可挂上。
            val methods = findQsFractionMethods(separateType)
            methods.forEach { method ->
                method.apply { isAccessible = true }
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.hide_icons.fraction_controls")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        (hookCall.args?.getOrNull(0) as? Float)?.let {
                            updateFraction(SOURCE_CONTROLS, it)
                        }
                        proceeded
                    }
            }
            if (methods.isEmpty()) {
                ModuleLog.warn("HIDE_ICON_FRACTION_CONTROLS_MISSING", null)
            } else {
                ModuleLog.info("HIDE_ICON_FRACTION_CONTROLS_HOOKED_" + methods.size)
            }
        }.onFailure { ModuleLog.warn("HIDE_ICON_FRACTION_CONTROLS_FAILED", it) }

        // 3) 锁屏下拉通知中心的过渡比例（只用于显示判断，锁屏本身已经强制显示）
        runCatching {
            val transitionType =
                classLoader.loadClass(
                    "com.oplus.systemui.notification.lockscreen.stack" +
                        ".OplusLockscreenShadeTransitionControllerExImpl",
                )
            val method = transitionType.getMethod("setRawFraction", Float::class.javaPrimitiveType)
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.fraction_keyguard")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.args?.getOrNull(0) as? Float)?.let {
                        updateFraction(SOURCE_NOTIFICATION, it)
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("HIDE_ICON_FRACTION_KEYGUARD_FAILED", it) }
    }

    /** 记录某一侧的下拉比例；两边取最大值，任一大于 0 即显示。 */
    private fun updateFraction(source: Int, value: Float) {
        if (!value.isFinite()) return
        val bounded = value.coerceIn(0f, 1f)
        val previous = if (source == SOURCE_CONTROLS) controlsFraction else notificationFraction
        // 逐帧回调中重复值为常态（展开后每帧均为 1.0）：直接返回，
        // 不每帧执行 apply()，否则会扫描窗口树，下拉动画期间明显掉帧。
        if (hasFraction && bounded == previous) return
        if (source == SOURCE_CONTROLS) controlsFraction = bounded else notificationFraction = bounded
        shadeFraction = maxOf(notificationFraction, controlsFraction)
        hasFraction = true
        if (fractionFirst.add(source)) {
            ModuleLog.info(
                "HIDE_ICON_FRACTION_first_" +
                    (if (source == SOURCE_CONTROLS) "controls" else "notification") +
                    "_" + bounded,
            )
        }
        // 比例直接写入显现程度（不走动画，比例未变则不标脏）。
        owner.revealFollowsFraction()
        // 滚动通知只关注「面板是否展开」：比例大于 0 立即上报（手指开始移动即暂停），
        // 归零亦直接确认收起；面板交互对象 / 触摸兜底会在 apply 中再校正一次，
        // 避免比例卡在非 0 时永不恢复。
        val expandedBefore = ShadePanelState.isExpanded
        ShadePanelState.onFraction(shadeFraction)
        // 比例归零是「面板已收起」的可靠信号；不可仅等待面板交互对象 / apply 采样，
        // 否则在没有隐藏图标时 apply 不执行，滚动通知将永久处于暂停状态。
        if (shadeFraction <= StatusIconPanelPolicy.SHADE_THRESHOLD) ShadePanelState.onExpanded(false)
        // apply() 逐帧执行正是掉帧来源：仅在展开状态翻转或彻底收起的那一拍重排；
        // 中间帧的图标淡入淡出由 reveal 逐帧推进。
        if (shadeFraction <= StatusIconPanelPolicy.SHADE_THRESHOLD || !expandedBefore) {
            owner.postApply()
        }
    }

    /**
     * 触摸兜底：在面板窗口里手指向下移动超过阈值，即视为「已下拉」。
     *
     * ColorOS 17 的手势下拉不一定能立即从面板交互对象读到；该通道保证「下拉即显示」，
     * 抬手后延迟 [TOUCH_SETTLE_MS] 再以真实面板状态校正一次。
     */
    internal fun hookShadeTouch(classLoader: ClassLoader) {
        val type =
            runCatching { classLoader.loadClass("com.android.systemui.shade.NotificationShadeWindowView") }
                .getOrNull() ?: return
        val method =
            runCatching { type.getDeclaredMethod("onInterceptTouchEvent", MotionEvent::class.java) }
                .getOrNull() ?: return
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.touch")
            .intercept { hookCall ->
                val event = hookCall.getArg(0) as? MotionEvent
                if (event != null) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> touchDownY = event.rawY
                        MotionEvent.ACTION_MOVE -> {
                            val down = touchDownY
                            if (down >= 0f && event.rawY - down > TOUCH_PULL_THRESHOLD_PX) {
                                if (!shadeOpen) {
                                    shadeOpen = true
                                    // 手指越过阈值即上报展开，滚动通知立即暂停，不等比例 / 200ms 采样。
                                    ShadePanelState.onExpanded(true)
                                    if (!hasFraction) owner.setReveal(1f, animate = true)
                                    owner.postApply()
                                }
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            touchDownY = -1f
                            owner.handler.postDelayed(
                                {
                                    shadeOpen = isShadeOpen()
                                    ShadePanelState.onExpanded(isPanelExpanded())
                                    owner.refreshReveal()
                                    owner.postApply()
                                },
                                TOUCH_SETTLE_MS,
                            )
                        }
                    }
                }
                hookCall.proceed()
            }
    }

    /**
     * 只看通知中心 / 控制中心本身（不含锁屏）。
     *
     * 滚动通知据此决定是否暂停：锁屏时状态栏本不应滚动，但锁屏状态不得计入面板状态，
     * 否则解锁后若没有 apply，滚动通知将永久暂停。
     */
    internal fun isPanelExpanded(): Boolean {
        val interactor = expansionInteractor
        if (interactor != null) {
            val tracking =
                runCatching { isTrackingMethod?.invoke(interactor) as? Boolean }.getOrNull()
            val collapsed =
                runCatching { isFullyCollapsedMethod?.invoke(interactor) as? Boolean }.getOrNull()
            StatusIconPanelPolicy.panelExpandedByInteractor(
                tracking,
                collapsed,
                hasFraction,
                shadeFraction,
                StatusIconPanelPolicy.SHADE_THRESHOLD,
            )?.let { return it }
        }
        return StatusIconPanelPolicy.expandedWithoutInteractor(
            hasFraction,
            shadeFraction,
            shadeOpen,
            StatusIconPanelPolicy.SHADE_THRESHOLD,
        )
    }

    /**
     * 面板是否已下拉。
     *
     * 安全默认为「已下拉」：读不到状态时宁可显示，不可永久隐藏。
     * 仅在明确取得 isFullyCollapsed == true 且不在锁屏上时才隐藏。
     */
    internal fun isShadeOpen(): Boolean {
        if (owner.isKeyguardLocked()) return true
        // 面板交互对象最可信：手指拖动 / 展开都会反映在 isTracking / isFullyCollapsed 上。
        // 但 ColorOS 17 的通知中心 / 控制中心是分离面板，交互对象只反映通知中心；
        // 控制中心展开时 isFullyCollapsed 仍为 true，必须与 Oplus 比例取并集，
        // 否则 collapsed 仍为 true，alpha/可见性隐藏不会恢复。
        val interactor = expansionInteractor
        if (interactor != null) {
            val tracking =
                runCatching { isTrackingMethod?.invoke(interactor) as? Boolean }.getOrNull()
            val collapsed =
                runCatching { isFullyCollapsedMethod?.invoke(interactor) as? Boolean }.getOrNull()
            StatusIconPanelPolicy.panelExpandedByInteractor(
                tracking,
                collapsed,
                hasFraction,
                shadeFraction,
                StatusIconPanelPolicy.SHADE_THRESHOLD,
            )?.let { return it }
        }
        // 面板交互对象没有结论时才退回 Oplus 的下拉比例（它可能停在 0，不能当唯一依据）。
        return StatusIconPanelPolicy.expandedWithoutInteractor(
            hasFraction,
            shadeFraction,
            shadeOpen,
            StatusIconPanelPolicy.SHADE_THRESHOLD,
        )
    }

    private companion object {
        const val SOURCE_NOTIFICATION = 0
        const val SOURCE_CONTROLS = 1

        /** 手指向下移动超过这个像素就认为在拉面板。 */
        const val TOUCH_PULL_THRESHOLD_PX = 12f

        /** 抬手后等面板落定再校正状态。 */
        const val TOUCH_SETTLE_MS = 500L
    }
}

/**
 * 从宿主类里找出控制中心下拉比例回调方法。
 *
 * ColorOS 17 为 updateQSExpandFraction(float, float, boolean)（3 参），
 * ColorOS 15/16 为 updateQSExpandFraction(float, float, float, boolean)（4 参）；
 * 按方法名 + 首参 Float 匹配全部重载。固定签名会在 ColorOS 17 上抛 NoSuchMethodException。
 */
internal fun findQsFractionMethods(type: Class<*>): List<java.lang.reflect.Method> =
    type.declaredMethods.filter {
        it.name == "updateQSExpandFraction" &&
            it.parameterCount >= 1 &&
            it.parameterTypes[0] == Float::class.javaPrimitiveType
    }
