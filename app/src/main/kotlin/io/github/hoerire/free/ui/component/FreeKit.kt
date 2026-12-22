package io.github.hoerire.free.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.theme.FreeVectorIcon
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.theme.AppEntryIconShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.roundToInt
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 设置界面的公共部件，全部落在自研组件（FreeKit）与主题令牌（[FreeUI]）的语义上。
 *
 * 页面骨架、分组、行与控件在这里一次性定义，各页面只组合这些部件；
 * 换外观或调间距时不必逐页修改。
 *
 * **列表一律不画分割线**（产品要求）：分组用 [FreeCard] + 普通 `Column`，
 * 不使用会自动绘制行间分隔线的列表组件，
 * 各行之间的界面区隔靠卡片底色与行内边距表达。
 */

/** 顶栏高度：小标题栏。 */
private val SmallTopBarHeight = 56.dp

/** 首页大标题栏高度。 */
private val LargeTopBarHeight = 68.dp

/**
 * 页面顶栏：不透明、不参与模糊。
 *
 * 内容在它下面滚动，所以列表用 contentPadding 让出「状态栏 + 顶栏」的高度，
 * 顶栏自身占位由 [statusBarsPadding] 补偿。
 */
@Composable
private fun PageTopBar(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    onTitleClick: (() -> Unit)?,
    titleClickLabel: String?,
    large: Boolean,
) {
    val height = if (large) LargeTopBarHeight else SmallTopBarHeight
    // 标题点击（仅首页大标题传入）：无按压态，保留无障碍动作标签与按钮角色。
    val titleClickModifier =
        if (onTitleClick != null) {
            Modifier.clickable(
                interactionSource = null,
                indication = null,
                onClickLabel = titleClickLabel,
                role = Role.Button,
                onClick = onTitleClick,
            )
        } else {
            Modifier
        }
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(FreeUI.colors.background)
                .statusBarsPadding()
                .height(height),
    ) {
        // 标题整行居中（产品要求）：返回按钮单独贴左边，标题按整屏宽度居中，
        // 有返回键时给两侧留出同样的空间，避免长标题压到按钮上。
        val sideInset = if (onBack != null) 56.dp else 16.dp
        Column(
            modifier = Modifier.fillMaxSize().then(titleClickModifier).padding(horizontal = sideInset),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FreeText(
                text = title,
                modifier = Modifier.fillMaxWidth(),
                style = if (large) FreeUI.textStyles.pageTitle else FreeUI.textStyles.barTitle,
                color = FreeUI.colors.labelPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            if (!subtitle.isNullOrEmpty()) {
                FreeText(
                    text = subtitle,
                    modifier = Modifier.fillMaxWidth(),
                    style = TextStyle(fontSize = 12.sp),
                    color = FreeUI.colors.labelSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
        if (onBack != null) {
            Box(modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp)) {
                BackButton(onBack)
            }
        }
    }
}

/** 所有设置页共用的骨架：不透明页面 + 铺满的列表 + 浮在顶部的标题栏。 */
@Composable
private fun PageScaffold(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    large: Boolean,
    onTitleClick: (() -> Unit)? = null,
    titleClickLabel: String? = null,
    overlay: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val barHeight = if (large) LargeTopBarHeight else SmallTopBarHeight
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 列表滚动位置用显式保存键：不随页面骨架的源码位置变化，后续拆分页面文件也能恢复。
    // 每个页面各自处在独立的 SaveableStateProvider 作用域内，该键不会跨页冲突；
    // 带下划线前缀，不与自动生成的位置键（三十六进制）重名。
    val listState =
        rememberSaveable(key = "page_list_state", saver = LazyListState.Saver) {
            LazyListState()
        }
    AutoHideTabBarOnScroll(listState)
    Box(modifier = Modifier.fillMaxSize().background(FreeUI.colors.background)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(
                    top = statusTop + barHeight,
                    bottom =
                        FreeTokens.tabBarHeight +
                            FreeTokens.pageHorizontal * 2 +
                            FreeTokens.bottomPadding +
                            navBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(FreeTokens.itemGap),
        ) {
            content()
        }
        PageTopBar(
            title = title,
            subtitle = subtitle,
            onBack = onBack,
            onTitleClick = onTitleClick,
            titleClickLabel = titleClickLabel,
            large = large,
        )
        overlay()
    }
}

/** 滚动多少距离才切换一次底栏显隐：太小会被手指的细微抖动来回触发。 */
private val TabBarScrollThreshold = 8.dp

/**
 * 列表往上滚时收起悬浮底栏，往回滚或回到顶部时放出。
 *
 * 只看第一个可见项的位置变化：手指拖动和惯性滑动都落到同一份 [LazyListState] 上，
 * 不依赖嵌套滚动的正负号约定；位置没变的帧（到顶/到底、布局重排）不算方向，
 * 避免底栏来回闪。累计到 [TabBarScrollThreshold] 才切换，防止轻微抖动反复开关。
 */
@Composable
private fun AutoHideTabBarOnScroll(listState: LazyListState) {
    val tabBar = LocalFreeTabBarVisibility.current ?: return
    val threshold = with(LocalDensity.current) { TabBarScrollThreshold.toPx() }
    LaunchedEffect(listState, tabBar) {
        var lastIndex = listState.firstVisibleItemIndex
        var lastOffset = listState.firstVisibleItemScrollOffset
        var accumulated = 0f
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress,
            )
        }.collect { (index, offset, scrolling) ->
            if (scrolling) {
                // 跨越一项时 offset 会重置，直接将方向视为一次完整阈值，不参考具体数值。
                val step =
                    when {
                        index > lastIndex -> threshold
                        index < lastIndex -> -threshold
                        else -> (offset - lastOffset).toFloat()
                    }
                when {
                    // 回到顶部：后面没有被遮挡的内容，底栏必须回来。
                    index == 0 && offset == 0 -> {
                        accumulated = 0f
                        tabBar.show()
                    }
                    step > 0f -> {
                        accumulated = (accumulated + step).coerceAtMost(threshold)
                        if (accumulated >= threshold) {
                            accumulated = 0f
                            tabBar.hide()
                        }
                    }
                    step < 0f -> {
                        accumulated = (accumulated + step).coerceAtLeast(-threshold)
                        if (accumulated <= -threshold) {
                            accumulated = 0f
                            tabBar.show()
                        }
                    }
                }
            }
            lastIndex = index
            lastOffset = offset
        }
    }
}

