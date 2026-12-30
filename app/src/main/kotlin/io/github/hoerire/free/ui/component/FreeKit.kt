package io.github.hoerire.free.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.logic.theme.SystemStyleRules
import io.github.hoerire.free.theme.FreeGlass
import io.github.hoerire.free.theme.FreeGlassColors
import io.github.hoerire.free.theme.FreeMotion
import io.github.hoerire.free.theme.FreeShapes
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measured
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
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
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 设置界面的公共部件，全部落在自研组件（FreeKit）与主题令牌（[FreeUI]）的语义上。
 *
 * 页面骨架、分组、行与控件在这里一次性定义，各页面只组合这些部件；
 * 换外观或调间距时不必逐页修改。
 *
 * 设置分组采用 ColorOS 系统设置风格：分组用 [FreeCard] 圆角卡片承载，
 * 页面底色、卡片表面、字号、圆角与按压反馈全部取自主题令牌。
 */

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
    val height = if (large) FreeTokens.topBarLarge else FreeTokens.topBarSmall
    // 标题点击（仅主页大标题传入）：无按压态，保留无障碍动作标签与按钮角色。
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
                    style = FreeUI.textStyles.secondary,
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
    val barHeight = if (large) FreeTokens.topBarLarge else FreeTokens.topBarSmall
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
    /** 压在列表上方的浮层（例如主页的更新提示）：默认没有。 */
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

/** 主页骨架：大标题顶栏（无返回按钮）+ 列表页面。 */
@Composable
internal fun HomeScaffold(
    title: String,
    overlay: @Composable () -> Unit = {},
    /** 主页标题点击（仅主页传入）：用于打开重启系统界面确认弹窗。 */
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
        FreeCard(
            modifier = modifier.fillMaxWidth().padding(horizontal = FreeTokens.pageHorizontal),
            content = content,
        )
    } else {
        Column(modifier = modifier.fillMaxWidth(), content = content)
    }
}

/**
 * 一片分组 = 分组小标题 + 一张系统风格卡片，整体作为列表的一条。
 *
 * 标题与卡片绑定在同一条目内，滚动时不会出现标题留在上一屏、卡片已滑到下一屏的错位；
 * 片与片之间由列表骨架的 itemGap 拉开，片内行间不再绘制分隔线。
 */
@Composable
internal fun SettingsSection(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (title != null) {
            SectionTitle(text = title)
            Spacer(Modifier.height(FreeTokens.itemGap))
        }
        SettingsGroup(modifier = Modifier.fillMaxWidth(), content = content)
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
    titleStyle: TextStyle? = null,
    summaryStyle: TextStyle? = null,
    verticalPadding: Dp = FreeTokens.rowVertical,
) {
    FreeRow(
        title = title,
        summary = summary,
        startAction = startAction,
        endActions = { endActions?.invoke(this) },
        onClick = onClick,
        enabled = enabled,
        titleStyle = titleStyle,
        summaryStyle = summaryStyle,
        verticalPadding = verticalPadding,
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
 * 「排除列表」「禁用浮窗」「状态滚动过滤」「气泡通知」「小窗场景排除」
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
        titleStyle = FreeUI.textStyles.menuItem,
        summaryStyle = FreeUI.textStyles.secondary,
        verticalPadding = FreeTokens.appRowVertical,
    )
}


/** 应用图标：列表里统一 [FreeTokens.appIconSize]，图标与文字间距由行组件统一提供。 */
@Composable
internal fun AppEntryIcon(entry: SelectableEntry?) {
    if (entry == null) return
    Image(
        bitmap = entry.glyph.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.size(FreeTokens.appIconSize).clip(AppEntryIconShape),
    )
}

/** 位图图标（分身等场景）：与 [AppEntryIcon] 同一尺寸与圆角。 */
@Composable
internal fun AppEntryBitmapIcon(bitmap: android.graphics.Bitmap?) {
    if (bitmap == null) return
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.size(FreeTokens.appIconSize).clip(AppEntryIconShape),
    )
}

