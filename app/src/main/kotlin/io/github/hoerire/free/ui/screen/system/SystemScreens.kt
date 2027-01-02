package io.github.hoerire.free.ui.screen.system

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.hoerire.free.config.GestureBarTapAction
import io.github.hoerire.free.config.PanelDataSource
import io.github.hoerire.free.config.StatusTickerIconMode
import io.github.hoerire.free.config.PredictiveBackMode
import io.github.hoerire.free.framework.FrameworkConnectionState
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.platform.coloros.core.ColorOsSupport
import io.github.hoerire.free.platform.coloros.core.ColorOsSupportPolicy
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import androidx.compose.ui.res.stringResource
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.PreferenceOfficialIcon
import io.github.hoerire.free.ui.component.PreferenceVectorIcon
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SettingsSection
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.ListChoicePreference
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.ui.screen.notification.BubbleSettingsTransform
import io.github.hoerire.free.ui.navigation.PageStackHost
import io.github.hoerire.free.ui.navigation.RouteTransitionState
import io.github.hoerire.free.ui.navigation.SettingsPage
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.ui.component.SupportNoticeRow
import io.github.hoerire.free.logic.icon.SystemEnhanceHiddenIcons
import io.github.hoerire.free.logic.window.GestureBarRules
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.theme.FreeUI
import android.content.ActivityNotFoundException
import androidx.compose.ui.platform.LocalUriHandler
import io.github.hoerire.free.BuildConfig
import io.github.hoerire.free.ui.component.BasicComponent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.theme.FreeMotion
import io.github.hoerire.free.theme.FreeShapes
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.ui.component.SliderRow
import kotlin.math.roundToInt
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import io.github.hoerire.free.framework.FrameworkConnectionIssue
import io.github.hoerire.free.framework.FrameworkConnectionStatus
import io.github.hoerire.free.theme.FreeText
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import io.github.hoerire.free.ui.component.FreeAlertDialog
import io.github.hoerire.free.ui.component.FreeCard
import io.github.hoerire.free.ui.component.FloatingGlassTopBar
import io.github.hoerire.free.ui.component.LocalFreeBackdropBlur
import io.github.hoerire.free.ui.component.LocalPageContent
import io.github.hoerire.free.ui.component.freeBackdropBlurSource
import io.github.hoerire.free.ui.component.rememberFreeBackdropBlurState
import io.github.hoerire.free.ui.component.FreeDialogButtonBar
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.framework.ScopeRestartClient
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.settings.ScopeRestartBlock
import io.github.hoerire.free.logic.settings.ScopeRestartPolicy
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import io.github.hoerire.free.ui.component.HomeScaffold
import io.github.hoerire.free.update.UpdateState
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.ui.component.AppEntryRemoveButton
import io.github.hoerire.free.ui.component.AppEntryRow
import io.github.hoerire.free.ui.component.SearchSettingsPage
import io.github.hoerire.free.config.OutsideTapCloseMode
import android.net.Uri
import androidx.core.content.FileProvider
import io.github.hoerire.free.log.ModuleLogStore
import io.github.hoerire.free.logic.icon.LauncherIcon
import io.github.hoerire.free.ui.component.SettingsPage
import io.github.hoerire.free.ui.component.rememberVerticalBounceState
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import io.github.hoerire.free.config.Changelog
import io.github.hoerire.free.ui.component.SectionTitle
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.produceState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import io.github.hoerire.free.agreement.AgreementBlock
import io.github.hoerire.free.agreement.AgreementGate
import io.github.hoerire.free.agreement.AgreementText

/**
 * 系统相关。
 *
 * 总览页按功能分组显示：一个功能一行，参数一律进二级页，否则页面长度会超出可浏览范围。
 * 通知相关入口（气泡通知、通知图标、息屏锁屏）集中在「通知中心」页；通知图标、隐藏图标与息屏锁屏的
 * 页面仍定义在本文件，由通知中心经独立路由进入，返回依次回通知中心/通知图标（气泡通知页在
 * ui/screen/notification/NotificationScreens.kt）：
 * 通知图标页 `SystemEnhanceStatusIconsPage`（网速刷新、图标样式、隐藏图标入口）、隐藏图标页
 * `SystemEnhanceHiddenIconsPage` 与息屏锁屏页 `SystemEnhanceLockScreenPage`（息屏通知、锁定标识、隐藏状态）。
 * 「手势横条」入口已移至「系统手势」页（`SystemEnhancePage.PredictiveBack`）最底部，
 * 指向二级页 `SystemEnhancePage.GestureBar`：页内只有「沉浸」（沿用 externalHandleEnabled）与
 * 「轻击」（单个单选项：跟随系统/自由浮窗/贴边浮标）。
 * 贴边浮标那一组（不在「自由浮窗」页）同样收为一个入口，入口指向二级页
 * `SystemEnhancePage.FloatHandle`，**行序固定**：后台管理 → 隐藏卡片 → 后台挂机 →
 * 贴边白条 → 透明程度 → 贴边数量。
 * 这一组**不受小窗「启用交互」总闸管理**（只跟模块总开关走），所以用 `floatEnabled`，
 * 不是「自由浮窗」页那个 `sub = enabled && zoomInteractionEnabled`。
 * 「隐藏卡片」已从「自由浮窗」页移到本组「后台管理」下方，界面与生效判定都只跟模块总开关走，
 * 不再受小窗「启用交互」限制。
 * 后台挂机/贴边数量只在 ColorOS 16+ 可用；后台管理开关直接在贴边浮标页内，
 * 属于 17+ 功能（模块总开关 + ColorOS 17+）。
 *
 * 二级页走与顶层路由同一套滑动转场：graphicsLayer 平移，不重排页面、不产生输入阻断层。
 *
 * 各页的卡片与入口摘要都在本文件中；可用性门禁集中为 [SystemEnhanceGates]，在入口计算一次后下发。
 */
internal enum class SystemEnhancePage {
    Overview,
    PredictiveBack,
    FloatHandle,
    /** 更多面板：面板过滤与数据来源（系统相关下的二级页）。 */
    MorePanel,
    /** 手势横条：沉浸（externalHandleEnabled）与轻击（单选项）两个选项。 */
    GestureBar,
}

@Composable
internal fun SystemEnhanceScreen(
    state: FrameworkConnectionState,
    /** 本页是否为当前顶层路由：只有为 true 时才接管返回键。 */
    active: Boolean,
    onBack: () -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onNavigateToDragUnlock: () -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    // 小窗手势已移入「系统手势」页底部：快速上滑与关闭小窗，不受版本门禁与启用交互管制。
    onHandleSwipeUpToMiniEnabledChange: (Boolean) -> Unit,
    onOutsideTapCloseModeChange: (OutsideTapCloseMode) -> Unit,
    onNavigateToPanelHidden: () -> Unit,
    // 更多面板的数据来源：系统原生 / 模块数据（默认模块数据）。
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
    // 系统手势的桌面手势：桌面下快速上滑再折返下滑打开面板。
    onDesktopSwipePanelChange: (Boolean) -> Unit,
    // 左右拖动已随小窗手势移入本页：把窗口左右边向外拉变全屏，仍跟「启用交互」总闸走。
    onEdgeDragFullScreenChange: (Boolean) -> Unit,
    // 贴边浮标整组属于本页（不在「自由浮窗」页）；它只跟模块总开关走，见下方 floatEnabled。
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
    // 后台管理：总开关（与贴边浮标同组）。
    onFloatPanelEnabledChange: (Boolean) -> Unit,
    // 隐藏卡片：位于后台管理下方，只跟模块总开关走，不受小窗「启用交互」限制。
    onHideZoomInRecentsChange: (Boolean) -> Unit,
    // 通知中心（滚动通知与流体云通知）二级页的入口；通知图标、息屏锁屏、气泡通知也在通知中心内。
    onNavigateToStatusScrollNotification: () -> Unit,
    // 手势横条页的轻击动作（写入快照的 gestureBarTapAction）。
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
) {
    val pageStack = remember { mutableStateListOf(SystemEnhancePage.Overview) }
    val transition = remember { RouteTransitionState(SystemEnhancePage.Overview) }
    val page = pageStack.last()
    // 标签页内部的二级页：栈里不再是根页时，悬浮底栏让位（顶层栈的二级页由外壳判断）。
    val tabBar = LocalFreeTabBarVisibility.current
    DisposableEffect(active, page, tabBar) {
        val immersive = active && page != SystemEnhancePage.Overview
        if (immersive && tabBar != null) {
            tabBar.pushImmersive()
            onDispose { tabBar.popImmersive() }
        } else {
            onDispose {}
        }
    }
    val navigateTo: (SystemEnhancePage) -> Unit = { target ->
        if (pageStack.last() != target) {
            pageStack.add(target)
            transition.switchTo(target, forward = true)
        }
    }
    // 逐级返回：栈里目前最多两层，但统一退回「上一页」而不是硬编码总览，后续加层级不用再改。
    val backOne: () -> Unit = {
        if (pageStack.size > 1) {
            pageStack.removeAt(pageStack.lastIndex)
            transition.switchTo(
                pageStack.lastOrNull() ?: SystemEnhancePage.Overview,
                forward = false,
            )
        }
    }
    val goBack: () -> Unit = { if (page == SystemEnhancePage.Overview) onBack() else backOne() }
    val gates = rememberSystemEnhanceGates(state)

    // 二级页在顶层路由之内：系统返回键必须先退出本页内部的二级页；回到总览后由外壳按顶层返回处理（回桌面）。
    // **必须同时判 active**：本页在 PageStackHost 里常驻组合，若压了别的路由（如通知中心），
    // 只判 page 会让这里的 BackHandler 抢走返回键——表现为「按返回没反应、再按直接回总览」。
    BackHandler(enabled = active && page != SystemEnhancePage.Overview) { backOne() }

    PageStackHost(
        stack = pageStack,
        state = transition,
        modifier = Modifier.fillMaxWidth(),
        stateKey = { route -> route.name },
    ) { current ->
        gates.SystemEnhanceRouteContent(
            page = current,
            state = state,
            goBack = goBack,
            navigateTo = navigateTo,
            onExternalHandleEnabledChange = onExternalHandleEnabledChange,
            onNavigateToDragUnlock = onNavigateToDragUnlock,
            onPredictiveBackModeChange = onPredictiveBackModeChange,
            onPredictiveBackSwipeDistanceDpChange = onPredictiveBackSwipeDistanceDpChange,
            onPredictiveBackTiltChange = onPredictiveBackTiltChange,
            onPredictiveBackDesktopChange = onPredictiveBackDesktopChange,
            onHandleSwipeUpToMiniEnabledChange = onHandleSwipeUpToMiniEnabledChange,
            onOutsideTapCloseModeChange = onOutsideTapCloseModeChange,
            onNavigateToPanelHidden = onNavigateToPanelHidden,
            onPanelDataSourceChange = onPanelDataSourceChange,
            onDesktopSwipePanelChange = onDesktopSwipePanelChange,
            onEdgeDragFullScreenChange = onEdgeDragFullScreenChange,
            onFloatKeepAliveChange = onFloatKeepAliveChange,
            onFloatHandleWhiteBarChange = onFloatHandleWhiteBarChange,
            onFloatHandleWhiteBarAlphaChange = onFloatHandleWhiteBarAlphaChange,
            onFloatHandleMaxCountChange = onFloatHandleMaxCountChange,
            onFloatPanelEnabledChange = onFloatPanelEnabledChange,
            onHideZoomInRecentsChange = onHideZoomInRecentsChange,
            onNavigateToStatusScrollNotification = onNavigateToStatusScrollNotification,
            onBubbleSettingsChange = onBubbleSettingsChange,
        )
    }
}

/**
 * 系统相关各页共用的可用性门禁：全部由模块总开关与 ColorOS 版本推出，版本判断取自 [ColorOsSupportPolicy]。
 *
 * 门禁在入口组合时计算一次再下发，原因有两条：
 * - 同一门禁被多页共用（例如 [enabled]），逐页各算一份会在版本线调整时漏改；
 * - 各页 composable 以本类为扩展接收者，页内沿用门禁的同名字段，搬移的函数体不必改写。
 *
 * 入口按连接状态与系统支持 remember 缓存本实例；字段都没变时保持同一实例（[Stable]），
 * 页面容器因此可以跳过路由分发。
 */
@Stable
internal class SystemEnhanceGates(
    /** 模块总开关已开且设置可写。 */
    val enabled: Boolean,
    /** 系统手势页（返回手势/桌面返回/桌面手势）「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    val predictiveBackUnsupported: Boolean,
    /** ColorOS 17+：后台管理与系统手势功能（系统手势、手势横条等）共用这一版本线。 */
    val colorOs17Supported: Boolean,
    /** 手势横条「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    val gestureBarUnsupported: Boolean,
    /** 手势横条页控件可用：模块总开关成立且 ColorOS 17+。 */
    val gestureBarControlsEnabled: Boolean,
    /** 后台管理「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    val floatPanelUnsupported: Boolean,
    /** 后台管理开关可用：模块总开关成立且 ColorOS 17+。 */
    val floatPanelControlsEnabled: Boolean,
    /** 更多面板控件可用：模块总开关成立（更多面板不属于手势功能，没有 ColorOS 版本限制）。 */
    val morePanelEnabled: Boolean,
    /** 非 ColorOS：总览的贴边浮标入口提示「系统不支持」，而不是「版本不支持」。 */
    val systemUnsupported: Boolean,
    /** 贴边「版本不支持」：ColorOS 15 与非 ColorOS。 */
    val dockingUnsupported: Boolean,
    /** 单色通知图标（状态栏 / AOD / 滚动通知）仅 ColorOS 17+ 可用。 */
    val monoIconSupported: Boolean,
    /** 单色图标控件可用：模块总开关成立且 ColorOS 17+。 */
    val monoIconEnabled: Boolean,
    /** ColorOS 17+：网速刷新、锁定标识、隐藏状态的 SystemUI hook 只在这一版本线安装。 */
    val systemUiEnhance17Supported: Boolean,
    /** 网速刷新开关可用：模块总开关成立且 ColorOS 17+。 */
    val netSpeedRefreshEnabled: Boolean,
    /** 锁定标识、隐藏状态开关可用：模块总开关成立且 ColorOS 17+。 */
    val lockScreenHideEnabled: Boolean,
    /** 返回手势各控件可用：模块总开关成立且 ColorOS 17+。 */
    val predictiveBackEnabled: Boolean,
    /** 方向提示、滑动距离、桌面返回可用：返回手势已接管，未选「跟随系统」。 */
    val swipeSub: Boolean,
    /** 后台挂机、贴边数量控件可用：模块总开关成立且 ColorOS 16+（后台管理另受 17+ 门禁约束）。 */
    val floatDockEnabled: Boolean,
    /** 贴边白条「版本不支持」：非 ColorOS 17（含非 ColorOS 与 ColorOS 15/16）。 */
    val floatHandleWhiteBarUnsupported: Boolean,
    /** 贴边白条开关可用：模块总开关成立且 ColorOS 17+。 */
    val whiteBarEnabled: Boolean,
    /** 手势横条·轻击的自由浮窗选项可用：ColorOS 17+（依赖系统就地切小窗入口）。 */
    val gestureBarTapFreeformSupported: Boolean,
    /** 手势横条·轻击的贴边浮标选项可用：ColorOS 17+（属于手势横条功能，与手势横条同版本线）。 */
    val gestureBarTapDockSupported: Boolean,
    /** 手势横条·轻击行可编辑：模块总开关成立且系统满足 ColorOS 17+。 */
    val gestureBarTapEnabled: Boolean,
)

/** 系统相关页与已移入通知中心的通知图标（含隐藏图标）/息屏锁屏页共用同一套门禁计算：按连接状态与系统版本 remember。 */
@Composable
private fun rememberSystemEnhanceGates(state: FrameworkConnectionState): SystemEnhanceGates {
    val colorOsSupport = remember { ColorOsPlatform.support }
    return remember(state, colorOsSupport) { systemEnhanceGates(state, colorOsSupport) }
}

/**
 * 按当前连接状态与系统版本推出各页门禁。
 *
 * 只做纯计算、不持有状态，每次组合重新计算：门禁随设置与系统版本即时更新，
 * 不引入额外的状态持有者。
 */
