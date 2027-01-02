package io.github.hoerire.free.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.logic.theme.SearchHeaderRules
import io.github.hoerire.free.theme.FreeTokens
import io.github.hoerire.free.theme.FreeUI
import kotlin.math.roundToInt

/** 与 FreeSearchField 逐层取整一致。占位不含输入控件，位置和高度均不受折叠进度影响。 */
@Composable
internal fun SearchAnchor() {
    Spacer(
        Modifier.padding(top = FreeTokens.fieldTopGap, bottom = FreeTokens.fieldBottomGap)
            .height(FreeTokens.fieldHeight),
    )
}

private fun Density.anchorHeightPx() =
    FreeTokens.fieldTopGap.roundToPx() + FreeTokens.fieldHeight.roundToPx() + FreeTokens.fieldBottomGap.roundToPx()

private fun LazyListState.distanceToHeader(anchorIndex: Int, travelPx: Int, anchorHeight: Int): Int {
    val info = layoutInfo
    return SearchHeaderRules.displacementPx(
        anchorIndex = anchorIndex,
        anchorOffsetPx = info.visibleItemsInfo.firstOrNull { it.index == anchorIndex }?.offset,
        anchorHeightPx = anchorHeight,
        firstIndex = firstVisibleItemIndex,
        firstOffsetPx = firstVisibleItemScrollOffset,
        viewportEndPx = info.viewportEndOffset,
        travelPx = travelPx,
    )
}

/** 深处开始过滤时，从吸顶线下的第一条结果开始，而不是由原应用的 key 重新定位到名单中间。 */
private fun LazyListState.prepareFilter(anchorIndex: Int, travelPx: Int, anchorHeight: Int) {
    val distance = distanceToHeader(anchorIndex, travelPx, anchorHeight)
    if (distance >= 0 && (firstVisibleItemIndex > anchorIndex || distance == travelPx)) {
        requestScrollToItem(anchorIndex, distance)
    }
}

@Composable
internal fun PageSearchBar(
    title: String,
    onBack: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    list: LazyListState,
    bounce: VerticalBounceState,
    topInset: Dp,
    anchorIndex: Int,
) {
    // 使用返回按钮的中线对齐胶囊中线，状态栏由外层统一避让，不重复计入 Lazy 的坐标。
    val density = LocalDensity.current
    val expandedTop = with(density) { topInset.roundToPx() }
    val pinnedTop = with(density) {
        FreeTokens.topBarFloatingTop.roundToPx() - FreeTokens.fieldTopGap.roundToPx() +
            (FreeTokens.topBarFloatingHeight.roundToPx() - FreeTokens.fieldHeight.roundToPx()) / 2
    }
    val travel = (expandedTop - pinnedTop).coerceAtLeast(0)
    val anchorHeight = density.anchorHeightPx()
    val distance by remember(list, anchorIndex, travel, anchorHeight) {
        derivedStateOf(structuralEqualityPolicy()) { list.distanceToHeader(anchorIndex, travel, anchorHeight) }
    }
    var focused by remember { mutableStateOf(false) }
    if (focused) {
        val ime = WindowInsets.ime
        LaunchedEffect(list, ime, density, anchorIndex, expandedTop, travel, anchorHeight) {
            // 横屏/小窗里键盘可能盖住场景卡下的输入框。只在视口变矮时滚动真实列表，
            // 不监听位移来反向驱动列表，也不在关闭键盘或普通滚动时抢走手势。
            var previousHeight = Int.MAX_VALUE
            snapshotFlow { list.layoutInfo.viewportSize.height }.collect { height ->
                if (height <= 0) return@collect
                if (height < previousHeight && ime.getBottom(density) > 0 &&
                    distance < travel && expandedTop - distance + anchorHeight > height
                ) {
                    list.requestScrollToItem(anchorIndex, travel)
                }
                previousHeight = height
            }
        }
    }
    FloatingGlassTopBar(
        onBack = onBack,
        title = title,
        titleModifier = Modifier.graphicsLayer {
            val fraction = SearchHeaderRules.progress(distance, travel)
            alpha = SearchHeaderRules.titleAlpha(fraction)
            translationY = -size.height * fraction * 0.5f
        },
    )
    FreeSearchField(
        value = query,
        onValueChange = {
            list.prepareFilter(anchorIndex, travel, anchorHeight)
            onQueryChange(it)
        },
        placeholder = stringResource(R.string.search_apps_only_placeholder),
        modifier = Modifier.fillMaxSize().statusBarsPadding().clipToBounds().onFocusChanged {
            focused = it.hasFocus
        }.layout { measurable, constraints ->
            // 只测输入框，不改变列表视口；开始靠近圆形返回按钮时，平滑让出原标题的起始缩进。
            val fraction = SearchHeaderRules.progress(distance, travel)
            val inset = ((FreeTokens.topBarBack + 10.dp).toPx() * SearchHeaderRules.backInsetFraction(fraction))
                .roundToInt().coerceAtMost(constraints.maxWidth)
            val width = constraints.maxWidth - inset
            val field = measurable.measure(Constraints.fixedWidth(width))
            layout(constraints.maxWidth, constraints.maxHeight) {
                val y = SearchHeaderRules.fieldTopPx(expandedTop, distance, bounce.currentOffset.roundToInt())
                field.placeRelative(inset, y)
            }
        },
    )
}