/** 已经加入名单的标记：蓝色对勾，所有选择列表共用。 */
@Composable
internal fun AppEntryAddedMark() {
    FreeIcon(
        spec = FreeIcons.Check,
        contentDescription = null,
        modifier = Modifier.size(FreeTokens.checkIconSize),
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
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressedColor by animateColorAsState(
        targetValue = if (pressed && enabled) FreeUI.colors.pressed else Color.Transparent,
        animationSpec = tween(FreeMotion.pressMs),
        label = "free-remove-press",
    )
    Box(
        modifier =
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(pressedColor)
                .clickable(
                    interactionSource = interaction,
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
            tint = if (enabled) FreeUI.colors.labelSecondary else FreeUI.colors.disabledNeutral,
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
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = FreeTokens.rowHorizontal, vertical = FreeTokens.rowVertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FreeIcon(
            spec = FreeIcons.Info,
            contentDescription = null,
            modifier = Modifier.size(FreeTokens.iconSize),
            tint = FreeUI.colors.error,
        )
        Spacer(Modifier.width(FreeTokens.rowIconGap))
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
 * 自研界面组件集中的行与分组：分组卡片、分组小标题、通用设置行、圆形图标按钮。
 *
 * 组件集不依赖任何第三方 UI 库，图标在 `FreeIcons.kt`，其余组件都集中在 `FreeKit.kt`。
 * 颜色、字号、圆角与间距全部取自 [FreeUI]/[FreeShapes]/[FreeTokens]，组件自身只负责布局与交互。
 * 设置分组采用系统设置风格：浅灰/纯黑页面上的 12dp 圆角卡片表面，行与行之间不绘制装饰性分隔线。
 */

/**
 * 分组卡片：圆角表面，子项按纵向堆叠。
 *
 * 卡片表面使用 [FreeUI.colors.backgroundElevated]（浅色纯白、深色深灰），与页面底色形成层级；
 * 行与行之间不再绘制装饰性分隔线，仅靠卡片圆角/轻描边与按压反馈区分。子项仍可使用
 * [ColumnScope] 的 `weight`/`align`，页面左右留白由调用方通过 [modifier] 提供。
 */
@Composable
internal fun FreeCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FreeUI.colors
    val shape = RoundedCornerShape(FreeShapes.card)
    Layout(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.backgroundElevated)
                .border(FreeTokens.cardStroke, colors.stroke, shape),
        content = { FreeCardColumnScope.content() },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val parentData = measurables.map { it.parentData }
        val weighted =
            parentData.mapIndexedNotNull { index, data ->
                (data as? FreeColumnWeightData)?.let { index to it }
            }
        val totalWeight = weighted.sumOf { it.second.weight.toDouble() }.toFloat()
        val placeables = arrayOfNulls<Placeable>(measurables.size)
        if (constraints.maxHeight != Constraints.Infinity && totalWeight > 0f) {
            var fixedTotal = 0
            measurables.forEachIndexed { index, measurable ->
                if (parentData[index] is FreeColumnWeightData) return@forEachIndexed
                val placeable = measurable.measure(childConstraints)
                placeables[index] = placeable
                fixedTotal += placeable.height
            }
            val remaining = (constraints.maxHeight - fixedTotal).coerceAtLeast(0)
            weighted.forEach { (index, data) ->
                val share = if (data.fill) (remaining * data.weight / totalWeight).roundToInt() else 0
                placeables[index] =
                    measurables[index].measure(
                        childConstraints.copy(
                            minHeight = share,
                            maxHeight = if (data.fill) share else constraints.maxHeight,
                        ),
                    )
            }
        } else {
            measurables.forEachIndexed { index, measurable ->
                placeables[index] = measurable.measure(childConstraints)
            }
        }
        val resolved = placeables.map { it ?: error("FreeCard child not measured") }
        val naturalHeight = resolved.sumOf { it.height }
        val height = naturalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var top = 0
            resolved.forEachIndexed { index, placeable ->
                val alignment = (parentData[index] as? FreeColumnAlignData)?.alignment
                val x =
                    when (alignment) {
                        Alignment.CenterHorizontally -> ((width - placeable.width) / 2).coerceAtLeast(0)
                        Alignment.End -> (width - placeable.width).coerceAtLeast(0)
                        else -> 0
                    }
                placeable.placeRelative(x, top)
                top += placeable.height
            }
        }
    }
}

/** FreeCard 的子项父数据：weight 与 align，语义与 ColumnScope 一致。 */
private class FreeColumnWeightData(val weight: Float, val fill: Boolean) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this
}

