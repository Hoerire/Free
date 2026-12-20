package io.github.hoerire.free.window.radial

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.gesture.CornerSide
import io.github.hoerire.free.gesture.GesturePoint
import io.github.hoerire.free.gesture.RadialGeometry
import io.github.hoerire.free.platform.coloros.sidebar.SidebarProtocol
import io.github.hoerire.free.window.radial.AdaptiveOverlayGeometry
import io.github.hoerire.free.window.radial.AdaptiveOverlayMetrics
import io.github.hoerire.free.window.radial.AllAppsActionHandoff
import io.github.hoerire.free.window.radial.AllAppsActionHandoff.Action
import io.github.hoerire.free.window.radial.AllAppsPanelGeometry
import io.github.hoerire.free.window.radial.AllAppsPanelMotion
import io.github.hoerire.free.window.radial.CornerRadialLayoutRequest
import io.github.hoerire.free.window.radial.CornerRadialLayoutResolver
import io.github.hoerire.free.window.radial.IconContentMetrics
import io.github.hoerire.free.window.radial.MorePanelSession
import io.github.hoerire.free.window.radial.MorePanelSession.Effect
import io.github.hoerire.free.window.radial.OverlaySafeInsets
import io.github.hoerire.free.window.radial.PanelRevealMotion
import io.github.hoerire.free.window.radial.RadialExitMotion
import io.github.hoerire.free.window.radial.RadialHandoffMotion
import io.github.hoerire.free.window.radial.RadialIconGeometry

// ==== 来源：window/AdaptiveOverlayGeometryTest.kt ====
class AdaptiveOverlayGeometryTest {
    private val phoneInsets = OverlaySafeInsets(left = 176f, top = 176f, right = 176f, bottom = 176f)

    @Test
    fun `菜单按实际系统栏收缩而面板保留更大的安全边距`() {
        val panelInsets = OverlaySafeInsets(left = 80f, top = 80f, right = 80f, bottom = 80f)
        val barInsets = OverlaySafeInsets(top = 40f, bottom = 24f)
        val metrics = AdaptiveOverlayGeometry.calculate(
            anchorOnLeft = true,
            panelItemCount = 40,
            fontScale = 1f,
            radialInsets = barInsets,
            radialItemCount = 7,
            density = 1f,
            systemIconSize = 64f,
            safeInsets = panelInsets,
            height = 890f,
            width = 400f,
        )
        assertEquals(242f, metrics.radial.radius, 0.001f)
        assertTrue(metrics.panel.bounds.left >= panelInsets.left)
        val layout = RadialGeometry.layout(
            CornerSide.Left,
            400f,
            890f - barInsets.top - barInsets.bottom,
            metrics.radial.radius,
            7,
            barInsets.left,
            barInsets.top,
        )
        assertEquals(0f, layout.origin.x, 0f)
        assertEquals(866f, layout.origin.y, 0f)
    }

    @Test
    fun `面板始终落在安全内容区里`() {
        val panel = phone(fontScale = 1f, itemCount = 40).panel
        val bounds = panel.bounds
        assertTrue("left", bounds.left >= phoneInsets.left)
        assertTrue("top", bounds.top >= phoneInsets.top)
        assertTrue("right", bounds.right <= PHONE_WIDTH - phoneInsets.right)
        assertTrue("bottom", bounds.bottom <= PHONE_HEIGHT - phoneInsets.bottom)
        assertTrue("columns", panel.columns > 0)
        assertTrue("maxScroll", panel.maxScroll > 0f)
    }

    @Test
    fun `大字号减少列数而不是撑出安全区`() {
        val normal = phone(fontScale = 1f, itemCount = 40).panel
        val large = phone(fontScale = 2f, itemCount = 40).panel
        assertTrue(large.columns <= normal.columns)
        assertTrue(large.labelTextSize > normal.labelTextSize)
        assertTrue(large.bounds.right <= PHONE_WIDTH - phoneInsets.right)
    }

    @Test
    fun `短清单不预留用不到的网格列`() {
        val short = phone(fontScale = 1f, itemCount = 2).panel
        val long = phone(fontScale = 1f, itemCount = 40).panel
        assertEquals(2, short.columns)
        assertTrue(short.bounds.width < long.bounds.width)
    }

    @Test
    fun `图标文字分离且文字内边距只作用于自己的格子`() {
        val panel = phone(fontScale = 1f, itemCount = 40).panel
        val cellWidth = (panel.bounds.width - panel.contentHorizontalPadding * 2) / panel.columns
        assertTrue("labelTop", panel.labelTopOffset > panel.iconDiameter / 2)
        assertTrue("cellHeight", panel.cellHeight > panel.iconDiameter + panel.labelTextSize)
        assertTrue("cellWidth", cellWidth - panel.horizontalTextPadding * 2 > panel.iconDiameter)
    }

