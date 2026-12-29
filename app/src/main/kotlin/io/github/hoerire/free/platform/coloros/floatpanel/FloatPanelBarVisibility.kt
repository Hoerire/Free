package io.github.hoerire.free.platform.coloros.floatpanel

import android.os.Handler
import android.util.Log
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.window.FloatPanelBarVisibilityRules
import io.github.hoerire.free.logic.window.FloatPanelBarVisibilityState
import io.github.hoerire.free.runtime.OemReflection

/**
 * 灵动窗口对贴边白条（系统 TYPE_SYSTEM_EDGE_PANEL 浮标）的全局压制开关。
 *
 * 由主线程写入、android.ui 线程上的钩子读取（@Volatile）。为 true 时，钩子会拦住
 * 系统把浮标重新设回可见/重新显示的任何路径，避免面板显示期间或空内容期间白条露出。
 */
internal object FloatPanelBarSuppression {
    @Volatile
    private var hidden = false

    fun isHidden(): Boolean = hidden

    fun setHidden(value: Boolean) {
        hidden = value
    }
}

/**
 * 贴边白条显隐控制器（主线程状态机 + android.ui 线程执行）。
 *
 * - 面板显示成功 -> onPanelShown 隐藏白条；收起动画结束且没有新面板 -> onPanelClosedIdle 恢复；
 * - 灵动窗口开启但无内容 -> updateContent/onPanelClosedIdle 保持隐藏，有内容后恢复；
 * - 隐藏通过系统 FloatHandleViewManager.hideFloatHandleView()（setForceHidden + 收起为不可见），
 *   恢复通过 showFloatHandleView()（滑回半隐藏白条）；压制开关配合
 *   hook/float/FloatPanelBarVisibilityHooks.kt 拦住期间的系统重新显示路径；
 * - 代次 generation 防止收起动画/重试期间重新打开面板后再执行旧的恢复；
 * - 视图短暂未附着/重建时按固定间隔重试，方法缺失时直接写回 forceHidden 与可见性兜底。
 */