private class FreeColumnAlignData(val alignment: Alignment.Horizontal) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this
}

private object FreeCardColumnScope : ColumnScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier =
        this.then(FreeColumnWeightData(weight, fill))

    override fun Modifier.align(alignment: Alignment.Horizontal): Modifier =
        this.then(FreeColumnAlignData(alignment))

    override fun Modifier.alignBy(alignmentLine: VerticalAlignmentLine): Modifier = this

    override fun Modifier.alignBy(alignmentLineBlock: (Measured) -> Int): Modifier = this
}

/** 分组小标题：贴在卡片上方的一行说明，左边界与卡片内行文字对齐。 */
@Composable
internal fun FreeCategoryTitle(text: String) {
    FreeText(
        text = text,
        style = FreeUI.textStyles.sectionTitle,
        color = FreeUI.colors.labelSecondary,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    start = FreeTokens.sectionTitleStart,
                    top = FreeTokens.sectionTitleTop,
                    bottom = FreeTokens.sectionTitleBottom,
                ),
    )
}

/**
 * 通用设置行：左侧图标、标题与说明，右侧自定义内容或箭头。
 *
 * [onClick] 为空时整行不可点（只读信息行）；[showChevron] 只在可点行上画箭头。
 * 行高按系统菜单尺度收口（最小 48dp、上下 10dp 内边距）；按压反馈为低透明度中性叠加。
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
    titleStyle: TextStyle? = null,
    summaryStyle: TextStyle? = null,
    modifier: Modifier = Modifier,
    minHeight: Dp = FreeTokens.rowMinHeight,
    verticalPadding: Dp = FreeTokens.rowVertical,
) {
    val colors = FreeUI.colors
    val titleColor = if (enabled) colors.labelPrimary else colors.disabledNeutral
    val summaryColor = if (enabled) colors.labelSecondary else colors.disabledNeutral
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 自绘按下态：低透明度中性叠加，配合 120ms 过渡，长按不会整块变暗。
    val pressedColor by animateColorAsState(
        targetValue = if (pressed && enabled && onClick != null) colors.pressed else Color.Transparent,
        animationSpec = tween(FreeMotion.pressMs),
        label = "free-row-press",
    )
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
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
                .padding(horizontal = FreeTokens.rowHorizontal, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (startAction != null) {
            Box(
                modifier =
                    Modifier
                        .height(FreeTokens.rowIconBoxHeight)
                        .graphicsLayer { alpha = if (enabled) 1f else 0.45f },
                contentAlignment = Alignment.Center,
            ) {
                startAction()
            }
            Spacer(Modifier.width(FreeTokens.rowIconGap))
        }
        Column(modifier = Modifier.weight(1f)) {
            FreeText(
                text = title,
                style = titleStyle ?: FreeUI.textStyles.rowTitle,
                color = titleColor,
            )
            if (!summary.isNullOrEmpty()) {
                Spacer(Modifier.height(2.dp))
                FreeText(
                    text = summary,
                    style = summaryStyle ?: FreeUI.textStyles.bodyS,
                    color = summaryColor,
                )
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
                modifier = Modifier.padding(start = 4.dp).size(18.dp),
                tint = colors.labelTertiary,
            )
        }
    }
}

/** 圆形图标按钮：返回箭头等；48dp 触控热区 + 中性按压反馈，无额外底板/阴影。 */
@Composable
internal fun FreeIconButton(onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressedColor by animateColorAsState(
        targetValue = if (pressed) FreeUI.colors.pressed else Color.Transparent,
        animationSpec = tween(FreeMotion.pressMs),
        label = "free-icon-press",
    )
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(pressedColor)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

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
                                modifier = Modifier.size(FreeTokens.checkIconSize),
                                tint = colors.primary,
                            )
                        }
                    },
                    titleStyle = FreeUI.textStyles.menuItem,
                    minHeight = FreeTokens.menuItemHeight,
                )
            }
        }
    }
}