/** 设置页骨架：小标题顶栏 + 返回按钮 + 列表页面。 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    /** 是否显示返回箭头：只有一级标签的根页传 false（根页没有上级）；二级页保持默认值，箭头统一由骨架绘制。 */
    showBack: Boolean = true,
    subtitle: String? = null,
    /** 压在列表上方的浮层（例如首页的更新提示）：默认没有。 */
    overlay: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    PageScaffold(
        title = title,
        subtitle = subtitle,
        onBack = if (showBack) onBack else null,
        large = false,
        overlay = overlay,
        content = content,
    )
}

/** 首页骨架：大标题顶栏（无返回按钮）+ 列表页面。 */
@Composable
internal fun HomeScaffold(
    title: String,
    overlay: @Composable () -> Unit = {},
    /** 首页标题点击（仅首页传入）：用于打开重启系统界面确认弹窗。 */
    onTitleClick: (() -> Unit)? = null,
    titleClickLabel: String? = null,
    content: LazyListScope.() -> Unit,
) {
    PageScaffold(
        title = title,
        subtitle = null,
        onBack = null,
        large = true,
        onTitleClick = onTitleClick,
        titleClickLabel = titleClickLabel,
        overlay = overlay,
        content = content,
    )
}

/** 分组容器：一页里的若干行共用一个圆角底板。 */
@Composable
internal fun SettingsGroup(
    modifier: Modifier = Modifier,
    /** 是否绘制卡片底色；嵌在弹窗等已有表面的容器里时关掉，避免多出一层色块。 */
    framed: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (framed) {
        FreeCard(modifier = modifier.fillMaxWidth().padding(horizontal = FreeTokens.pageHorizontal)) {
            Column { content() }
        }
    } else {
        Column(modifier = modifier.fillMaxWidth()) { content() }
    }
}

/** 分组标题。 */
@Composable
internal fun SectionTitle(text: String) {
    FreeCategoryTitle(text = text)
}

/** 行首图标：用模块自己的矢量图，不依赖第三方图标字体。 */
@Composable
internal fun PreferenceIcon(icon: FreeIconSpec, enabled: Boolean = true) {
    FreeIcon(
        spec = icon,
        contentDescription = null,
        modifier = Modifier.size(22.dp),
        tint =
            if (enabled) {
                FreeUI.colors.primary
            } else {
                FreeUI.colors.labelTertiary
            },
    )
}

/** 行首图标：随包分发的 drawable 版本。 */
@Composable
internal fun PreferenceVectorIcon(@androidx.annotation.DrawableRes resId: Int, enabled: Boolean = true) {
    FreeVectorIcon(
        resId = resId,
        contentDescription = null,
        modifier = Modifier.size(22.dp),
        tint =
            if (enabled) {
                FreeUI.colors.primary
            } else {
                FreeUI.colors.labelTertiary
            },
    )
}

