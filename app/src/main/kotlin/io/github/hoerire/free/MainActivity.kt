package io.github.hoerire.free

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.hoerire.free.agreement.AgreementStore
import io.github.hoerire.free.ui.navigation.FreeNavHost
import io.github.hoerire.free.ui.screen.system.UserAgreementScreen
import io.github.hoerire.free.theme.FreeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false

        installGestureExclusion()

        // 排查用户反馈时先确认跑的是哪个包：版本号 + 安装时间都写进 logcat。
        runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            android.util.Log.i(
                "Free",
                "APP_START_c" + info.longVersionCode + "_v" + info.versionName +
                    "_upd" + info.lastUpdateTime,
            )
        }

        val repository =
            (application as FreeApplication).frameworkConnectionRepository
        val appRepository =
            (application as FreeApplication).launcherAppRepository
        val sidebarRepository = (application as FreeApplication).sidebarEntryRepository
        val cloneCatalogRepository = (application as FreeApplication).cloneCatalogRepository
        val updateChecker = (application as FreeApplication).updateChecker
        updateChecker.checkOnLaunch()
        setContent {
            // 设置页可能以小窗形式显示，此时生命周期不一定是 RESUMED：
            // 用 collectAsState 直接跟随组合，避免状态收集不启动、界面永远停在初始值。
            val state = repository.state.collectAsState().value
            val sidebarCatalog = sidebarRepository.state.collectAsState().value
            val clones = cloneCatalogRepository.clones.collectAsState().value
            val apps = appRepository.apps.collectAsState().value
            val appsLoading = appRepository.loading.collectAsState().value
            val update = updateChecker.state.collectAsState().value
            // 用户协议在「从未同意过」或「正文改过」时展示：指纹取自 res/raw 正文，
            // 同意记录（含当时的指纹）保存在应用私有的独立偏好文件中。
            val agreementStore = remember { AgreementStore.from(applicationContext) }
            val agreementRevision = remember { AgreementStore.revisionFrom(applicationContext) }
            var agreementAccepted by
                remember { mutableStateOf(!agreementStore.shouldShow(agreementRevision)) }
            // 应用列表包含全部已安装应用，使没有桌面图标的组件也能加入排除名单。
            androidx.compose.runtime.LaunchedEffect(Unit) {
                appRepository.refresh()
                cloneCatalogRepository.refresh()
            }
            FreeTheme {
                if (agreementAccepted) {
                    FreeNavHost(
                    stateFlow = repository.state,
                    appsFlow = appRepository.apps,
                    appsLoadingFlow = appRepository.loading,
                    sidebarCatalogFlow = sidebarRepository.state,
                    clonesFlow = cloneCatalogRepository.clones,
                    onRefreshClones = cloneCatalogRepository::refresh,
                    onRefreshCatalog = sidebarRepository::refresh,
                    onCancelCatalog = sidebarRepository::cancel,
                    onModuleEnabledChange = repository::setModuleEnabled,
                    onCornerSidesChange = repository::setCornerSides,
                    onCornerTriggerRangeChange = repository::setCornerTriggerRangeDp,
                    onRadialHitRangeChange = repository::setRadialHitRangeDp,
                    onRadialIconSizeChange = repository::setRadialIconSizeDp,
                    onRadialExpandDurationChange = repository::setRadialExpandDurationMs,
                    onRadialRetractDurationChange = repository::setRadialRetractDurationMs,
                    onBackdropLevelChange = repository::setBackdropLevel,
                    onOutsideTapCloseModeChange = repository::setOutsideTapCloseMode,
                    onHandleSwipeUpToMiniEnabledChange =
                        repository::setHandleSwipeUpToMiniEnabled,
                    onExternalHandleEnabledChange =
                        repository::setExternalHandleEnabled,
                    onDragUnlockPackagesChange = repository::setBubbleSettings,
                    onEdgeDragFullScreenChange = repository::setEdgeDragFullScreen,
                    onPauseInLandscapeChange = repository::setPauseInLandscape,
                    onPauseInGameModeChange = repository::setPauseInGameMode,
                    onPauseInKeyboardChange = repository::setPauseInKeyboard,
                    onVerboseLogChange = repository::setVerboseLogEnabled,
                    onZoomMaxWindowCountChange = repository::setZoomMaxWindowCount,
                    onZoomAllowAnyAppChange = repository::setZoomAllowAnyApp,
                    onHideZoomInRecentsChange = repository::setHideZoomInRecents,
                    onZoomLaunchNoticeChange = repository::setZoomLaunchNotice,
                    onZoomLaunchHeadsUpChange = repository::setZoomLaunchHeadsUp,
                    onZoomLaunchControlCenterChange = repository::setZoomLaunchControlCenter,
                    onZoomLaunchInterAppChange = repository::setZoomLaunchInterApp,
                    onZoomLaunchClipboardChange = repository::setZoomLaunchClipboard,
                    onZoomSceneExcludedChange = repository::setBubbleSettings,
                    onAutoCloseWindowChange = repository::setAutoCloseWindow,
                    onFloatKeepAliveChange = repository::setFloatKeepAlive,
                    onFloatHandleWhiteBarChange = repository::setFloatHandleWhiteBar,
                    onFloatHandleWhiteBarAlphaChange = repository::setFloatHandleWhiteBarAlpha,
                    onFloatHandleMaxCountChange = repository::setFloatHandleMaxCount,
                    onFloatPanelEnabledChange = repository::setFloatPanelEnabled,
                    onNetSpeedRefreshChange = repository::setNetSpeedRefresh,
                    onNotificationIconStyleChange = repository::setNotificationIconStyle,
                    onAodIconStyleChange = repository::setAodIconStyle,
                    onHideLockIconChange = repository::setHideLockIcon,
                    onHideKeyguardStatusBarChange = repository::setHideKeyguardStatusBar,
                    onHiddenStatusIconsChange = repository::setBubbleSettings,
                    onLongPressMuteChange = repository::setLongPressMute,
                    onPredictiveBackModeChange = repository::setPredictiveBackMode,
                    onPredictiveBackSwipeDistanceDpChange = repository::setPredictiveBackSwipeDistanceDp,
                    onPredictiveBackTiltChange = repository::setPredictiveBackTilt,
                    onPredictiveBackDesktopChange = repository::setPredictiveBackDesktop,
                    onRadialInteractionEnabledChange = repository::setRadialInteractionEnabled,
                    onZoomInteractionEnabledChange = repository::setZoomInteractionEnabled,
                    onRadialKeepOpenChange = repository::setRadialKeepOpen,
                onRadialHideMoreChange = repository::setRadialHideMore,
                    onSecondaryGroupSideChange = repository::setSecondaryGroupSide,
                    onRadialShimmerEnabledChange = repository::setRadialShimmerEnabled,
                    onRadialShimmerChange = repository::setBubbleSettings,
                    onRadialRadiusPercentChange = repository::setRadialRadiusPercent,
                    onRequestScopes = repository::requestMissingScopes,
                    onPinnedTargetsChange = repository::setPinnedTargets,
                    onBlacklistChange = repository::setBubbleSettings,
                    onBubbleSettingsChange = repository::setBubbleSettings,
                    onStatusScrollEnabledChange = repository::setStatusScrollEnabled,
                    onStatusScrollRoundsChange = repository::setStatusScrollRounds,
                    onStatusScrollSpeedChange = repository::setStatusScrollSpeed,
                    onStatusScrollExcludedChange = repository::setBubbleSettings,
                    onFluidCloudEnabledChange = repository::setFluidCloudEnabled,
                    onZoomExcludedChange = repository::setBubbleSettings,
                    onPanelHiddenChange = repository::setBubbleSettings,
                    onPanelDataSourceChange = repository::setPanelDataSource,
                    onDesktopSwipePanelChange = repository::setDesktopSwipePanel,
                    onZoomLandscapeSideChange = repository::setZoomLandscapeSide,
                    updateFlow = updateChecker.state,
                    onCheckUpdate = { updateChecker.check(force = true) },
                    onDismissUpdate = updateChecker::dismiss,
                    onBackToHome = ::backToHome,
                    )
                } else {
                    // 未同意前不组合主界面，避免通过返回键、分屏等方式绕过协议。
                    // 点击返回与「不同意并退出」相同：直接退出应用，下次打开仍会看到协议。
                    UserAgreementScreen(
                        onAgree = {
                            agreementStore.accept(
                                versionCode = BuildConfig.VERSION_CODE.toLong(),
                                versionName = BuildConfig.VERSION_NAME,
                                revision = agreementRevision,
                            )
                            agreementAccepted = true
                        },
                        onDecline = { finishAndRemoveTask() },
                    )
                }
            }
        }
    }

    /**
     * 顶层导航页根节点按系统返回：把任务移到后台回到桌面，不结束 Activity，
     * 保留任务栈与当前页面状态；moveTaskToBack 不可用时退回启动桌面。
     */
    private fun backToHome() {
        if (moveTaskToBack(true)) return
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                },
            )
        }
    }

    /**
     * 把页面顶部的左右两端从系统返回手势里排除出去。
     *
     * 顶部返回按钮的落点位于屏幕左边缘 24dp 的返回手势区内，系统会把这里的点按当成
     * 一次返回手势处理，直接退出应用或把任务切到后台，页面表现为「卡住」。
     * 声明手势排除区后，这一带的触摸只交给应用自己的按钮处理。
     */
    private fun installGestureExclusion() {
        val decor = window.decorView
        decor.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ -> applyGestureExclusion(view) }
        decor.post { applyGestureExclusion(decor) }
    }

    private fun applyGestureExclusion(view: android.view.View) {
        if (view.width <= 0 || view.height <= 0) return
        val density = resources.displayMetrics.density
        // 系统对每条边的排除上限是 200dp，这里取整个顶部条带的两端。
        val width = (200f * density).toInt().coerceAtMost(view.width / 2)
        val height = (120f * density).toInt().coerceAtMost(view.height)
        view.systemGestureExclusionRects =
            listOf(
                android.graphics.Rect(0, 0, width, height),
                android.graphics.Rect(view.width - width, 0, view.width, height),
            )
    }
}