private fun systemEnhanceGates(
    state: FrameworkConnectionState,
    colorOsSupport: ColorOsSupport,
): SystemEnhanceGates {
    val predictiveBackUnsupported =
        ColorOsSupportPolicy.predictiveBackVersionUnsupported(colorOsSupport)
    val floatHandleWhiteBarUnsupported =
        ColorOsSupportPolicy.floatHandleWhiteBarVersionUnsupported(colorOsSupport)
    val colorOs17Supported = ColorOsSupportPolicy.gestureFeaturesSupported(colorOsSupport)
    val gestureBarUnsupported = ColorOsSupportPolicy.gestureBarVersionUnsupported(colorOsSupport)
    val floatPanelUnsupported = ColorOsSupportPolicy.floatPanelVersionUnsupported(colorOsSupport)
    // 贴边全部逻辑只在 ColorOS 16+ 可用：日志显示 ColorOS 15 贴边不可用，整组置灰并提示版本不支持。
    val dockingUnsupported = ColorOsSupportPolicy.dockingVersionUnsupported(colorOsSupport)
    // 单色通知图标（状态栏 / AOD / 滚动通知）仅 ColorOS 17+ 可用。
    val monoIconSupported = ColorOsSupportPolicy.monoIconSupported(colorOsSupport)
    val enabled = state.settingsEditable && state.settings.enabled
    val monoIconEnabled =
        ColorOsSupportPolicy.monoIconControlsEnabled(enabled, colorOsSupport)
    // 网速刷新、锁定标识、隐藏状态的 SystemUI hook 只在 ColorOS 17+ 安装，
    // 页面按同一版本线置灰并提示版本不支持，避免低版本可开不生效。
    val systemUiEnhance17Supported = colorOsSupport.isColorOs17OrNewer
    val netSpeedRefreshEnabled = enabled && systemUiEnhance17Supported
    val lockScreenHideEnabled = enabled && systemUiEnhance17Supported
    // 「系统手势」页不单独设总开关，返回手势、桌面返回与桌面手势都只支持 ColorOS 17+：
    // 非 17（含非 ColorOS 与旧版 ColorOS）整组置灰并提示版本不支持。
    // 「返回手势」选「跟随系统」时，方向提示、滑动距离、桌面返回一起置灰。
    val predictiveBackEnabled =
        ColorOsSupportPolicy.predictiveBackControlsEnabled(enabled, colorOsSupport)
    val swipeSub =
        predictiveBackEnabled && state.settings.predictiveBackMode != PredictiveBackMode.Disabled
    // 贴边浮标整组**不受小窗「启用交互」总闸管理**（只跟模块总开关走，与其它系统相关项一致）：
    // 它管理的是窗口收起为贴边浮标后的生命周期与绘制；关闭「启用交互」不影响这组开关。
    val floatEnabled = enabled
    // 贴边非手势整组（后台挂机 / 贴边数量 + 入口）只在 ColorOS 16+ 可用。
    val floatDockEnabled =
        ColorOsSupportPolicy.dockingControlsEnabled(floatEnabled, colorOsSupport)
    // 后台管理属于 17+ 功能：在贴边组的基础上再要求 ColorOS 17+。
    val floatPanelEnabled =
        ColorOsSupportPolicy.floatPanelControlsEnabled(floatEnabled, colorOsSupport)
    // 贴边白条只支持 ColorOS 17+：在贴边组的基础上再要求 17。
    val whiteBarEnabled =
        ColorOsSupportPolicy.floatHandleWhiteBarControlsEnabled(floatEnabled, colorOsSupport)
    // 手势横条（沉浸与轻击）只支持 ColorOS 17+，贴边浮标动作也属于手势横条功能。
    val gestureBarControlsEnabled =
        ColorOsSupportPolicy.gestureBarControlsEnabled(enabled, colorOsSupport)
    val gestureBarTapFreeformSupported = colorOsSupport.isColorOs17OrNewer
    val gestureBarTapDockSupported = ColorOsSupportPolicy.gestureBarSupported(colorOsSupport)
    val gestureBarTapEnabled =
        enabled &&
            (gestureBarTapFreeformSupported || gestureBarTapDockSupported)
    // 更多面板没有 ColorOS 版本限制，只跟模块总开关与系统可编辑状态走。
    val morePanelEnabled =
        ColorOsSupportPolicy.morePanelControlsEnabled(enabled, colorOsSupport)
    return SystemEnhanceGates(
        enabled = enabled,
        predictiveBackUnsupported = predictiveBackUnsupported,
        colorOs17Supported = colorOs17Supported,
        gestureBarUnsupported = gestureBarUnsupported,
        gestureBarControlsEnabled = gestureBarControlsEnabled,
        floatPanelUnsupported = floatPanelUnsupported,
        floatPanelControlsEnabled = floatPanelEnabled,
        morePanelEnabled = morePanelEnabled,
        systemUnsupported = !colorOsSupport.isColorOs,
        dockingUnsupported = dockingUnsupported,
        monoIconSupported = monoIconSupported,
        monoIconEnabled = monoIconEnabled,
        systemUiEnhance17Supported = systemUiEnhance17Supported,
        netSpeedRefreshEnabled = netSpeedRefreshEnabled,
        lockScreenHideEnabled = lockScreenHideEnabled,
        predictiveBackEnabled = predictiveBackEnabled,
        swipeSub = swipeSub,
        floatDockEnabled = floatDockEnabled,
        floatHandleWhiteBarUnsupported = floatHandleWhiteBarUnsupported,
        whiteBarEnabled = whiteBarEnabled,
        gestureBarTapFreeformSupported = gestureBarTapFreeformSupported,
        gestureBarTapDockSupported = gestureBarTapDockSupported,
        gestureBarTapEnabled = gestureBarTapEnabled,
    )
}

/**
 * 路由到页面的分发，覆盖 [SystemEnhancePage] 的全部取值。
 *
 * 页面 composable 以 [SystemEnhanceGates] 为扩展接收者，
 * 因此这里只转发状态、返回、页内导航与各页自己的回调。
 */
@Composable
private fun SystemEnhanceGates.SystemEnhanceRouteContent(
    page: SystemEnhancePage,
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    navigateTo: (SystemEnhancePage) -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onNavigateToDragUnlock: () -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    // 小窗手势已移入「系统手势」页底部：快速上滑与关闭小窗，不受版本门禁与启用交互管制。
    onHandleSwipeUpToMiniEnabledChange: (Boolean) -> Unit,
    onOutsideTapCloseModeChange: (OutsideTapCloseMode) -> Unit,
    onNavigateToPanelHidden: () -> Unit,
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
    onDesktopSwipePanelChange: (Boolean) -> Unit,
    // 左右拖动已随小窗手势移入本页：把窗口左右边向外拉变全屏，仍跟「启用交互」总闸走。
    onEdgeDragFullScreenChange: (Boolean) -> Unit,
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
    onFloatPanelEnabledChange: (Boolean) -> Unit,
    onHideZoomInRecentsChange: (Boolean) -> Unit,
    onNavigateToStatusScrollNotification: () -> Unit,
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
) {
    when (page) {
        SystemEnhancePage.Overview ->
            SystemEnhanceOverviewPage(
                state = state,
                goBack = goBack,
                navigateTo = navigateTo,
                onNavigateToDragUnlock = onNavigateToDragUnlock,
                onNavigateToStatusScrollNotification = onNavigateToStatusScrollNotification,
            )
        SystemEnhancePage.FloatHandle ->
            SystemEnhanceFloatHandlePage(
                state = state,
                goBack = goBack,
                onFloatKeepAliveChange = onFloatKeepAliveChange,
                onFloatHandleWhiteBarChange = onFloatHandleWhiteBarChange,
                onFloatHandleWhiteBarAlphaChange = onFloatHandleWhiteBarAlphaChange,
                onFloatHandleMaxCountChange = onFloatHandleMaxCountChange,
                onFloatPanelEnabledChange = onFloatPanelEnabledChange,
                onHideZoomInRecentsChange = onHideZoomInRecentsChange,
            )
        SystemEnhancePage.MorePanel ->
            SystemEnhanceMorePanelPage(
                state = state,
                goBack = goBack,
                onNavigateToPanelHidden = onNavigateToPanelHidden,
                onPanelDataSourceChange = onPanelDataSourceChange,
            )
        SystemEnhancePage.GestureBar ->
            SystemEnhanceGestureBarPage(
                state = state,
                goBack = goBack,
                onExternalHandleEnabledChange = onExternalHandleEnabledChange,
                onBubbleSettingsChange = onBubbleSettingsChange,
            )
        SystemEnhancePage.PredictiveBack ->
            SystemEnhancePredictiveBackPage(
                state = state,
                goBack = goBack,
                navigateTo = navigateTo,
                onPredictiveBackModeChange = onPredictiveBackModeChange,
                onPredictiveBackSwipeDistanceDpChange = onPredictiveBackSwipeDistanceDpChange,
                onPredictiveBackTiltChange = onPredictiveBackTiltChange,
                onPredictiveBackDesktopChange = onPredictiveBackDesktopChange,
                onDesktopSwipePanelChange = onDesktopSwipePanelChange,
                onEdgeDragFullScreenChange = onEdgeDragFullScreenChange,
                onHandleSwipeUpToMiniEnabledChange = onHandleSwipeUpToMiniEnabledChange,
                onOutsideTapCloseModeChange = onOutsideTapCloseModeChange,
            )
    }
}

/**
 * 系统相关的总览页：按功能分组显示，每个功能一行，参数一律放进二级页。
 *
 * 页面长度随行数增长，参数留在总览会超出可浏览范围，因此各行只放开关或入口；
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceOverviewPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    navigateTo: (SystemEnhancePage) -> Unit,
    onNavigateToDragUnlock: () -> Unit,
    onNavigateToStatusScrollNotification: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.system_enhance_title),
        onBack = goBack,
        showBack = false,
    ) {
        // 分组一：手势交互（系统手势、内容拖拽）。
        item(key = "gestureInteractionSection") {
            SettingsSection(title = stringResource(R.string.system_overview_section_gesture)) {
                ArrowPreference(
                    title = stringResource(R.string.predictive_back_title),
                    summary = gestureEnhanceSummary(state, predictiveBackUnsupported),
                    onClick = { navigateTo(SystemEnhancePage.PredictiveBack) },
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.PredictiveBack, enabled) },
                )
                // 内容拖拽：按应用开启，默认关闭。参数（生效应用名单）在二级页。
                ArrowPreference(
                    title = stringResource(R.string.drag_unlock_title),
                    summary = dragUnlockSummary(state),
                    onClick = onNavigateToDragUnlock,
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.SwipeRight, enabled) },
                )
            }
        }
        // 分组二：贴边浮标 / 通知中心 / 更多面板合并为同一张卡片（共享 cardGroup），
        // 卡片内顺序固定为 贴边浮标 → 通知中心 → 更多面板（更多面板置于最下面）；无分组标题。
        item(key = "windowFloatSection", cardGroup = "systemOverviewEntries") {
            // 贴边浮标整组只跟模块总开关走，不受小窗「启用交互」总闸管理。
            ArrowPreference(
                title = stringResource(R.string.float_group_title),
                summary =
                    when {
                        systemUnsupported ->
                            stringResource(R.string.system_unsupported_title)
                        dockingUnsupported ->
                            stringResource(R.string.version_unsupported_title)
                        else -> stringResource(R.string.float_entry_summary)
                    },
                onClick = { navigateTo(SystemEnhancePage.FloatHandle) },
                enabled = floatDockEnabled,
                startAction = {
                    PreferenceIcon(FreeIcons.FloatHandle, floatDockEnabled)
                },
            )
        }
        item(key = "notificationSection", cardGroup = "systemOverviewEntries") {
            // 通知中心二级页：滚动通知、灵动通知、气泡通知、通知图标与息屏锁屏都在通知中心内。
            ArrowPreference(
                title = stringResource(R.string.status_scroll_title),
                summary = statusScrollEntrySummary(state),
                onClick = onNavigateToStatusScrollNotification,
                enabled = enabled,
                startAction = { PreferenceIcon(FreeIcons.Notifications, enabled) },
            )
        }
        item(key = "panelCardSection", cardGroup = "systemOverviewEntries") {
            // 更多面板（入口不属于手势功能，没有 ColorOS 版本限制，跟随模块总开关），位于卡片最下面。
            ArrowPreference(
                title = stringResource(R.string.more_panel_title),
                summary = morePanelSummary(state),
                onClick = { navigateTo(SystemEnhancePage.MorePanel) },
                enabled = enabled,
                startAction = {
                    PreferenceIcon(FreeIcons.Widgets, enabled)
                },
            )
        }
    }
}

/**
 * 「通知中心」入口摘要：滚动通知或流体云通知任一开启时显示过滤列表条数，两者都未开启时显示未开启。
 *
 * 过滤列表为两种显示方式共用，入口只报这一份名单的条数。
 */
@Composable
private fun statusScrollEntrySummary(state: FrameworkConnectionState): String =
    if (
        (state.settings.fluidCloudEnabled && ColorOsPlatform.isFluidCloudSupported) ||
            state.settings.statusScrollEnabled
    ) {
        stringResource(R.string.status_scroll_entry_summary_on, state.settings.statusScrollExcluded.size)
    } else {
        stringResource(R.string.status_scroll_entry_summary_off)
    }

/**
 * 更多面板二级页：面板过滤、数据来源同处一张卡片。
 *
 * 更多面板没有 ColorOS 版本限制，控件只随模块总开关与系统可编辑状态置灰。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceMorePanelPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onNavigateToPanelHidden: () -> Unit,
    onPanelDataSourceChange: (PanelDataSource) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.more_panel_title),
        onBack = goBack,
    ) {
        item(key = "morePanel") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 面板过滤：配置不出现在更多面板里的应用。
                ArrowPreference(
                    title = stringResource(R.string.panel_hidden_title),
                    summary = panelFilterSummary(state),
                    onClick = onNavigateToPanelHidden,
                    enabled = morePanelEnabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.VisibilityOff, morePanelEnabled)
                    },
                )
                // 数据来源：系统原生 / 模块数据，默认模块数据。
                ListChoicePreference(
                    title = stringResource(R.string.panel_data_source_title),
                    icon = { PreferenceIcon(FreeIcons.Layers, morePanelEnabled) },
                    selected = state.settings.panelDataSource,
                    values = PanelDataSource.entries,
                    valueText = { stringResource(panelDataSourceLabelRes(it)) },
                    onSelected = onPanelDataSourceChange,
                    enabled = morePanelEnabled,
                    description = stringResource(R.string.panel_data_source_summary),
                )
            }
        }
    }
}

/**
 * 手势横条二级页：只放「沉浸」与「轻击」两个选项。
 *
 * 手势横条属于系统手势功能，仅支持 ColorOS 17+（ColorOS 16 未验证）：
 * - 沉浸：沿用既有 externalHandleEnabled（仍统管手势横条与小窗横条），受 ColorOS 17+ 门禁约束；
 * - 轻击：单个单选项（跟随系统 / 自由浮窗 / 贴边浮标），贴边浮标动作属于手势横条功能，
 *   与自由浮窗一样在 ColorOS 17+ 才可用；非 17 整页置灰并提示版本不支持。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceGestureBarPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onExternalHandleEnabledChange: (Boolean) -> Unit,
    onBubbleSettingsChange: (BubbleSettingsTransform) -> Unit,
) {
    val settings = state.settings
    val tapValues =
        buildList {
            add(GestureBarTapAction.FollowSystem)
            if (gestureBarTapFreeformSupported) add(GestureBarTapAction.Freeform)
            if (gestureBarTapDockSupported) add(GestureBarTapAction.Dock)
        }
    val tapSelected =
        if (settings.gestureBarTapAction in tapValues) {
            settings.gestureBarTapAction
        } else {
            GestureBarTapAction.FollowSystem
        }
    val tapEnabled = gestureBarTapEnabled
    val tapDescription =
        when {
            !gestureBarTapFreeformSupported &&
                !gestureBarTapDockSupported ->
                stringResource(
                    if (systemUnsupported) {
                        R.string.system_unsupported_title
                    } else {
                        R.string.version_unsupported_row_summary
                    },
                )
            !gestureBarTapFreeformSupported ->
                stringResource(R.string.version_unsupported_row_summary)
            else -> stringResource(R.string.gesture_bar_tap_summary)
        }
    SettingsPage(
        title = stringResource(R.string.gesture_bar_title),
        onBack = goBack,
    ) {
        item(key = "gestureBar") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 手势横条只支持 ColorOS 17+：非 17 页内顶部提示，下面两个选项全部置灰。
                if (gestureBarUnsupported) {
                    SupportNoticeRow(
                        title = stringResource(R.string.version_unsupported_title),
                        summary = stringResource(R.string.version_unsupported_summary),
                    )
                }
                SwitchPreference(
                    checked = settings.externalHandleEnabled && !gestureBarUnsupported,
                    onCheckedChange = onExternalHandleEnabledChange,
                    title = stringResource(R.string.external_handle_title),
                    summary =
                        if (gestureBarUnsupported) {
                            stringResource(R.string.version_unsupported_row_summary)
                        } else {
                            stringResource(R.string.external_handle_summary)
                        },
                    enabled = gestureBarControlsEnabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.NavBarImmersive, gestureBarControlsEnabled)
                    },
                )
                ListChoicePreference(
                    title = stringResource(R.string.gesture_bar_tap_title),
                    icon = { PreferenceIcon(FreeIcons.TouchApp, tapEnabled) },
                    selected = tapSelected,
                    values = tapValues,
                    valueText = { stringResource(gestureBarTapLabelRes(it)) },
                    onSelected = { action ->
                        onBubbleSettingsChange { it.copy(gestureBarTapAction = action) }
                    },
                    enabled = tapEnabled,
                    description = tapDescription,
                )
            }
        }
    }
}

/** 返回手势动作的文案资源：按 [PredictiveBackMode] 取设置界面文案。 */
internal fun predictiveBackModeLabelRes(mode: PredictiveBackMode): Int =
    when (mode) {
        PredictiveBackMode.ZoomUpMoreDown -> R.string.predictive_back_mode_both
        PredictiveBackMode.ZoomDownMoreUp -> R.string.predictive_back_mode_more_up
        PredictiveBackMode.OnlyUpZoom -> R.string.predictive_back_mode_up_zoom
        PredictiveBackMode.OnlyUpMore -> R.string.predictive_back_mode_up_more
        PredictiveBackMode.OnlyDownZoom -> R.string.predictive_back_mode_down_zoom
        PredictiveBackMode.OnlyDownMore -> R.string.predictive_back_mode_down_more
        PredictiveBackMode.Disabled -> R.string.predictive_back_mode_off
    }

