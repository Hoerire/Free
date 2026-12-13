package io.github.hoerire.free.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.ui.theme.FreeTokens
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.preference.ArrowPreference as CouiArrowPreference
import io.github.suqi8.coui.kmp.basic.BasicComponent as CouiBasicComponent
import io.github.suqi8.coui.kmp.preference.ListPreference as CouiListPreference
import io.github.suqi8.coui.kmp.preference.ListPreferenceEntry
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.SliderPreference as CouiSliderPreference
import io.github.suqi8.coui.kmp.preference.SwitchPreference as CouiSwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Text
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 设置界面的公共部件，全部落在 COUI（ColorOS 17 风格）的语义上。
 *
 * 页面骨架、分组、行与控件在这里一次性定义，各页面只组合这些部件；
 * 换外观或调间距时不必逐页修改。
 *
 * **列表一律不画分割线**（产品要求）：分组用 `Card` + 普通 `Column`，
 * 不使用 COUI 的 `CardListGroup`（它会自行绘制行间分隔线），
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
    large: Boolean,
) {
    val height = if (large) LargeTopBarHeight else SmallTopBarHeight
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(COUITheme.colorScheme.background)
                .statusBarsPadding()
                .height(height),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) BackButton(onBack) else Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style =
                        if (large) {
                            TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                        } else {
                            TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium)
                        },
                    color = COUITheme.colorScheme.labelPrimary,
                    maxLines = 1,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        text = subtitle,
                        style = TextStyle(fontSize = 12.sp),
                        color = COUITheme.colorScheme.labelSecondary,
                        maxLines = 1,
                    )
                }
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
    overlay: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val barHeight = if (large) LargeTopBarHeight else SmallTopBarHeight
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listState = rememberLazyListState()
    AutoHideTabBarOnScroll(listState)
    Box(modifier = Modifier.fillMaxSize().background(COUITheme.colorScheme.background)) {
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
        PageTopBar(title = title, subtitle = subtitle, onBack = onBack, large = large)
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
                // 跨越一项时 offset 会重置，直接用方向当作一次完整阈值，不看具体数值。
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
    /** 一级标签的根页没有上级：不显示返回箭头。 */
    showBack: Boolean = true,
    subtitle: String? = null,
    content: LazyListScope.() -> Unit,
) {
    PageScaffold(
        title = title,
        subtitle = subtitle,
        onBack = if (showBack) onBack else null,
        large = false,
        overlay = {},
        content = content,
    )
}

/** 首页骨架：大标题顶栏（无返回按钮）+ 列表页面。 */
@Composable
internal fun HomeScaffold(
    title: String,
    overlay: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    PageScaffold(
        title = title,
        subtitle = null,
        onBack = null,
        large = true,
        overlay = overlay,
        content = content,
    )
}

/** 只有返回按钮、没有标题的页面骨架。 */
@Composable
internal fun BackOnlyScaffold(
    onBack: () -> Unit,
    overlay: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    PageScaffold(
        title = "",
        subtitle = null,
        onBack = onBack,
        large = false,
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
        Card(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Column { content() }
        }
    } else {
        Column(modifier = modifier.fillMaxWidth()) { content() }
    }
}

/** 分组标题。 */
@Composable
internal fun SectionTitle(text: String) {
    PreferenceCategory(title = text)
}

/** 行首图标：用模块自己的矢量图，不依赖第三方图标字体。 */
@Composable
internal fun PreferenceIcon(imageVector: ImageVector, enabled: Boolean = true) {
    Icon(
        imageVector = imageVector,
        contentDescription = null,
        modifier = Modifier.size(22.dp),
        tint =
            if (enabled) {
                COUITheme.colorScheme.primary
            } else {
                COUITheme.colorScheme.labelTertiary
            },
    )
}

/** 返回按钮。 */
@Composable
internal fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(R.string.back_action),
            modifier = Modifier.size(22.dp),
            tint = COUITheme.colorScheme.labelPrimary,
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
    /** 保留参数：COUI 版列表不再画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    CouiSwitchPreference(
        title = title,
        summary = summary,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        startAction = startAction,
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
    /** 保留参数：COUI 版列表不再画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    CouiArrowPreference(
        title = title,
        summary = summary,
        onClick = onClick,
        enabled = enabled,
        startAction = startAction,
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
    /** 保留参数：COUI 版列表不再画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    CouiBasicComponent(
        title = title,
        summary = summary,
        startAction = startAction,
        endActions = endActions,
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
    /** 保留参数：COUI 版列表不再画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    CouiSliderPreference(
        value = value,
        onValueChange = onValueChange,
        title = title,
        summary = summary,
        startAction = icon,
        // 数值区改用固定宽度的 endActions：值本身是可变宽字符串（「9 dp」与「200 dp」差一大截），
        // 交给 COUI 的 valueText 会随数值改变占宽，标题列可用宽度随之变化、说明文字重新折行，
        // 行高跟着变，整页在拖动时上下跳。固定宽度后行高与列宽都不再受数值影响。
        valueText = null,
        endActions = {
            Box(Modifier.width(SLIDER_VALUE_WIDTH), contentAlignment = Alignment.CenterEnd) {
                androidx.compose.material3.Text(
                    text = valueText,
                    style = COUITheme.textStyles.bodyS,
                    color =
                        if (enabled) {
                            COUITheme.colorScheme.labelSecondary
                        } else {
                            COUITheme.colorScheme.disabledNeutral
                        },
                    maxLines = 1,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
        },
        valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
    )
}

/** 滑条数值区固定宽度：容纳「200 dp」「1000 ms」这类最长取值，避免拖动时列宽变化。 */
private val SLIDER_VALUE_WIDTH = 72.dp

/**
 * 选项行：点击后由 COUI 弹出底部单选面板。
 *
 * 副标题固定显示当前选中的选项，而不是泛泛的说明文字：
 * 这类行的用途是随时看清"现在选的是哪个"，说明文字在需要时进列表即可看到。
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
     * 右侧的值区本来就会显示当前选中项，对"值本身就很短"的行（如生效位置）重复一次
     * 只是多一行灰字，这类场景传 false。
     */
    showSummary: Boolean = true,
    /**
     * 标题下的一行说明文字；传了就不再显示选中项（右侧值区本来就有）。
     *
     * 用于"这一行到底是干什么的"需要展开解释的场景，例如手势类选项。
     */
    description: String? = null,
    /** 保留参数：COUI 版列表不再画行间分割线，值被忽略。 */
    @Suppress("UNUSED_PARAMETER") showTopSeparator: Boolean = false,
) {
    val labels = values.map { valueText(it) }
    val selectedIndex = values.indexOf(selected)
    CouiListPreference(
        entries = labels.map { ListPreferenceEntry(text = it) },
        selectedIndex = selectedIndex,
        onSelectedIndexChange = { index ->
            values.getOrNull(index)?.let(onSelected)
        },
        title = title,
        summary = description ?: if (showSummary) labels.getOrNull(selectedIndex) else null,
        startAction = icon,
        cancelButtonText = stringResource(R.string.cancel),
        enabled = enabled,
    )
}
