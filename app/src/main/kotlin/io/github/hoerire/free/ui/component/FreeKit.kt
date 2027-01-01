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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.shell.LocalFreeTabBarVisibility
import io.github.hoerire.free.logic.theme.IconTone
import io.github.hoerire.free.logic.theme.SystemStyleRules
import io.github.hoerire.free.theme.FreeGlass
import io.github.hoerire.free.theme.FreeGlassColors
import io.github.hoerire.free.theme.FreeMotion
import io.github.hoerire.free.theme.FreeShapes
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.LocalCardCornerRadius
import io.github.hoerire.free.theme.LocalFreeIsDark
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.theme.FreeIcon
import io.github.hoerire.free.theme.FreeVectorIcon
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import io.github.hoerire.free.apps.repository.SelectableEntry
import io.github.hoerire.free.theme.AppEntryIconShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Shader
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 设置界面的公共部件，全部落在自研组件（FreeKit）与主题令牌（[FreeUI]）的语义上。
 *
 * 页面骨架、分组、行与控件在这里一次性定义，各页面只组合这些部件；
 * 换外观或调间距时不必逐页修改。
 *
 * 设置界面采用 ColorOS 系统设置风格：每个页面用一张随内容高度伸缩的卡片承载全部内容，
 * 分组标题居中显示主文字色并配两侧低对比短线、不绘制装饰性分隔线；
 * 页面底色、卡片表面、字号、圆角与按压反馈全部取自主题令牌。
 */

/**
 * 页面顶栏：
 * - 二级页（有返回按钮）：悬浮磨砂玻璃胶囊（圆形磨砂返回按钮 + 页面标题），悬浮于滚动内容之上；
 * - 首页：60dp 居中大标题「Free」（pageTitle 26sp/主文字色，可点击重启所有作用域）；
 * - 其它一级根页不组合本顶栏，仅保留状态栏安全区。
 */