/** 内容拖拽入口摘要：已配置时显示生效的应用数，未配置时显示功能说明。 */
@Composable
internal fun dragUnlockSummary(state: FrameworkConnectionState): String {
    val count = state.settings.dragUnlockPackages.size
    return if (count == 0) {
        stringResource(R.string.drag_unlock_summary)
    } else {
        stringResource(R.string.drag_unlock_summary_active, count)
    }
}

/** 面板过滤入口摘要：显示已过滤的应用数，未过滤应用时显示未过滤文案。 */
@Composable
internal fun panelFilterSummary(state: FrameworkConnectionState): String {
    val count = state.settings.panelHiddenPackages.size
    return if (count == 0) {
        stringResource(R.string.panel_filter_summary_none)
    } else {
        stringResource(R.string.panel_filter_summary_count, count)
    }
}

/** 更多面板入口：摘要直接显示当前数据来源。 */
@Composable
internal fun morePanelSummary(state: FrameworkConnectionState): String =
    stringResource(
        R.string.more_panel_entry_summary,
        stringResource(panelDataSourceLabelRes(state.settings.panelDataSource)),
    )

/** 数据来源选项文案：入口摘要与二级页共用一份映射。 */
internal fun panelDataSourceLabelRes(source: PanelDataSource): Int =
    when (source) {
        PanelDataSource.SystemNative -> R.string.panel_data_source_system
        PanelDataSource.ModuleData -> R.string.panel_data_source_module
    }

/**
 * 手势横条入口摘要：简洁列出「沉浸」与「轻击」当前生效状态
 * （开/关；跟随系统/自由浮窗/贴边浮标）。
 *
 * 手势横条仅支持 ColorOS 17+：非 17 直接显示「版本不支持」；
 * 轻击按当前 ColorOS 版本门禁归一：不支持的已存动作显示为跟随系统。
 */
@Composable
internal fun SystemEnhanceGates.gestureBarEntrySummary(state: FrameworkConnectionState): String {
    if (gestureBarUnsupported) return stringResource(R.string.version_unsupported_title)
    val settings = state.settings
    val tapEffective =
        GestureBarRules.effectiveAction(
            moduleEnabled = settings.enabled,
            action = settings.gestureBarTapAction,
            freeformSupported = gestureBarTapFreeformSupported,
            dockSupported = gestureBarTapDockSupported,
        )
    return stringResource(
        R.string.gesture_bar_entry_summary,
        entryState(settings.externalHandleEffective),
        stringResource(gestureBarTapLabelRes(tapEffective)),
    )
}

/** 轻击动作 → 文案资源：跟随系统 / 自由浮窗 / 贴边浮标。 */
internal fun gestureBarTapLabelRes(action: GestureBarTapAction): Int =
    when (action) {
        GestureBarTapAction.FollowSystem -> R.string.gesture_bar_tap_follow_system
        GestureBarTapAction.Freeform -> R.string.gesture_bar_tap_freeform
        GestureBarTapAction.Dock -> R.string.gesture_bar_tap_dock
    }

/** 隐藏图标入口摘要：显示已隐藏的图标个数，一个图标都未隐藏时显示说明文案。 */
@Composable
internal fun hiddenIconsSummary(state: FrameworkConnectionState): String {
    val count = state.settings.hiddenStatusIcons.size
    return if (count == 0) {
        stringResource(R.string.hidden_icons_summary_off)
    } else {
        stringResource(R.string.hidden_icons_summary_on, count)
    }
}

/** 图标项 → 文案。枚举顺序与 ColorOS 自带「状态栏图标」页一致。 */
internal fun StatusIconOption.titleRes(): Int =
    when (this) {
        StatusIconOption.StatusBar -> R.string.hidden_icon_statusbar
        StatusIconOption.Signal -> R.string.hidden_icon_signal
        StatusIconOption.NetworkActivity -> R.string.hidden_icon_activity
        StatusIconOption.NetworkType -> R.string.hidden_icon_type
        StatusIconOption.NetSpeed -> R.string.hidden_icon_netspeed
        StatusIconOption.Battery -> R.string.hidden_icon_battery
        StatusIconOption.Clock -> R.string.hidden_icon_clock
        StatusIconOption.Bluetooth -> R.string.hidden_icon_bluetooth
        StatusIconOption.Hd -> R.string.hidden_icon_hd
        StatusIconOption.Volume -> R.string.hidden_icon_volume
        StatusIconOption.Nfc -> R.string.hidden_icon_nfc
        StatusIconOption.Headset -> R.string.hidden_icon_headset
        StatusIconOption.Alarm -> R.string.hidden_icon_alarm
        StatusIconOption.Saver -> R.string.hidden_icon_saver
        StatusIconOption.Performance -> R.string.hidden_icon_performance
        StatusIconOption.Zen -> R.string.hidden_icon_zen
        StatusIconOption.Vpn -> R.string.hidden_icon_vpn
        StatusIconOption.Location -> R.string.hidden_icon_location
    }

/**
 * 系统手势入口摘要：返回手势与桌面手势的开、关状态依次列出，桌面返回生效时在返回手势后标出；
 * 二级页的说明不在此重复。
 *
 * 返回手势、桌面返回与桌面手势都只支持 ColorOS 17+：版本不支持时入口直接显示「版本不支持」。
 *
 * @param predictiveBackUnsupported 系统手势功能（返回手势/桌面返回/桌面手势）在当前系统版本上不可用。
 */
@Composable
internal fun gestureEnhanceSummary(
    state: FrameworkConnectionState,
    predictiveBackUnsupported: Boolean,
): String {
    if (predictiveBackUnsupported) return stringResource(R.string.version_unsupported_title)
    val backState = entryState(state.settings.predictiveBackSwipeActive)
    val back =
        if (state.settings.predictiveBackDesktopEffective) {
            stringResource(R.string.gesture_enhance_summary_desktop_back, backState)
        } else {
            stringResource(R.string.gesture_enhance_summary, backState)
        }
    return stringResource(
        R.string.gesture_enhance_entry_summary,
        back,
        entryState(state.settings.desktopSwipePanelEffective),
    )
}

/** 入口摘要里的开关状态文案：「开」或「关」。 */
@Composable
private fun entryState(active: Boolean): String =
    stringResource(if (active) R.string.entry_on else R.string.entry_off)

/**
 * 贴边浮标二级页：页内顶部按需显示版本提示，其后按「后台运行」（后台管理、隐藏卡片、后台挂机）与
 * 「贴边显示」（贴边白条、透明程度、贴边数量）分组显示。
 *
 * 行序固定，不得调整；贴边整组只跟模块总开关走，不受小窗「启用交互」总闸管理。
 * 后台管理与贴边白条仅支持 ColorOS 17+；后台挂机、贴边数量仍按贴边非手势功能要求 ColorOS 16+。
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceFloatHandlePage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
    onFloatPanelEnabledChange: (Boolean) -> Unit,
    onHideZoomInRecentsChange: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.float_group_title),
        onBack = goBack,
    ) {
        // 版本提示保留在页顶：贴边在 ColorOS 15 与非 ColorOS 上全部不可用（仅 ColorOS 16+ 支持）。
        if (dockingUnsupported) {
            item(key = "versionNotice") {
                SettingsSection {
                    SupportNoticeRow(
                        title = stringResource(R.string.version_unsupported_title),
                        summary = stringResource(
                            R.string.version_unsupported_coloros16_summary,
                        ),
                    )
                }
            }
        }
        // 分组一：后台运行（后台管理、隐藏卡片、后台挂机）。
        item(key = "dockBehaviorSection") {
            SettingsSection(title = stringResource(R.string.float_handle_section_behavior)) {
                DockBehaviorRows(
                    state = state,
                    onFloatKeepAliveChange = onFloatKeepAliveChange,
                    onFloatPanelEnabledChange = onFloatPanelEnabledChange,
                    onHideZoomInRecentsChange = onHideZoomInRecentsChange,
                )
            }
        }
        // 分组二：贴边显示（贴边白条、透明程度、贴边数量）。
        item(key = "dockDisplaySection") {
            SettingsSection(title = stringResource(R.string.float_handle_section_display)) {
                FloatHandleDisplayRows(
                    state = state,
                    onFloatHandleWhiteBarChange = onFloatHandleWhiteBarChange,
                    onFloatHandleWhiteBarAlphaChange = onFloatHandleWhiteBarAlphaChange,
                    onFloatHandleMaxCountChange = onFloatHandleMaxCountChange,
                )
            }
        }
    }
}

/**
 * 贴边行为：后台管理开关、隐藏卡片、后台挂机。
 *
 * 后台管理属于 17+ 功能（ColorOS 16 未验证），后台挂机仍按贴边非手势功能只要求
 * ColorOS 16+；与贴边白条一样，后台管理在贴边组基础上再要求 17。
 * 隐藏卡片只受模块总开关约束（界面与生效判定都不受小窗「启用交互」限制），没有 ColorOS 版本门禁。
 * 卡片内容分两个函数声明，否则页面函数超过单函数 120 行的上限。
 */
@Composable
private fun SystemEnhanceGates.DockBehaviorRows(
    state: FrameworkConnectionState,
    onFloatKeepAliveChange: (Boolean) -> Unit,
    onFloatPanelEnabledChange: (Boolean) -> Unit,
    onHideZoomInRecentsChange: (Boolean) -> Unit,
) {
        // 后台管理：点按贴边浮标弹出收纳卡片面板；仅支持 ColorOS 17+，低版本置灰并提示。
        SwitchPreference(
            checked = state.settings.floatPanelEnabled && !floatPanelUnsupported,
            onCheckedChange = onFloatPanelEnabledChange,
            title = stringResource(R.string.float_panel_enabled_title),
            summary =
                if (floatPanelUnsupported) {
                    stringResource(R.string.version_unsupported_row_summary)
                } else {
                    stringResource(R.string.float_panel_enabled_summary)
                },
            enabled = floatPanelControlsEnabled,
            startAction = {
                PreferenceIcon(FreeIcons.Layers, floatPanelControlsEnabled)
            },
        )
        // 隐藏卡片：位于「后台管理」下方；界面与生效判定都只跟模块总开关走，
        // 不再受小窗「启用交互」限制（hideZoomInRecentsEffective = enabled && hideZoomInRecents）。
        SwitchPreference(
            checked = state.settings.hideZoomInRecents,
            onCheckedChange = onHideZoomInRecentsChange,
            title = stringResource(R.string.hide_zoom_in_recents_title),
            summary = stringResource(R.string.hide_zoom_in_recents_summary),
            enabled = enabled,
            startAction = {
                PreferenceIcon(FreeIcons.VisibilityOff, enabled)
            },
        )
        // 后台挂机：应用收起为贴边浮标后保持继续运行；贴边不支持时置灰。
        SwitchPreference(
            checked = state.settings.floatKeepAlive,
            onCheckedChange = onFloatKeepAliveChange,
            title = stringResource(R.string.float_keep_alive_title),
            summary =
                if (dockingUnsupported) {
                    stringResource(
                        R.string.version_unsupported_coloros16_row_summary,
                    )
                } else {
                    stringResource(R.string.float_keep_alive_summary)
                },
            enabled = floatDockEnabled,
            startAction = {
                PreferenceIcon(FreeIcons.ElectricalServices, floatDockEnabled)
            },
        )
}

/** 贴边浮标的显示参数三行：贴边白条、透明程度、贴边数量。 */
@Composable
private fun SystemEnhanceGates.FloatHandleDisplayRows(
    state: FrameworkConnectionState,
    onFloatHandleWhiteBarChange: (Boolean) -> Unit,
    onFloatHandleWhiteBarAlphaChange: (Int) -> Unit,
    onFloatHandleMaxCountChange: (Int) -> Unit,
) {
        // 贴边白条：仅改变贴边浮标收起态的外观，点开仍走系统逻辑。
        // 仅 ColorOS 17+ 可用，其它情况提示版本不支持并置灰。
        SwitchPreference(
            checked = state.settings.floatHandleWhiteBar,
            onCheckedChange = onFloatHandleWhiteBarChange,
            title = stringResource(R.string.float_handle_white_bar_title),
            summary =
                if (floatHandleWhiteBarUnsupported) {
                    stringResource(R.string.version_unsupported_row_summary)
                } else {
                    stringResource(R.string.float_handle_white_bar_summary)
                },
            enabled = whiteBarEnabled,
            startAction = {
                PreferenceIcon(FreeIcons.CropPortrait, whiteBarEnabled)
            },
        )
        // 透明程度：与贴边白条绑定，白条关掉时没有可绘制的对象；版本不支持时一并置灰。
        RemoteDpSliderPreference(
            icon = FreeIcons.CropPortrait,
            confirmedValue = state.settings.floatHandleWhiteBarAlpha,
            isUpdating = state.isUpdating,
            enabled = whiteBarEnabled && state.settings.floatHandleWhiteBar,
            title =
                stringResource(R.string.float_handle_white_bar_alpha_title),
            summary =
                if (floatHandleWhiteBarUnsupported) {
                    stringResource(R.string.version_unsupported_row_summary)
                } else {
                    stringResource(R.string.float_handle_white_bar_alpha_summary)
                },
            minDp = ModulePreferences.MIN_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            maxDp = ModulePreferences.MAX_FLOAT_HANDLE_WHITE_BAR_ALPHA,
            coerceDp = ModulePreferences::coerceFloatHandleWhiteBarAlpha,
            onPreviewChange = {},
            onCommit = onFloatHandleWhiteBarAlphaChange,
            valueUnitRes = R.string.percent_value,
        )
        // 贴边数量：同时保留的贴边浮标个数；贴边不支持时一并置灰。
        RemoteDpSliderPreference(
            icon = FreeIcons.SwipeRight,
            confirmedValue = state.settings.floatHandleMaxCount,
            isUpdating = state.isUpdating,
            enabled = floatDockEnabled,
            title = stringResource(R.string.float_handle_max_title),
            summary =
                if (dockingUnsupported) {
                    stringResource(
                        R.string.version_unsupported_coloros16_row_summary,
                    )
                } else {
                    stringResource(R.string.float_handle_max_summary)
                },
            minDp = ModulePreferences.MIN_FLOAT_HANDLE_MAX_COUNT,
            maxDp = ModulePreferences.MAX_FLOAT_HANDLE_MAX_COUNT,
            coerceDp = ModulePreferences::coerceFloatHandleMaxCount,
            onPreviewChange = {},
            onCommit = onFloatHandleMaxCountChange,
            showDpUnit = false,
        )
}