/** 返回按钮。 */
@Composable
internal fun BackButton(onBack: () -> Unit) {
    FreeIconButton(onClick = onBack) {
        FreeIcon(
            spec = FreeIcons.ArrowBack,
            contentDescription = stringResource(R.string.back_action),
            modifier = Modifier.size(22.dp),
            tint = FreeUI.colors.labelPrimary,
        )
    }
}

/** 开关行。 */
@Composable
internal fun SwitchPreference(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    startAction: (@Composable () -> Unit)? = null,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        enabled = enabled,
        endActions = {
            FreeSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
            )
        },
    )
}

/** 可点进二级页的行。 */
@Composable
internal fun ArrowPreference(
    title: String,
    summary: String? = null,
    onClick: () -> Unit,
    enabled: Boolean = true,
    startAction: (@Composable () -> Unit)? = null,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        onClick = onClick,
        enabled = enabled,
        showChevron = true,
    )
}

/** 只有文字与可选尾部的行。 */
@Composable
internal fun BasicComponent(
    title: String,
    summary: String? = null,
    startAction: (@Composable () -> Unit)? = null,
    endActions: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        endActions = { endActions?.invoke(this) },
        onClick = onClick,
        enabled = enabled,
    )
}

/** 数值滑条行：标题、说明、滑条与右侧当前值。 */
@Composable
internal fun SliderRow(
    title: String,
    summary: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueText: String,
    icon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    // 数值交给组件的 valueText：自研滑条行按固定宽度排版行尾数值，
    // 拖动时列宽不再随「9 dp」与「200 dp」的宽度差变化，标题列不会重新折行、行高也不会跳。
    FreeSliderRow(
        title = title,
        summary = summary,
        value = value,
        valueRange = valueRange,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueText = valueText,
        startAction = icon,
        enabled = enabled,
    )
}

/**
 * 选项行：点击后由自研组件弹出底部单选面板。
 *
 * 副标题固定显示当前选中的选项，而不是泛泛的说明文字：
 * 这类行的用途是随时确认「当前选中项」；说明文字在需要时可进列表查看。
 */
@Composable
internal fun <T> ListChoicePreference(
    title: String,
    icon: (@Composable () -> Unit)? = null,
    selected: T,
    values: List<T>,
    valueText: @Composable (T) -> String,
    onSelected: (T) -> Unit,
    enabled: Boolean = true,
    /**
     * 是否在标题下再显示一次当前选中项。
     *
     * 右侧值区本已显示当前选中项；对「值本身就很短」的行（如生效位置）重复一次
     * 只是多出一行灰字，这类场景传 false。
     */
    showSummary: Boolean = true,
    /**
     * 标题下的一行说明文字；传了就不再显示选中项（右侧值区本来就有）。
     *
     * 用于「该行作用需要展开解释」的场景，例如手势类选项。
     */
    description: String? = null,
    /** 保留参数：自研列表不画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    val labels = values.map { valueText(it) }
    val selectedIndex = values.indexOf(selected)
    FreeListChoiceRow(
        title = title,
        summary = description ?: if (showSummary) labels.getOrNull(selectedIndex) else null,
        labels = labels,
        selectedIndex = selectedIndex,
        startAction = icon,
        onSelected = { index -> values.getOrNull(index)?.let(onSelected) },
        enabled = enabled,
    )
}

/**
 * 应用行的统一外观：图标 + 名称 + 包名，尾部由调用方决定（已添加勾 / 移除横杠）。
 *
 * 「排除列表」「禁用浮窗」「自动贴边」「状态滚动过滤」「气泡通知」「小窗场景排除」
 * 这些页面的应用列表都走这一套，避免每处各画一种图标尺寸或标记样式。
 */
@Composable
internal fun AppEntryRow(
    title: String,
    packageName: String,
    entry: SelectableEntry? = null,
    /** 没有 SelectableEntry 时（例如分身）直接给图标。 */
    icon: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    added: Boolean = false,
    /** 已选中时的尾部标记：默认一个蓝色对勾；选中列表需显示「移除」时传 false 并给 [trailing]。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    BasicComponent(
        title = title,
        summary = packageName,
        startAction = icon ?: { AppEntryIcon(entry) },
        endActions =
            when {
                trailing != null -> {
                    { trailing() }
                }
                added -> {
                    { AppEntryAddedMark() }
                }
                else -> null
            },
        onClick = onClick,
        enabled = enabled,
    )
}


/** 应用图标：列表里统一 32dp，右侧留 6dp 与文字隔开。 */
@Composable
internal fun AppEntryIcon(entry: SelectableEntry?) {
    if (entry == null) return
    Image(
        bitmap = entry.glyph.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp).size(32.dp).clip(AppEntryIconShape),
    )
}

/** 位图图标（分身等场景）：与 [AppEntryIcon] 同一尺寸、留白与圆角。 */
@Composable
internal fun AppEntryBitmapIcon(bitmap: android.graphics.Bitmap?) {
    if (bitmap == null) return
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp).size(32.dp).clip(AppEntryIconShape),
    )
}