    @Test
    fun `左右安全边距不参与手势弧的收缩`() {
        val edgeToEdge = AdaptiveOverlayGeometry.calculate(
            density = DENSITY,
            radialItemCount = 7,
            width = PHONE_WIDTH,
            height = PHONE_HEIGHT,
            safeInsets = OverlaySafeInsets(top = 176f, bottom = 176f),
            systemIconSize = PHONE_ICON,
            fontScale = 1f,
            panelItemCount = 40,
            anchorOnLeft = true,
        )
        val inset = phone(fontScale = 1f, itemCount = 40)
        assertEquals(edgeToEdge.radial.radius, inset.radial.radius, 0.001f)
        assertEquals(edgeToEdge.radial.plateDiameter, inset.radial.plateDiameter, 0.001f)
    }

    @Test
    fun `紧凑窗口下面板也不越出可用空间`() {
        val insets = OverlaySafeInsets(left = 40f, top = 40f, right = 40f, bottom = 40f)
        val panel = AdaptiveOverlayGeometry.calculate(
            anchorOnLeft = true,
            panelItemCount = 20,
            fontScale = 2f,
            systemIconSize = 120f,
            safeInsets = insets,
            height = 300f,
            width = 200f,
            radialItemCount = 7,
            density = DENSITY,
        ).panel
        assertTrue("left", panel.bounds.left >= insets.left)
        assertTrue("top", panel.bounds.top >= insets.top)
        assertTrue("right", panel.bounds.right <= 200f - insets.right)
        assertTrue("bottom", panel.bounds.bottom <= 300f - insets.bottom)
    }

    @Test
    fun `更宽的竖屏窗口按可用宽度增加列数`() {
        val narrow = phone(fontScale = 1f, itemCount = 60)
        val wide = AdaptiveOverlayGeometry.calculate(
            density = DENSITY,
            radialItemCount = 7,
            width = 2200f,
            height = 2800f,
            safeInsets = OverlaySafeInsets(left = 120f, top = 120f, right = 120f, bottom = 120f),
            systemIconSize = PHONE_ICON,
            fontScale = 1f,
            panelItemCount = 60,
            anchorOnLeft = true,
        )
        assertTrue(wide.panel.columns > narrow.panel.columns)
        assertTrue(wide.panel.bounds.right <= 2200f - 120f)
    }

    private fun phone(fontScale: Float, itemCount: Int): AdaptiveOverlayMetrics =
        AdaptiveOverlayGeometry.calculate(
            density = DENSITY,
            radialItemCount = 7,
            width = PHONE_WIDTH,
            height = PHONE_HEIGHT,
            safeInsets = phoneInsets,
            systemIconSize = PHONE_ICON,
            fontScale = fontScale,
            panelItemCount = itemCount,
            anchorOnLeft = false,
        )

    private companion object {
        const val PHONE_WIDTH = 1440f
        const val PHONE_HEIGHT = 3136f
        const val DENSITY = 3f
        const val PHONE_ICON = 192f
    }
}

// ==== 来源：window/AllAppsActionHandoffTest.kt ====
/**
 * 「全部应用」面板的一次选择只执行一次：应用立即执行，取屏类要等面板隐藏，取消后不再补执行。
 */
class AllAppsActionHandoffTest {
    private fun handoff() = AllAppsActionHandoff()

    @Test
    fun `退场期间启动的应用不会在退场结束时重复启动`() {
        val session = handoff()
        assertEquals(Action.ExecuteNow, session.select(false))
        assertEquals("同一次选择只认第一条消息", Action.Ignore, session.select(false))
        assertFalse(session.hidden())
    }

    @Test
    fun `取屏工具等隐藏帧且只执行一次`() {
        val session = handoff()
        assertEquals(Action.ExecuteWhenHidden, session.select(true))
        assertEquals(Action.Ignore, session.select(true))
        assertTrue("隐藏帧到点才执行", session.hidden())
        assertFalse("隐藏帧只交付一次", session.hidden())
    }

    @Test
    fun `退场途中锁屏或切换用户会撤销待执行工具`() {
        val session = handoff()
        session.select(true)
        session.cancel()
        assertFalse(session.hidden())
        assertEquals(Action.Ignore, session.select(false))
    }
}

// ==== 来源：window/AllAppsPanelGeometryTest.kt ====
class AllAppsPanelGeometryTest {
    private val dimensions = AllAppsPanelGeometry.Dimensions(
        maxWidth = 360,
        maxHeight = 640,
        portraitHeight = 578,
        minMargin = 16,
        maxMargin = 40,
        gap = 12,
    )