/**
 * 隐藏图标二级页：每个图标项一行开关，名单经 [onHiddenStatusIconsChange] 以 transform 写回。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceHiddenIconsPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.hidden_icons_title),
        onBack = goBack,
    ) {
        item(key = "hiddenIcons") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 「信号」已隐藏时，WiFi / 制式 / 网络指示由它统一接管：
                // 对应行置灰并显示为已隐藏，已保存的单独勾选不改动（「信号」未隐藏时照常可用）。
                val signalOn =
                    state.settings.hiddenStatusIcons.contains(
                        StatusIconOption.Signal.key,
                    )
                StatusIconOption.entries.forEach { option ->
                    val implied = SystemEnhanceHiddenIcons.impliedBySignal(signalOn, option)
                    SwitchPreference(
                        checked =
                            state.settings.hiddenStatusIcons.contains(option.key) ||
                                implied,
                        onCheckedChange = { hide ->
                            // 勾选结果按 transform 收到的最新名单计算：若使用组合期捕获的旧名单，
                            // 快速连续拨动会丢失其中的更新。
                            onHiddenStatusIconsChange { snapshot ->
                                snapshot.copy(
                                    hiddenStatusIcons =
                                        SystemEnhanceHiddenIcons.toggled(
                                            snapshot.hiddenStatusIcons,
                                            option.key,
                                            hide,
                                        ),
                                )
                            }
                        },
                        title = stringResource(option.titleRes()),
                        summary =
                            when {
                                option == StatusIconOption.Signal ->
                                    stringResource(R.string.hidden_icon_signal_summary)
                                implied ->
                                    stringResource(R.string.hidden_icon_follows_signal)
                                else -> null
                            },
                        enabled = enabled && !implied,
                        startAction = {
                            HiddenStatusIconRowIcon(option, enabled && !implied)
                        },
                    )
                }
            }
        }
    }
}

/**
 * 息屏锁屏二级页：息屏通知、锁定标识、隐藏状态同处一张卡片，都只作用于息屏与锁屏。
 *
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceLockScreenPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    onHideLockIconChange: (Boolean) -> Unit,
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.lock_screen_title),
        onBack = goBack,
    ) {
        item(key = "lockScreen") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 息屏通知：息屏显示（AOD）时钟下方一排通知图标的显示方式，
                // 与通知图标分别保存、互不影响。
                ListChoicePreference(
                    title = stringResource(R.string.aod_icon_mono_title),
                    icon = { PreferenceIcon(FreeIcons.Contrast, monoIconEnabled) },
                    selected = state.settings.aodIconStyle,
                    values = StatusTickerIconMode.entries,
                    valueText = {
                        stringResource(
                            when (it) {
                                StatusTickerIconMode.FollowSystem ->
                                    R.string.notification_icon_style_system
                                StatusTickerIconMode.Monochrome ->
                                    R.string.notification_icon_style_mono
                            },
                        )
                    },
                    onSelected = onAodIconStyleChange,
                    enabled = monoIconEnabled,
                    description =
                        if (monoIconSupported) {
                            stringResource(R.string.aod_icon_mono_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                )
                // 锁定标识：锁屏页面顶部的锁图标，上锁与解锁两种状态都不显示。
                // 仅 ColorOS 17+ 可用，其它版本提示版本不支持并置灰。
                SwitchPreference(
                    checked = state.settings.hideLockIcon,
                    onCheckedChange = onHideLockIconChange,
                    title = stringResource(R.string.hide_lock_icon_title),
                    summary =
                        if (systemUiEnhance17Supported) {
                            stringResource(R.string.hide_lock_icon_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                    enabled = lockScreenHideEnabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.Lock, lockScreenHideEnabled)
                    },
                )
                // 隐藏状态：锁屏页面下隐藏整条状态栏。
                // 仅 ColorOS 17+ 可用，其它版本提示版本不支持并置灰。
                SwitchPreference(
                    checked = state.settings.hideKeyguardStatusBar,
                    onCheckedChange = onHideKeyguardStatusBarChange,
                    title = stringResource(R.string.hide_keyguard_statusbar_title),
                    summary =
                        if (systemUiEnhance17Supported) {
                            stringResource(R.string.hide_keyguard_statusbar_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                    enabled = lockScreenHideEnabled,
                    startAction = {
                        PreferenceIcon(
                            FreeIcons.VisibilityOff,
                            lockScreenHideEnabled,
                        )
                    },
                )
            }
        }
    }
}

/**
 * 系统手势二级页：按「返回手势」「系统桌面」「小窗手势」「全面屏手势横条」四组显示。
 *
 * 返回手势、方向提示、滑动距离位于「返回手势」组；桌面返回、桌面手势位于「系统桌面」组；
 * 快速上滑、左右拖动、关闭小窗位于「小窗手势」组；手势横条入口位于页面最底部「全面屏手势横条」组。
 * 手势横条/返回手势/桌面返回/桌面手势受 ColorOS 17+ 门禁约束；快速上滑与关闭小窗没有版本门禁，
 * 也不受自由浮窗「启用交互」总闸管理，只跟模块总开关与可编辑状态走；左右拖动保持原「启用交互」语义。
 * 可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhancePredictiveBackPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    navigateTo: (SystemEnhancePage) -> Unit,
    onPredictiveBackModeChange: (PredictiveBackMode) -> Unit,
    onPredictiveBackSwipeDistanceDpChange: (Int) -> Unit,
    onPredictiveBackTiltChange: (Boolean) -> Unit,
    onPredictiveBackDesktopChange: (Boolean) -> Unit,
    onDesktopSwipePanelChange: (Boolean) -> Unit,
    onEdgeDragFullScreenChange: (Boolean) -> Unit,
    onHandleSwipeUpToMiniEnabledChange: (Boolean) -> Unit,
    onOutsideTapCloseModeChange: (OutsideTapCloseMode) -> Unit,
) {
    // 小窗手势（快速上滑 / 关闭小窗）：原「自由浮窗 → 小窗手势」已移入本页最下方。
    // 这一组没有 ColorOS 17+ 版本门禁，也不受自由浮窗「启用交互」总闸管理，
    // 只跟模块总开关与设置可编辑状态（[enabled]）走。
    val zoomGestureEnabled = enabled
    // 左右拖动保持原有「启用交互」语义：仍受该总闸管制（无版本门禁）。
    val edgeDragEnabled = enabled && state.settings.zoomInteractionEnabled
    val quickSwipeBlockedByDock = state.settings.handleSwipeUpToMiniBlockedByDock
    val quickSwipeEnabled = zoomGestureEnabled && !quickSwipeBlockedByDock
    val outsideTapModes = OutsideTapCloseMode.entries
    // 文案与枚举顺序一一对应：新增档位时在这里补文案即可，不再维护第二份硬编码顺序。
    val outsideTapItems =
        outsideTapModes.map { mode ->
            stringResource(
                when (mode) {
                    OutsideTapCloseMode.Disabled -> R.string.outside_tap_mode_disabled
                    OutsideTapCloseMode.SingleTap -> R.string.outside_tap_mode_single
                    OutsideTapCloseMode.DoubleTap -> R.string.outside_tap_mode_double
                    OutsideTapCloseMode.BottomTap -> R.string.outside_tap_mode_bottom
                    OutsideTapCloseMode.Dock -> R.string.outside_tap_mode_dock
                },
            )
        }
    // 每个选项的极短说明同样按枚举顺序对应；当前选项的说明显示在「关闭小窗」行标题下作为副标题。
    val outsideTapSummaries =
        outsideTapModes.map { mode ->
            stringResource(
                when (mode) {
                    OutsideTapCloseMode.Disabled -> R.string.outside_tap_mode_disabled_summary
                    OutsideTapCloseMode.SingleTap -> R.string.outside_tap_mode_single_summary
                    OutsideTapCloseMode.DoubleTap -> R.string.outside_tap_mode_double_summary
                    OutsideTapCloseMode.BottomTap -> R.string.outside_tap_mode_bottom_summary
                    OutsideTapCloseMode.Dock -> R.string.outside_tap_mode_dock_summary
                },
            )
        }
    val outsideTapSelectedIndex =
        outsideTapModes
            .indexOf(state.settings.outsideTapCloseMode)
            .coerceIn(0, outsideTapItems.lastIndex)
    SettingsPage(
        title = stringResource(R.string.predictive_back_title),
        onBack = goBack,
    ) {
        // 版本提示按原逻辑保留在页顶：手势横条/返回手势/桌面返回/桌面手势仅支持 ColorOS 17+；
        // 小窗手势没有版本门禁，仍可操作。
        if (predictiveBackUnsupported) {
            item(key = "versionNotice") {
                SettingsSection {
                    SupportNoticeRow(
                        title = stringResource(R.string.version_unsupported_title),
                        summary = stringResource(R.string.predictive_back_version_unsupported_summary),
                    )
                }
            }
        }
        // 分组一：返回手势（返回手势、方向提示、滑动距离）。
        item(key = "backGestureSection") {
            SettingsSection(title = stringResource(R.string.system_gesture_section_back_desktop)) {
                // 返回手势：模式 / 方向提示 / 滑动距离直接放在本页，不单开二级页。
                ListChoicePreference(
                    title = stringResource(R.string.predictive_back_mode_title),
                    icon = {
                        PreferenceIcon(FreeIcons.PredictiveBack, predictiveBackEnabled)
                    },
                    selected = state.settings.predictiveBackMode,
                    values = PredictiveBackMode.entries,
                    valueText = { stringResource(predictiveBackModeLabelRes(it)) },
                    onSelected = onPredictiveBackModeChange,
                    enabled = predictiveBackEnabled,
                    description = stringResource(R.string.predictive_back_mode_summary),
                )
                // 方向提示：返回手势的可选绘制；「返回手势」选「跟随系统」时一并置灰。
                SwitchPreference(
                    checked = state.settings.predictiveBackTilt,
                    onCheckedChange = onPredictiveBackTiltChange,
                    title = stringResource(R.string.predictive_back_tilt_title),
                    summary = stringResource(R.string.predictive_back_tilt_summary),
                    enabled = swipeSub,
                    startAction = {
                        PreferenceIcon(FreeIcons.SwapVert, swipeSub)
                    },
                )
                // 滑动距离只在返回手势接管时才有意义，「跟随系统」时置灰。
                RemoteDpSliderPreference(
                    icon = FreeIcons.SwipeDown,
                    confirmedValue = state.settings.predictiveBackSwipeDistanceDp,
                    isUpdating = state.isUpdating,
                    enabled = swipeSub,
                    title = stringResource(R.string.predictive_back_swipe_distance_title),
                    summary = stringResource(R.string.predictive_back_swipe_distance_summary),
                    minDp = ModulePreferences.MIN_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                    maxDp = ModulePreferences.MAX_PREDICTIVE_BACK_SWIPE_DISTANCE_DP,
                    coerceDp = ModulePreferences::coercePredictiveBackSwipeDistanceDp,
                    // 距离没有屏幕叠加预览，回调只为满足滑条接口。
                    onPreviewChange = {},
                    onCommit = onPredictiveBackSwipeDistanceDpChange,
                )
            }
        }
        // 分组二：系统桌面（桌面返回、桌面手势）。
        item(key = "desktopSection") {
            SettingsSection(title = stringResource(R.string.system_gesture_section_desktop)) {
                // 桌面返回：桌面没有返回目标，系统不会开始返回手势；开启后由模块补上识别。
                // 「返回手势」跟随系统时同样置灰。
                SwitchPreference(
                    checked = state.settings.predictiveBackDesktop,
                    onCheckedChange = onPredictiveBackDesktopChange,
                    title = stringResource(R.string.predictive_back_desktop_title),
                    summary = stringResource(R.string.predictive_back_desktop_summary),
                    enabled = swipeSub,
                    startAction = {
                        PreferenceIcon(FreeIcons.Gesture, swipeSub)
                    },
                )
                // 桌面手势：桌面下快速上滑再折返下滑打开更多面板。
                // 属于系统手势功能，仅支持 ColorOS 17+；与返回手势模式无关（不用 swipeSub），
                // 但受页面统一的 ColorOS 17+ 版本门禁约束。
                val desktopSwipeEnabled = enabled && colorOs17Supported
                SwitchPreference(
                    checked = state.settings.desktopSwipePanel && colorOs17Supported,
                    onCheckedChange = onDesktopSwipePanelChange,
                    title = stringResource(R.string.desktop_swipe_title),
                    summary =
                        if (predictiveBackUnsupported) {
                            stringResource(R.string.version_unsupported_row_summary)
                        } else {
                            stringResource(R.string.desktop_swipe_summary)
                        },
                    enabled = desktopSwipeEnabled,
                    startAction = { PreferenceIcon(FreeIcons.SwipeDown, desktopSwipeEnabled) },
                )
            }
        }
        // 分组三：小窗手势：快速上滑、左右拖动与关闭小窗；
        // 快速上滑/关闭小窗没有版本门禁，也不受小窗「启用交互」总闸管理（只跟 [zoomGestureEnabled] 走）；
        // 左右拖动保持原「启用交互」语义（见 [edgeDragEnabled]）。
        item(key = "zoomGestureSection") {
            SettingsSection(title = stringResource(R.string.system_gesture_section_zoom)) {
                SwitchPreference(
                    checked = state.settings.handleSwipeUpToMiniEnabled,
                    onCheckedChange = onHandleSwipeUpToMiniEnabledChange,
                    title = stringResource(R.string.handle_swipe_up_to_mini_title),
                    summary =
                        stringResource(
                            if (quickSwipeBlockedByDock) {
                                R.string.handle_swipe_up_to_mini_disabled_by_dock
                            } else {
                                R.string.handle_swipe_up_to_mini_summary
                            },
                        ),
                    enabled = quickSwipeEnabled,
                    startAction = { PreferenceIcon(FreeIcons.SwipeUp, quickSwipeEnabled) },
                )
                // 左右拖动：随小窗手势移入本页底部；仍跟「启用交互」总闸走。
                SwitchPreference(
                    checked = state.settings.edgeDragFullScreen,
                    onCheckedChange = onEdgeDragFullScreenChange,
                    title = stringResource(R.string.edge_drag_title),
                    summary = stringResource(R.string.edge_drag_summary),
                    enabled = edgeDragEnabled,
                    startAction = { PreferenceIcon(FreeIcons.SwipeRight, edgeDragEnabled) },
                )
                ListChoicePreference(
                    title = stringResource(R.string.outside_tap_close_title),
                    icon = { PreferenceIcon(FreeIcons.TouchApp, zoomGestureEnabled) },
                    selected = outsideTapSelectedIndex,
                    values = outsideTapItems.indices.toList(),
                    valueText = { outsideTapItems[it] },
                    description = outsideTapSummaries.getOrNull(outsideTapSelectedIndex),
                    onSelected = { index ->
                        outsideTapModes.getOrNull(index)?.let(onOutsideTapCloseModeChange)
                    },
                    enabled = zoomGestureEnabled,
                )
            }
        }
        // 分组四：全面屏手势横条（页面最底部）：原「系统相关」总览页入口；
        // 二级页内只有「沉浸」与「轻击」两个选项，仍按 ColorOS 17+ 门禁与置灰提示。
        item(key = "gestureBarSection") {
            SettingsSection(title = stringResource(R.string.system_gesture_section_gesture_bar)) {
                ArrowPreference(
                    title = stringResource(R.string.gesture_bar_title),
                    summary = gestureBarEntrySummary(state),
                    onClick = { navigateTo(SystemEnhancePage.GestureBar) },
                    enabled = enabled,
                    startAction = { PreferenceIcon(FreeIcons.NavBarImmersive, enabled) },
                )
            }
        }
    }
}

/**
 * 通知图标二级页：网速刷新、图标样式、隐藏图标入口同处一张卡片。
 *
 * 隐藏图标的名单在其二级页维护，本页只保留入口；可用性门禁取自扩展接收者 [SystemEnhanceGates]。
 */
@Composable
internal fun SystemEnhanceGates.SystemEnhanceStatusIconsPage(
    state: FrameworkConnectionState,
    goBack: () -> Unit,
    onNavigateToHiddenIcons: () -> Unit,
    onNetSpeedRefreshChange: (Boolean) -> Unit,
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.status_icons_title),
        onBack = goBack,
    ) {
        item(key = "statusIcons") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                // 网速刷新：每秒自行采样（只统计物理网卡），只改数值与刷新频率，
                // 不负责创建图标——原厂网速显示仍要用户自行在系统设置里打开。
                // 仅在 ColorOS 17+ 可用：其它版本提示版本不支持并置灰。
                SwitchPreference(
                    checked = state.settings.netSpeedRefresh,
                    onCheckedChange = onNetSpeedRefreshChange,
                    title = stringResource(R.string.net_speed_refresh_title),
                    summary =
                        if (systemUiEnhance17Supported) {
                            stringResource(R.string.net_speed_refresh_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                    enabled = netSpeedRefreshEnabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.Speed, netSpeedRefreshEnabled)
                    },
                )
                // 图标样式：颜色直接复用系统当前通知图标的 tint，不自行判定壁纸。
                // 可选值为跟随系统 / 单色图标。
                // 与滚动通知的通知图标共用同一组取值，但设置相互独立
                // （各自保存到不同的偏好键）。
                ListChoicePreference(
                    title = stringResource(R.string.mono_notification_icons_title),
                    icon = { PreferenceIcon(FreeIcons.Image, monoIconEnabled) },
                    selected = state.settings.notificationIconStyle,
                    values = StatusTickerIconMode.entries,
                    valueText = {
                        stringResource(
                            when (it) {
                                StatusTickerIconMode.FollowSystem ->
                                    R.string.notification_icon_style_system
                                StatusTickerIconMode.Monochrome ->
                                    R.string.notification_icon_style_mono
                            },
                        )
                    },
                    onSelected = onNotificationIconStyleChange,
                    enabled = monoIconEnabled,
                    description =
                        if (monoIconSupported) {
                            stringResource(R.string.mono_notification_icons_summary)
                        } else {
                            stringResource(R.string.version_unsupported_row_summary)
                        },
                )
                // 隐藏图标：状态栏收起时隐藏选中的图标，面板展开后恢复显示；名单在二级页维护。
                ArrowPreference(
                    title = stringResource(R.string.hidden_icons_title),
                    summary = hiddenIconsSummary(state),
                    onClick = onNavigateToHiddenIcons,
                    enabled = enabled,
                    startAction = {
                        PreferenceIcon(FreeIcons.VisibilityOff, enabled)
                    },
                )
            }
        }
    }
}

/**
 * 通知中心 → 通知图标：独立路由页面，返回回到通知中心。
 *
 * 页面内容与门禁沿用 [SystemEnhanceStatusIconsPage]；隐藏图标作为下一级路由进入。
 */
@Composable
internal fun SystemEnhanceStatusIconsScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onNavigateToHiddenIcons: () -> Unit,
    onNetSpeedRefreshChange: (Boolean) -> Unit,
    onNotificationIconStyleChange: (StatusTickerIconMode) -> Unit,
) {
    rememberSystemEnhanceGates(state).SystemEnhanceStatusIconsPage(
        state = state,
        goBack = onBack,
        onNavigateToHiddenIcons = onNavigateToHiddenIcons,
        onNetSpeedRefreshChange = onNetSpeedRefreshChange,
        onNotificationIconStyleChange = onNotificationIconStyleChange,
    )
}

/** 通知中心 → 息屏锁屏：独立路由页面，返回回到通知中心。 */
@Composable
internal fun SystemEnhanceLockScreenScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onAodIconStyleChange: (StatusTickerIconMode) -> Unit,
    onHideLockIconChange: (Boolean) -> Unit,
    onHideKeyguardStatusBarChange: (Boolean) -> Unit,
) {
    rememberSystemEnhanceGates(state).SystemEnhanceLockScreenPage(
        state = state,
        goBack = onBack,
        onAodIconStyleChange = onAodIconStyleChange,
        onHideLockIconChange = onHideLockIconChange,
        onHideKeyguardStatusBarChange = onHideKeyguardStatusBarChange,
    )
}