/** 开关：44×24dp 系统胶囊 + 20dp 白色圆钮，44×36dp 触控区。 */
@Composable
internal fun FreeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    val colors = FreeUI.colors
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    // 禁用但处于开启态时保留少量主色，以标识「原本处于开启态」。
    val trackColor =
        when {
            checked && enabled -> colors.primary
            checked -> colors.primary.copy(alpha = 0.35f)
            else -> colors.switchOff
        }
    val knobTravel = FreeTokens.switchWidth - FreeTokens.switchHeight
    val knobOffset by
        animateDpAsState(
            targetValue = if (checked) knobTravel else 0.dp,
            animationSpec = tween(FreeMotion.pressMs),
            label = "free-switch",
        )
    Box(
        modifier =
            Modifier
                .size(width = FreeTokens.switchTouch, height = FreeTokens.switchTouchHeight)
                .clip(CircleShape)
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Switch,
                    interactionSource = interaction,
                    indication = null,
                ) { next ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onCheckedChange(next)
                },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(width = FreeTokens.switchWidth, height = FreeTokens.switchHeight)
                    .clip(CircleShape)
                    .background(trackColor)
                    .padding(2.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .offset(x = knobOffset)
                        .size(FreeTokens.switchKnob)
                        .clip(CircleShape)
                        .background(Color.White),
            )
        }
    }
}

/** 搜索框清除按钮的 × 图标。 */
private val SearchClearIconSpec = FreeIconSpec {
    line(6f, 6f, 18f, 18f)
    line(18f, 6f, 6f, 18f)
}

/**
 * 搜索 / 文本输入框：44dp 高、12dp 圆角、中性填充底。
 *
 * [leadingIcon] 非空时在框内左侧显示 18dp 线条图标；已有输入时右侧显示 36dp 触控区的
 * 清除按钮（点击回传空字符串），占位与输入文字统一 15sp。
 */
@Composable
internal fun FreeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    leadingIcon: FreeIconSpec? = null,
) {
    val colors = FreeUI.colors
    val interaction = remember { MutableInteractionSource() }
    val clearPressed by interaction.collectIsPressedAsState()
    val clearPressedColor by animateColorAsState(
        targetValue = if (clearPressed) colors.pressed else Color.Transparent,
        animationSpec = tween(FreeMotion.pressMs),
        label = "free-search-clear",
    )
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(FreeTokens.fieldHeight)
                .clip(RoundedCornerShape(FreeShapes.field))
                .background(colors.surfaceInset),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = if (value.isNotEmpty()) 4.dp else 12.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                FreeIcon(
                    spec = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(FreeTokens.searchIconSize),
                    tint = colors.labelSecondary,
                )
                Spacer(Modifier.width(FreeTokens.searchIconGap))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = FreeUI.textStyles.bodyM.copy(color = colors.labelPrimary),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier.weight(1f),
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
            if (value.isNotEmpty()) {
                Box(
                    modifier =
                        Modifier
                            .size(FreeTokens.searchClearTouch)
                            .clip(CircleShape)
                            .background(clearPressedColor)
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = { onValueChange("") },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    FreeIcon(
                        spec = SearchClearIconSpec,
                        contentDescription = stringResource(R.string.search_clear_action),
                        modifier = Modifier.size(FreeTokens.searchClearIcon),
                        tint = colors.labelSecondary,
                    )
                }
            }
        }
    }
}

