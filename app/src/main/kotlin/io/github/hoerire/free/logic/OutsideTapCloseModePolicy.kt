package io.github.hoerire.free.logic

import io.github.hoerire.free.config.OutsideTapCloseMode

/**
 * 「关闭小窗」的档位闸门：当前生效的档位、环境闸门与触摸区保护标记的去留。
 *
 * 档位只在两道闸门都放行时生效：小窗交互总闸（模块总开关 ×「启用交互」）与环境闸门。
 * 总闸关闭时整组小窗能力都不介入宿主；锁屏、息屏或前台应用在排除列表内时没有需要
 * 关闭的小窗，触摸还可能穿透到下层界面，因此同样按「关闭小窗」未启用处理。
 * 横屏与游戏模式不属于环境闸门：「关闭小窗」只处理已打开的小窗，不涉及呼出手势。
 */
internal object OutsideTapCloseModePolicy {

    /** 环境闸门：宿主侧模块状态允许响应，且前台应用不在排除列表内。 */
    fun environmentAllowed(moduleActive: Boolean, foregroundExcluded: Boolean): Boolean =
        moduleActive && !foregroundExcluded

    /**
     * 当前生效的档位；任一闸门关闭时为 [OutsideTapCloseMode.Disabled]。
     *
     * [environmentActive] 取惰性求值：环境闸门要读取模块状态、前台应用与锁屏状态，而本判定
     * 位于指针事件与触摸区刷新的调用热路径；小窗交互总闸关闭时不读取。
     */
    fun activeMode(
        zoomInteractionActive: Boolean,
        environmentActive: () -> Boolean,
        configured: OutsideTapCloseMode,
    ): OutsideTapCloseMode =
        if (zoomInteractionActive && environmentActive()) {
            configured
        } else {
            OutsideTapCloseMode.Disabled
        }

    /**
     * 配置变化后是否保留触摸区保护标记。
     *
     * 保护标记表示「该任务的触摸区已并入窗外区域」，刷新触摸区时会跳过带标记的任务。
     * 档位不再生效时触摸区不再并入窗外区域，标记随之清除；保留会让刷新补算误以为
     * 该任务仍受保护而跳过。
     */
    fun protectionWanted(
        environmentActive: Boolean,
        zoomInteractionActive: Boolean,
        configured: OutsideTapCloseMode,
    ): Boolean =
        environmentActive &&
            zoomInteractionActive &&
            configured != OutsideTapCloseMode.Disabled
}