/** 已经加入名单的标记：蓝色对勾，所有选择列表共用。 */
@Composable
internal fun AppEntryAddedMark() {
    FreeIcon(
        spec = FreeIcons.Check,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = FreeUI.colors.primary,
    )
}

/**
 * 名单里的「移除」按钮：统一为 32dp 点击区 + 20dp 灰色横杠，不用红底圆钮。
 *
 * 排除列表、滚动通知的过滤列表、气泡通知、底角应用这批页面的移除按钮全部走这一处。
 */
@Composable
internal fun AppEntryRemoveButton(
    contentDescription: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(32.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) {
        FreeIcon(
            spec = FreeIcons.Remove,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp),
            tint = FreeUI.colors.labelSecondary,
        )
    }
}

/**
 * 系统 / 版本不支持提示行：沿用设置行的图标 + 标题 + 说明布局，标题用错误色突出。
 * 直接放在所在 SettingsGroup 的最前面，跟着分组一起滚动。
 */
@Composable
internal fun SupportNoticeRow(
    title: String,
    summary: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FreeIcon(
            spec = FreeIcons.Info,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = FreeUI.colors.error,
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            FreeText(text = title, style = FreeUI.textStyles.rowTitle, color = FreeUI.colors.error)
            Spacer(Modifier.height(2.dp))
            FreeText(
                text = summary,
                style = FreeUI.textStyles.bodyS,
                color = FreeUI.colors.labelSecondary,
            )
        }
    }
}

/**
 * 自研界面组件集中的行与分组：分组容器、分组小标题、通用设置行、圆形图标按钮。
 *
 * 组件集不依赖任何第三方 UI 库，按类别分放在同包的 `FreeKit.kt` 与 `FreeIcons.kt` 中：
 * 开关、滑条、选项行、输入框、底部选择面板、提示对话框各自成文件。
 * 颜色与字号全部取自 [FreeUI]，组件自身只负责布局与交互。
 * 行与行之间不画分隔线（产品约定）；分组容器不画卡片底色，分组只靠间距与行距区分。
 */

/**
 * 分组容器：只负责纵向排列，不画卡片底色。
 *
 * 卡片底色在浅色主题下与页面同色、在深色主题下明显分层，两套主题的观感不一致；
 * 分组只靠间距与行距区分，页面左右留白由调用方提供。
 */
@Composable
internal fun FreeCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = modifier.fillMaxWidth(), content = content)
}

/** 分组小标题：贴在卡片上方的一行说明。 */
@Composable
internal fun FreeCategoryTitle(text: String) {
    FreeText(
        text = text,
        style = FreeUI.textStyles.bodyS,
        color = FreeUI.colors.labelSecondary,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 32.dp, top = 16.dp, bottom = 8.dp),
    )
}

/**
 * 通用设置行：左侧图标、标题与说明，右侧自定义内容或箭头。
 *
 * [onClick] 为空时整行不可点（只读信息行）；[showChevron] 只在可点行上画箭头。
 */
@Composable
internal fun FreeRow(
    title: String,
    summary: String? = null,
    startAction: (@Composable () -> Unit)? = null,
    endActions: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    showChevron: Boolean = false,
) {
    val colors = FreeUI.colors
    val titleColor = if (enabled) colors.labelPrimary else colors.disabledNeutral
    val summaryColor = if (enabled) colors.labelSecondary else colors.disabledNeutral
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 自绘按下态：一层很淡的主色，长按时不会整块变暗。
    val pressedColor by animateColorAsState(
        targetValue =
            if (pressed && enabled && onClick != null) {
                colors.primary.copy(alpha = 0.06f)
            } else {
                Color.Transparent
            },
        label = "free-row-press",
    )
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(pressedColor)
                .then(
                    if (onClick != null && enabled) {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = null,
                        ) { onClick() }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (startAction != null) {
            // 图标盒宽度等于图形本身：左侧可见留白才和右侧控件边缘一致。
            Box(
                modifier = Modifier.size(width = 22.dp, height = 38.dp),
                contentAlignment = Alignment.Center,
            ) {
                startAction()
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            FreeText(text = title, style = FreeUI.textStyles.rowTitle, color = titleColor)
            if (!summary.isNullOrEmpty()) {
                Spacer(Modifier.height(2.dp))
                FreeText(text = summary, style = FreeUI.textStyles.bodyS, color = summaryColor)
            }
        }
        if (endActions != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                endActions()
            }
        }
        if (showChevron) {
            FreeIcon(
                spec = FreeIcons.ChevronRight,
                contentDescription = null,
                modifier = Modifier.padding(start = 4.dp).size(20.dp),
                tint = colors.labelTertiary,
            )
        }
    }
}