    private fun place(
        width: Int,
        height: Int,
        mode: AllAppsPanelGeometry.Mode,
        leftSide: Boolean,
        insets: IntArray = intArrayOf(0, 0, 0, 0),
    ) = AllAppsPanelGeometry.calculate(
        width, height, dimensions, mode, leftSide,
        insets[0], insets[1], insets[2], insets[3],
    )

    @Test
    fun `竖屏沿用原生尺寸并允许贴另一条边镜像`() {
        val left = place(411, 896, AllAppsPanelGeometry.Mode.Portrait, leftSide = true)
        val right = place(411, 896, AllAppsPanelGeometry.Mode.Portrait, leftSide = false)

        assertEquals(12, left.left)
        assertEquals(159, left.top)
        assertEquals(360, left.width)
        assertEquals(578, left.height)
        assertEquals("镜像只翻转水平位置", 411 - left.left - left.width, right.left)
        assertEquals(left.top, right.top)
    }

    @Test
    fun `键盘与挖孔只压缩可用区域不越出安全区`() {
        val insets = intArrayOf(25, 30, 0, 360)
        for (mode in AllAppsPanelGeometry.Mode.entries) {
            val bounds = place(411, 896, mode, leftSide = false, insets = insets)
            assertTrue("$mode 左沿越界", bounds.left >= 25)
            assertTrue("$mode 上沿越界", bounds.top >= 30)
            assertTrue("$mode 右沿越界", bounds.left + bounds.width <= 411)
            assertTrue("$mode 下沿越界", bounds.top + bounds.height <= 536)
        }
    }

    @Test
    fun `半折叠把内容整体压到屏幕下半部`() {
        val bounds = place(900, 700, AllAppsPanelGeometry.Mode.Tabletop, leftSide = true)
        assertEquals(366, bounds.top)
        assertEquals(318, bounds.height)
    }

    @Test
    fun `极小窗口也不会产生非正尺寸或负坐标`() {
        val bounds = place(20, 30, AllAppsPanelGeometry.Mode.Portrait, leftSide = true)
        assertTrue(bounds.width in 1..20)
        assertTrue(bounds.height in 1..30)
        assertTrue(bounds.left >= 0 && bounds.left + bounds.width <= 20)
        assertTrue(bounds.top >= 0 && bounds.top + bounds.height <= 30)
    }

    @Test
    fun `竖屏比例高度按屏幕六成计算并以 maxHeight 封顶`() {
        val ratioDimensions = dimensions.copy(portraitHeightRatio = 0.6f)
        val small = AllAppsPanelGeometry.calculate(
            1000, 1000, ratioDimensions, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
        )
        assertEquals(600, small.height)
        assertEquals(200, small.top)

        val capped = AllAppsPanelGeometry.calculate(
            1000, 5000, ratioDimensions, AllAppsPanelGeometry.Mode.Portrait, leftSide = true,
        )
        assertEquals(640, capped.height)
        assertEquals((5000 - 640) / 2, capped.top)
    }

    @Test
    fun `全屏宿主容器卡片尺寸与内层一致 并按触发侧与安全区摆放`() {
        val host = AllAppsPanelGeometry.HostPanel(
            hostWidth = 1264,
            hostHeight = 2778,
            offsetLeft = 56,
            offsetTop = 556,
            panelWidth = 1152,
            panelHeight = 1666,
            panelTop = 556,
        )
        val left = AllAppsPanelGeometry.placeHostPanel(
            host, 1264, 2778, gap = 42, leftSide = true,
        )
        assertEquals(42, left.left)
        assertEquals(556, left.top)
        assertEquals(1152, left.width)
        assertEquals(1666, left.height)

        val right = AllAppsPanelGeometry.placeHostPanel(
            host, 1264, 2778, gap = 42, leftSide = false,
        )
        assertEquals(1264 - 42 - 1152, right.left)
        assertEquals(left.top, right.top)
        assertEquals(left.width, right.width)
        assertEquals(left.height, right.height)

        val inset = AllAppsPanelGeometry.placeHostPanel(
            host, 1264, 2778, gap = 42, leftSide = true,
            insetLeft = 40, insetTop = 100, insetRight = 40, insetBottom = 600,
        )
        assertTrue(inset.left >= 40)
        assertTrue(inset.left + inset.width <= 1264 - 40)
        assertTrue(inset.top >= 100)
        assertTrue(inset.top + inset.height <= 2778 - 600)
    }
}