/** 通知中心 → 通知图标 → 隐藏图标：独立路由页面，返回回到通知图标。 */
@Composable
internal fun SystemEnhanceHiddenIconsScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onHiddenStatusIconsChange: (BubbleSettingsTransform) -> Unit,
) {
    rememberSystemEnhanceGates(state).SystemEnhanceHiddenIconsPage(
        state = state,
        goBack = onBack,
        onHiddenStatusIconsChange = onHiddenStatusIconsChange,
    )
}

/**
 * 底角手势「触发范围」滑条拖动期间的叠加预览：按当前取值在左右底角各画一段虚线圆弧，
 * 未启用的一侧降低不透明度。
 */
@Composable
internal fun CornerRangePreview(
    rangeDp: Int,
    leftEnabled: Boolean,
    rightEnabled: Boolean,
) {
    val activeColor = FreeUI.colors.primary
    val inactiveColor = FreeUI.colors.labelSecondary
    Canvas(modifier = Modifier.fillMaxSize()) {
        val radius = rangeDp.dp.toPx()
        val arcSize = Size(radius * 2f, radius * 2f)
        val strokeWidth = 2.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))

        fun drawCorner(startAngle: Float, topLeft: Offset, enabled: Boolean) {
            val color = if (enabled) activeColor else inactiveColor
            drawArc(
                color = color.copy(alpha = if (enabled) 0.22f else 0.08f),
                startAngle = startAngle,
                sweepAngle = 90f,
                useCenter = true,
                topLeft = topLeft,
                size = arcSize,
            )
            drawArc(
                color = color.copy(alpha = if (enabled) 0.82f else 0.30f),
                startAngle = startAngle,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, pathEffect = dash),
            )
        }

        drawCorner(
            startAngle = 270f,
            topLeft = Offset(-radius, size.height - radius),
            enabled = leftEnabled,
        )
        drawCorner(
            startAngle = 180f,
            topLeft = Offset(size.width - radius, size.height - radius),
            enabled = rightEnabled,
        )
    }
}

/**
 * 主页卡片：主页整页只有这一张卡片，模块状态、排除列表与版本信息合在同一张卡片里。
 *
 * 不拆成两张卡片：两张卡片之间的间距在浅色主题下显得突兀。
 * 连接状态在「框架服务」行内显示。
 */
@Composable
internal fun ControlHomeCard(
    state: FrameworkConnectionState,
    systemSupported: Boolean,
    systemUnsupported: Boolean,
    featuresEnabled: Boolean,
    waitingForConnection: Boolean,
    onModuleEnabledChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
    onNavigateToBlacklist: () -> Unit,
    onNavigateToAbout: () -> Unit,
) {
    val info = remember { versionInfo() }
    val uriHandler = LocalUriHandler.current
    Column(modifier = Modifier.fillMaxWidth()) {
        // 非 ColorOS 系统在主页直接提示「系统不支持」；ColorOS 不提示。
        if (systemUnsupported) {
            SupportNoticeRow(
                title = stringResource(R.string.system_unsupported_title),
                summary = stringResource(R.string.system_unsupported_summary),
            )
        }
        RuntimeSettings(
            state = state,
            waitingForConnection = waitingForConnection,
            onModuleEnabledChange = onModuleEnabledChange,
            onRequestScopes = onRequestScopes,
        )
        // 「排除列表」决定模块对哪些应用整体停用，与模块状态同属一层，因此紧跟「框架服务」。
        ArrowPreference(
            title = stringResource(R.string.blacklist_title),
            summary = stringResource(R.string.blacklist_summary),
            onClick = onNavigateToBlacklist,
            enabled = featuresEnabled,
            startAction = { PreferenceIcon(FreeIcons.Block, featuresEnabled) },
        )
        BasicComponent(
            title = stringResource(R.string.about_feedback_title),
            summary = stringResource(R.string.about_feedback_summary),
            // 只保留 QQ 原图的企鹅轮廓，按当前主题的系统蓝着色。
            startAction = { PreferenceVectorIcon(R.drawable.ic_feedback_qq_silhouette) },
            enabled = systemSupported,
            onClick = {
                try {
                    uriHandler.openUri(FEEDBACK_GROUP_URL)
                } catch (_: IllegalArgumentException) {
                } catch (_: ActivityNotFoundException) {
                }
            },
        )
        BasicComponent(
            title = stringResource(R.string.software_version_title),
            summary = BuildConfig.VERSION_NAME,
            // 用户指定：换参考图中间的双层圆环 i 图标，原图炭黑（浅 #282C35 / 深 #E6E9EF），不用系统蓝。
            startAction = { PreferenceIcon(FreeIcons.SoftwareVersion, tintOverride = FreeUI.colors.iconInk) },
        )
        BasicComponent(
            title = stringResource(R.string.device_name_title),
            summary = info.model,
            // 官方「关于本机」图标（提取自 ColorOS 系统设置 Settings.apk），与下方「系统版本」图标区分。
            startAction = { PreferenceOfficialIcon(R.drawable.ic_device_name_about_phone) },
        )
        BasicComponent(
            title = stringResource(R.string.system_version_title),
            summary = info.colorOs,
            // 用户指定：换参考图右侧的圆角方框图标，与「软件版本」统一原图炭黑；
            // 只覆盖这一行，不改 FreeIcons.SystemUpdate 的全局映射（「有新版本」行仍是橙色）。
            startAction = { PreferenceIcon(FreeIcons.SystemVersion, tintOverride = FreeUI.colors.iconInk) },
        )
        BasicComponent(
            title = stringResource(R.string.kernel_version_title),
            summary = info.kernel,
            startAction = { PreferenceIcon(FreeIcons.Memory) },
        )
        ArrowPreference(
            title = stringResource(R.string.about_app_title),
            summary = stringResource(R.string.about_entry_summary),
            onClick = onNavigateToAbout,
            startAction = { PreferenceIcon(FreeIcons.Info) },
        )
    }
}

/**
 * 带确认时机的整数滑条行：拖动只经 [onPreviewChange] 预览，抬手才触发 [onCommit]。
 *
 * 参数是「整数 + 区间 + 钳位函数」，单位由调用方决定：尺寸项用默认的 dp 文案，
 * 时长项传 [valueUnitRes]（如 `%1$d ms`），数量类传 `showDpUnit = false`。
 */
@Composable
internal fun RemoteDpSliderPreference(
    icon: FreeIconSpec,
    confirmedValue: Int,
    isUpdating: Boolean,
    enabled: Boolean,
    title: String,
    summary: String,
    /** 数值区间与钳位：单位由调用方约定，见函数注释。 */
    minDp: Int,
    maxDp: Int,
    coerceDp: (Int) -> Int,
    onPreviewChange: (Int?) -> Unit,
    onCommit: (Int) -> Unit,
    /** false 时只显示数值，不带 dp 单位（用于「个数」等非尺寸项）。 */
    showDpUnit: Boolean = true,
    /** 单位文案资源（如 `%1$d ms`）：给定时优先于 [showDpUnit]，用于非 dp 的数值项。 */
    valueUnitRes: Int? = null,
) {
    var draftValue by remember { mutableFloatStateOf(coerceDp(confirmedValue).toFloat()) }
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(confirmedValue, isUpdating, enabled) {
        if (!enabled && pressed) {
            pressed = false
            onPreviewChange(null)
        }
        if (!pressed && !isUpdating) draftValue = coerceDp(confirmedValue).toFloat()
    }
    val commit =
        {
            onPreviewChange(null)
            val committed = coerceDp(draftValue.roundToInt())
            draftValue = committed.toFloat()
            if (committed != confirmedValue) onCommit(committed)
        }
    val latestCommit by rememberUpdatedState(commit)
    // Initial 阶段只观察按压状态，不消费也不提交：点按的抬手提交由 SliderRow 的
    // onValueChangeFinished 在子级点按/拖动回调之后统一触发，避免父级 Initial 先提交旧值。
    Box(
        modifier =
            Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) {
                            pressed = true
                        } else if (pressed && event.changes.none { it.pressed }) {
                            // 抬手或被系统手势打断都算结束，避免按下状态卡住。
                            pressed = false
                        }
                    }
                }
            },
    ) {
        SliderRow(
            title = title,
            summary = summary,
            value = draftValue,
            valueRange = minDp.toFloat()..maxDp.toFloat(),
            onValueChange = { value ->
                // FreeSliderBar 只在点按/拖动手势内回调；写回草稿后由
                // onValueChangeFinished 统一提交，避免程序化数值同步误触发。
                draftValue = value.coerceIn(minDp.toFloat(), maxDp.toFloat())
                onPreviewChange(coerceDp(draftValue.roundToInt()))
            },
            onValueChangeFinished = { latestCommit() },
            valueText =
                when {
                    valueUnitRes != null ->
                        stringResource(valueUnitRes, coerceDp(draftValue.roundToInt()))
                    showDpUnit ->
                        stringResource(R.string.dp_value, coerceDp(draftValue.roundToInt()))
                    else -> coerceDp(draftValue.roundToInt()).toString()
                },
            icon = { PreferenceIcon(icon, enabled) },
            enabled = enabled,
        )
    }
}

/** 「启用模块」开关、框架服务与「模块作用域」入口：配置能否写入取决于这里的连接结果。 */
@Composable
internal fun RuntimeSettings(
    state: FrameworkConnectionState,
    waitingForConnection: Boolean,
    onModuleEnabledChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
) {
    val presentation = frameworkPresentation(state)
    // 写入配置期间不切换摘要文案：改用更短的文案会改变该行行数，整页高度随之跳动。
    val moduleSummary =
        when {
            // 「诊断模式」开启时优先显示这条，不等下次更新或重启；连接状态不影响这条文案。
            state.settings.verboseLogEnabled ->
                stringResource(R.string.module_enabled_summary_diagnostic)
            state.status == FrameworkConnectionStatus.Waiting && state.serviceAvailable ->
                stringResource(R.string.module_enabled_summary_process_waiting)
            !state.canChangeSettings && state.status != FrameworkConnectionStatus.Connected ->
                stringResource(R.string.module_enabled_summary_waiting)
            state.missingScopes.isNotEmpty() -> stringResource(R.string.module_enabled_summary_scope)
            state.settings.enabled -> stringResource(R.string.module_enabled_summary_on)
            else -> stringResource(R.string.module_enabled_summary_off)
        }
    // 等待连接（Waiting）时「启用模块」与「排除列表」一律强制置灰，诊断模式也不例外；
    // 诊断模式的临时编辑只适用于其它设置项（它们仍只由 settingsEditable 控制）。
    val moduleEditable = state.settingsEditable && !waitingForConnection
    // 「模块作用域」的授权申请只依赖框架服务，等待注入进程时也必须可操作。
    val showScopeAction = state.serviceAvailable && state.missingScopes.isNotEmpty()
    SwitchPreference(
        checked = state.settings.enabled,
        onCheckedChange = onModuleEnabledChange,
        title = stringResource(R.string.module_enabled_title),
        summary = moduleSummary,
        enabled = moduleEditable,
        startAction = {
            PreferenceIcon(FreeIcons.PowerSettingsNew, moduleEditable)
        },
    )
    BasicComponent(
        title = stringResource(R.string.framework_service_title),
        summary = presentation.summary,
        onClick = null,
        enabled = !waitingForConnection,
        startAction = { PreferenceIcon(FreeIcons.Extension, enabled = !waitingForConnection) },
        endActions = {
            FreeText(
                text = presentation.label,
                color = if (waitingForConnection) {
                    FreeUI.colors.labelTertiary
                } else {
                    FreeUI.colors.labelSecondary
                },
                style = FreeUI.textStyles.bodyS,
            )
        },

    )
    AnimatedVisibility(visible = showScopeAction) {
        ArrowPreference(
            title = stringResource(R.string.scope_title),
            summary =
                if (state.isRequestingScope) stringResource(R.string.scope_requesting)
                else if (state.issue == FrameworkConnectionIssue.ScopeRequestFailed) {
                    stringResource(R.string.scope_request_failed)
                } else {
                    stringResource(
                        R.string.scope_missing,
                        state.missingScopes.joinToString(" · "),
                    )
                },
            onClick = onRequestScopes,
            enabled = state.canRequestScope,
            startAction = { PreferenceIcon(FreeIcons.AccountTree, state.canRequestScope) },
        )
    }
}

@Composable
private fun frameworkPresentation(state: FrameworkConnectionState): FrameworkPresentation =
    when (state.status) {
        FrameworkConnectionStatus.Waiting -> FrameworkPresentation(stringResource(R.string.framework_status_waiting), stringResource(R.string.framework_waiting_summary))
        FrameworkConnectionStatus.Connected -> {
            val unknown = stringResource(R.string.framework_unknown_value)
            FrameworkPresentation(
                stringResource(R.string.framework_status_connected),
                stringResource(
                    R.string.framework_connected_summary,
                    state.frameworkName ?: unknown,
                    state.frameworkVersion ?: unknown,
                    state.apiVersion?.toString() ?: unknown,
                ),
            )
        }
        FrameworkConnectionStatus.Incompatible -> FrameworkPresentation(stringResource(R.string.framework_status_incompatible), stringResource(state.issue.incompatibleSummary()))
        FrameworkConnectionStatus.Error -> FrameworkPresentation(stringResource(R.string.framework_status_error), stringResource(state.issue.errorSummary()))
    }

@StringRes
private fun FrameworkConnectionIssue?.incompatibleSummary(): Int =
    when (this) {
        FrameworkConnectionIssue.ServiceApiTooOld -> R.string.framework_api_too_old_summary
        FrameworkConnectionIssue.RemoteCapabilityMissing -> R.string.framework_remote_missing_summary
        FrameworkConnectionIssue.SystemCapabilityMissing -> R.string.framework_system_missing_summary
        FrameworkConnectionIssue.MultipleServices -> R.string.framework_multiple_services_summary
        else -> R.string.framework_connection_failed_summary
    }

@StringRes
private fun FrameworkConnectionIssue?.errorSummary(): Int =
    when (this) {
        FrameworkConnectionIssue.WriteFailed -> R.string.framework_write_failed_summary
        else -> R.string.framework_connection_failed_summary
    }

private data class FrameworkPresentation(val label: String, val summary: String)

/**
 * 「重启所有作用域」执行前的确认弹窗：重启会中断全部模块作用域进程，先确认再执行。
 */
@Composable
internal fun ControlScopeRestartDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    FreeAlertDialog(
        show = show,
        title = stringResource(R.string.scope_restart_title),
        onDismissRequest = onDismiss,
    ) {
        FreeText(
            text = stringResource(R.string.scope_restart_message),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FreeTokens.pageHorizontal),
            style = FreeUI.textStyles.bodyM,
            color = FreeUI.colors.labelSecondary,
        )
        Spacer(Modifier.height(12.dp))
        FreeDialogButtonBar(
            negativeText = stringResource(R.string.scope_restart_cancel),
            onNegative = onDismiss,
            positiveText = stringResource(R.string.scope_restart_confirm),
            onPositive = onConfirm,
        )
    }
}

private const val SCOPE_RESTART_ACK_WINDOW_MS = 1_000L
private const val SCOPE_RESTART_PROBE_DELAY_MS = 800L
private const val SCOPE_RESTART_PROBE_INTERVAL_MS = 700L
private const val SCOPE_RESTART_PID_TIMEOUT_MS = 15_000L

/** 重启全部作用域的结果：[completed] 为已确认拿到新 PID 的目标数，[total] 为目标总数。 */
internal data class ScopeRestartResult(val completed: Int, val total: Int)

/**
 * 一次性重启所有可重启作用域，并等待新 PID 确认。
 *
 * 1. 向每个作用域包发显式重启广播；新版模块回执 accepted 后记录旧 PID；
 * 2. SystemUI 若在回执窗口内没有响应（更新后仍是旧版模块），启动其导出辅助 Activity，
 *    由 :tuner 进程（同 UID，已加载新版模块）触发 SystemUI 自带重启入口；
 * 3. 桌面（HOME/Launcher）同样需要真正重启：新版 hook 受理后 500ms 自行退出、由系统/SystemUI
 *    绑定自动拉起；旧版无 hook 时由同一辅助进程直接停止桌面包进程，由系统自动重新拉起；
 * 4. 对每个已受理的目标轮询探测，收到新 PID 回执才算完成；超时则计为未响应。
 */