/** 圆形图标按钮：返回箭头等。 */
@Composable
internal fun FreeIconButton(onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressedColor by animateColorAsState(
        targetValue = if (pressed) FreeUI.colors.labelPrimary.copy(alpha = 0.06f) else Color.Transparent,
        label = "free-icon-press",
    )
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(pressedColor)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * 自研界面组件集中的选项行：在设置行右侧显示当前值，点击后弹出底部单选面板。
 *
 * 选项与选中回调由调用方提供，面板的开合状态由选项行自己持有。
 */

/**
 * 选项行：右侧显示当前值，点击弹出底部单选面板。
 */
@Composable
internal fun FreeListChoiceRow(
    title: String,
    summary: String?,
    labels: List<String>,
    selectedIndex: Int,
    startAction: (@Composable () -> Unit)? = null,
    onSelected: (Int) -> Unit,
    enabled: Boolean = true,
) {
    var sheetOpen by remember { mutableStateOf(false) }
    val colors = FreeUI.colors
    val haptics = LocalHapticFeedback.current
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        onClick = if (enabled) {
            {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                sheetOpen = true
            }
        } else {
            null
        },
        enabled = enabled,
        showChevron = true,
        endActions = {
            FreeText(
                text = labels.getOrNull(selectedIndex).orEmpty(),
                style = FreeUI.textStyles.bodyS,
                color = if (enabled) colors.labelSecondary else colors.disabledNeutral,
                maxLines = 1,
            )
        },
    )
    FreeBottomSheet(
        show = sheetOpen,
        title = title,
        onDismissRequest = { sheetOpen = false },
    ) {
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                FreeRow(
                    title = label,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        sheetOpen = false
                        onSelected(index)
                    },
                    // 勾选放右侧：选项文字左对齐，选中项也不会把标题挤到一边。
                    endActions = {
                        if (selected) {
                            FreeIcon(
                                spec = FreeIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = colors.primary,
                            )
                        }
                    },
                )
            }
        }
    }
}

/**
 * 自研界面组件集中的开关：放在设置行右侧的胶囊开关。
 *
 * 轨道与圆钮由 [FreeSwitch] 直接绘制，触感反馈在开关内部触发，调用方只接收开关回调。
 */

/** 开关：52dp 胶囊 + 白色圆钮。 */
@Composable
internal fun FreeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val colors = FreeUI.colors
    val haptics = LocalHapticFeedback.current
    // 禁用但处于开启态时保留少量主色，以标识「原本处于开启态」。
    val trackColor =
        when {
            checked && enabled -> colors.primary
            checked -> colors.primary.copy(alpha = 0.35f)
            else -> colors.switchOff
        }
    val knobOffset by animateDpAsState(targetValue = if (checked) 20.dp else 0.dp, label = "free-switch")
    Box(
        modifier =
            Modifier
                .size(width = 52.dp, height = 32.dp)
                .clip(CircleShape)
                .background(trackColor)
                .then(
                    if (enabled) {
                        Modifier.clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onCheckedChange(!checked)
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(2.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .offset(x = knobOffset)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.White),
        )
    }
}

/**
 * 自研界面组件集中的文本输入框。
 *
 * 基于 BasicTextField 绘制圆角浅底与占位文字，颜色与字号取自 [FreeUI]。
 */

/** 搜索 / 文本输入框：圆角浅底，空值时显示占位文字。 */
@Composable
internal fun FreeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
) {
    val colors = FreeUI.colors
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.separator),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = FreeUI.textStyles.bodyM.copy(color = colors.labelPrimary),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            decorationBox = { innerTextField ->
                Box(modifier = Modifier.fillMaxWidth()) {
                    innerTextField()
                    if (value.isEmpty()) {
                        FreeText(
                            text = label,
                            style = FreeUI.textStyles.bodyM,
                            color = colors.labelSecondary,
                            maxLines = 1,
                        )
                    }
                }
            },
        )
    }
}

/**
 * 自研界面组件集中的滑条：标题与说明在上、滑条在下的设置行，以及它使用的自绘滑条。
 *
 * 拖动期间临时收起悬浮底栏，松手后恢复；填充比例与档位触感反馈的规则见 [FreeSliderBar]。
 */