// ==== 来源：window/AllAppsPanelMotionTest.kt ====
class AllAppsPanelMotionTest {
    @Test
    fun `退场同一中心收缩且透明度先归零`() {
        assertEquals(AllAppsPanelMotion.Frame(1f, 1f), AllAppsPanelMotion.exit(0f))
        val early = AllAppsPanelMotion.exit(0.15f)
        assertEquals(0.1790f, early.alpha, 0.001f)
        assertEquals(0.5227f, early.scale, 0.001f)
        // 透明度要走得比缩放快，否则会看到面板缩成一个实心块再消失。
        assertTrue(early.alpha < (early.scale - 0.3f) / 0.7f)
    }

    @Test
    fun `退场单调收敛且到清理时限前已不可见`() {
        val frames = (0..1_000).map { AllAppsPanelMotion.exit(it / 1_000f) }
        frames.zipWithNext().forEach { (previous, current) ->
            assertTrue(current.alpha <= previous.alpha)
            assertTrue(current.scale <= previous.scale)
            assertTrue(current.scale >= 0.3f)
        }
        assertTrue(AllAppsPanelMotion.exit(0.5f).alpha < AllAppsPanelMotion.EXIT_ALPHA_THRESHOLD)
    }

    @Test
    fun `入场从全透明九折开始并单调收敛到满格`() {
        // 底板与内容共用 alpha：首帧完全透明；缩放只从 90% 起，避免成窄条。
        assertEquals(AllAppsPanelMotion.Frame(0f, 0.9f), AllAppsPanelMotion.enter(0f))
        val frames = (0..1_000).map { AllAppsPanelMotion.enter(it / 1_000f) }
        frames.zipWithNext().forEach { (previous, current) ->
            assertTrue(current.alpha >= previous.alpha && current.alpha <= 1f)
            assertTrue(current.scale >= previous.scale && current.scale <= 1f)
        }
        assertTrue(frames.last().scale > 0.999f)
    }
}

// ==== 来源：window/CornerRadialLayoutResolverTest.kt ====
/**
 * 布局换算只做两件事：把宿主数据交给几何计算，再把结果原样交回。
 * 两套让位口径不能混用：菜单只让系统栏，面板还要让手势区与圆角。
 */
class CornerRadialLayoutResolverTest {
    private var fontReads = 0
    private val resolver =
        CornerRadialLayoutResolver(
            radialInsets = { OverlaySafeInsets(left = 10f, top = 20f, right = 30f, bottom = 40f) },
            systemIconSize = { 60f },
            fontScale = {
                fontReads++
                1.5f
            },
        )
    private val panelSafeArea = OverlaySafeInsets(left = 0f, top = 100f, right = 0f, bottom = 120f)

    private fun request(side: CornerSide = CornerSide.Left) =
        CornerRadialLayoutRequest(
            side = side,
            radialSlots = 5,
            hitRangeDp = 100,
            iconSizeDp = 44,
            radiusPercent = 100,
            panelItemCount = 6,
        )

    @Test
    fun `菜单的扇形按菜单自己的让位布局`() {
        val result =
            resolver.resolve(
                widthPx = 1080,
                heightPx = 2400,
                safeArea = panelSafeArea,
                density = 3f,
                request = request(),
            )

        // 左侧菜单的圆心在左侧让位之后、底部让位之上。
        assertEquals(GesturePoint(10f, 2360f), result.layout.origin)
        assertEquals(5, result.layout.itemCenters.size)
        assertTrue(result.layout.itemCenters.all { it.x >= 10f && it.y <= 2360f })
    }

    @Test
    fun `右侧菜单的圆心落在右侧让位之前`() {
        val result =
            resolver.resolve(
                widthPx = 1080,
                heightPx = 2400,
                safeArea = panelSafeArea,
                density = 3f,
                request = request(side = CornerSide.Right),
            )

        assertEquals(1050f, result.layout.origin.x, 0f)
        assertEquals(CornerSide.Right, result.layout.side)
    }

    @Test
    fun `设置值原样交给几何计算`() {
        val result =
            resolver.resolve(
                widthPx = 1080,
                heightPx = 2400,
                safeArea = panelSafeArea,
                density = 3f,
                request = request(),
            )

        assertEquals(300f, result.metrics.radial.selectionEnterRadius, 0.001f)
        assertEquals(1, fontReads)
    }

    @Test
    fun `面板按整页让位计算且不超出窗口`() {
        val result =
            resolver.resolve(
                widthPx = 1080,
                heightPx = 2400,
                safeArea = panelSafeArea,
                density = 3f,
                request = request(),
            )

        val bounds = result.metrics.panel.bounds
        assertTrue(bounds.left >= 0f)
        assertTrue(bounds.right <= 1080f)
        assertTrue(bounds.bottom <= 2400f - 120f + 0.001f)
    }
}