internal suspend fun runScopeRestartFlow(
    client: ScopeRestartClient,
    acks: Channel<ScopeRestartClient.Ack>,
    packages: List<String>,
    launcherPackages: Set<String>,
    requestIds: AtomicLong,
): ScopeRestartResult {
    while (acks.tryReceive().isSuccess) {
        // 清除上一轮残留回执。
    }
    val expected = packages.toSet()
    ModuleLog.debug("Free") {
        "SCOPE_RESTART_TARGETS_" + packages.joinToString(",") +
            "_LAUNCHERS_" + launcherPackages.joinToString(",")
    }
    val restartIds = mutableMapOf<String, Long>()
    val oldPids = mutableMapOf<String, MutableSet<Int>>()
    val accepted = mutableSetOf<String>()
    val completed = mutableSetOf<String>()
    val failed = mutableSetOf<String>()
    for (pkg in packages) {
        val id = requestIds.getAndIncrement()
        restartIds[pkg] = id
        if (!client.requestRestart(pkg, id)) failed += pkg
    }
    val systemUi = ScopeRestartProtocol.SYSTEM_UI_PACKAGE
    val systemUiNeedsHelper = systemUi in expected && systemUi !in failed
    val ackWindowEnd = SystemClock.elapsedRealtime() + SCOPE_RESTART_ACK_WINDOW_MS
    while (SystemClock.elapsedRealtime() < ackWindowEnd) {
        val wait = (ackWindowEnd - SystemClock.elapsedRealtime()).coerceIn(1L, 100L)
        val ack = withTimeoutOrNull(wait) { acks.receive() } ?: continue
        if (ack.kind != ScopeRestartProtocol.KIND_RESTART) continue
        if (ack.packageName !in expected || ack.requestId != restartIds[ack.packageName]) continue
        if (ack.accepted) {
            accepted += ack.packageName
            if (ack.pid > 0) {
                oldPids.getOrPut(ack.packageName) { mutableSetOf() }.add(ack.pid)
            }
        } else {
            failed += ack.packageName
        }
    }
    // SystemUI 未回执（更新后仍为旧版模块）时，才经导出辅助 Activity 兜底；
    // 新版 hook 已受理时不再触发 SystemUI 重启。
    val systemUiHelperWanted = systemUiNeedsHelper && systemUi !in accepted
    val helperLaunched = systemUiHelperWanted && client.startSystemUiHelper()
    if (systemUiHelperWanted) {
        ModuleLog.debug("Free") {
            "SCOPE_RESTART_SYSTEMUI_HELPER_" + if (helperLaunched) "STARTED" else "FAILED"
        }
    }
    val pollTargets = accepted.toMutableSet()
    // 无旧 PID 可比的兜底目标（旧版无 hook）：收到任意新进程探测回执即算完成。
    val directProbeTargets = mutableSetOf<String>()
    if (helperLaunched && systemUi in expected) {
        pollTargets += systemUi
        directProbeTargets += systemUi
    }
    val helperLaunchedLaunchers = mutableSetOf<String>()
    for (launcher in launcherPackages) {
        if (launcher !in expected) continue
        if (launcher in accepted) continue
        if (launcher in failed) continue
        // 旧版桌面没有新 hook：由辅助进程直接停止桌面进程，系统自动重新拉起新进程。
        val helperStarted = client.startLauncherHelper(launcher)
        ModuleLog.debug("Free") {
            "SCOPE_RESTART_LAUNCHER_HELPER_" +
                (if (helperStarted) "STARTED_" else "FAILED_") + launcher
        }
        if (helperStarted) {
            helperLaunchedLaunchers += launcher
        }
    }
    pollTargets += helperLaunchedLaunchers
    directProbeTargets += helperLaunchedLaunchers
    val pollDeadline = SystemClock.elapsedRealtime() + SCOPE_RESTART_PID_TIMEOUT_MS
    var nextProbe = SystemClock.elapsedRealtime() + SCOPE_RESTART_PROBE_DELAY_MS
    while (pollTargets.any { it !in completed } && SystemClock.elapsedRealtime() < pollDeadline) {
        val now = SystemClock.elapsedRealtime()
        if (now >= nextProbe) {
            for (pkg in pollTargets) {
                if (pkg in completed) continue
                client.probe(pkg, requestIds.getAndIncrement())
            }
            nextProbe = now + SCOPE_RESTART_PROBE_INTERVAL_MS
        }
        val wait =
            minOf(
                100L,
                (pollDeadline - now).coerceAtLeast(1L),
                (nextProbe - now).coerceAtLeast(1L),
            )
        val ack = withTimeoutOrNull(wait.coerceAtLeast(1L)) { acks.receive() } ?: continue
        if (ack.kind != ScopeRestartProtocol.KIND_PROBE) continue
        if (ack.packageName !in pollTargets || ack.pid <= 0) continue
        val olds = oldPids[ack.packageName]
        val isNew =
            when {
                !olds.isNullOrEmpty() -> ScopeRestartPolicy.isNewProcess(olds, ack.pid)
                ack.packageName in directProbeTargets -> true
                else -> false
            }
        if (isNew) completed += ack.packageName
    }
    return ScopeRestartResult(completed = completed.size, total = expected.size)
}

/** 重启全部作用域被拦截的原因对应的提示文案；[block] 为空表示没有需要提示的原因。 */
@StringRes
internal fun scopeRestartBlockMessage(block: ScopeRestartBlock?): Int? =
    when (block) {
        ScopeRestartBlock.FrameworkUnavailable ->
            R.string.scope_restart_block_framework
        ScopeRestartBlock.ModuleDisabled ->
            R.string.scope_restart_block_disabled
        ScopeRestartBlock.NoScopes ->
            R.string.scope_restart_block_no_scopes
        ScopeRestartBlock.RequestInFlight ->
            R.string.scope_restart_in_progress
        null -> null
    }

/** 重启全部作用域结束时的结果提示：全部完成、部分完成、全部未响应分别使用不同文案。 */
internal fun showScopeRestartResult(context: Context, result: ScopeRestartResult) {
    when {
        ScopeRestartPolicy.isAllRestarted(result.completed, result.total) ->
            Toast.makeText(
                context,
                R.string.scope_restart_done,
                Toast.LENGTH_SHORT,
            ).show()
        result.completed > 0 ->
            Toast.makeText(
                context,
                context.getString(
                    R.string.scope_restart_partial,
                    result.completed,
                ),
                Toast.LENGTH_SHORT,
            ).show()
        else ->
            Toast.makeText(
                context,
                R.string.scope_restart_failed,
                Toast.LENGTH_SHORT,
            ).show()
    }
}

/** 桌面（HOME/Launcher）包名；查询失败时返回空集合，重启目标只能按包名段识别桌面。 */
internal fun queryHomePackages(context: Context): Set<String> =
    runCatching {
        val homeIntent =
            Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
        context.packageManager
            .queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
    }.getOrDefault(emptySet())

/**
 * 主页：顶栏显示大标题，点击大标题打开「重启所有作用域」确认弹窗（保留原门禁/回执流程）。
 *
 * 重启流程的状态与回执通道都由本函数持有，确认弹窗与主页标题点击只接收参数：
 * 进行中标记、确认弹窗与标题点击因此读到同一份状态，不会各持一份而相互脱节。
 */
@Composable
internal fun ControlScreen(
    state: FrameworkConnectionState,
    update: UpdateState,
    onDismissUpdate: (String) -> Unit,
    onModuleEnabledChange: (Boolean) -> Unit,
    onRequestScopes: () -> Unit,
    onNavigateToBlacklist: () -> Unit,
    onNavigateToAbout: () -> Unit,
) {
    val context = LocalContext.current
    // 系统门禁与写入门禁统一由状态里的 systemSupported 提供：非 ColorOS 时所有可改选项置灰。
    val systemSupported = state.systemSupported
    val systemUnsupported = !systemSupported
    val restartClient = remember(context) { ScopeRestartClient(context) }
    val restartAcks = remember { Channel<ScopeRestartClient.Ack>(Channel.UNLIMITED) }
    val restartRequestIds = remember { AtomicLong(1L) }
    val restartScope = rememberCoroutineScope()
    var receiverReady by remember { mutableStateOf(false) }
    var showRestartConfirm by remember { mutableStateOf(false) }
    var restarting by remember { mutableStateOf(false) }
    val homePackages = remember(context) { queryHomePackages(context) }
    val restartableScopes =
        remember(state.moduleScopes, state.runningScopePackages, homePackages) {
            // 运行列表可能漏掉较早启动的旧版桌面进程：桌面（HOME/Launcher）始终作为目标。
            ScopeRestartPolicy.restartTargets(
                scopes = state.moduleScopes,
                runningScopes = state.runningScopePackages,
                homePackages = homePackages,
            )
        }
    val launcherPackages =
        remember(restartableScopes, homePackages) {
            ScopeRestartPolicy.launcherScopes(restartableScopes, homePackages)
        }
    val allowedScopePackages = rememberUpdatedState(restartableScopes.toSet())

    val restartReadiness =
        ScopeRestartPolicy.evaluate(
            serviceAvailable = state.serviceAvailable,
            moduleEnabled = state.settings.enabled,
            scopes = restartableScopes,
            requestInFlight = restarting,
        )

    val showRestartBlockedToast: (ScopeRestartBlock?) -> Unit = { block ->
        val resId = scopeRestartBlockMessage(block)
        if (resId != null) {
            Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(restartClient) {
        receiverReady =
            restartClient.register(
                allowed = { allowedScopePackages.value },
                onAck = { restartAcks.trySend(it) },
            )
        onDispose {
            receiverReady = false
            restartClient.unregister()
        }
    }

    val onHomeTitleClick: () -> Unit = {
        if (restartReadiness.canRestart) {
            showRestartConfirm = true
        } else {
            showRestartBlockedToast(restartReadiness.block)
        }
    }

    val confirmRestart: () -> Unit = {
        showRestartConfirm = false
        if (ScopeRestartPolicy.acceptsRestart(confirmed = true, readiness = restartReadiness)) {
            if (!receiverReady) {
                Toast.makeText(context, R.string.scope_restart_failed, Toast.LENGTH_SHORT).show()
            } else {
                val packages = restartableScopes
                restarting = true
                Toast.makeText(
                    context,
                    R.string.scope_restart_in_progress,
                    Toast.LENGTH_SHORT,
                ).show()
                restartScope.launch {
                    val result = runScopeRestartFlow(
                        client = restartClient,
                        acks = restartAcks,
                        packages = packages,
                        launcherPackages = launcherPackages,
                        requestIds = restartRequestIds,
                    )
                    restarting = false
                    showScopeRestartResult(context, result)
                }
            }
        } else {
            showRestartBlockedToast(restartReadiness.block)
        }
    }

    // Waiting（模块刚更新、尚未重启）时强制置灰「启用模块」与「排除列表」两项，
    // 即使诊断模式下 settingsEditable 为 true 也不放行：这两项必须等框架重启后才生效。
    // 诊断模式的临时编辑只对其它设置项开放（仍由 settingsEditable 控制）。
    val waitingForConnection = state.status == FrameworkConnectionStatus.Waiting
    val featuresEnabled =
        state.settingsEditable && state.settings.enabled && !waitingForConnection

    Box(modifier = Modifier.fillMaxSize()) {
        HomeScaffold(
            title = stringResource(R.string.app_name),
            // 点击居中大标题「Free」打开重启所有作用域确认弹窗；非 ColorOS 不响应点击。
            onTitleClick = if (systemSupported) onHomeTitleClick else null,
            titleClickLabel =
                if (systemSupported) stringResource(R.string.scope_restart_label) else null,
            overlay = {
                UpdateOverlay(
                    update = update,
                    onDismissUpdate = onDismissUpdate,
                )
                ControlScopeRestartDialog(
                    show = showRestartConfirm,
                    onDismiss = { showRestartConfirm = false },
                    onConfirm = confirmRestart,
                )
            },
        ) {
            item(key = "home") {
                ControlHomeCard(
                    state = state,
                    systemSupported = systemSupported,
                    systemUnsupported = systemUnsupported,
                    featuresEnabled = featuresEnabled,
                    waitingForConnection = waitingForConnection,
                    onModuleEnabledChange = onModuleEnabledChange,
                    onRequestScopes = onRequestScopes,
                    onNavigateToBlacklist = onNavigateToBlacklist,
                    onNavigateToAbout = onNavigateToAbout,
                )
            }
        }
    }
}

internal const val OWN_REPO_URL = "https://github.com/Hoerire/Free"

/** 交流反馈：QQ 群邀请链接，点击后交给系统/QQ 打开。 */
internal const val FEEDBACK_GROUP_URL = "https://qm.qq.com/q/OrRJTQDcsw"

internal val ScreenHorizontalMargin = 12.dp
internal val ScreenContentMaxWidth = 600.dp

/** 手机名称、系统版本与内核版本：进页面时读一次，不随重组刷新。 */
internal data class VersionInfo(
    val model: String,
    val colorOs: String,
    val kernel: String,
)

internal fun versionInfo(): VersionInfo =
    VersionInfo(
        model = deviceModel(),
        colorOs = colorOsVersion(),
        kernel = kernelVersion(),
    )

/**
 * 内核版本优先取系统属性 `os.version`（等价于 `uname -r`）。
 *
 * 应用进程读 `/proc/version` 在部分 SELinux 策略下会被拒绝，因此只作兜底，读不到时显示 `-`。
 */
private fun kernelVersion(): String {
    System.getProperty("os.version")?.takeIf { it.isNotBlank() }?.let { return it }
    // 兜底同样返回完整一行：内核串含编译机与工具链信息，截断后无法体现差异。
    return runCatching {
        java.io.File("/proc/version").readText().lineSequence().firstOrNull().orEmpty()
            .ifBlank { "-" }
    }.getOrDefault("-")
}

/**
 * 系统版本读厂商属性，不取 `Build.VERSION.RELEASE`：后者是安卓版本（如 17），不是系统版本（如 V17.0.0）。
 *
 * 反射读取被隐藏 API 策略拒绝时退回 getprop，最后才退回安卓版本。
 */
private fun colorOsVersion(): String {
    // 与系统「关于手机 → 版本信息」显示的是同一个值（如 PLQ110_17.0.1.200(CN01)）。
    val vendor =
        readSystemProperty("ro.build.display.id")
            ?: readSystemProperty("ro.build.version.oplusrom")
            ?: readSystemProperty("ro.build.version.oplusrom.display")
    return vendor?.takeIf { it.isNotBlank() } ?: android.os.Build.VERSION.RELEASE
}

/**
 * 手机名称优先取厂商属性：ColorOS / 一加把机型名放在 `ro.vendor.oplus.market.name`（如「一加 Ace 6」），
 * `Build.MODEL` 只有代号（如 PLQ110）。
 *
 * 属性读不到时退回「厂商 + 型号」。
 */
private fun deviceModel(): String {
    val vendor =
        readSystemProperty("ro.vendor.oplus.market.name")
            ?: readSystemProperty("ro.product.marketname")
            ?: readSystemProperty("ro.oplus.product.marketname")
    if (!vendor.isNullOrBlank()) return vendor
    return (android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).trim()
}

/**
 * 读系统属性：先经 SystemProperties 反射，取不到或为空时退回 getprop；两步都失败返回 null。
 */
private fun readSystemProperty(key: String): String? {
    val reflected =
        runCatching {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .invoke(null, key) as? String
        }.getOrNull()
    if (!reflected.isNullOrBlank()) return reflected
    return runCatching {
        val process = Runtime.getRuntime().exec(arrayOf("getprop", key))
        process.inputStream.bufferedReader().use { it.readText().trim() }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/** 名单键归一化：与设置写入口同一套键规（校验、去重、上限），供各名单页的写入 transform 复用。 */
internal fun normalizedPackages(packages: List<String>): List<String> =
    ModulePreferences.decodePackages(ModulePreferences.encodePackages(packages))

/**
 * 包名列表页：排除列表与「禁用浮窗」共用这一套骨架，只有文案与数据源不同。
 *
 * 行样式与「底角应用」页里的列表保持一致；数据由调用方按各自语义取。
 */
@Composable
internal fun PackageListScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    packages: List<String>,
    /** 名单编辑：edit 在写入 transform 内按最新名单计算，避免组合期旧名单在快速连续操作时丢更新。 */
    onEdit: (edit: (List<String>) -> List<String>) -> Unit,
    title: String,
    addAction: String,
    addSummary: String,
    emptyTitle: String,
    emptySummary: String,
    subtitle: String? = null,
    /** 额外功能门禁：与 settingsEditable 及模块总开关取与。 */
    featureEnabled: Boolean = true,
) {
    val blacklist = packages
    val enabled = state.settingsEditable && state.settings.enabled && featureEnabled
    val byPackage = remember(apps) {
        apps.filter { it.pinned is PinnedTarget.App }.associateBy { it.pkg }
    }
    SettingsPage(
        title = title,
        onBack = onBack,
        subtitle = subtitle,
    ) {
        item(key = "add") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = addAction,
                    summary = addSummary,
                    enabled = enabled,
                    onClick = onAddApps,
                )
            }
        }
        // 名单直接作为懒加载条目：名单再长也按需组合。
        if (blacklist.isEmpty()) {
            item(key = "empty", cardGroup = "list_rows") {
                BasicComponent(
                    title = emptyTitle,
                    summary = emptySummary,
                    enabled = false,
                )
            }
        } else {
            items(blacklist, key = { pkg -> "pkg:" + pkg }, cardGroup = "list_rows") { pkg ->
                val entry = byPackage[pkg]
                AppEntryRow(
                    title = entry?.title ?: pkg,
                    packageName = pkg,
                    entry = entry,
                    enabled = enabled,
                    trailing = {
                        AppEntryRemoveButton(
                            contentDescription = stringResource(R.string.blacklist_remove_action),
                            enabled = enabled,
                            onClick = { onEdit { it - pkg } },
                        )
                    },
                )
            }
        }
    }
}

/** 排除列表：这些应用在前台时，底角手势不会呼出菜单。 */
@Composable
internal fun BlacklistScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onBlacklistChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.blacklistPackages,
        onEdit = { edit ->
            onBlacklistChange { it.copy(blacklistPackages = normalizedPackages(edit(it.blacklistPackages))) }
        },
        title = stringResource(R.string.blacklist_screen_title),
        addAction = stringResource(R.string.blacklist_add_action),
        addSummary = stringResource(R.string.blacklist_add_summary),
        emptyTitle = stringResource(R.string.blacklist_empty_title),
        emptySummary = stringResource(R.string.blacklist_empty_summary),
    )
}