/**
 * 数值滑条行：标题与说明在上，滑条在下，右侧固定宽度显示当前值。
 *
 * 数值区固定 72dp：值的字符串长度会变（「9 dp」与「200 dp」），交给标题列自适应会让
 * 说明文字来回折行、整页高度跳动。
 */
@Composable
internal fun FreeSliderRow(
    title: String,
    summary: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueText: String,
    startAction: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    val colors = FreeUI.colors
    val titleColor = if (enabled) colors.labelPrimary else colors.disabledNeutral
    val summaryColor = if (enabled) colors.labelSecondary else colors.disabledNeutral
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (startAction != null) {
                Box(
                    modifier = Modifier.size(width = 22.dp, height = 38.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    startAction()
                }
                Spacer(Modifier.width(14.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                FreeText(text = title, style = FreeUI.textStyles.rowTitle, color = titleColor)
                if (!summary.isNullOrEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    FreeText(text = summary, style = FreeUI.textStyles.bodyS, color = summaryColor)
                }
            }
            Box(modifier = Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
                FreeText(
                    text = valueText,
                    style = FreeUI.textStyles.bodyS,
                    color = if (enabled) colors.labelSecondary else colors.disabledNeutral,
                    maxLines = 1,
                    textAlign = TextAlign.End,
                )
            }
        }
        FreeSliderBar(
            value = value,
            valueRange = valueRange,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            enabled = enabled,
        )
    }
}

/**
 * 自绘滑条：纯轨道进度条，不单独画把手，填充长度代表当前值。
 *
 * 不直接用 Material3 的 Slider：新版把把手画成竖条、轨道中间留缝，和设置页的观感对不上。
 * 轨道高 18dp，点按与拖动都能改值，禁用态整条转灰且不响应触摸。
 */
@Composable
private fun FreeSliderBar(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    enabled: Boolean,
) {
    val colors = FreeUI.colors
    val activeColor = if (enabled) colors.primary else colors.disabledNeutral
    val inactiveColor = colors.switchOff
    val min = valueRange.start
    val max = valueRange.endInclusive
    var widthPx by remember { mutableFloatStateOf(1f) }
    val haptics = LocalHapticFeedback.current
    // 拖动滑条时临时收起悬浮底栏：底部两条滑杆贴着导航栏，不收起会被遮挡。
    val tabBar = LocalFreeTabBarVisibility.current
    var tabBarWasHidden by remember { mutableStateOf(false) }
    var lastTick by remember { mutableIntStateOf(Int.MIN_VALUE) }
    // 按「第几档 / 总档数」计算比例：最小值也占一格，最大值正好铺满，不会留下未填充的余量。
    val fraction = if (max > min) ((value - min + 1f) / (max - min + 1f)).coerceIn(0f, 1f) else 0f

    fun valueAt(x: Float): Float =
        if (max > min) (min + (max - min) * (x / widthPx).coerceIn(0f, 1f)) else min

    // 每跨过一个整数刻度触发一次轻触反馈：连续拖动时按格给出反馈。
    fun emit(raw: Float) {
        onValueChange(raw)
        val tick = raw.roundToInt()
        if (tick != lastTick) {
            lastTick = tick
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Canvas(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(enabled, min, max) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset -> emit(valueAt(offset.x)) }
                }
                .pointerInput(enabled, min, max) {
                    if (!enabled) return@pointerInput
                    detectDragGestures(
                        onDragStart = { offset ->
                            tabBarWasHidden = tabBar?.hidden ?: false
                            tabBar?.hide()
                            emit(valueAt(offset.x))
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            emit(valueAt(change.position.x))
                        },
                        onDragEnd = {
                            if (!tabBarWasHidden) tabBar?.show()
                            onValueChangeFinished()
                        },
                        onDragCancel = {
                            if (!tabBarWasHidden) tabBar?.show()
                            onValueChangeFinished()
                        },
                    )
                },
    ) {
        val centerY = size.height / 2f
        // 纯轨道进度条：没有浮钮，填充就代表当前值，手指可以直接拖整条。
        val trackHeight = 18.dp.toPx()
        val trackRadius = trackHeight / 2f
        // 整条轨道不拆分；填充长度按「第几档 / 总档数」计算，满量程填满，取最小值时仍占一格。
        drawRoundRect(
            color = inactiveColor,
            topLeft = Offset(0f, centerY - trackHeight / 2f),
            size = Size(size.width, trackHeight),
            cornerRadius = CornerRadius(trackRadius),
        )
        if (fraction > 0f) {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(size.width * fraction, trackHeight),
                cornerRadius = CornerRadius(trackRadius),
            )
        }
    }
}

