package io.github.hoerire.free.config

/**
 * 后台管理与系统手势功能的运行期版本门禁（纯逻辑，不依赖 Android，便于单测）。
 *
 * - ColorOS 17+：后台管理与其它系统手势功能（手势横条、返回手势、桌面手势/桌面返回）。
 * - ColorOS 15+：底角手势（两侧底角、启用交互与场景屏蔽暂停项），单独判定，不随 17+ 门禁收紧。
 * - 更多面板：不属于手势功能，没有 ColorOS 版本限制，本门禁不改动面板过滤/数据来源。
 *
 * 注入进程在读到设置快照后调用 [apply]，把原始开关归零并写入
 * [ModuleSettingsSnapshot.colorOs17FeaturesSupported] 与 [ModuleSettingsSnapshot.cornerGestureSupported]：
 * - 后台管理：floatPanelEnabled；
 * - 底角手势：两侧底角、启用交互与场景屏蔽暂停项（仅在系统低于 ColorOS 15 / 非 ColorOS 时归零）；
 * - 手势横条：沉浸（externalHandleEnabled）与轻击动作（归一回跟随系统）；
 * - 系统手势：返回手势模式、桌面返回、桌面手势。
 *
 * 非手势功能（后台挂机、贴边白条、贴边数量、自由浮窗/迷你窗及其小窗手势）
 * 与无版本限制的更多面板不在这里改动。
 */
internal object ColorOs17FeatureGate {
    /**
     * 返回按平台能力校正后的快照。
     *
     * @param snapshot 从磁盘或广播读到的原始快照。
     * @param colorOs17OrNewer 当前系统是否为 ColorOS 17 及以上。
     * @param cornerGestureSupported 当前系统是否支持底角手势（ColorOS 15 及以上）。
     */
    fun apply(
        snapshot: ModuleSettingsSnapshot,
        colorOs17OrNewer: Boolean,
        cornerGestureSupported: Boolean = colorOs17OrNewer,
    ): ModuleSettingsSnapshot {
        var next = snapshot
        if (next.colorOs17FeaturesSupported != colorOs17OrNewer ||
            next.cornerGestureSupported != cornerGestureSupported
        ) {
            next = next.copy(
                colorOs17FeaturesSupported = colorOs17OrNewer,
                cornerGestureSupported = cornerGestureSupported,
            )
        }
        if (!colorOs17OrNewer) {
            next = next.copy(
                predictiveBackMode = PredictiveBackMode.Disabled,
                predictiveBackDesktop = false,
                desktopSwipePanel = false,
                externalHandleEnabled = false,
                gestureBarTapAction = GestureBarTapAction.FollowSystem,
                floatPanelEnabled = false,
            )
        }
        if (!cornerGestureSupported) {
            next = next.copy(
                leftCornerEnabled = false,
                rightCornerEnabled = false,
                radialInteractionEnabled = false,
                pauseInLandscape = false,
                pauseInGameMode = false,
                pauseInKeyboard = false,
            )
        }
        return next
    }
}