// ==== 来源：window/IconContentMetricsTest.kt ====
class IconContentMetricsTest {
    /** 生成一张 [size]×[size] 的 ARGB 像素表，内容区域由 [content] 决定。 */
    private fun frame(size: Int, content: (x: Int, y: Int) -> Int): IntArray =
        IntArray(size * size) { index -> content(index % size, index / size) }

    @Test
    fun fullBleedIconMeasuresAsFullFrame() {
        val pixels = frame(8) { _, _ -> 0xFFFFFFFF.toInt() }
        assertEquals(1f, IconContentMetrics.contentRatioOf(8, 8, pixels), 0.0001f)
    }

    @Test
    fun paddedIconMeasuresOnlyItsVisibleContent() {
        // 8×8 里只有中间 4×4 有像素：内容占外框一半。
        val pixels =
            frame(8) { x, y ->
                if (x in 2..5 && y in 2..5) 0xFFFFFFFF.toInt() else 0
            }
        assertEquals(0.5f, IconContentMetrics.contentRatioOf(8, 8, pixels), 0.0001f)
    }

    @Test
    fun asymmetricContentUsesTheLongerSide() {
        // 宽 6、高 3 的横条：按长边算，8 里的 6 → 0.75。
        val pixels =
            frame(8) { x, y ->
                if (x in 1..6 && y in 3..5) 0xFFFFFFFF.toInt() else 0
            }
        assertEquals(0.75f, IconContentMetrics.contentRatioOf(8, 8, pixels), 0.0001f)
    }

    @Test
    fun faintShadowDoesNotCountAsContent() {
        // alpha 20 低于可见阈值（32），整张按「没有内容」处理，回落到满幅。
        val pixels = frame(8) { _, _ -> 0x14FFFFFF }
        assertEquals(1f, IconContentMetrics.contentRatioOf(8, 8, pixels), 0.0001f)
    }

    @Test
    fun fullyTransparentIconFallsBackToFullFrame() {
        val pixels = frame(8) { _, _ -> 0 }
        assertEquals(1f, IconContentMetrics.contentRatioOf(8, 8, pixels), 0.0001f)
    }

    @Test
    fun tinyContentIsClampedSoThePlateNeverCollapses() {
        // 100×100 里只有 2×2：真实占比 0.02，但圆盘不能缩成一个点。
        val pixels =
            frame(100) { x, y ->
                if (x in 49..50 && y in 49..50) 0xFFFFFFFF.toInt() else 0
            }
        assertEquals(0.2f, IconContentMetrics.contentRatioOf(100, 100, pixels), 0.0001f)
    }

    @Test
    fun alphaJustAboveThresholdCountsAsContent() {
        // 阈值是「> 32 才算」，33 刚好越过：4×4 里占 1 格。
        val pixels = frame(4) { x, y -> if (x == 1 && y == 1) 0x21FFFFFF else 0 }
        assertEquals(0.25f, IconContentMetrics.contentRatioOf(4, 4, pixels), 0.0001f)
    }
}

// ==== 来源：window/MorePanelSessionTest.kt ====
class MorePanelSessionTest {
    private fun session(id: String = REQUEST, budget: Long = 100L) = MorePanelSession(id, budget)

    /** 已经拿到 Open 的会话：后续只测 shown/committed/cleaned 的分支。 */
    private fun opened(id: String = REQUEST, budget: Long = 100L): MorePanelSession =
        session(id, budget).apply {
            assertSame(Effect.Open, ready(id, 10L, budget + 100L))
        }

    @Test
    fun `冷启动握手不占用面板打开预算`() {
        val startedAt = 1_000L
        val readyAt = startedAt + 6_000L
        val panel = MorePanelSession("cold", startedAt + SidebarProtocol.PREPARE_TIMEOUT_MS)

        assertSame(Effect.Open, panel.ready("cold", readyAt, readyAt + SidebarProtocol.OPEN_TIMEOUT_MS))
        assertSame(Effect.Confirm, panel.shown("cold", readyAt + 2_000L))
        assertSame(Effect.Shown, panel.committed("cold"))
    }

    @Test
    fun `取消之后迟到的冷启动回复不能再打开面板`() {
        val panel = MorePanelSession("cold", SidebarProtocol.PREPARE_TIMEOUT_MS)
        assertSame(Effect.Abandon, panel.cancel(allowFallback = false))
        assertSame(Effect.None, panel.ready("cold", 6_000L, 9_000L))
        assertSame(Effect.None, panel.shown("cold", 6_500L))
    }

    @Test
    fun `原生面板要等到显示与提交两个确认`() {
        val panel = session(id = "request")
        assertSame(Effect.Open, panel.ready("request", 10L, 200L))
        assertSame(Effect.Confirm, panel.shown("request", 50L))
        assertSame(MorePanelSession.Phase.Confirming, panel.phase)
        assertSame(Effect.Shown, panel.committed("request"))
        assertSame(Effect.None, panel.cleaned("request"))
    }

