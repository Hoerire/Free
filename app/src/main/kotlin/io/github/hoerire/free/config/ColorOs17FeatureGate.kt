package io.github.hoerire.free.config

/**
 * 挂机管理与手势相关功能的 ColorOS 17+ 运行期门禁（纯逻辑，不依赖 Android，便于单测）。
 *
 * ColorOS 16 未验证：挂机管理与全部手势相关功能只允许在 ColorOS 17 及以上使用。
 * 注入进程在读到设置快照后调用 [apply]，把原始开关归零并写入 [ModuleSettingsSnapshot.colorOs17FeaturesSupported]：
 * - 挂机管理：floatPanelEnabled；
 * - 底角手势：两侧底角、启用交互与场景屏蔽暂停项；
 * - 手势横条：沉浸（externalHandleEnabled）与轻击动作（归一回跟随系统）；
 * - 手势相关：返回手势模式、桌面支持、桌面手势；
 * - 更多面板：由手势触发（触发器归零）且桥接开关随能力标记关闭。
 *
 * 非手势功能（贴边挂机、贴边白条、贴边数量、自由浮窗/迷你窗及其小窗手势）不在这里改动。
 */
internal object ColorOs17FeatureGate {
    /**
     * 返回按平台能力校正后的快照。
     *
     * @param snapshot 从磁盘或广播读到的原始快照。
     * @param colorOs17OrNewer 当前系统是否为 ColorOS 17 及以上。
     */
    fun apply(
        snapshot: ModuleSettingsSnapshot,
        colorOs17OrNewer: Boolean,
    ): ModuleSettingsSnapshot {
        if (colorOs17OrNewer) {
            return if (snapshot.colorOs17FeaturesSupported) {
                snapshot
            } else {
                snapshot.copy(colorOs17FeaturesSupported = true)
            }
        }
        return snapshot.copy(
            colorOs17FeaturesSupported = false,
            leftCornerEnabled = false,
            rightCornerEnabled = false,
            radialInteractionEnabled = false,
            pauseInLandscape = false,
            pauseInGameMode = false,
            pauseInKeyboard = false,
            predictiveBackMode = PredictiveBackMode.Disabled,
            predictiveBackDesktop = false,
            desktopSwipePanel = false,
            externalHandleEnabled = false,
            gestureBarTapAction = GestureBarTapAction.FollowSystem,
            floatPanelEnabled = false,
        )
    }
}