/**
 * 「禁用浮窗」：这些应用不会被以任何形式的自由浮窗打开。
 *
 * 与排除列表共用列表骨架，但数据独立——排除列表暂停的是模块增强，这份只关启动改写。
 */
@Composable
internal fun ZoomExcludedScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onZoomExcludedChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.zoomExcludedPackages,
        onEdit = { edit ->
            onZoomExcludedChange { it.copy(zoomExcludedPackages = normalizedPackages(edit(it.zoomExcludedPackages))) }
        },
        title = stringResource(R.string.zoom_excluded_screen_title),
        addAction = stringResource(R.string.zoom_excluded_add_action),
        addSummary = stringResource(R.string.zoom_excluded_add_summary),
        emptyTitle = stringResource(R.string.zoom_excluded_empty_title),
        emptySummary = stringResource(R.string.zoom_excluded_empty_summary),
    )
}

/** 应用选择页：排除列表与「禁用浮窗」共用。 */
@Composable
internal fun PackagePickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    packages: List<String>,
    /** 名单编辑：edit 在写入 transform 内按最新名单计算，避免组合期旧名单在快速连续操作时丢更新。 */
    onEdit: (edit: (List<String>) -> List<String>) -> Unit,
    title: String,
    /** 额外功能门禁：与 settingsEditable 及模块总开关取与。 */
    featureEnabled: Boolean = true,
) {
    val blacklist = packages
    val enabled = state.settingsEditable && state.settings.enabled && featureEnabled
    var query by rememberSaveable { mutableStateOf("") }
    val appEntries = remember(apps) { apps.filter { it.pinned is PinnedTarget.App } }
    val candidates =
        remember(appEntries, query) {
            if (query.isBlank()) {
                appEntries
            } else {
                appEntries.filter {
                    it.title.contains(query, ignoreCase = true) ||
                        it.pkg.contains(query, ignoreCase = true)
                }
            }
        }
    SearchSettingsPage(
        title = title,
        onBack = onBack,
        query = query,
        onQueryChange = { query = it },
    ) {
        // 应用候选直接作为懒加载条目：数百个应用按需组合，不塞进单个非懒加载容器。
        when {
            appsLoading ->
                // 首次扫描需为数百个应用重建图标；先给出正在加载的行，避免列表表现为无响应。
                item(key = "list_status", plain = true) {
                    BasicComponent(
                        title = stringResource(R.string.available_apps_loading),
                        enabled = false,
                    )
                }
            candidates.isEmpty() ->
                item(key = "list_status", plain = true) {
                    BasicComponent(
                        title = stringResource(R.string.no_matching_apps),
                        enabled = false,
                    )
                }
            else ->
                items(candidates, key = { entry -> "pick:" + entry.pkg }, cardGroup = "picker_rows") { entry ->
                    val added = entry.pkg in blacklist
                    AppEntryRow(
                        title = entry.title,
                        packageName = entry.pkg,
                        entry = entry,
                        added = added,
                        enabled = enabled,
                        onClick = {
                            // 增删按 transform 内的最新名单判定：组合期捕获的旧名单在快速连续勾选时会丢更新。
                            onEdit { list ->
                                if (entry.pkg in list) list - entry.pkg else list + entry.pkg
                            }
                        },
                    )
                }
        }
    }
}

/** 排除列表的应用选择页。 */
@Composable
internal fun BlacklistPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onBlacklistChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.blacklistPackages,
        onEdit = { edit ->
            onBlacklistChange { it.copy(blacklistPackages = normalizedPackages(edit(it.blacklistPackages))) }
        },
        title = stringResource(R.string.blacklist_add_action),
    )
}

/** 「禁用浮窗」的应用选择页。 */
@Composable
internal fun ZoomExcludedPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onZoomExcludedChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.zoomExcludedPackages,
        onEdit = { edit ->
            onZoomExcludedChange { it.copy(zoomExcludedPackages = normalizedPackages(edit(it.zoomExcludedPackages))) }
        },
        title = stringResource(R.string.zoom_excluded_add_action),
    )
}

/** 面板过滤：不出现在「更多」面板里。 */
@Composable
internal fun PanelHiddenScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onPanelHiddenChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.panelHiddenPackages,
        onEdit = { edit ->
            onPanelHiddenChange { it.copy(panelHiddenPackages = normalizedPackages(edit(it.panelHiddenPackages))) }
        },
        title = stringResource(R.string.panel_hidden_screen_title),
        addAction = stringResource(R.string.panel_hidden_add_action),
        addSummary = stringResource(R.string.panel_hidden_add_summary),
        emptyTitle = stringResource(R.string.panel_hidden_empty_title),
        emptySummary = stringResource(R.string.panel_hidden_empty_summary),
    )
}

/** 面板过滤的应用选择页。 */
@Composable
internal fun PanelHiddenPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onPanelHiddenChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.panelHiddenPackages,
        onEdit = { edit ->
            onPanelHiddenChange { it.copy(panelHiddenPackages = normalizedPackages(edit(it.panelHiddenPackages))) }
        },
        title = stringResource(R.string.panel_hidden_add_action),
    )
}

/**
 * 内容拖拽：为名单内应用补充通用拖拽白名单，任意页面均可长按拖起文字/图片。
 *
 * 与「面板过滤」共用列表骨架，键为普通包名，名单为空即关闭。
 * 不对全部应用注入：配置随 ApplicationInfo 经 Binder 传递，部分应用可能在 bind 阶段崩溃。
 */
@Composable
internal fun DragUnlockScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    onBack: () -> Unit,
    onAddApps: () -> Unit,
    onDragUnlockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    PackageListScreen(
        state = state,
        apps = apps,
        onBack = onBack,
        onAddApps = onAddApps,
        packages = state.settings.dragUnlockPackages,
        onEdit = { edit ->
            onDragUnlockPackagesChange { it.copy(dragUnlockPackages = normalizedPackages(edit(it.dragUnlockPackages))) }
        },
        title = stringResource(R.string.drag_unlock_screen_title),
        subtitle = stringResource(R.string.drag_unlock_subtitle),
        addAction = stringResource(R.string.drag_unlock_add_action),
        addSummary = stringResource(R.string.drag_unlock_add_summary) + "；" + stringResource(R.string.drag_unlock_restart_tip),
        emptyTitle = stringResource(R.string.drag_unlock_empty_title),
        emptySummary = stringResource(R.string.drag_unlock_empty_summary),
    )
}

/** 内容拖拽的应用选择页。 */
@Composable
internal fun DragUnlockPickerScreen(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    appsLoading: Boolean,
    onBack: () -> Unit,
    onDragUnlockPackagesChange: (BubbleSettingsTransform) -> Unit,
) {
    PackagePickerScreen(
        state = state,
        apps = apps,
        appsLoading = appsLoading,
        onBack = onBack,
        packages = state.settings.dragUnlockPackages,
        onEdit = { edit ->
            onDragUnlockPackagesChange { it.copy(dragUnlockPackages = normalizedPackages(edit(it.dragUnlockPackages))) }
        },
        title = stringResource(R.string.drag_unlock_add_action),
    )
}

/**
 * 关于页。
 *
 * 按「应用信息」（更新/仓库/更新记录/许可）与「高级」（隐藏图标/诊断/分享日志）分组；
 * 有新版本时，更新动作插在检测结果之后。
 */
@Composable
internal fun AboutScreen(
    update: UpdateState,
    verboseLogEnabled: Boolean,
    /** 是否允许修改选项：非 ColorOS 时所有可改开关/操作置灰，只读查看与外部链接保持可用。 */
    optionsEnabled: Boolean,
    /** 诊断开关是否可写：框架服务可用且必需作用域齐全时才允许切换，否则仓库会静默拒绝。 */
    verboseLogEditable: Boolean,
    onBack: () -> Unit,
    onVerboseLogChange: (Boolean) -> Unit,
    onCheckUpdate: () -> Unit,
    onDismissUpdate: (String) -> Unit,
    onNavigateToLicenses: () -> Unit,
    onNavigateToChangelog: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.about_title),
        onBack = onBack,
        overlay = {
            UpdateOverlay(
                update = update,
                onDismissUpdate = onDismissUpdate,
            )
        },
    ) {
        item(key = "aboutInfo") {
            SettingsSection(title = stringResource(R.string.about_section_info)) {
                AboutInfoRows(
                    update = update,
                    onCheckUpdate = onCheckUpdate,
                    onDismissUpdate = onDismissUpdate,
                    onNavigateToLicenses = onNavigateToLicenses,
                    onNavigateToChangelog = onNavigateToChangelog,
                )
            }
        }
        item(key = "aboutAdvanced") {
            SettingsSection(title = stringResource(R.string.about_section_advanced)) {
                AboutAdvancedRows(
                    verboseLogEnabled = verboseLogEnabled,
                    optionsEnabled = optionsEnabled,
                    verboseLogEditable = verboseLogEditable,
                    onVerboseLogChange = onVerboseLogChange,
                )
            }
        }
    }
}

/** 检查更新这一行的小字：随检测状态变化。 */
@Composable
private fun updateSummary(update: UpdateState): String =
    when (update) {
        UpdateState.Idle -> stringResource(R.string.about_check_update_summary_idle)
        UpdateState.Checking -> stringResource(R.string.about_check_update_summary_checking)
        UpdateState.UpToDate -> stringResource(R.string.about_check_update_summary_latest)
        UpdateState.Failed -> stringResource(R.string.about_check_update_summary_failed)
        is UpdateState.Available ->
            stringResource(R.string.about_check_update_summary_available, update.version)
    }

/** 关于页「应用信息」分组：检查更新（含可用版本动作）、项目地址、更新记录、开源许可。 */
@Composable
private fun AboutInfoRows(
    update: UpdateState,
    onCheckUpdate: () -> Unit,
    onDismissUpdate: (String) -> Unit,
    onNavigateToLicenses: () -> Unit,
    onNavigateToChangelog: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val available = update as? UpdateState.Available
    BasicComponent(
        title = stringResource(R.string.about_check_update_title),
        summary = updateSummary(update),
        onClick = onCheckUpdate,
        startAction = { PreferenceIcon(FreeIcons.Refresh) },
    )
    if (available != null) {
        BasicComponent(
            title = stringResource(R.string.update_available_title, available.version),
            summary =
                stringResource(
                    R.string.update_available_summary,
                    BuildConfig.VERSION_NAME,
                ),
            startAction = { PreferenceIcon(FreeIcons.SystemUpdate) },
        )
        BasicComponent(
            title = stringResource(R.string.update_open_action),
            summary = stringResource(R.string.update_open_summary),
            onClick = {
                try {
                    uriHandler.openUri(available.pageUrl)
                } catch (_: IllegalArgumentException) {
                } catch (_: ActivityNotFoundException) {
                }
            },
        )
        BasicComponent(
            title = stringResource(R.string.update_dismiss_action),
            summary = stringResource(R.string.update_dismiss_summary),
            onClick = { onDismissUpdate(available.version) },
        )
    }
    BasicComponent(
        title = stringResource(R.string.about_own_repo_title),
        summary = stringResource(R.string.about_own_repo_summary),
        onClick = {
            try {
                uriHandler.openUri(OWN_REPO_URL)
            } catch (_: IllegalArgumentException) {
            } catch (_: ActivityNotFoundException) {
            }
        },
        startAction = { PreferenceIcon(FreeIcons.GitHub) },
    )
    ArrowPreference(
        title = stringResource(R.string.changelog_title),
        summary = stringResource(R.string.changelog_summary),
        onClick = onNavigateToChangelog,
        startAction = { PreferenceIcon(FreeIcons.Changelog) },
    )
    ArrowPreference(
        title = stringResource(R.string.about_licenses_title),
        summary = stringResource(R.string.about_licenses_summary),
        onClick = onNavigateToLicenses,
        startAction = { PreferenceIcon(FreeIcons.Description) },
    )
}