    @Test
    fun `重复的打开与确认消息只生效一次`() {
        val panel = session(id = "request")
        assertSame(Effect.Open, panel.ready("request", 10L, 200L))
        assertSame(Effect.None, panel.ready("request", 11L, 201L))
        assertSame(Effect.Confirm, panel.shown("request", 20L))
        assertSame(Effect.None, panel.shown("request", 21L))
        assertSame(Effect.Shown, panel.committed("request"))
        assertSame(Effect.None, panel.committed("request"))
    }

    @Test
    fun `准备超时可以不经原生界面直接回退`() {
        val panel = session(id = "request")
        assertSame(Effect.Fallback, panel.ready("request", 100L, 200L))
        assertSame(Effect.None, panel.ready("request", 101L, 201L))
    }

    @Test
    fun `准备阶段能力不可用清理后直接回退内建面板`() {
        val panel = session(id = "request")
        assertSame(Effect.Fallback, panel.cleaned("request"))
        assertSame(Effect.None, panel.cleaned("request"))
        assertSame(MorePanelSession.Phase.Finished, panel.phase)
    }

    @Test
    fun `打开超时先取消并清理后才允许回退`() {
        val panel = opened()
        assertSame(Effect.Cancel, panel.timeout())
        assertSame(MorePanelSession.Phase.Cancelling, panel.phase)
        assertSame(Effect.None, panel.shown("request", 220L))
        assertSame(Effect.Fallback, panel.cleaned("request"))
        assertSame(Effect.None, panel.cleaned("request"))
    }

    @Test
    fun `清理结果不明时不会再开第二个面板`() {
        val panel = opened()
        assertSame(Effect.Cancel, panel.timeout())
        assertSame(Effect.Abandon, panel.timeout())
        assertSame(Effect.None, panel.cleaned("request"))
    }

    @Test
    fun `迟到的显示消息按取消处理`() {
        val panel = opened()
        assertSame(Effect.Cancel, panel.shown("request", 200L))
        assertSame(Effect.Fallback, panel.cleaned("request"))
    }

    @Test
    fun `模式切换或环境变化取消时不回退`() {
        val preparing = session(id = "preparing")
        assertSame(Effect.Abandon, preparing.cancel(allowFallback = false))

        val opening = opened(id = "opening")
        assertSame(Effect.Cancel, opening.cancel(allowFallback = false))
        assertSame(Effect.Abandon, opening.cleaned("opening"))
    }

    @Test
    fun `超时清理期间的环境变化会压掉回退`() {
        val panel = opened()
        panel.timeout()
        assertSame(Effect.None, panel.cancel(allowFallback = false))
        assertSame(Effect.Abandon, panel.cleaned("request"))
    }

    @Test
    fun `已提交的原生面板赢得取消竞争`() {
        val panel = opened()
        panel.shown("request", 20L)
        panel.cancel(allowFallback = true)
        assertSame(Effect.Shown, panel.committed("request"))
        assertSame(Effect.None, panel.cleaned("request"))
    }

    @Test
    fun `旧请求的迟到消息影响不了新请求`() {
        val panel = session(id = "new")
        assertSame(Effect.None, panel.ready("old", 10L, 200L))
        assertSame(Effect.None, panel.shown("old", 20L))
        assertSame(Effect.None, panel.committed("old"))
        assertSame(Effect.None, panel.cleaned("old"))
        assertSame(Effect.None, panel.abort("old"))
        assertSame(MorePanelSession.Phase.Preparing, panel.phase)
    }

    private companion object {
        const val REQUEST = "request"
    }
}

// ==== 来源：window/PanelRevealMotionTest.kt ====
class PanelRevealMotionTest {
    @Test
    fun `形状从种子尺寸长满容器`() {
        val container = 800f
        val seed = 120f
        assertEquals(seed, PanelRevealMotion.extent(container, seed, 0f), 0f)
        assertEquals((container + seed) / 2f, PanelRevealMotion.extent(container, seed, 0.5f), 0f)
        assertEquals(container, PanelRevealMotion.extent(container, seed, 1f), 0f)
    }

    @Test
    fun `偏移量把展开区域贴到请求的底部角落`() {
        assertEquals("left", 0f, PanelRevealMotion.horizontalOffset(800f, 460f, anchorOnLeft = true), 0f)
        assertEquals("right", 340f, PanelRevealMotion.horizontalOffset(800f, 460f, anchorOnLeft = false), 0f)
        assertEquals("vertical", 540f, PanelRevealMotion.verticalOffset(1_200f, 660f), 0f)
    }