/**
 * 数值滑条行：标题与说明在上，滑条在下，右侧固定宽度显示当前值。
 *
 * 数值区固定宽度（[FreeTokens.sliderValueWidth]）：值的字符串长度会变（「9 dp」与「200 dp」），
 * 交给标题列自适应会让说明文字来回折行、整页高度跳动。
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
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = FreeTokens.rowHorizontal, vertical = FreeTokens.sliderVertical),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (startAction != null) {
                Box(
                    modifier = Modifier.height(FreeTokens.rowIconBoxHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    startAction()
                }
                Spacer(Modifier.width(FreeTokens.rowIconGap))
            }
            Column(modifier = Modifier.weight(1f)) {
                FreeText(text = title, style = FreeUI.textStyles.rowTitle, color = titleColor)
                if (!summary.isNullOrEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    FreeText(text = summary, style = FreeUI.textStyles.bodyS, color = summaryColor)
                }
            }
            Box(modifier = Modifier.width(FreeTokens.sliderValueWidth), contentAlignment = Alignment.CenterEnd) {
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
 * 自绘滑条：8dp 细轨道 + 16dp 白色圆钮，填充长度代表当前值。
 *
 * 不直接用 Material3 的 Slider：自研轨道与圆钮能严格套用系统蓝/中性色令牌。
 * 触控区高 [FreeTokens.sliderTouch]，点按与拖动都能改值，禁用态整条转灰且不响应触摸。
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
    val density = LocalDensity.current
    val thumbRadiusPx = with(density) { FreeTokens.sliderThumb.toPx() / 2f }
    // 拖动滑条时临时收起悬浮底栏：底部两条滑杆贴着导航栏，不收起会被遮挡。
    val tabBar = LocalFreeTabBarVisibility.current
    var tabBarWasHidden by remember { mutableStateOf(false) }
    var lastTick by remember { mutableIntStateOf(Int.MIN_VALUE) }
    // 按「第几档 / 总档数」计算比例：最小值也占一格，最大值正好铺满，不会留下未填充的余量。
    val fraction = if (max > min) ((value - min + 1f) / (max - min + 1f)).coerceIn(0f, 1f) else 0f

    fun valueAt(x: Float): Float {
        if (max <= min) return min
        val trackWidth = (widthPx - thumbRadiusPx * 2f).coerceAtLeast(1f)
        val fractionX = ((x - thumbRadiusPx) / trackWidth).coerceIn(0f, 1f)
        return min + (max - min) * fractionX
    }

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
                .height(FreeTokens.sliderTouch)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(enabled, min, max, thumbRadiusPx) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        emit(valueAt(offset.x))
                        onValueChangeFinished()
                    }
                }
                .pointerInput(enabled, min, max, thumbRadiusPx) {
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
        val trackHeight = FreeTokens.sliderTrack.toPx()
        val radius = FreeTokens.sliderThumb.toPx() / 2f
        val trackStart = radius
        val trackWidth = (size.width - radius * 2f).coerceAtLeast(1f)
        drawRoundRect(
            color = inactiveColor,
            topLeft = Offset(trackStart, centerY - trackHeight / 2f),
            size = Size(trackWidth, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f),
        )
        if (fraction > 0f) {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(trackStart, centerY - trackHeight / 2f),
                size = Size(trackWidth * fraction, trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2f),
            )
        }
        val thumbX = trackStart + trackWidth * fraction
        val shadowOffset = 1.dp.toPx() * 0.5f
        drawCircle(
            color = Color.Black.copy(alpha = 0.18f),
            radius = radius + 1.dp.toPx() * 0.5f,
            center = Offset(thumbX, centerY + shadowOffset),
        )
        drawCircle(
            color = Color.White,
            radius = radius,
            center = Offset(thumbX, centerY),
        )
        // 细描边让白色圆钮在浅色卡片上也有清晰轮廓（与系统滑条一致）。
        val ringWidth = 0.75.dp.toPx()
        drawCircle(
            color = colors.stroke,
            radius = (radius - ringWidth / 2f).coerceAtLeast(0f),
            center = Offset(thumbX, centerY),
            style = Stroke(width = ringWidth),
        )
    }
}

/**
 * 提示对话框：标题 + 内容 + 按钮条。
 *
 * 内容槽不带水平内边距（与调用方约定一致），标题自带左右 16dp；圆角 20dp、内边距 18dp。
 * 更新弹窗（UpdateOverlay）与重启确认弹窗（ControlScopeRestartDialog）共用本组件。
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
    val glass = FreeGlass.colors
    val dialogNoise = rememberFrostNoiseBrush()
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val shape = RoundedCornerShape(FreeShapes.dialog)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth(0.9f)
                    .shadow(
                        elevation = FreeTokens.sheetElevation,
                        shape = shape,
                        clip = false,
                    )
                    .clip(shape)
                    .dialogGlassSurface(glass, dialogNoise)
                    .padding(vertical = FreeTokens.dialogVerticalPadding),
        ) {
            if (!title.isNullOrEmpty()) {
                FreeText(
                    text = title,
                    style = FreeUI.textStyles.dialogTitle,
                    color = colors.labelPrimary,
                    modifier = Modifier.padding(horizontal = FreeTokens.pageHorizontal),
                )
                Spacer(Modifier.height(10.dp))
            }
            content()
        }
    }
}

/** 对话框底部按钮条：左负右正等宽按钮，按钮高 44dp（上方不再绘制分隔线）。 */
@Composable
internal fun FreeDialogButtonBar(
    negativeText: String,
    onNegative: () -> Unit,
    positiveText: String,
    onPositive: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = FreeTokens.dialogButtonBarTop)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
        animationSpec = tween(FreeMotion.pressMs),
        label = "free-dialog-btn-press",
    )
    Box(
        modifier =
            modifier
                .height(FreeTokens.dialogButtonHeight)
                .clip(RoundedCornerShape(FreeShapes.button))
                .background(pressedColor)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FreeText(
            text = text,
            style = FreeUI.textStyles.bodyM,
            color = color,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 底部弹层近不透明磨砂玻璃表面：浅/深 93%/92% 中性表面（对齐后台管理无模糊兜底参数）+
 * 10% 磨砂补偿（等效约 0.938/0.928）+ 顶部柔光/底部微暗 + 极轻细噪点 + 0.75dp 渐变内描边，
 * 顶部 24dp 圆角，既保留磨砂玻璃层次，又不透出下层页面文字/导航栏造成重影。
 *
 * 外层已按顶部圆角裁剪；使用 [Path] 画出仅顶部圆角的玻璃轮廓，底部贴屏幕边缘不额外描边。
 */
private fun Modifier.sheetGlassSurface(glass: FreeGlassColors, noise: Brush?): Modifier =
    drawWithCache {
        val width = size.width
        val height = size.height
        val cornerPx = FreeShapes.sheet.toPx()
        val strokePx = FreeGlass.strokeWidth.toPx().coerceAtLeast(1f)
        val inset = strokePx / 2f
        val shapePath =
            Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(0f, 0f, width, height),
                        topLeft = CornerRadius(cornerPx),
                        topRight = CornerRadius(cornerPx),
                        bottomRight = CornerRadius.Zero,
                        bottomLeft = CornerRadius.Zero,
                    ),
                )
            }
        val innerCorner = (cornerPx - inset).coerceAtLeast(0f)
        val borderPath =
            Path().apply {
                addRoundRect(
                    RoundRect(
                        rect =
                            Rect(
                                inset,
                                inset,
                                (width - inset).coerceAtLeast(inset),
                                (height - inset).coerceAtLeast(inset),
                            ),
                        topLeft = CornerRadius(innerCorner),
                        topRight = CornerRadius(innerCorner),
                        bottomRight = CornerRadius.Zero,
                        bottomLeft = CornerRadius.Zero,
                    ),
                )
            }
        val borderBrush =
            Brush.verticalGradient(
                colors = listOf(glass.strokeTop, glass.strokeBottom),
                startY = 0f,
                endY = height,
            )
        val topSheen =
            Brush.verticalGradient(
                colors = listOf(glass.sheenTop, glass.sheenTop.copy(alpha = 0f)),
                startY = 0f,
                endY = height * 0.50f,
            )
        val bottomSheen =
            Brush.verticalGradient(
                colors = listOf(glass.sheenBottom.copy(alpha = 0f), glass.sheenBottom),
                startY = height * 0.70f,
                endY = height,
            )
        val noiseAlpha = glass.noiseAlpha / 255f * SystemStyleRules.Glass.SHEET_NOISE_SCALE
        onDrawBehind {
            drawPath(shapePath, glass.surface)
            if (glass.frost.alpha > 0f) drawPath(shapePath, glass.frost)
            clipPath(shapePath) {
                drawRect(brush = topSheen, size = Size(width, height))
                drawRect(brush = bottomSheen, size = Size(width, height))
                if (noise != null) {
                    drawRect(brush = noise, size = Size(width, height), alpha = noiseAlpha)
                }
            }
            drawPath(borderPath, borderBrush, style = Stroke(width = strokePx))
        }
    }