/**
 * 自研界面组件集中的提示对话框：对话框容器与底部按钮条。
 *
 * 对话框容器定义圆角、底色与内边距；压暗与窗口动画沿用平台 Dialog 的默认行为，不做接管。
 */

/**
 * 提示对话框：标题 + 内容 + 按钮条。
 *
 * 内容槽不带水平内边距（与调用方约定一致），标题自带左右 24dp。
 */
@Composable
internal fun FreeAlertDialog(
    show: Boolean,
    title: String?,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!show) return
    val colors = FreeUI.colors
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth(0.9f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(colors.backgroundElevated)
                    .padding(vertical = 24.dp),
        ) {
            if (!title.isNullOrEmpty()) {
                FreeText(
                    text = title,
                    style = FreeUI.textStyles.dialogTitle,
                    color = colors.labelPrimary,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                Spacer(Modifier.height(16.dp))
            }
            content()
        }
    }
}

/** 对话框底部按钮条：左负右正，等宽。 */
@Composable
internal fun FreeDialogButtonBar(
    negativeText: String,
    onNegative: () -> Unit,
    positiveText: String,
    onPositive: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DialogButton(
            text = negativeText,
            color = FreeUI.colors.labelSecondary,
            onClick = onNegative,
            modifier = Modifier.weight(1f),
        )
        DialogButton(
            text = positiveText,
            color = FreeUI.colors.primary,
            onClick = onPositive,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 单个对话框按钮。 */
@Composable
private fun DialogButton(
    text: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressedColor by animateColorAsState(
        targetValue = if (pressed) color.copy(alpha = 0.08f) else Color.Transparent,
        label = "free-dialog-btn-press",
    )
    Box(
        modifier =
            modifier
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(pressedColor)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FreeText(text = text, style = FreeUI.textStyles.bodyM, color = color)
    }
}

/**
 * 自研界面组件集中的底部选择面板：可下滑收起的面板容器及其窗口设置。
 *
 * 面板自带把手与标题，内容槽由调用方提供；遮罩、压暗与进出场动画的取舍见 [FreeBottomSheet]。
 */

/**
 * 底部选择面板：标题 + 内容，顶部圆角，点击面板外关闭。
 *
 * 支持下滑收起：把手与标题这一条可以直接拖；内容区（可滚动列表）滚到顶后继续向下拖动时，
 * 通过嵌套滚动把面板一起带下去；松手时位移超过阈值或速度超过阈值就关闭，否则弹回原位。
 *
 * 遮罩与窗口动画由面板自己接管：[SetupFreeDialogWindow] 关掉平台 Dialog 自带的
 * 压暗层和进出场窗口动画（平台退出动画会让压暗残影多留一小段时间），遮罩改为
 * 绘制在 Compose 里，跟随下滑距离变淡，并在关闭时与面板一起播完退出动画再移除
 * 整个 Dialog 窗口，避免关闭瞬间的压暗残影。
 */
@Composable
internal fun FreeBottomSheet(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FreeUI.colors
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // 面板当前被向下拖动的距离（像素）：0 表示原位。
    val dragOffset = remember { Animatable(0f) }
    // 遮罩总透明度：打开时淡入，关闭时淡出。
    val scrimAlpha = remember { Animatable(0f) }
    // 与平台 Dialog 默认压暗强度一致，关闭平台遮罩后由 Compose 自绘。
    var baseScrimAlpha by remember { mutableFloatStateOf(0.5f) }
    var sheetHeightPx by remember { mutableIntStateOf(0) }
    // show 变 false 后先保留 Dialog 播完退出动画，再移出组合。
    // 初始值跟随 show，首次打开不会晚一帧。
    var composed by remember { mutableStateOf(show) }
    var dismissRequested by remember { mutableStateOf(false) }
    val showState = rememberUpdatedState(show)
    val onDismissState = rememberUpdatedState(onDismissRequest)

    val dismissThreshold = with(density) { 96.dp.toPx() }
    val flingThreshold = with(density) { 900.dp.toPx() }
    val fallbackSlideDistance = with(density) { 600.dp.toPx() }

    LaunchedEffect(show) {
        if (show) {
            composed = true
            dismissRequested = false
            dragOffset.snapTo(0f)
            scrimAlpha.animateTo(1f, tween(durationMillis = 160))
        } else if (composed) {
            try {
                val target = sheetHeightPx.toFloat().takeIf { it > 0f } ?: fallbackSlideDistance
                coroutineScope {
                    launch { dragOffset.animateTo(target, tween(durationMillis = 180)) }
                    launch { scrimAlpha.animateTo(0f, tween(durationMillis = 180)) }
                }
            } finally {
                if (!showState.value) {
                    composed = false
                    dragOffset.snapTo(0f)
                    scrimAlpha.snapTo(0f)
                }
            }
        }
    }

    if (!show && !composed) return

    val requestDismiss: () -> Unit = {
        if (showState.value && !dismissRequested) {
            dismissRequested = true
            onDismissState.value()
        }
    }
    val settleDown: (Float) -> Unit = { velocity ->
        if (showState.value && !dismissRequested) {
            if (dragOffset.value > dismissThreshold || velocity > flingThreshold) {
                requestDismiss()
            } else {
                scope.launch {
                    if (showState.value && !dismissRequested) dragOffset.animateTo(0f)
                }
            }
        }
    }
    val dragBy: (Float) -> Unit = { delta ->
        if (showState.value && !dismissRequested) {
            scope.launch {
                if (showState.value && !dismissRequested) {
                    dragOffset.snapTo((dragOffset.value + delta).coerceAtLeast(0f))
                }
            }
        }
    }

    Dialog(
        onDismissRequest = requestDismiss,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                // 窗口铺到导航栏下面：否则面板底部会露出一条 Dialog 窗口的黑边。
                decorFitsSystemWindows = false,
                // 点击面板外由自绘遮罩处理，避免平台再按窗口范围重复触发。
                dismissOnClickOutside = false,
            ),
    ) {
        SetupFreeDialogWindow { dim ->
            if (dim > 0f && dim != baseScrimAlpha) baseScrimAlpha = dim
        }
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            // 自绘遮罩：跟随下滑距离变淡，并随面板一起淡出。
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            val dragFraction =
                                if (sheetHeightPx > 0) {
                                    (dragOffset.value / sheetHeightPx).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                            alpha =
                                (baseScrimAlpha * scrimAlpha.value * (1f - dragFraction))
                                    .coerceIn(0f, 1f)
                        }
                        .background(Color.Black)
                        .pointerInput(Unit) {
                            detectTapGestures { requestDismiss() }
                        },
            )
            // 内容区是竖向滚动列表：滚到顶后继续向下拖动时，剩余位移交给面板。
            val nested =
                remember(dragOffset) {
                    object : NestedScrollConnection {
                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            if (available.y > 0f && showState.value && !dismissRequested) {
                                scope.launch {
                                    if (showState.value && !dismissRequested) {
                                        dragOffset.snapTo(
                                            (dragOffset.value + available.y).coerceAtLeast(0f),
                                        )
                                    }
                                }
                                return Offset(0f, available.y)
                            }
                            return Offset.Zero
                        }

                        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                            if (showState.value && !dismissRequested) {
                                if (dragOffset.value > dismissThreshold ||
                                    available.y > flingThreshold
                                ) {
                                    requestDismiss()
                                } else {
                                    dragOffset.animateTo(0f)
                                }
                            }
                            return Velocity.Zero
                        }
                    }
                }
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { sheetHeightPx = it.height }
                        .offset { IntOffset(0, dragOffset.value.roundToInt()) }
                        .nestedScroll(nested)
                        // 拦截面板空白处的点击，避免穿透到下层遮罩触发关闭。
                        .pointerInput(Unit) { detectTapGestures { } }
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(colors.backgroundElevated)
                        .navigationBarsPadding(),
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = rememberDraggableState { delta -> dragBy(delta) },
                                onDragStopped = { velocity -> settleDown(velocity) },
                            ),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .padding(top = 8.dp)
                                .align(Alignment.CenterHorizontally)
                                .size(width = 40.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(colors.labelTertiary.copy(alpha = 0.4f)),
                    )
                    FreeText(
                        text = title,
                        style = FreeUI.textStyles.dialogTitle,
                        color = colors.labelPrimary,
                        // 与下方内容里的设置行同一条左边界（设置行的水平内边距是 16dp）。
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    )
                }
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * 接管 Dialog 窗口的压暗与动画：
 * - 关掉平台 FLAG_DIM_BEHIND / dimAmount，压暗改由 Compose 自绘；
 * - 关掉平台窗口进出场动画，避免关闭时窗口淡出把压暗残影拖在屏幕上。
 * 平台原本的 dimAmount 通过回调交回，让自绘遮罩保持原有压暗强度。
 */
@Composable
private fun SetupFreeDialogWindow(onBaseDimAmount: (Float) -> Unit) {
    val view = LocalView.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        val baseDim = window.attributes.dimAmount
        if (baseDim > 0f) onBaseDimAmount(baseDim)
        window.setDimAmount(0f)
        window.setWindowAnimations(0)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }
}