@Composable
private fun PageTopBar(
    onBack: (() -> Unit)?,
    title: String?,
    onTitleClick: (() -> Unit)?,
    titleClickLabel: String?,
) {
    if (onBack != null) {
        FloatingGlassTopBar(onBack = onBack, title = title)
        return
    }
    if (title.isNullOrEmpty()) return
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
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = Modifier.fillMaxWidth()) {
        // 全宽顶部磨砂渐变遮罩：首页大标题浮在遮罩上，内容可从遮罩下方滚过，无胶囊/块状边界。
        TopFrostMask(
            maskBarHeight = statusTop + FreeTokens.topBarLarge,
            baseColor = FreeUI.colors.backgroundElevated,
            fadeGap = FreeTokens.homePageTopGap,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(FreeTokens.topBarLarge),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().then(titleClickModifier).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FreeText(
                    text = title,
                    modifier = Modifier.fillMaxWidth(),
                    style = FreeUI.textStyles.pageTitle,
                    color = FreeUI.colors.labelPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 全宽顶部磨砂渐变遮罩：从状态栏顶部贯穿整屏宽度，覆盖状态栏 + 顶栏区域后向下柔和淡出。
 * 不透明度约 0.95/0.93（浅/深）维持到顶栏区域，随后降到 0.70 并在页面顶部留白（pageTopGap）内平滑过渡到 0；
 * 叠加轻细噪点模拟磨砂颗粒，无胶囊/块状边界、不拦截触摸。
 * Compose 无真实 backdrop blur（Modifier.blur/RenderEffect 只作用于自身图层），以高不透明度+噪点做最接近的磨砂近似。
 */
@Composable
private fun TopFrostMask(
    maskBarHeight: Dp,
    baseColor: Color,
    modifier: Modifier = Modifier,
    fadeGap: Dp = FreeTokens.pageTopGap,
) {
    val colors = FreeUI.colors
    val dark = LocalFreeIsDark.current
    val noise = rememberFrostNoiseBrush()
    val fadeHeight = maskBarHeight + fadeGap
    val density = LocalDensity.current
    val fadeHeightPx = with(density) { fadeHeight.toPx() }
    val barEndFraction =
        if (fadeHeightPx > 0f) {
            (with(density) { maskBarHeight.toPx() } / fadeHeightPx).coerceIn(0.55f, 0.88f)
        } else {
            0.75f
        }
    val topAlpha = if (dark) 0.93f else 0.95f
    val midAlpha = if (dark) 0.88f else 0.90f
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(fadeHeight)
                .drawWithCache {
                    val gradient =
                        Brush.verticalGradient(
                            colorStops =
                                arrayOf(
                                    0f to baseColor.copy(alpha = topAlpha),
                                    0.45f to baseColor.copy(alpha = midAlpha),
                                    barEndFraction to baseColor.copy(alpha = 0.70f),
                                    1f to baseColor.copy(alpha = 0f),
                                ),
                            startY = 0f,
                            endY = size.height,
                        )
                    onDrawBehind {
                        drawRect(brush = gradient, size = size)
                        val noiseBrush = noise
                        if (noiseBrush != null) {
                            val clipHeight = (size.height * barEndFraction).coerceAtLeast(0f)
                            clipRect(right = size.width, bottom = clipHeight) {
                                drawRect(brush = noiseBrush, size = Size(size.width, clipHeight), alpha = 0.12f)
                            }
                        }
                    }
                },
    )
}

/**
 * 二级页浮层顶栏：仅左上角圆形磨砂玻璃返回按钮 + 圆盘右侧页面标题文字，
 * 不再绘制整条胶囊容器背景/描边/圆角；顶部使用全宽高不透明度磨砂渐变遮罩（无可见胶囊边界），
 * 列表内容可正常从按钮/标题下方滚过并被顶部磨砂弱化。
 */
@Composable
internal fun FloatingGlassTopBar(
    onBack: () -> Unit,
    title: String?,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
) {
    val colors = FreeUI.colors
    val hasTitle = !title.isNullOrEmpty()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = modifier.fillMaxWidth()) {
        // 全宽顶部磨砂渐变遮罩（覆盖状态栏+顶栏区域并向下淡出，无胶囊边界）。
        TopFrostMask(
            maskBarHeight = statusTop + FreeTokens.topBarFloatingTop + FreeTokens.topBarFloatingHeight,
            baseColor = colors.background,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(
                        start = FreeTokens.topBarFloatingHorizontal,
                        end = FreeTokens.topBarFloatingHorizontal,
                        top = FreeTokens.topBarFloatingTop,
                    ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.height(FreeTokens.topBarFloatingHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackButton(onBack)
                if (hasTitle) {
                    Spacer(Modifier.width(10.dp))
                    FreeText(
                        text = title.orEmpty(),
                        modifier = titleModifier,
                        style = FreeUI.textStyles.pageTitle.copy(fontSize = 20.sp, lineHeight = 26.sp),
                        color = colors.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 圆形磨砂玻璃返回按钮底：半透明表面 + 磨砂补偿 + 顶部柔光 + 细噪点 + 渐变细描边。 */
private fun Modifier.glassCircleSurface(
    glass: FreeGlassColors,
    surface: Color,
    frost: Color,
    noise: Brush?,
): Modifier =
    drawWithCache {
        val radius = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        val strokePx = FreeGlass.strokeWidth.toPx().coerceAtLeast(1f)
        val inset = strokePx / 2f
        val borderBrush = Brush.verticalGradient(listOf(glass.strokeTop, glass.strokeBottom), 0f, size.height)
        val topSheen = Brush.verticalGradient(listOf(glass.sheenTop, glass.sheenTop.copy(alpha = 0f)), 0f, size.height * 0.55f)
        val noiseAlpha = glass.noiseAlpha / 255f * SystemStyleRules.Glass.SHEET_NOISE_SCALE
        val circleClip =
            Path().apply {
                addOval(Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius))
            }
        onDrawBehind {
            drawCircle(surface, radius, center)
            drawCircle(frost, radius, center)
            clipPath(circleClip) {
                drawRect(brush = topSheen, size = size)
                if (noise != null) {
                    drawRect(brush = noise, size = size, alpha = noiseAlpha)
                }
            }
            drawCircle(
                brush = borderBrush,
                radius = (radius - inset).coerceAtLeast(0f),
                center = center,
                style = Stroke(width = strokePx),
            )
        }
    }

/** 所有设置页共用的骨架：不透明页面 + 随内容高度伸缩的整页单张卡片（分段绘制）+ 首页大标题/二级页悬浮磨砂胶囊顶栏（其它根页不组合顶栏）。 */
@Composable
private fun PageScaffold(
    onBack: (() -> Unit)?,
    title: String? = null,
    onTitleClick: (() -> Unit)? = null,
    titleClickLabel: String? = null,
    searchBar: (@Composable (LazyListState, VerticalBounceState, Dp) -> Unit)? = null,
    overlay: @Composable () -> Unit,
    content: PageCardListScope.() -> Unit,
) {
    val isSecondary = onBack != null
    val hasHomeTitle = !isSecondary && !title.isNullOrEmpty()
    val showTopBar = isSecondary || hasHomeTitle
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // 根页（含首页）内容视口从屏幕顶部开始，滚动时可穿过顶部磨砂遮罩；二级页内容视口从状态栏下方开始。
    val contentTopInset = if (isSecondary) statusTop else 0.dp
    val listTopInset =
        when {
            isSecondary -> FreeTokens.topBarFloatingTop + FreeTokens.topBarFloatingHeight + FreeTokens.pageTopGap
            hasHomeTitle -> statusTop + FreeTokens.topBarLarge + FreeTokens.homePageTopGap
            else -> statusTop + FreeTokens.pageTopGap
        }
    val homePlainPage = hasHomeTitle
    val pageBackground = if (homePlainPage) FreeUI.colors.backgroundElevated else FreeUI.colors.background
    val listHorizontalPadding = if (homePlainPage) 0.dp else FreeTokens.rowHorizontal
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 列表滚动位置用显式保存键：不随页面骨架的源码位置变化，后续拆分页面文件也能恢复。
    // 每个页面各自处在独立的 SaveableStateProvider 作用域内，该键不会跨页冲突；
    // 带下划线前缀，不与自动生成的位置键（三十六进制）重名。
    val listState =
        rememberSaveable(key = "page_list_state", saver = LazyListState.Saver) {
            LazyListState()
        }
    val bounce = rememberVerticalBounceState()
    val uiActive = rememberUiActive()
    // 页面不可见/退后台时取消尚未完成的回弹动画并归零，避免隐藏页面继续逐帧动画。
    LaunchedEffect(uiActive) {
        if (!uiActive) bounce.settleNow()
    }
    AutoHideTabBarOnScroll(listState, bounce, uiActive)
    Box(modifier = Modifier.fillMaxSize().background(pageBackground)) {
        // 根页内容视口从屏幕顶部开始，滚动时穿过顶部全宽磨砂渐变遮罩；二级页从状态栏下方开始，
        // 内容可滚动穿过悬浮顶栏下方；纵向回弹位移被视口裁剪，不遮挡状态栏/顶栏。
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(top = contentTopInset)
                    .then(if (searchBar != null) Modifier.imePadding() else Modifier)
                    .nestedScroll(bounce.connection)
                    .then(bounce.releaseModifier)
                    .clipToBounds(),
        ) {
            // 非首页按原分组拆成多张随内容高度自适应卡片（每个分组一段/一卡，卡片之间留 12dp 间距）；
            // 首页（§14.137）不使用卡片，行内容直接铺在 backgroundElevated 亮底色上；长列表继续按需懒加载。
            CompositionLocalProvider(
                LocalPageContent provides true,
                LocalCompactRowSpacing provides homePlainPage,
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().then(bounce.offsetModifier),
                    // 禁用默认拉伸/光晕，只保留纵向回弹连接，避免叠加。
                    overscrollEffect = null,
                    contentPadding =
                        PaddingValues(
                            start = listHorizontalPadding,
                            end = listHorizontalPadding,
                            top = listTopInset,
                            bottom =
                                FreeTokens.tabBarHeight +
                                    FreeTokens.pageHorizontal * 2 +
                                    FreeTokens.bottomPadding +
                                    navBottom,
                        ),
                    verticalArrangement = Arrangement.Top,
                ) {
                    val pageScope = PageCardListScope()
                    pageScope.content()
                    val entries = pageScope.entries
                    if (homePlainPage) {
                        entries.forEach { entry ->
                            item(key = entry.key, contentType = entry.contentType) {
                                entry.content.invoke(this)
                            }
                        }
                    } else {
                        var index = 0
                        while (index < entries.size) {
                            val entry = entries[index]
                            if (entry.plain) {
                                item(key = entry.key, contentType = entry.contentType) {
                                    entry.content.invoke(this)
                                }
                                index += 1
                            } else {
                                val groupKey = entry.cardGroup
                                var end = index
                                if (groupKey != null) {
                                    while (end + 1 < entries.size &&
                                        !entries[end + 1].plain &&
                                        entries[end + 1].cardGroup == groupKey
                                    ) {
                                        end += 1
                                    }
                                }
                                // 捕获不可变局部值：LazyColumn 的 item lambda 在构建阶段结束后才组合，
                                // 不能直接捕获 while/for 中会被后续修改的 index/end，否则所有卡片 isFirst=false、
                                // 顶部圆角会丢失（只剩末段底部圆角）。
                                val groupStart = index
                                val groupEnd = end
                                for (i in groupStart..groupEnd) {
                                    val current = entries[i]
                                    val firstInGroup = i == groupStart
                                    val lastInGroup = i == groupEnd
                                    item(key = current.key, contentType = current.contentType) {
                                        val itemScope = this
                                        CompositionLocalProvider(LocalPageCardFirstItem provides firstInGroup) {
                                            PageCardSegment(
                                                isFirst = firstInGroup,
                                                isLast = lastInGroup,
                                            ) {
                                                current.content.invoke(itemScope)
                                            }
                                        }
                                    }
                                }
                                index = groupEnd + 1
                            }
                        }
                    }
                }
            }
        }
        if (searchBar != null) {
            searchBar(listState, bounce, listTopInset)
        } else if (showTopBar) {
            PageTopBar(
                onBack = onBack,
                title = title,
                onTitleClick = onTitleClick,
                titleClickLabel = titleClickLabel,
            )
        } else {
            // 一级根页无标题：同样绘制全宽顶部磨砂渐变遮罩（无返回按钮/无标题）。
            TopFrostMask(
                maskBarHeight = statusTop,
                baseColor = FreeUI.colors.background,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        overlay()
    }
}

/**
 * 整页卡片列表的条目 DSL：先把页面条目收集起来，统一包上卡片分段背景后再交给 LazyColumn。
 *
 * 只有 item/items(List) 两种登记方式；与 LazyListScope 同名同参，页面内容写法保持不变。
 * 收集后才知道条目总数，从而让首条目绘制卡片顶部圆角、末条目绘制底部圆角，卡片随内容高度伸缩。
 */
internal class PageCardListScope internal constructor() {
    internal class Entry(
        val key: Any?,
        val contentType: Any?,
        /** true 表示不包卡片（搜索框、占位/空态、说明文字、间距等），直接铺在页面底色上。 */
        val plain: Boolean,
        /** 非空时连续相同值的条目共用同一张分段卡片（长列表/应用行流）；null 表示本条目单独一张卡。 */
        val cardGroup: Any?,
        val content: @Composable LazyItemScope.() -> Unit,
    )

    internal val entries = ArrayList<Entry>()

    fun item(
        key: Any? = null,
        contentType: Any? = null,
        plain: Boolean = false,
        cardGroup: Any? = null,
        content: @Composable LazyItemScope.() -> Unit,
    ) {
        entries.add(Entry(key = key, contentType = contentType, plain = plain, cardGroup = cardGroup, content = content))
    }

    fun <T> items(
        items: List<T>,
        key: ((item: T) -> Any)? = null,
        contentType: (item: T) -> Any? = { null },
        plain: Boolean = false,
        cardGroup: Any? = null,
        itemContent: @Composable LazyItemScope.(item: T) -> Unit,
    ) {
        items.forEach { item ->
            entries.add(
                Entry(
                    key = key?.invoke(item),
                    contentType = contentType(item),
                    plain = plain,
                    cardGroup = cardGroup,
                    content = { itemContent(item) },
                ),
            )
        }
    }
}

/** 整页大卡片的一段：按首/末条目决定圆角，条目相邻处不绘制横线，只保留左右细描边。 */
@Composable
private fun PageCardSegment(
    isFirst: Boolean,
    isLast: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = FreeUI.colors
    val corner = LocalCardCornerRadius.current
    val shape =
        RoundedCornerShape(
            topStart = if (isFirst) corner else 0.dp,
            topEnd = if (isFirst) corner else 0.dp,
            bottomStart = if (isLast) corner else 0.dp,
            bottomEnd = if (isLast) corner else 0.dp,
        )
    val clipModifier = if (isFirst || isLast) Modifier.clip(shape) else Modifier
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(bottom = if (isLast) FreeTokens.cardGroupGap else 0.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .then(clipModifier)
                    .background(colors.backgroundElevated, shape)
                    .drawBehind { drawPageCardBorder(isFirst, isLast, colors.stroke, corner) },
        ) {
            content()
        }
    }
}

/** 绘制整页卡片分段描边：首段带上圆角与顶边，末段带下圆角与底边，中间段仅左右边线。 */
private fun DrawScope.drawPageCardBorder(
    isFirst: Boolean,
    isLast: Boolean,
    color: Color,
    corner: Dp,
) {
    val strokeWidth = FreeTokens.cardStroke.toPx()
    val radius = corner.toPx()
    val inset = strokeWidth / 2f
    val stroke = Stroke(width = strokeWidth)
    when {
        isFirst && isLast ->
            drawRoundRect(
                color = color,
                topLeft = Offset(inset, inset),
                size =
                    Size(
                        (size.width - strokeWidth).coerceAtLeast(0f),
                        (size.height - strokeWidth).coerceAtLeast(0f),
                    ),
                cornerRadius = CornerRadius(radius, radius),
                style = stroke,
            )
        isFirst -> {
            drawLine(color, Offset(inset, size.height), Offset(inset, inset + radius), strokeWidth)
            drawArc(
                color = color,
                startAngle = 180f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(radius * 2f, radius * 2f),
                style = stroke,
            )
            drawLine(color, Offset(inset + radius, inset), Offset(size.width - inset - radius, inset), strokeWidth)
            drawArc(
                color = color,
                startAngle = 270f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(size.width - inset - radius * 2f, inset),
                size = Size(radius * 2f, radius * 2f),
                style = stroke,
            )
            drawLine(color, Offset(size.width - inset, inset + radius), Offset(size.width - inset, size.height), strokeWidth)
        }
        isLast -> {
            drawLine(color, Offset(inset, 0f), Offset(inset, size.height - inset - radius), strokeWidth)
            drawArc(
                color = color,
                startAngle = 90f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(inset, size.height - inset - radius * 2f),
                size = Size(radius * 2f, radius * 2f),
                style = stroke,
            )
            drawLine(color, Offset(inset + radius, size.height - inset), Offset(size.width - inset - radius, size.height - inset), strokeWidth)
            drawArc(
                color = color,
                startAngle = 0f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(size.width - inset - radius * 2f, size.height - inset - radius * 2f),
                size = Size(radius * 2f, radius * 2f),
                style = stroke,
            )
            drawLine(color, Offset(size.width - inset, 0f), Offset(size.width - inset, size.height - inset - radius), strokeWidth)
        }
        else -> {
            drawLine(color, Offset(inset, 0f), Offset(inset, size.height), strokeWidth)
            drawLine(color, Offset(size.width - inset, 0f), Offset(size.width - inset, size.height), strokeWidth)
        }
    }
}

/** 松手后底栏恢复防抖：极短 80ms 内恢复，不等待回弹 spring 归零。 */
private const val TabBarRestoreDebounceMs = 80L

/**
 * 页面上下拖动期间收起悬浮底栏：
 * - 列表拖动（[collectIsDraggedAsState]）或短内容页纵向越界拖动（bounce.isDragging）时隐藏；
 * - 手指松开（拖拽结束）后最多 80ms 防抖即恢复显示，不等待回弹 spring 归零；
 * - 回弹即使异常卡住也不影响底栏恢复（无需 900ms 兜底强制归零）；
 * - 横向分页/点击/横拖标签不产生列表拖拽/纵向越界拖动状态，不受影响。
 */
@Composable
private fun AutoHideTabBarOnScroll(
    listState: LazyListState,
    bounce: VerticalBounceState,
    uiActive: Boolean,
) {
    val tabBar = LocalFreeTabBarVisibility.current ?: return
    val draggedState = listState.interactionSource.collectIsDraggedAsState()
    // 页面不可见/后台时暂停观察，避免保留页面的常驻 snapshotFlow 收集在后台空转；重新可见后恢复。
    LaunchedEffect(listState, bounce, tabBar, uiActive) {
        if (!uiActive) return@LaunchedEffect
        snapshotFlow { draggedState.value || bounce.isDragging }
            .collectLatest { dragging ->
                if (dragging) {
                    tabBar.hide()
                } else {
                    delay(TabBarRestoreDebounceMs)
                    tabBar.show()
                }
            }
    }
}

/**
 * 设置页骨架：二级页显示悬浮磨砂胶囊顶栏（圆形返回按钮 + 页面标题），根页仅状态栏安全区。
 *
 * [title] 用于二级页磨砂顶栏标题；根页（[showBack] = false）不显示标题，
 * 「自由浮窗」等页面标题仍使用页面内容列表内的居中线条小标题。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    /** 是否显示返回箭头：只有一级标签的根页传 false（根页没有上级）；二级页保持默认值，返回按钮与标题由骨架绘制。 */
    showBack: Boolean = true,
    subtitle: String? = null,
    /** 压在列表上方的浮层（例如主页的更新提示）：默认没有。 */
    overlay: @Composable () -> Unit = {},
    content: PageCardListScope.() -> Unit,
) {
    PageScaffold(
        onBack = if (showBack) onBack else null,
        title = if (showBack) title else null,
        overlay = overlay,
        content = content,
    )
}

/** 应用选择页：列表仅留等高锚点；真正的输入框一直在同一个顶层槽中，滚出视口也不会丢焦点。 */
@Composable
internal fun SearchSettingsPage(
    title: String,
    onBack: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    beforeSearch: (@Composable () -> Unit)? = null,
    content: PageCardListScope.() -> Unit,
) {
    PageScaffold(
        onBack = onBack,
        title = title,
        searchBar = { list, bounce, topInset ->
            PageSearchBar(
                title = title,
                onBack = onBack,
                query = query,
                onQueryChange = onQueryChange,
                list = list,
                bounce = bounce,
                topInset = topInset,
                anchorIndex = if (beforeSearch == null) 0 else 1,
            )
        },
        overlay = {},
    ) {
        if (beforeSearch != null) item(key = "scene") { beforeSearch() }
        item(key = "search", plain = true) { SearchAnchor() }
        content()
    }
}

/** 主页骨架：60dp 居中大标题「Free」（可点击重启所有作用域）+ 随内容伸缩的页面卡片列表。 */
@Composable
internal fun HomeScaffold(
    title: String,
    overlay: @Composable () -> Unit = {},
    /** 主页大标题点击：打开重启所有作用域确认弹窗。 */
    onTitleClick: (() -> Unit)? = null,
    titleClickLabel: String? = null,
    content: PageCardListScope.() -> Unit,
) {
    PageScaffold(
        onBack = null,
        title = title,
        onTitleClick = onTitleClick,
        titleClickLabel = titleClickLabel,
        overlay = overlay,
        content = content,
    )
}

/** 页面内容是否处于页面卡片内容上下文：分组容器不再重复绘制卡片，标题改为卡片内居中组头。 */
internal val LocalPageContent = staticCompositionLocalOf { false }

/** 首页专属紧凑行距上下文：仅首页为 true，其它页面保持系统风格行垂直间距。 */
internal val LocalCompactRowSpacing = staticCompositionLocalOf { false }

/** 当前条目是否为页面卡片的首个条目：首组标题补一份行 padding，保持卡片内上下留白一致。 */
internal val LocalPageCardFirstItem = staticCompositionLocalOf { false }

/**
 * 分组容器：页面大卡片内的若干行直接铺在同一张卡片上；独立使用（弹窗等）时仍绘制自己的圆角底板。
 *
 * 页面卡片内不再嵌套第二层卡片，仅通过组间留白与行内按压反馈区分分组；
 * `framed = false` 语义保持不变（始终不绘制卡片底色，供已有独立表面的弹层/对话框使用）。
 */
@Composable
internal fun SettingsGroup(
    modifier: Modifier = Modifier,
    /** 是否绘制卡片底色；嵌在弹窗等已有表面的容器里时关掉，避免多出一层色块。 */
    framed: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val insidePageContent = LocalPageContent.current
    when {
        framed && !insidePageContent ->
            FreeCard(
                modifier = modifier.fillMaxWidth().padding(horizontal = FreeTokens.pageHorizontal),
                content = content,
            )
        framed ->
            Column(
                modifier =
                    modifier
                        .fillMaxWidth()
                        .padding(top = if (LocalPageCardFirstItem.current) 0.dp else FreeTokens.groupGap),
                content = content,
            )
        else -> Column(modifier = modifier.fillMaxWidth(), content = content)
    }
}

/**
 * 一片分组 = 该组行内容（不再渲染分组标题）。
 *
 * 页面内分组间用现有 GROUP_GAP 留白区分，不绘制分隔线；首组不再额外加组间距，
 * 使卡片顶部与底部行留白协调。非页面列表场景保留独立卡片包裹。
 * [title] 参数仅为兼容现有页面调用保留，不再渲染。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SettingsSection(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalPageContent.current) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (!LocalPageCardFirstItem.current) {
                Spacer(Modifier.height(FreeTokens.groupGap))
            }
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(FreeTokens.groupGap))
            SettingsGroup(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

/** 文档/说明型分组标题：左边界与正文文字对齐（页面内容 16dp 起点）。 */
@Composable
internal fun SectionTitle(text: String) {
    FreeCategoryTitle(text = text, start = FreeTokens.pageHeadingStart)
}

/**
 * 行首图标的语义色相映射：同类/成对图标（Lock/LockOpen、ContentCopy/ContentPaste、
 * UnfoldMore/UnfoldLess、Opacity/BlurCircular、CropPortrait/FloatHandle 等）同色；
 * 主页面相邻行尽量错开色相，整体像系统设置一样有色彩但不花哨。
 * 返回 null 表示特殊图标不走语义色（GitHub 保持黑白剪影）。
 */
private fun iconToneFor(icon: FreeIconSpec): IconTone? =
    when (icon) {
        // 特殊：GitHub 黑白 Octocat 剪影。
        FreeIcons.GitHub -> null
        // 天蓝（主色）：主页/导航/搜索/通知/信息文档/分享外链/键盘/锁与解锁/蓝牙/NFC/状态栏。
        FreeIcons.Home,
        FreeIcons.ArrowBack,
        FreeIcons.ChevronRight,
        FreeIcons.Search,
        FreeIcons.Notifications,
        FreeIcons.Info,
        FreeIcons.Description,
        FreeIcons.Share,
        FreeIcons.OpenInNew,
        FreeIcons.Keyboard,
        FreeIcons.Lock,
        FreeIcons.LockOpen,
        FreeIcons.PredictiveBack,
        FreeIcons.NavBarImmersive,
        FreeIcons.Bluetooth,
        FreeIcons.Nfc,
        FreeIcons.StatusBar,
        FreeIcons.SpaceBar,
        // 灵动通知（流体云水滴 + 液面波）：用户指定蓝色。
        FreeIcons.FluidNotification,
        // 论坛/反馈仍用蓝色（历史映射保持不变）。
        FreeIcons.Forum,
        // 软件版本改用蓝色版本卡片图标，避开“马桶”造型与绿色。
        FreeIcons.Inventory2 -> IconTone.BLUE
        // 薄荷绿（主色）：电源/启动、添加/勾选/刷新、电话/设备、蜂窝信号、缩放聚焦、SwipeUp、电池、标尺。
        FreeIcons.PowerSettingsNew,
        FreeIcons.PowerButton,
        FreeIcons.Add,
        FreeIcons.Check,
        FreeIcons.Refresh,
        FreeIcons.Phone,
        FreeIcons.PhoneAndroid,
        FreeIcons.SignalCellularAlt,
        FreeIcons.CenterFocusStrong,
        FreeIcons.ZoomIn,
        FreeIcons.ZoomOutMap,
        FreeIcons.SwipeUp,
        FreeIcons.ElectricalServices,
        FreeIcons.Battery,
        FreeIcons.Straighten -> IconTone.GREEN
        // 杏橙（暖色点缀）：显示/对比/手电、灯泡/光晕、更新、展开收起、SwipeRight。
        FreeIcons.LightMode,
        FreeIcons.Contrast,
        FreeIcons.Flashlight,
        FreeIcons.Lightbulb,
        FreeIcons.Flare,
        FreeIcons.SystemUpdate,
        FreeIcons.UnfoldMore,
        FreeIcons.UnfoldLess,
        FreeIcons.SwipeRight -> IconTone.ORANGE
        // 珊瑚红（暖色点缀）：阻止/免打扰/删除、定位图钉、移除。
        FreeIcons.Block,
        FreeIcons.DoNotDisturbOn,
        FreeIcons.DeleteSweep,
        FreeIcons.Location,
        FreeIcons.Remove -> IconTone.RED
        // 薰衣草紫（少量点缀）：扩展、智能、隐藏、游戏。
        FreeIcons.Extension,
        FreeIcons.AutoAwesome,
        FreeIcons.VisibilityOff,
        FreeIcons.SportsEsports -> IconTone.PURPLE
        // 青绿（主色）：小组件、点击/手势、贴边白条与浮标（同族）、小窗/全屏、更新记录、旋转/诊断、交换/特效/静音、计时/速度。
        FreeIcons.Widgets,
        FreeIcons.TouchApp,
        FreeIcons.Gesture,
        FreeIcons.CropPortrait,
        FreeIcons.FloatHandle,
        FreeIcons.PictureInPicture,
        FreeIcons.OpenInFull,
        FreeIcons.Changelog,
        FreeIcons.ScreenRotation,
        FreeIcons.Diagnostics,
        FreeIcons.SwapVert,
        FreeIcons.Opacity,
        FreeIcons.BlurCircular,
        FreeIcons.VolumeOff,
        FreeIcons.Timer,
        FreeIcons.Speed,
        // 气泡通知：相邻两行已是靛蓝(滚动)/蓝(灵动)，用青绿区分且仍属冷色家族。
        FreeIcons.Bubble -> IconTone.TEAL
        // 靛蓝（主色）：调节、图层、应用、横幅、作用域、调节环、SwipeDown、内存。
        FreeIcons.Tune,
        FreeIcons.Layers,
        FreeIcons.Apps,
        FreeIcons.Banner,
        FreeIcons.AccountTree,
        FreeIcons.Adjust,
        FreeIcons.SwipeDown,
        FreeIcons.Memory -> IconTone.INDIGO
        // 玫瑰粉（少量点缀）：图钉、图片、复制/粘贴成对、论坛/气泡、耳机。
        FreeIcons.PushPin,
        FreeIcons.Image,
        FreeIcons.ContentCopy,
        FreeIcons.ContentPaste,
        FreeIcons.Headset -> IconTone.PINK
        else -> IconTone.BLUE
    }

/**
 * 行首图标：按语义色相使用高饱和鲜艳色板（浅/深主题各一套），成对/家族同色、相邻行尽量不同色；
 * 禁用态统一灰化为 disabledNeutral。
 * GitHub 保持黑白 Octocat 剪影（浅色黑 / 深色白）。
 * 系统资源图标：官方自带固定语义色/透明度的（ColorOS 通知铃铛、锁、亮度、应用管理、手势、壁纸、
 * 文档、信号等）保留官方原色原透明度，不再 tint；单色系统矢量按该语义色板 tint；系统或自绘矢量统一走 FreeIcon。
 * 官方应用/系统图标资源（QQ 应用图标、「关于本机」图标）走 [PreferenceOfficialIcon]，保持原色。
 */
@Composable
internal fun PreferenceIcon(
    icon: FreeIconSpec,
    enabled: Boolean = true,
    /** 行级语义色覆盖：非空时优先于 [iconToneFor] 的全局映射（只影响调用它的那一行）。 */
    toneOverride: IconTone? = null,
    /** 行级直接色值覆盖：非空时优先于 [toneOverride] 与全局映射（不依赖内部取色）。 */
    tintOverride: Color? = null,
) {
    val colors = FreeUI.colors
    val tone = toneOverride ?: iconToneFor(icon)
    val tint =
        when {
            !enabled -> colors.disabledNeutral
            tintOverride != null -> tintOverride
            tone != null -> colors.icon(tone)
            else -> colors.labelPrimary
        }
    FreeIcon(
        spec = icon,
        contentDescription = null,
        modifier = Modifier.size(24.dp),
        tint = tint,
        forceColor = if (enabled) null else colors.disabledNeutral,
    )
}

/**
 * 行首官方图标：随包分发的官方应用/系统图标资源（QQ 应用图标、「关于本机」图标），
 * 保持官方原色与多色细节，不做语义 tint；禁用态由 [FreeRow] 统一降低透明度。
 */
@Composable
internal fun PreferenceOfficialIcon(
    @androidx.annotation.DrawableRes resId: Int,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(id = resId),
        contentDescription = null,
        modifier = Modifier.size(FreeTokens.iconSize).then(modifier),
    )
}

/**
 * 行首图标：随包分发的 drawable 版本（默认系统蓝语义色，可由调用方指定语义色；禁用态灰化）。
 */
@Composable
internal fun PreferenceVectorIcon(
    @androidx.annotation.DrawableRes resId: Int,
    enabled: Boolean = true,
    tint: Color? = null,
) {
    val colors = FreeUI.colors
    FreeVectorIcon(
        resId = resId,
        contentDescription = null,
        modifier = Modifier.size(24.dp),
        tint =
            if (enabled) {
                tint ?: colors.iconBlue
            } else {
                colors.disabledNeutral
            },
    )
}

/** 圆形磨砂玻璃返回按钮：玻璃圆底 + 细渐变边框 + 主题色返回箭头。 */
@Composable
internal fun BackButton(onBack: () -> Unit) {
    val colors = FreeUI.colors
    val glass = FreeGlass.colors
    val dark = LocalFreeIsDark.current
    val surface = Color(SystemStyleRules.Glass.topBarSurfaceArgb(dark))
    val frost = Color(SystemStyleRules.Glass.topBarFrostArgb(dark))
    val noise = rememberFrostNoiseBrush()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressedColor by animateColorAsState(
        targetValue = if (pressed) colors.pressed else Color.Transparent,
        animationSpec = tween(FreeMotion.pressMs),
        label = "glass-back-press",
    )
    val label = stringResource(R.string.back_action)
    Box(
        modifier =
            Modifier
                .size(FreeTokens.topBarBack)
                .clip(CircleShape)
                .then(Modifier.glassCircleSurface(glass, surface, frost, noise))
                .background(pressedColor)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = label,
                    onClick = onBack,
                ),
        contentAlignment = Alignment.Center,
    ) {
        SystemBackArrowIcon(
            contentDescription = label,
            modifier = Modifier.size(24.dp),
            tint = colors.labelPrimary,
        )
    }
}

/**
 * 圆形返回按钮内的系统返回箭头：优先运行时读取本机 ColorOS 设置/框架返回图标资源并着色，
 * 读取失败时回退到与系统同轮廓的细线条矢量 [FreeIcons.ArrowBack]（圆盘底/尺寸/触控热区不变）。
 */
@Composable
private fun SystemBackArrowIcon(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color,
) {
    val context = LocalContext.current
    val bitmap = remember(context) { loadSystemBackArrowBitmap(context) }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = modifier,
            colorFilter = ColorFilter.tint(tint),
        )
    } else {
        FreeIcon(
            spec = FreeIcons.ArrowBack,
            contentDescription = contentDescription,
            modifier = modifier,
            tint = tint,
        )
    }
}

/** 读取系统/ColorOS 返回箭头矢量并渲染为 128px 清晰位图；找不到或空白时返回 null 走矢量回退。 */
private fun loadSystemBackArrowBitmap(context: Context): Bitmap? {
    val candidates =
        listOf(
            Triple("com.android.settings", "settings_coui_back_arrow_normal", "drawable"),
            Triple("com.android.settings", "coui_back_arrow_normal", "drawable"),
            Triple("android", "ic_ab_back_material", "drawable"),
            Triple("android", "ic_arrow_back", "drawable"),
        )
    for ((pkg, name, type) in candidates) {
        val resources =
            runCatching {
                if (pkg == "android") {
                    Resources.getSystem()
                } else {
                    context.packageManager.getResourcesForApplication(pkg)
                }
            }.getOrNull() ?: continue
        val id = resources.getIdentifier(name, type, pkg)
        if (id == 0) continue
        val bitmap =
            runCatching {
                val drawable = resources.getDrawable(id, null) ?: return@runCatching null
                val size = 128
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
                var hasPixel = false
                var y = 0
                while (y < size && !hasPixel) {
                    var x = 0
                    while (x < size) {
                        if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 0) {
                            hasPixel = true
                            break
                        }
                        x += 2
                    }
                    y += 2
                }
                if (hasPixel) bmp else null
            }.getOrNull()
        if (bitmap != null) return bitmap
    }
    return null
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

/** 已经加入名单的标记：单色主文字色对勾，所有选择列表共用。 */
@Composable
internal fun AppEntryAddedMark() {
    FreeIcon(
        spec = FreeIcons.Check,
        contentDescription = null,
        modifier = Modifier.size(FreeTokens.checkIconSize),
        tint = FreeUI.colors.labelPrimary,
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
    val rowVertical = if (LocalCompactRowSpacing.current) FreeTokens.homeRowVertical else FreeTokens.rowVertical
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = FreeTokens.rowHorizontal, vertical = rowVertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FreeIcon(
            spec = FreeIcons.Info,
            contentDescription = null,
            modifier = Modifier.size(FreeTokens.iconSize),
            tint = FreeUI.colors.labelPrimary,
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
 * 页面内容列表直接铺在浅灰/纯黑页面底色上；[FreeCard] 保留为独立表面组件，行与行之间不绘制装饰性分隔线。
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
    val shape = RoundedCornerShape(LocalCardCornerRadius.current)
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

/**
 * 分组标题：页面内容列表内居中显示（无两侧细线装饰，主文字色）；
 * 弹窗/底部弹层等非页面内容（[LocalPageContent] 为 false）保持左对齐。
 * 标题均保留 heading 无障碍语义，不绘制任何装饰线。
 */
@Composable
internal fun FreeCategoryTitle(
    text: String,
    modifier: Modifier = Modifier,
    start: Dp = FreeTokens.sectionTitleStart,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    if (LocalPageContent.current) {
        CenteredCategoryTitle(
            text = text,
            modifier = modifier,
            onClick = onClick,
            onClickLabel = onClickLabel,
        )
    } else {
        val clickModifier =
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = null,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = onClickLabel,
                    onClick = onClick,
                )
            } else {
                Modifier
            }
        FreeText(
            text = text,
            style = FreeUI.textStyles.sectionTitle,
            color = FreeUI.colors.labelSecondary,
            modifier =
                modifier
                    .fillMaxWidth()
                    .padding(
                        start = start,
                        end = FreeTokens.rowHorizontal,
                        top = FreeTokens.sectionTitleTop,
                        bottom = FreeTokens.sectionTitleBottom,
                    )
                    .semantics { heading() }
                    .then(clickModifier),
        )
    }
}

/**
 * 页面单卡内的居中分组标题：不再绘制两侧细线装饰，仅保留居中标题文字（主文字色、现有字号）。
 * 上下留白按实际间距平衡：标题块 top/bottom padding 对称（8dp），叠加行自身上下 padding（16dp）后
 * 上下视觉留白一致；首条目补一份行 padding（24dp）保持首组上下一致。
 */
@Composable
private fun CenteredCategoryTitle(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    val colors = FreeUI.colors
    val topPadding =
        if (LocalPageCardFirstItem.current) {
            FreeTokens.sectionTitleFirstTop
        } else {
            FreeTokens.sectionTitleTop
        }
    val clickModifier =
        if (onClick != null) {
            Modifier.clickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onClickLabel = onClickLabel,
                onClick = onClick,
            )
        } else {
            Modifier
        }
    FreeText(
        text = text,
        style = FreeUI.textStyles.sectionTitle,
        color = colors.labelPrimary,
        textAlign = TextAlign.Center,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(
                    start = FreeTokens.rowHorizontal,
                    end = FreeTokens.rowHorizontal,
                    top = topPadding,
                    bottom = FreeTokens.sectionTitleBottom,
                )
                .semantics { heading() }
                .then(clickModifier),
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
    val compactRowSpacing = LocalCompactRowSpacing.current
    val effectiveVerticalPadding =
        if (compactRowSpacing && verticalPadding == FreeTokens.rowVertical) {
            FreeTokens.homeRowVertical
        } else {
            verticalPadding
        }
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
                .padding(horizontal = FreeTokens.rowHorizontal, vertical = effectiveVerticalPadding),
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
                tint = if (enabled) colors.chevron else colors.disabledNeutral,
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
                                tint = colors.labelPrimary,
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
 * 仅搜索框使用，避免通用搜索图标被替换成留白较大的系统菜单图标。
 * 24 格路径按 20dp 缩放后可见约 17.2dp；圆环和圆头柄一次描画，半透明交接处不会叠黑。
 */
private val SearchFieldIconSpec = FreeIconSpec {
    shape(filled = false, width = 1.66f) {
        moveTo(9.78f, 2.51f)
        cubicTo(13.8f, 2.51f, 17.05f, 5.76f, 17.05f, 9.78f)
        cubicTo(17.05f, 13.8f, 13.8f, 17.05f, 9.78f, 17.05f)
        cubicTo(5.76f, 17.05f, 2.51f, 13.8f, 2.51f, 9.78f)
        cubicTo(2.51f, 5.76f, 5.76f, 2.51f, 9.78f, 2.51f)
        close()
        moveTo(14.92f, 14.92f)
        lineTo(21.48f, 21.48f)
    }
}

/**
 * 设置搜索框：52dp 外层内居中放置 40dp 胶囊。保留 12dp 起点、20dp 图标和 8dp 间距，
 * 使 15sp 占位与输入文字从 40dp 处开始。有输入时才显示清除按钮。
 */
@Composable
internal fun FreeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    leadingIcon: FreeIconSpec? = null,
    onSheet: Boolean = false,
) {
    val colors = FreeUI.colors
    val whiteSheet = onSheet && !LocalFreeIsDark.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // 系统材质合成后是微亮的下缘与透白内高光，而非投影或一圈深色描边。
    val fill = remember(colors) {
        Brush.verticalGradient(
            0f to colors.searchField,
            0.6f to colors.searchField,
            1f to colors.searchFieldBottom,
        )
    }
    val highlight = remember(colors, whiteSheet) {
        val peak = colors.searchFieldStroke
        Brush.verticalGradient(
            0f to peak.copy(alpha = peak.alpha * (if (whiteSheet) 1f else 0.8f)),
            0.5f to peak.copy(alpha = peak.alpha * (if (whiteSheet) 0.8f else 0.1f)),
            1f to peak,
        )
    }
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
                .height(FreeTokens.fieldHeight),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(FreeTokens.fieldCapsuleHeight)
                    .then(
                        if (whiteSheet) {
                            Modifier.background(fill, FreeShapes.fieldCapsule)
                                .sheetSearchRim()
                                .clip(FreeShapes.fieldCapsule)
                        } else {
                            Modifier.clip(FreeShapes.fieldCapsule).background(fill)
                        },
                    )
                    .border(FreeTokens.fieldStroke, highlight, FreeShapes.fieldCapsule)
                    // 悬浮时图标和留白也属于胶囊，不能点穿到后面的应用行。
                    .pointerInput(keyboard) {
                        detectTapGestures {
                            focus.requestFocus()
                            keyboard?.show()
                        }
                    },
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = FreeTokens.fieldPadding,
                            end = FreeTokens.fieldEndPadding,
                        ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leadingIcon != null) {
                    FreeIcon(
                        spec = leadingIcon,
                        contentDescription = null,
                        modifier = Modifier.size(FreeTokens.searchIconSize),
                        tint = colors.fieldHint,
                    )
                    Spacer(Modifier.width(FreeTokens.searchIconGap))
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = singleLine,
                    textStyle = FreeUI.textStyles.fieldText.copy(color = colors.searchFieldText),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    decorationBox = { innerTextField ->
                        Box(modifier = Modifier.fillMaxWidth()) {
                            innerTextField()
                            if (value.isEmpty()) {
                                FreeText(
                                    text = label,
                                    style = FreeUI.textStyles.fieldText,
                                    color = colors.fieldHint,
                                    maxLines = 1,
                                )
                            }
                        }
                    },
                )
                if (value.isNotEmpty()) {
                    Spacer(Modifier.width(FreeTokens.fieldClearGap))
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
                            tint = colors.fieldHint,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 纯白弹层上白描边会融进底色。在同一条圆角轮廓的内外叠加很浅的冷色过渡，
 * 再由原来的 1dp 高光盖住中线。留在 clip 外绘制，左右圆弧和上下缘都不被截掉。
 */
private fun Modifier.sheetSearchRim(): Modifier = drawWithCache {
    val unit = FreeTokens.fieldStroke.toPx()
    val radius = CornerRadius(size.minDimension / 2f)
    val tint = Color(0xFF7B8999)
    val wide = Stroke(width = 6f * unit)
    val mid = Stroke(width = 4f * unit)
    val near = Stroke(width = 3f * unit)
    onDrawBehind {
        drawRoundRect(tint.copy(alpha = 0.02f), cornerRadius = radius, style = wide)
        drawRoundRect(tint.copy(alpha = 0.04f), cornerRadius = radius, style = mid)
        drawRoundRect(tint.copy(alpha = 0.05f), cornerRadius = radius, style = near)
    }
}

/**
 * 页面标准搜索框：胶囊样式 + 统一纵向留白（上 8dp、下 4dp）+ 左侧放大镜 + 灰色占位。
 *
 * 应用/名单过滤一律走这里，各页不再自己拼内边距与图标；交互与 [FreeTextField] 完全一致
 * （点按聚焦、可输入，有内容时出现清除按钮）。
 *
 * 页面和弹层均在列表外定位，使用同一份 16dp 留白；[onSheet] 只区分弹层底色。
 */
@Composable
internal fun FreeSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSheet: Boolean = false,
) {
    FreeTextField(
        value = value,
        onValueChange = onValueChange,
        label = placeholder,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(
                    start = FreeTokens.pageHorizontal,
                    end = FreeTokens.pageHorizontal,
                    top = FreeTokens.fieldTopGap,
                    bottom = FreeTokens.fieldBottomGap,
                ),
        singleLine = true,
        leadingIcon = SearchFieldIconSpec,
        onSheet = onSheet,
    )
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
 * 自绘滑条：8dp 细轨道 + 已填充进度（无白色圆形滑块），填充长度代表当前值。
 *
 * 不直接用 Material3 的 Slider：自研轨道能严格套用系统蓝/中性色令牌。
 * 触控区高 [FreeTokens.sliderTouch]，点按与拖动都能改值，禁用态整条转灰且不响应触摸；
 * 轨道宽度/高度与左右位置保持原参数不变。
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
        // 去掉白色圆形滑块：仅保留滑轨与已填充进度；轨道宽度/高度/左右位置与触控映射保持不变。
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
                    // 用户要求：居中弹窗（含更新通知/更新弹窗）改用**卡片色**，不再走半透明磨砂玻璃。
                    // 取主题既有卡片底色 backgroundElevated（浅色 Light.SURFACE 纯白 / 深色 Dark.SURFACE 0x1C1C1E），
                    // 不新增任何色值；圆角/阴影/边距/按钮布局保持不变，弹窗外的系统遮罩仍是半透明黑。
                    .background(colors.backgroundElevated)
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
            CompositionLocalProvider(LocalPageContent provides false) {
                content()
            }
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
    // 搜索面板自行在手柄下方摆放可折叠标题；普通选择面板沿用固定标题。
    title: String?,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.(titleDrag: Modifier) -> Unit,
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
                        // 用户要求：底部弹层本体改用**卡片色**（不再用半透明磨砂玻璃/透明底）。
                        // 颜色取主题既有卡片底色 backgroundElevated（浅色纯白 SURFACE / 深色 Dark.SURFACE），
                        // 不新增任何自定义色值；圆角、阴影与拖拽指示条保持原样。
                        // 底色绘制节点位于 navigationBarsPadding 外层：弹层表面完整覆盖到底部导航栏安全区，
                        // 内容再在 padding 内缩，避免导航栏区域露出下层内容。
                        .background(colors.backgroundElevated)
                        .navigationBarsPadding()
                        .then(if (title == null) Modifier.imePadding() else Modifier),
            ) {
                val titleDrag = Modifier.draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta -> dragBy(delta) },
                    onDragStopped = { velocity -> settleDown(velocity) },
                )
                Column(modifier = Modifier.fillMaxWidth().then(titleDrag)) {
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
                    if (title != null) SheetTitle(title)
                }
                CompositionLocalProvider(LocalPageContent provides false) {
                    content(titleDrag)
                }
                Spacer(Modifier.height(FreeTokens.sheetBottomSpacing))
            }
        }
    }
}

@Composable
internal fun SheetTitle(title: String, modifier: Modifier = Modifier) {
    FreeText(
        text = title,
        style = FreeUI.textStyles.sheetTitle,
        color = FreeUI.colors.labelPrimary,
        modifier = modifier.fillMaxWidth().padding(
            start = FreeTokens.pageHorizontal,
            end = FreeTokens.pageHorizontal,
            top = FreeTokens.sheetTitleTop,
            bottom = FreeTokens.sheetTitleBottom,
        ),
    )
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