/**
 * 对话框近不透明磨砂玻璃表面：与底部弹层/后台管理同源（浅 93% #F5F6F8 / 深 92% #1E1E20 +
 * 10% 磨砂补偿、顶部柔光/底部微暗、极轻细噪点、0.75dp 渐变内描边），四角统一 20dp 圆角。
 *
 * 更新弹窗与重启确认弹窗共用；外层配 4dp 柔和阴影，保证正文/标题/按钮清晰、不透底重影。
 */
private fun Modifier.dialogGlassSurface(glass: FreeGlassColors, noise: Brush?): Modifier =
    drawWithCache {
        val width = size.width
        val height = size.height
        val cornerPx = FreeShapes.dialog.toPx()
        val strokePx = FreeGlass.strokeWidth.toPx().coerceAtLeast(1f)
        val inset = strokePx / 2f
        val shapePath =
            Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(0f, 0f, width, height),
                        topLeft = CornerRadius(cornerPx),
                        topRight = CornerRadius(cornerPx),
                        bottomRight = CornerRadius(cornerPx),
                        bottomLeft = CornerRadius(cornerPx),
                    ),
                )
            }
        val innerCorner = (cornerPx - inset).coerceAtLeast(0f)
        val borderPath =
            Path().apply {
                addRoundRect(
                    RoundRect(
                        rect =
                            Rect(
                                inset,
                                inset,
                                (width - inset).coerceAtLeast(inset),
                                (height - inset).coerceAtLeast(inset),
                            ),
                        topLeft = CornerRadius(innerCorner),
                        topRight = CornerRadius(innerCorner),
                        bottomRight = CornerRadius(innerCorner),
                        bottomLeft = CornerRadius(innerCorner),
                    ),
                )
            }
        val borderBrush =
            Brush.verticalGradient(
                colors = listOf(glass.strokeTop, glass.strokeBottom),
                startY = 0f,
                endY = height,
            )
        val topSheen =
            Brush.verticalGradient(
                colors = listOf(glass.sheenTop, glass.sheenTop.copy(alpha = 0f)),
                startY = 0f,
                endY = height * 0.50f,
            )
        val bottomSheen =
            Brush.verticalGradient(
                colors = listOf(glass.sheenBottom.copy(alpha = 0f), glass.sheenBottom),
                startY = height * 0.70f,
                endY = height,
            )
        val noiseAlpha = glass.noiseAlpha / 255f * SystemStyleRules.Glass.SHEET_NOISE_SCALE
        onDrawBehind {
            drawPath(shapePath, glass.surface)
            if (glass.frost.alpha > 0f) drawPath(shapePath, glass.frost)
            clipPath(shapePath) {
                drawRect(brush = topSheen, size = Size(width, height))
                drawRect(brush = bottomSheen, size = Size(width, height))
                if (noise != null) {
                    drawRect(brush = noise, size = Size(width, height), alpha = noiseAlpha)
                }
            }
            drawPath(borderPath, borderBrush, style = Stroke(width = strokePx))
        }
    }