/** 关于页「高级」分组：隐藏桌面图标、诊断模式与分享日志。 */
@Composable
private fun AboutAdvancedRows(
    verboseLogEnabled: Boolean,
    optionsEnabled: Boolean,
    verboseLogEditable: Boolean,
    onVerboseLogChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val verboseEnabled = rememberUpdatedState(verboseLogEnabled)
    // 导出经由系统分享：日志先写入应用私有缓存，再经 FileProvider 以只读 URI 交给分享目标，
    // 不需要存储权限，也不需要 root；文件方式避免大日志经 Binder 传递 EXTRA_TEXT 时超限。
    val onExportLog: () -> Unit = {
        scope.launch {
            // 诊断模式关闭时不再写入任何日志，导出前先提醒开启，避免用户拿到空/过期文件。
            if (!verboseEnabled.value) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_requires_verbose,
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            val hasLogs =
                withContext(Dispatchers.IO) {
                    runCatching { ModuleLogStore.hasLogs(context) }.getOrDefault(false)
                }
            if (!hasLogs) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_empty,
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            val shareUri =
                withContext(Dispatchers.IO) {
                    runCatching { prepareLogShareFile(context, verboseEnabled.value) }
                        .getOrNull()
                }
            if (shareUri == null) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_failed,
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            try {
                val send =
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_STREAM, shareUri)
                        putExtra(Intent.EXTRA_SUBJECT, shareUri.lastPathSegment ?: "Free-logs.txt")
                        clipData =
                            android.content.ClipData.newRawUri("Free logs", shareUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                val chooser =
                    Intent.createChooser(
                        send,
                        context.getString(R.string.about_export_log_chooser_title),
                    ).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                context.startActivity(chooser)
                // 分享选择器已成功拉起后再清空历史日志：若拉起失败则保留日志以便重试。
                // 刚写入 cacheDir/log_export 的导出文件保持不动，确保分享目标仍能读取；
                // 清空只影响 filesDir/logs 中供下一次导出使用的历史日志。
                withContext(Dispatchers.IO) {
                    runCatching { ModuleLogStore.clearLogs(context) }
                }
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_failed,
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (_: RuntimeException) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_failed,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    // 隐藏图标与诊断是排障/进阶项，固定放在「高级」分组；隐藏图标放在诊断模式上方。
    var launcherHidden by remember { mutableStateOf(LauncherIcon.isHidden(context)) }
    SwitchPreference(
        checked = launcherHidden,
        onCheckedChange = { hidden ->
            launcherHidden = hidden
            LauncherIcon.setHidden(context, hidden)
        },
        title = stringResource(R.string.hide_launcher_icon_title),
        summary = stringResource(R.string.hide_launcher_icon_summary),
        enabled = optionsEnabled,
        startAction = {
            PreferenceIcon(FreeIcons.VisibilityOff, optionsEnabled)
        },
    )
    SwitchPreference(
        checked = verboseLogEnabled,
        onCheckedChange = onVerboseLogChange,
        title = stringResource(R.string.verbose_log_title),
        summary = stringResource(R.string.verbose_log_summary),
        enabled = verboseLogEditable,
        startAction = {
            PreferenceIcon(FreeIcons.Diagnostics, verboseLogEditable)
        },
    )
    BasicComponent(
        title = stringResource(R.string.about_export_log_title),
        summary =
            stringResource(
                if (verboseLogEnabled) {
                    R.string.about_export_log_summary
                } else {
                    R.string.about_export_log_summary_verbose_off
                },
            ),
        onClick = onExportLog,
        // 导出依赖诊断模式：关闭时整行禁用（标题/说明/图标灰显且不可点），
        // 与项目内其他禁用行一致；非 ColorOS 时选项整体禁用；onExportLog 内仍保留运行时保护。
        enabled = optionsEnabled && verboseLogEnabled,
        startAction = {
            PreferenceIcon(FreeIcons.Share, optionsEnabled && verboseLogEnabled)
        },
    )
}

/**
 * 把当前日志导出文本写入应用私有缓存目录，并返回可供分享目标只读访问的 FileProvider URI。
 * 日志文件本身仍由 [ModuleLogStore] 按原有容量与轮转策略保存；这里只保留最近一次导出的缓存副本。
 */
private fun prepareLogShareFile(context: Context, verboseEnabled: Boolean): Uri? {
    val text = ModuleLogStore.buildExportText(context, verboseEnabled) ?: return null
    val dir = File(context.cacheDir, ModuleLogStore.EXPORT_CACHE_DIR)
    if (!dir.exists() && !dir.mkdirs()) return null
    val fileName = ModuleLogStore.suggestedFileName()
    dir.listFiles()?.forEach { stale ->
        if (stale.isFile && stale.name != fileName) {
            runCatching { stale.delete() }
        }
    }
    val target = File(dir, fileName)
    val temp = File(dir, fileName + ".tmp")
    FileOutputStream(temp).use { stream ->
        stream.write(text.toByteArray(Charsets.UTF_8))
    }
    if (!temp.renameTo(target)) {
        temp.copyTo(target, overwrite = true)
        temp.delete()
    }
    return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", target)
}

/**
 * 更新弹窗的统一入口。
 *
 * 用自研的 `FreeAlertDialog`（警告弹窗），按钮经 `FreeDialogButtonBar`：
 * 文案放不下时它会自动从横排翻成纵排，不再挤压文字。
 * 弹窗由页面骨架的 `overlay` 槽位承载。
 *
 * 弹窗常驻组合，仅切换可见性，以保留关闭动画；
 * 关闭或跳转后记录版本号，同一版本不再重复弹出。
 */
@Composable
internal fun UpdateOverlay(
    update: UpdateState,
    onDismissUpdate: (String) -> Unit,
) {
    val available = update as? UpdateState.Available
    var closedVersion by rememberSaveable { mutableStateOf<String?>(null) }
    val pending = available?.takeIf { it.version != closedVersion }
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    // 说明文本可滚动：每次弹出都回到顶部，避免沿用上次的滚动位置把开头截掉。
    val notesScroll = rememberScrollState()
    LaunchedEffect(pending) { notesScroll.scrollTo(0) }

    FreeAlertDialog(
        show = pending != null,
        title =
            pending?.let {
                stringResource(R.string.update_available_title, it.version)
            },
        onDismissRequest = {
            pending?.let {
                closedVersion = it.version
                onDismissUpdate(it.version)
            }
        },
    ) {
        // 自研弹窗的 content 插槽不带内边距（组件约定），
        // 所以说明文字要自己左右各留 16dp（与标题/摘要的内边距对齐），
        // 否则文字会贴着弹窗圆角边缘。按钮条已有自己的内边距，这里只补文字与按钮之间的间距。
        val notes = pending?.notes?.takeIf { it.isNotBlank() }
        if (notes != null) {
            FreeText(
                text = notes,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = FreeTokens.pageHorizontal)
                        .heightIn(max = 280.dp)
                        .verticalScroll(notesScroll),
                style = FreeUI.textStyles.bodyM,
                color = FreeUI.colors.labelSecondary,
            )
            Spacer(Modifier.height(8.dp))
        }
        FreeDialogButtonBar(
            negativeText = stringResource(R.string.update_dismiss_action),
            onNegative = {
                pending?.let {
                    closedVersion = it.version
                    onDismissUpdate(it.version)
                }
            },
            positiveText = stringResource(R.string.update_open_action),
            onPositive = {
                pending?.let {
                    val opened = runCatching { uriHandler.openUri(it.pageUrl) }.isSuccess
                    if (opened) {
                        // 跳转成功同样记为已关闭，避免下次启动或另一入口重复弹出同一版本。
                        closedVersion = it.version
                        onDismissUpdate(it.version)
                    } else {
                        Toast.makeText(
                            context,
                            "无法打开链接，请手动前往发布页",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
        )
    }
}

/**
 * 更新记录页：按版本倒序列出已发布的变更。
 *
 * 整页共用一张大卡片：每个版本在卡片内以版本号作组头，下方接该版本的变更正文；
 * 正文来自 [Changelog]（纯 Kotlin 常量），发版时只改那一处。
 */
@Composable
internal fun ChangelogScreen(onBack: () -> Unit) {
    SettingsPage(title = stringResource(R.string.changelog_title), onBack = onBack) {
        Changelog.ENTRIES.forEach { entry ->
            item(key = "version_" + entry.version, cardGroup = "changelog") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SectionTitle(text = entry.version)
                    VersionBody(entry)
                }
            }
        }
    }
}

/** 一个版本的变更正文：组内小标题用主色，条目用次级色，条目前统一一个圆点。 */
@Composable
private fun VersionBody(entry: Changelog.Entry) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FreeTokens.rowHorizontal, vertical = FreeTokens.rowVertical),
    ) {
        entry.groups.forEachIndexed { groupIndex, group ->
            if (groupIndex > 0) Spacer(modifier = Modifier.height(10.dp))
            group.title?.let { title ->
                FreeText(
                    text = title,
                    modifier = Modifier.padding(bottom = 4.dp),
                    style = FreeUI.textStyles.bodyM,
                    color = FreeUI.colors.labelPrimary,
                )
            }
            group.items.forEach { line ->
                Row(
                    modifier = Modifier.padding(vertical = 3.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    FreeText(
                        text = "·",
                        modifier = Modifier.width(12.dp),
                        style = FreeUI.textStyles.bodyS,
                        color = FreeUI.colors.labelSecondary,
                    )
                    FreeText(
                        text = line,
                        modifier = Modifier.weight(1f),
                        style = FreeUI.textStyles.bodyS,
                        color = FreeUI.colors.labelSecondary,
                    )
                }
            }
        }
    }
}

/** 随 APK 分发的许可文本：本项目在前，其次为参考项目许可。 */
private val LicenseAssets =
    listOf(
        "licenses/GPL-3.0.txt" to "GNU General Public License v3.0",
        "licenses/coloros-enhance-MIT.txt" to "coloros-mod 参考 · MIT License",
    )

/**
 * 开源许可页：展示随 APK 一起分发的许可文本。
 *
 * 文本来自 assets/licenses，和 APK 里的文件是同一份；不在代码里重复粘贴，
 * 升级依赖时只替换 assets 即可。段落按空行拆成多个 LazyColumn 条目，
 * GPL 这种长文本也不会成为单个超高 item。
 */
@Composable
internal fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val licenses by
        produceState<List<Pair<String, String>>?>(initialValue = null) {
            value =
                withContext(Dispatchers.IO) {
                    LicenseAssets.mapNotNull { (path, label) ->
                        runCatching {
                            label to
                                context.assets.open(path).bufferedReader().use { it.readText() }
                        }.getOrNull()
                    }
                }
        }
    SettingsPage(title = stringResource(R.string.licenses_title), onBack = onBack) {
        item(key = "intro", cardGroup = "licenses") {
            FreeText(
                text = stringResource(R.string.licenses_intro),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = FreeTokens.rowHorizontal,
                            end = FreeTokens.rowHorizontal,
                            top = FreeTokens.sectionTitleTop,
                            bottom = FreeTokens.paragraphVertical,
                        ),
                style = FreeUI.textStyles.bodyS,
                color = FreeUI.colors.labelSecondary,
            )
        }
        licenses?.forEach { (label, body) ->
            item(key = "title_$label", cardGroup = "licenses") {
                SectionTitle(text = label)
            }
            // 许可文本自带 70 列硬换行；先合并为自然段，交由 Compose 自动折行，
            // 否则窄屏上会出现「copy and distribute verbatim / copies / of this…」这类错误断句。
            body.split(Regex("\\n\\s*\\n")).forEachIndexed { index, paragraph ->
                val text =
                    paragraph
                        .lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                if (text.isNotEmpty()) {
                    item(key = "${label}_$index", cardGroup = "licenses") {
                        SelectionContainer {
                            FreeText(
                                text = text,
                                modifier =
                                    Modifier.padding(
                                        horizontal = FreeTokens.rowHorizontal,
                                        vertical = FreeTokens.paragraphVertical,
                                    ),
                                style = FreeUI.textStyles.bodyS,
                                color = FreeUI.colors.labelPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 协议正文的加载状态。 */
private sealed interface AgreementUiState {
    data object Loading : AgreementUiState

    data object Failed : AgreementUiState

    data class Loaded(val blocks: List<AgreementBlock>) : AgreementUiState
}

/**
 * 首次启动的用户协议页。
 *
 * 全屏展示（不进入主界面），协议正文来自 res/raw/user_agreement.txt：顶部标题、中部可滚动正文、
 * 底部操作栏。正文必须滚动到最底部（带少量像素容错）后「同意并继续」才可用；在同意之前
 * 点击返回与点击「不同意并退出」一样退出应用，不能绕过。
 */
@Composable
internal fun UserAgreementScreen(
    onAgree: () -> Unit,
    onDecline: () -> Unit,
) {
    BackHandler(onBack = onDecline)

    val context = LocalContext.current
    var reloadToken by remember { mutableIntStateOf(0) }
    val uiState by
        produceState<AgreementUiState>(AgreementUiState.Loading, reloadToken) {
            value = AgreementUiState.Loading
            value =
                withContext(Dispatchers.IO) {
                    runCatching {
                        context.resources
                            .openRawResource(R.raw.user_agreement)
                            .bufferedReader(Charsets.UTF_8)
                            .use { reader -> AgreementText.parse(reader.readText()) }
                    }.fold(
                        onSuccess = { blocks ->
                            if (blocks.isEmpty()) {
                                AgreementUiState.Failed
                            } else {
                                AgreementUiState.Loaded(blocks)
                            }
                        },
                        onFailure = { AgreementUiState.Failed },
                    )
                }
        }
    val loadedBlocks = (uiState as? AgreementUiState.Loaded)?.blocks

    val colors = FreeUI.colors
    val scrollState = rememberScrollState()
    val bounce = rememberVerticalBounceState()
    val backdropBlur = rememberFreeBackdropBlurState {
        scrollState.value
        bounce.currentOffset
    }
    // 视口高度始终等于滚动容器自身高度；正文高度必须取滚动容器内层内容节点，
    // 否则会被外层视口约束成同高，导致 maxScrollPx 恒为 0、门禁失效。
    var viewportHeight by remember { mutableIntStateOf(0) }
    var contentHeight by remember { mutableIntStateOf(0) }
    val canAgree by
        remember(loadedBlocks) {
            derivedStateOf {
                AgreementGate.canAccept(
                    contentLoaded = loadedBlocks != null && viewportHeight > 0 && contentHeight > 0,
                    scrollOffsetPx = scrollState.value,
                    maxScrollPx = (contentHeight - viewportHeight).coerceAtLeast(0),
                    tolerancePx = AgreementGate.DEFAULT_BOTTOM_TOLERANCE_PX,
                )
            }
        }

    Box(modifier = Modifier.fillMaxSize().background(colors.background)) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
        ) {
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(bounce.connection)
                        .then(bounce.releaseModifier)
                        .clipToBounds()
                        .onSizeChanged { viewportHeight = it.height }
                        .then(
                            Modifier.freeBackdropBlurSource(
                                state = backdropBlur,
                                background = colors.background,
                            ),
                        ),
            ) {
            when (val state = uiState) {
                AgreementUiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        FreeText(
                            text = stringResource(R.string.user_agreement_loading),
                            style = FreeUI.textStyles.bodyM,
                            color = colors.labelSecondary,
                        )
                    }
                }
                AgreementUiState.Failed -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        ) {
                            FreeText(
                                text = stringResource(R.string.user_agreement_load_failed),
                                style = FreeUI.textStyles.bodyM,
                                color = colors.labelSecondary,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(12.dp))
                            AgreementActionButton(
                                text = stringResource(R.string.user_agreement_retry_action),
                                onClick = { reloadToken += 1 },
                                modifier = Modifier.width(140.dp),
                            )
                        }
                    }
                }
                is AgreementUiState.Loaded -> {
                    // 整页共用一张随内容高度伸缩的圆角卡片：章节标题作为组头排在卡片内部、
                    // 与正文左边界对齐；只把滚动偏移交给 derivedStateOf 读取，滚动时不会逐帧重组整页内容。
                    val sections = remember(state.blocks) { agreementSections(state.blocks) }
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .then(bounce.offsetModifier)
                                .verticalScroll(scrollState, null),
                    ) {
                        // 内层节点不受滚动视口高度约束，测得的才是正文完整高度（含正文与底部留白）。
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .onSizeChanged { contentHeight = it.height },
                        ) {
                            // 悬浮磨砂顶栏占位 + 原有副标题作为正文引导，内容可滚动穿过顶栏下方。
                            Spacer(
                                Modifier.height(
                                    FreeTokens.topBarFloatingTop +
                                        FreeTokens.topBarFloatingHeight +
                                        FreeTokens.pageTopGap,
                                ),
                            )
                            FreeText(
                                text = stringResource(R.string.user_agreement_subtitle),
                                style = FreeUI.textStyles.bodyS,
                                color = colors.labelSecondary,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = FreeTokens.rowHorizontal),
                            )
                            Spacer(Modifier.height(10.dp))
                            FreeCard(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = FreeTokens.rowHorizontal),
                            ) {
                                CompositionLocalProvider(LocalPageContent provides true) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        sections.forEachIndexed { sectionIndex, section ->
                                        section.heading?.let { heading -> SectionTitle(text = heading) }
                                        Column(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(
                                                        start = FreeTokens.rowHorizontal,
                                                        end = FreeTokens.rowHorizontal,
                                                        top =
                                                            if (section.heading == null) {
                                                                FreeTokens.sectionTitleTop
                                                            } else {
                                                                0.dp
                                                            },
                                                        // 非末段底部不留白，使下一段标题上方留白（标题 top padding）
                                                        // 与标题下方留白（标题 bottom padding）一致；末段留白收口页面底部。
                                                        bottom =
                                                            if (sectionIndex == sections.lastIndex) {
                                                                FreeTokens.sectionTitleBottom
                                                            } else {
                                                                0.dp
                                                            },
                                                    ),
                                        ) {
                                            section.paragraphs.forEachIndexed { index, paragraph ->
                                                if (index > 0) Spacer(Modifier.height(FreeTokens.rowVertical))
                                                AgreementParagraph(paragraph)
                                            }
                                        }
                                    }
                                }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = FreeTokens.pageHorizontal,
                        end = FreeTokens.pageHorizontal,
                        top = 8.dp,
                        bottom = 12.dp,
                    ),
        ) {
            if (loadedBlocks != null && !canAgree) {
                FreeText(
                    text = stringResource(R.string.user_agreement_scroll_hint),
                    style = FreeUI.textStyles.bodyS,
                    color = colors.labelSecondary,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    textAlign = TextAlign.Center,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AgreementActionButton(
                    text = stringResource(R.string.user_agreement_decline_action),
                    onClick = onDecline,
                    modifier = Modifier.weight(1f),
                )
                AgreementActionButton(
                    text = stringResource(R.string.user_agreement_agree_action),
                    onClick = onAgree,
                    modifier = Modifier.weight(1f),
                    enabled = canAgree,
                    primary = true,
                    disabledStateDescription =
                        stringResource(R.string.user_agreement_agree_disabled_a11y),
                )
            }
        }
        }
        CompositionLocalProvider(LocalFreeBackdropBlur provides backdropBlur) {
            FloatingGlassTopBar(
                onBack = onDecline,
                title = stringResource(R.string.user_agreement_title),
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}

/** 协议的一个章节：标题为空表示正文开头那段没有章节的引导语。 */
private data class AgreementSection(val heading: String?, val paragraphs: List<String>)

/** 把解析结果按章节标题切成若干段，供排版成「标题 + 卡片」。 */
private fun agreementSections(blocks: List<AgreementBlock>): List<AgreementSection> {
    val sections = ArrayList<AgreementSection>()
    var heading: String? = null
    val paragraphs = ArrayList<String>()
    for (block in blocks) {
        if (block.heading) {
            if (heading != null || paragraphs.isNotEmpty()) {
                sections.add(AgreementSection(heading, paragraphs.toList()))
            }
            heading = block.text
            paragraphs.clear()
        } else {
            paragraphs.add(block.text)
        }
    }
    if (heading != null || paragraphs.isNotEmpty()) {
        sections.add(AgreementSection(heading, paragraphs.toList()))
    }
    return sections
}

/** 条款序号前缀：「1.」「2、」这种。 */
private val AGREEMENT_NUMBER = Regex("^(\\d+)[.、]\\s*")

/** 一条正文：带序号的排成「序号列 + 正文」，没有序号的整段排版。 */
@Composable
private fun AgreementParagraph(text: String) {
    val colors = FreeUI.colors
    val match = AGREEMENT_NUMBER.find(text)
    if (match == null) {
        FreeText(
            text = text,
            style = FreeUI.textStyles.bodyM,
            color = colors.labelPrimary,
            lineHeight = 21.sp,
        )
        return
    }
    Row(verticalAlignment = Alignment.Top) {
        FreeText(
            text = match.groupValues[1] + ".",
            modifier = Modifier.width(20.dp),
            style = FreeUI.textStyles.bodyS,
            color = colors.labelSecondary,
        )
        FreeText(
            text = text.substring(match.range.last + 1),
            modifier = Modifier.weight(1f),
            style = FreeUI.textStyles.bodyM,
            color = colors.labelPrimary,
            lineHeight = 21.sp,
        )
    }
}

/**
 * 协议页操作按钮：等宽 48dp 高。「同意」主按钮禁用时整块转为灰色并带无障碍禁用语义，
 * 与可用状态有明确区分。
 */
@Composable
private fun AgreementActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    disabledStateDescription: String? = null,
) {
    val colors = FreeUI.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val background =
        when {
            primary && enabled -> colors.primary
            primary -> colors.switchOff
            enabled -> colors.surfaceInset
            else -> Color.Transparent
        }
    val pressedOverlay by
        animateColorAsState(
            targetValue =
                when {
                    !enabled || !pressed -> Color.Transparent
                    primary -> colors.onPrimary.copy(alpha = 0.12f)
                    else -> colors.pressed
                },
            animationSpec = tween(FreeMotion.pressMs),
            label = "agreement-button-press",
        )
    val contentColor =
        when {
            primary && enabled -> colors.onPrimary
            primary -> colors.labelSecondary
            enabled -> colors.labelPrimary
            else -> colors.disabledNeutral
        }
    val lockedHint = disabledStateDescription.orEmpty()
    Box(
        modifier =
            modifier
                .height(FreeTokens.buttonHeight)
                .clip(RoundedCornerShape(FreeShapes.button))
                .background(background)
                .background(pressedOverlay)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics {
                    if (!enabled) {
                        disabled()
                        if (lockedHint.isNotEmpty()) stateDescription = lockedHint
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        FreeText(
            text = text,
            style = FreeUI.textStyles.bodyM,
            color = contentColor,
            fontWeight = FontWeight.Medium,
        )
    }
}