    @Test
    fun `越界进度与超大种子都不会越过容器`() {
        assertEquals("below", 100f, PanelRevealMotion.extent(100f, 200f, -1f), 0f)
        assertEquals("above", 100f, PanelRevealMotion.extent(100f, 20f, 2f), 0f)
    }
}

// ==== 来源：window/RadialExitMotionTest.kt ====
class RadialExitMotionTest {
    private fun frame(progress: Float) = RadialExitMotion.sample(progress)

    @Test
    fun `内容比遮罩先退场且缩放只收一档`() {
        val begin = frame(0f)
        val half = frame(0.5f)
        val finish = frame(1f)

        assertEquals(1f, begin.contentAlpha, 0f)
        assertEquals(1f, begin.scrimAlpha, 0f)
        assertEquals(1f, begin.contentScale, 0f)
        assertTrue("内容必须比遮罩先淡出", half.contentAlpha < half.scrimAlpha)
        assertTrue(half.contentScale in 0.94f..1f)
        assertEquals(0f, finish.contentAlpha, 0f)
        assertEquals(0f, finish.scrimAlpha, 0f)
        assertEquals(0.94f, finish.contentScale, 0.0001f)
    }

    @Test
    fun `两端越界的进度夹到首尾帧`() {
        assertEquals(frame(0f), frame(-1f))
        assertEquals(frame(1f), frame(2f))
    }
}

// ==== 来源：window/RadialHandoffMotionTest.kt ====
/**
 * 松手交接只做两件事：几何冻结、内容淡出。
 * 三条进度线各有含义，混用会让遮罩在面板已经铺开时往回掉。
 */
class RadialHandoffMotionTest {
    private fun frame(reveal: Float, handoff: Float = 0f, panel: Float = 0f) =
        RadialHandoffMotion.sample(reveal, handoff, panel)

    @Test
    fun `展开进度在交接全程保持冻结`() {
        val frozen = 0.82f
        listOf(0f, 0.35f, 0.75f, 1f).forEach { handoff ->
            val visual = frame(frozen, handoff)
            assertEquals("handoff=$handoff", frozen, visual.revealProgress, 0f)
        }
    }

    @Test
    fun `内容先淡出再收小且收尾停在九四折`() {
        val start = frame(0.82f, 0f)
        val middle = frame(0.82f, 0.5f, 0.6f)
        val end = frame(0.82f, 1f, 1f)

        assertEquals(1f, start.contentAlpha, 0f)
        assertEquals(1f, start.contentScale, 0f)
        assertTrue(middle.contentAlpha in 0f..1f)
        assertTrue(middle.contentAlpha < start.contentAlpha)
        assertTrue(middle.contentScale in 0.94f..1f)
        assertEquals(0f, end.contentAlpha, 0f)
        assertEquals(0.94f, end.contentScale, 0.0001f)
    }

    @Test
    fun `遮罩取冻结展开度与面板进度的较大者`() {
        val frozen = 0.78f
        val beforeTakeover = frame(frozen, 0.5f, 0.65f)
        val afterTakeover = frame(frozen, 0.8f, 0.9f)

        assertEquals(frozen, frame(frozen).scrimProgress, 0f)
        // 面板还没接上时遮罩必须留在菜单的浓度，不能出现一帧的闪跳。
        assertEquals(frozen, beforeTakeover.scrimProgress, 0f)
        assertEquals(0.9f, afterTakeover.scrimProgress, 0f)
    }

    @Test
    fun `外部进度越界一律夹紧`() {
        val below = frame(-1f, -1f, -1f)
        val above = frame(2f, 2f, 2f)

        assertEquals("below reveal", 0f, below.revealProgress, 0f)
        assertEquals("below scrim", 0f, below.scrimProgress, 0f)
        assertEquals("above reveal", 1f, above.revealProgress, 0f)
        assertEquals("above scrim", 1f, above.scrimProgress, 0f)
        assertEquals("above alpha", 0f, above.contentAlpha, 0f)
    }
}

// ==== 来源：window/RadialIconGeometryTest.kt ====
class RadialIconGeometryTest {
    private fun radial(
        width: Float = 400f,
        height: Float = 890f,
        density: Float = 1f,
        insets: OverlaySafeInsets = OverlaySafeInsets(),
        count: Int = 7,
    ) = RadialIconGeometry.fit(width, height, density, insets, count)

    @Test
    fun `基准窗口的半径与图标尺寸不随条目数变化`() {
        (1..7).forEach { items ->
            val metrics = radial(count = items)
            assertEquals("itemCount=$items", 242f, metrics.radius, 0.001f)
            assertEquals("itemCount=$items", 44f, metrics.iconDiameter, 0.001f)
            assertEquals("底板与图标同径", metrics.iconDiameter, metrics.plateDiameter, 0f)
            assertEquals(3.25f, metrics.itemPadding, 0.001f)
            assertEquals(1f, metrics.pixelsPerBaseDp, 0.001f)
        }
    }