/** 生成底部弹层用的低 alpha 明暗噪点画刷（96px tile，同后台管理种子；失败时返回 null）。 */
@Composable
private fun rememberFrostNoiseBrush(): Brush? =
    remember {
        runCatching {
            val tile = SystemStyleRules.Glass.NOISE_TILE_PX
            val pixels = IntArray(tile * tile)
            val random = java.util.Random(SystemStyleRules.Glass.NOISE_SEED.toLong())
            for (index in pixels.indices) {
                val alpha = random.nextInt(SystemStyleRules.Glass.NOISE_MAX_ALPHA)
                if (alpha == 0) continue
                val tone = if (random.nextBoolean()) 0xFFFFFF else 0x000000
                pixels[index] = (alpha shl 24) or tone
            }
            val bitmap = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, tile, 0, 0, tile, tile)
            val shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            ShaderBrush(shader)
        }.getOrNull()
    }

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
    // 遮罩基准透明度：取克制值，若平台 Dialog 默认压暗更弱则沿用平台值。
    var baseScrimAlpha by remember { mutableFloatStateOf(SystemStyleRules.Scrim.SHEET_SCRIM_ALPHA) }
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

    val glass = FreeGlass.colors
    val sheetNoise = rememberFrostNoiseBrush()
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
            if (dim > 0f) {
                val capped = minOf(dim, SystemStyleRules.Scrim.SHEET_SCRIM_ALPHA)
                if (capped != baseScrimAlpha) baseScrimAlpha = capped
            }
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
            val sheetShape = RoundedCornerShape(topStart = FreeShapes.sheet, topEnd = FreeShapes.sheet)
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { sheetHeightPx = it.height }
                        .offset { IntOffset(0, dragOffset.value.roundToInt()) }
                        .nestedScroll(nested)
                        // 拦截面板空白处的点击，避免穿透到下层遮罩触发关闭。
                        .pointerInput(Unit) { detectTapGestures { } }
                        .shadow(
                            elevation = FreeTokens.sheetElevation,
                            shape = sheetShape,
                            clip = false,
                        )
                        .clip(sheetShape)
                        // 玻璃绘制节点位于 navigationBarsPadding 外层：弹层表面完整覆盖到底部导航栏安全区，
                        // 内容再在 padding 内缩，避免导航栏区域露出下层内容。
                        .sheetGlassSurface(glass, sheetNoise)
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
                                .padding(top = FreeTokens.sheetHandleTop)
                                .align(Alignment.CenterHorizontally)
                                .size(
                                    width = FreeTokens.sheetHandleWidth,
                                    height = FreeTokens.sheetHandleHeight,
                                )
                                .clip(CircleShape)
                                .background(colors.labelTertiary.copy(alpha = 0.5f)),
                    )
                    FreeText(
                        text = title,
                        style = FreeUI.textStyles.sheetTitle,
                        color = colors.labelPrimary,
                        // 与下方内容里的设置行同一条左边界（设置行的水平内边距是 16dp）。
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = FreeTokens.pageHorizontal,
                                    end = FreeTokens.pageHorizontal,
                                    top = FreeTokens.sheetTitleTop,
                                    bottom = FreeTokens.sheetTitleBottom,
                                ),
                    )
                }
                content()
                Spacer(Modifier.height(FreeTokens.sheetBottomSpacing))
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