/**
 * 搜索弹层的手柄与下拉关闭仍由 FreeBottomSheet 管理。先量原标题，再固定弹层与列表的高度；
 * 位移只在放置阶段读取，不用 onSizeChanged 回写标题高度，也不随滚动改变视口或重建输入框。
 */
@Composable
internal fun SearchPickerSheet(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onDismissed: (() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    FreeBottomSheet(
        show = show,
        title = null,
        onDismissRequest = onDismissRequest,
        onDismissed = onDismissed,
    ) { titleDrag ->
        val list = rememberLazyListState()
        val background = FreeUI.colors.backgroundElevated
        // Dialog 与页面不在同一棵坐标树。只共享本弹层列表，不采标题、手柄或下层页面。
        val backdrop = rememberFreeBackdropBlurState { list.layoutInfo }
        SubcomposeLayout(Modifier.fillMaxWidth().clipToBounds()) { constraints ->
            val width = constraints.maxWidth
            // 极矮小窗优先给输入框留出空间，不能让大字号标题把它挤到键盘下。
            val fieldHeight = anchorHeightPx()
            val titleSpace = (constraints.maxHeight - fieldHeight).coerceAtLeast(0)
            val titleRow = subcompose("title") { SheetTitle(title, titleDrag) }
                .single().measure(constraints.copy(minHeight = 0, maxHeight = titleSpace))
            val travel = titleRow.height
            // 与展开时的「标题 + 剩余高度的 85%」一致，标题换行或字体放大时也以实测高度为准。
            val bodySpace = constraints.maxHeight - travel
            val height = travel + maxOf((bodySpace * 0.85f).roundToInt(), minOf(fieldHeight, bodySpace))
            val topPadding = travel.toDp()
            val anchorHeight = fieldHeight + 6.dp.roundToPx()
            val results = subcompose("results") {
                LazyColumn(
                    modifier = Modifier.freeBackdropBlurSource(backdrop, background),
                    state = list,
                    contentPadding = PaddingValues(top = topPadding),
                ) {
                    item(key = "search") {
                        SearchAnchor()
                        Spacer(Modifier.height(6.dp))
                    }
                    content()
                }
            }.single().measure(Constraints.fixed(width, height))
            val search = subcompose("search") {
                CompositionLocalProvider(LocalFreeBackdropBlur provides backdrop) {
                    FreeSearchField(
                        value = query,
                        onValueChange = {
                            list.prepareFilter(0, travel, anchorHeight)
                            onQueryChange(it)
                        },
                        placeholder = placeholder,
                        // 白底只遮住胶囊外的滚动条目；胶囊内部从独立的 results 层取样。
                        modifier = Modifier.background(background).then(titleDrag),
                    )
                }
            }.single().measure(Constraints.fixedWidth(width))
            layout(width, height) {
                val distance = list.distanceToHeader(0, travel, anchorHeight)
                val fraction = SearchHeaderRules.progress(distance, travel)
                results.placeRelative(0, 0)
                titleRow.placeRelativeWithLayer(0, -distance) { alpha = SearchHeaderRules.titleAlpha(fraction) }
                search.placeRelative(0, travel - distance)
            }
        }
    }
}