    @Test
    fun `窗口整体放大时半径图标与命中圈同倍率`() {
        val baseline = radial()
        listOf(0.4f, 0.8f, 1.5f, 2.1f).forEach { factor ->
            val scaled = radial(width = 400f * factor, height = 890f * factor)
            assertEquals(baseline.radius * factor, scaled.radius, 0.001f)
            assertEquals(baseline.iconDiameter * factor, scaled.iconDiameter, 0.001f)
            assertEquals(baseline.selectionEnterRadius * factor, scaled.selectionEnterRadius, 0.001f)
            assertEquals(baseline.selectionKeepRadius * factor, scaled.selectionKeepRadius, 0.001f)
        }
    }

    @Test
    fun `等价 dp 窗口在任意密度下得到同一套几何`() {
        val expected = radial()
        listOf(1f, 2.75f, 3f, 3.5f, 4f).forEach { density ->
            val actual = radial(width = 400f * density, height = 890f * density, density = density)
            assertEquals("density=$density", expected.radius, actual.radius / density, 0.001f)
            assertEquals("density=$density", expected.iconDiameter, actual.iconDiameter / density, 0.001f)
        }
        // 像素窗口不变、只改系统显示大小时，视觉占比必须一致。
        assertEquals(radial(density = 1f), radial(density = 2f))
    }

    @Test
    fun `旋转屏幕后短边尺度决定一切`() {
        assertEquals(radial(width = 400f, height = 890f), radial(width = 890f, height = 400f))
    }

    @Test
    fun `安全区收紧时几何等比缩小且与条目数无关`() {
        val insets = OverlaySafeInsets(left = 170f, right = 170f, top = 50f, bottom = 100f)
        val full = radial()
        val narrow = radial(insets = insets)

        assertTrue(narrow.radius < full.radius)
        assertEquals(242f / 44f, narrow.radius / narrow.iconDiameter, 0.001f)
        // 默认命中圈取 2.5 倍图标直径；保持圈为 0，离开圆心立刻换格。
        assertEquals(2.5f, narrow.selectionEnterRadius / narrow.iconDiameter, 0.001f)
        assertEquals(0f, narrow.selectionKeepRadius, 0.001f)
        (1..7).forEach { items ->
            assertEquals("itemCount=$items", narrow, radial(insets = insets, count = items))
        }
    }

    @Test
    fun `选中圈贴住安全区且相邻条目互不重叠`() {
        val windows = listOf(160f to 300f, 400f to 890f, 890f to 400f, 840f to 1100f)
        val variants = listOf(OverlaySafeInsets(), OverlaySafeInsets(30f, 70f, 90f, 120f))
        for ((width, height) in windows) {
            for (insets in variants) {
                for (items in 1..7) {
                    assertRingLayout(width, height, insets, items)
                }
            }
        }
    }

    private fun assertRingLayout(
        width: Float,
        height: Float,
        insets: OverlaySafeInsets,
        items: Int,
    ) {
        val metrics = radial(width = width, height = height, insets = insets, count = items)
        val iconRadius = metrics.iconDiameter / 2f
        val extent = iconRadius + metrics.itemPadding
        for (side in CornerSide.entries) {
            val layout = RadialGeometry.layout(
                side = side,
                width = width - insets.left - insets.right,
                height = height - insets.top - insets.bottom,
                radius = metrics.radius,
                itemCount = items,
                offsetX = insets.left,
                offsetY = insets.top,
            )
            layout.itemCenters.forEachIndexed { index, center ->
                assertTrue("$side/$items 左沿越界", center.x - extent >= insets.left - 0.001f)
                assertTrue("$side/$items 右沿越界", center.x + extent <= width - insets.right + 0.001f)
                assertTrue("$side/$items 上沿越界", center.y - extent >= insets.top - 0.001f)
                assertTrue("$side/$items 下沿越界", center.y + extent <= height - insets.bottom + 0.001f)
                layout.itemCenters.drop(index + 1).forEach { other ->
                    val gap = hypot(center.x - other.x, center.y - other.y)
                    assertTrue("$side/$items 第 $index 格重叠", gap >= extent + iconRadius)
                }
            }
        }
    }

    @Test
    fun `安全区被完全吃掉时退化为不可见几何`() {
        val metrics = radial(insets = OverlaySafeInsets(left = 400f))
        assertEquals(0f, metrics.radius, 0f)
        assertEquals(0f, metrics.iconDiameter, 0f)
    }
}