internal class FloatPanelBarVisibilityController(
    private val controllerProvider: () -> Any?,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val handler: Handler,
) {
    private val state = FloatPanelBarVisibilityState()

    /** 以下状态只在主线程读写；代次同时用于校验异步 android.ui 任务。 */
    private var hiddenSide = FloatPanelBarVisibilityRules.SIDE_RIGHT
    private var hidden = false
    private var generation = 0
    private var restoreAttempts = 0
    private var emptyKeepHiddenLogged = false

    /** 面板显示成功：记录面板活跃并隐藏白条（即使已经因空内容隐藏也保持隐藏）。 */
    fun onPanelShown(side: Int, featureEnabled: Boolean, contentAvailable: Boolean) {
        hiddenSide = FloatPanelBarVisibilityRules.normalizeSide(side)
        state.setContent(featureEnabled, contentAvailable)
        state.setPanelActive(true)
        emptyKeepHiddenLogged = false
        reconcile()
    }

    /** 面板已收起且无新面板/收起动画：按内容与开关决定恢复或继续隐藏。 */
    fun onPanelClosedIdle(side: Int?, featureEnabled: Boolean, contentAvailable: Boolean) {
        if (side != null) hiddenSide = FloatPanelBarVisibilityRules.normalizeSide(side)
        state.setContent(featureEnabled, contentAvailable)
        state.setPanelActive(false)
        reconcile()
        val emptyHidden = state.hidden && state.contentEmpty
        if (emptyHidden && !emptyKeepHiddenLogged) {
            ModuleLog.infoRepeatable(FloatPanelBarVisibilityRules.emptyKeepHiddenCode(hiddenSide))
            emptyKeepHiddenLogged = true
        } else if (!emptyHidden) {
            emptyKeepHiddenLogged = false
        }
    }

    /** 内容/开关变化（面板隐藏时由浮标监听或设置变化触发；面板可见时由 refreshCards 触发）。 */
    fun updateContent(featureEnabled: Boolean, contentAvailable: Boolean, side: Int? = null) {
        if (side != null) hiddenSide = FloatPanelBarVisibilityRules.normalizeSide(side)
        state.setContent(featureEnabled, contentAvailable)
        reconcile()
    }

    private fun reconcile() {
        if (!state.contentEmpty) emptyKeepHiddenLogged = false
        val wantHidden = state.hidden
        if (wantHidden) {
            if (!hidden) {
                hidden = true
                generation++
                restoreAttempts = 0
                val token = generation
                val side = hiddenSide
                val detail = state.hideDetail
                FloatPanelBarSuppression.setHidden(true)
                postHide(token, side, detail)
            } else {
                FloatPanelBarSuppression.setHidden(true)
            }
            return
        }
        if (hidden) {
            hidden = false
            generation++
            restoreAttempts = 0
            val token = generation
            val side = hiddenSide
            val detail = state.restoreDetail
            FloatPanelBarSuppression.setHidden(false)
            scheduleRestore(token, side, detail)
        }
    }

    private fun postHide(token: Int, requestedSide: Int, detail: String) {
        val controller = controllerProvider()
        val uiHandler =
            uiHandlerOf(controller, viewOf(managerOf(controller)))
        if (uiHandler == null) {
            ModuleLog.infoRepeatable(
                FloatPanelBarVisibilityRules.hideCode(requestedSide, detail + "_no_ui_handler"),
            )
            return
        }
        uiHandler.post {
            if (token != generation || !hidden) return@post
            runCatching { hideNow(controller, requestedSide, detail) }
                .onFailure { logger(Log.WARN, "FLOAT_PANEL_HIDE_EDGE_BAR_FAILED", it) }
        }
    }

    private fun hideNow(controller: Any?, requestedSide: Int, detail: String) {
        val manager = managerOf(controller)
        val view = viewOf(manager)
        val side = actualSide(view, requestedSide)
        if (manager == null || view == null || !view.isAttachedToWindow) {
            ModuleLog.infoRepeatable(FloatPanelBarVisibilityRules.hideCode(side, detail + "_no_target"))
            return
        }
        val modeBefore = modeOf(view)
        val removing = OemReflection.callNoArg(view, "isRemoving") as? Boolean == true
        // 正在移除动画中的视图不打断宿主移除流程，只压回不可见。
        val invoked =
            if (removing) {
                false
            } else {
                OemReflection.callBoolean(manager, "hideFloatHandleView")
            }
        if (!invoked) {
            OemReflection.call(view, "setForceHidden", true)
        }
        // 立即置为不可见：避免收起动画开始前的一帧仍然压在面板上或空内容时露出。
        hideView(view)
        val force = OemReflection.callNoArg(view, "isForceHidden") as? Boolean
        ModuleLog.infoRepeatable(
            FloatPanelBarVisibilityRules.hideCode(
                side,
                detail +
                    "_mode" + modeBefore +
                    "_force" + (if (force == true) 1 else 0) +
                    "_invoked" + (if (invoked) 1 else 0) +
                    (if (removing) "_removing" else ""),
            ),
        )
    }

    private fun scheduleRestore(token: Int, fallbackSide: Int, detail: String) {
        if (token != generation || hidden) return
        val controller = controllerProvider()
        val manager = managerOf(controller)
        val view = viewOf(manager)
        val infos = floatInfoCount(controller)
        if (controller == null || manager == null || view == null || !view.isAttachedToWindow) {
            if (controller != null && infos > 0 &&
                restoreAttempts < FloatPanelBarVisibilityRules.MAX_RESTORE_ATTEMPTS
            ) {
                restoreAttempts++
                handler.postDelayed(
                    { scheduleRestore(token, fallbackSide, detail) },
                    FloatPanelBarVisibilityRules.RESTORE_RETRY_DELAY_MS,
                )
                return
            }
            val side = actualSide(view, fallbackSide)
            val reason = if (infos > 0) "_unavailable_n" + restoreAttempts else "_no_target"
            ModuleLog.infoRepeatable(FloatPanelBarVisibilityRules.restoreCode(side, detail + reason))
            return
        }
        if (infos == 0) {
            ModuleLog.infoRepeatable(
                FloatPanelBarVisibilityRules.restoreCode(actualSide(view, fallbackSide), detail + "_no_target"),
            )
            return
        }
        val uiHandler = uiHandlerOf(controller, view)
        if (uiHandler == null) {
            retryRestore(token, fallbackSide, detail)
            return
        }
        uiHandler.post {
            if (token != generation || hidden) return@post
            runCatching { restoreNow(controller, fallbackSide, detail, token) }
                .onFailure {
                    logger(Log.WARN, "FLOAT_PANEL_RESTORE_EDGE_BAR_FAILED", it)
                    retryRestore(token, fallbackSide, detail)
                }
        }
    }

    private fun retryRestore(token: Int, fallbackSide: Int, detail: String) {
        if (token != generation || hidden) return
        if (restoreAttempts >= FloatPanelBarVisibilityRules.MAX_RESTORE_ATTEMPTS) {
            ModuleLog.infoRepeatable(
                FloatPanelBarVisibilityRules.restoreCode(
                    fallbackSide,
                    detail + "_retry_exhausted_n" + restoreAttempts,
                ),
            )
            return
        }
        restoreAttempts++
        handler.postDelayed(
            { scheduleRestore(token, fallbackSide, detail) },
            FloatPanelBarVisibilityRules.RESTORE_RETRY_DELAY_MS,
        )
    }

    private fun restoreNow(controller: Any?, fallbackSide: Int, detail: String, token: Int) {
        if (controller == null) {
            retryRestore(token, fallbackSide, detail)
            return
        }
        val manager = managerOf(controller)
        val view = viewOf(manager)
        val side = actualSide(view, fallbackSide)
        if (token != generation || hidden) return
        if (manager == null || view == null || !view.isAttachedToWindow) {
            retryRestore(token, fallbackSide, detail)
            return
        }
        // 贴边浮标列表已空/已被移除：不强制恢复白条，保持不展示。
        if (floatInfoCount(controller) == 0) {
            ModuleLog.infoRepeatable(FloatPanelBarVisibilityRules.restoreCode(side, detail + "_no_target"))
            return
        }
        if (OemReflection.callNoArg(view, "isRemoving") as? Boolean == true) {
            ModuleLog.infoRepeatable(FloatPanelBarVisibilityRules.restoreCode(side, detail + "_removing"))
            return
        }
        if (!FloatPanelBarVisibilityRules.canRestoreWhileSpecHidden(
                inChildMode = OemReflection.readField(controller, "mInChildMode") == true,
                inZenMode = OemReflection.readField(controller, "mInZenMode") == true,
                packageShowOnFront = OemReflection.readField(controller, "mIsPackageShowOnFront") == true,
            )
        ) {
            ModuleLog.infoRepeatable(FloatPanelBarVisibilityRules.restoreCode(side, detail + "_deferred_spec"))
            return
        }
        val modeBefore = modeOf(view)
        val invoked = OemReflection.callBoolean(manager, "showFloatHandleView")
        // showFloatHandleView 内部会 setForceHidden(false)；方法缺失/提前返回时补写，
        // 并显式确保可见：mode 已为 4 时系统可能因位置匹配跳过动画。
        OemReflection.call(view, "setForceHidden", false)
        if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
        val force = OemReflection.callNoArg(view, "isForceHidden") as? Boolean
        ModuleLog.infoRepeatable(
            FloatPanelBarVisibilityRules.restoreCode(
                side,
                detail +
                    "_mode" + modeBefore +
                    "_force" + (if (force == true) 1 else 0) +
                    "_invoked" + (if (invoked) 1 else 0),
            ),
        )
    }

    private fun hideView(view: View) {
        if (view.visibility != View.INVISIBLE) view.visibility = View.INVISIBLE
    }

    private fun managerOf(controller: Any?): Any? =
        OemReflection.callNoArg(controller, "getFloatManager")
            ?: OemReflection.readField(controller, "mFloatManager")

    private fun viewOf(manager: Any?): View? =
        (OemReflection.callNoArg(manager, "getView") as? View)
            ?: (OemReflection.readField(manager, "mTarget") as? View)

    private fun floatInfoCount(controller: Any?): Int =
        (OemReflection.callNoArg(controller, "getFloatHandleInfoList") as? List<*>)?.size ?: 0

    private fun actualSide(view: View?, fallbackSide: Int): Int =
        FloatPanelBarVisibilityRules.normalizeSide(
            (OemReflection.readField(view, "mCurrentSide") as? Int) ?: fallbackSide,
        )

    private fun modeOf(view: View): Int =
        (OemReflection.callNoArg(view, "getCurrentMode") as? Int)
            ?: (OemReflection.readField(view, "mCurrentMode") as? Int)
            ?: -1

    private fun uiHandlerOf(controller: Any?, view: View?): Handler? {
        (view?.handler)?.let { return it }
        val atms = OemReflection.readField(controller, "mAtms")
        return OemReflection.readField(atms, "mUiHandler") as? Handler
    }
}
