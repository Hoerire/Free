package io.github.hoerire.free.gesture

import kotlin.math.atan2
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.config.OutsideTapCloseMode

// ==== 来源：gesture/CornerGestureEngineTest.kt ====
class CornerGestureEngineTest {
    private val config =
        CornerGestureConfig(
            displayWidth = 1000f,
            displayHeight = 2000f,
            triggerRadius = 100f,
            inwardThreshold = 14f,
            upwardThreshold = 4f,
            reverseTolerance = 8f,
            leftEnabled = true,
            rightEnabled = true,
        )

    @Test
    fun leftAndRightRequireMirroredInwardMovement() {
        val left = CornerGestureEngine()
        left.down(0, 5f, 1995f, config)
        assertTrue(left.move(0, 1, 20f, 1989f, config) is GestureAction.Activate)

        val right = CornerGestureEngine()
        right.down(0, 995f, 1995f, config)
        assertTrue(right.move(0, 1, 980f, 1989f, config) is GestureAction.Activate)
    }

    @Test
    fun reverseMoveCancelsButSecondPointerDoesNot() {
        val reverse = CornerGestureEngine()
        reverse.down(0, 5f, 1995f, config)
        assertTrue(reverse.move(0, 1, -5f, 1995f, config) is GestureAction.PassThrough)
        assertFalse(reverse.isClaimed)

        // 第二根手指不参与判定：引擎只跟随发起手势的那根手指，
        // 否则滑到图标附近拇指侧面多报一根手指时，菜单会像断触一样自己关掉。
        val multi = CornerGestureEngine()
        multi.down(0, 5f, 1995f, config)
        assertTrue(multi.move(0, 2, 30f, 1980f, config) is GestureAction.Activate)
        assertTrue(multi.isClaimed)
    }

    @Test
    fun repeatedMovesActivateOnlyOnceThenUpdate() {
        val engine = CornerGestureEngine()
        engine.down(0, 5f, 1995f, config)
        val activation = engine.move(0, 1, 25f, 1985f, config)
        assertTrue(activation is GestureAction.Activate)
        activation as GestureAction.Activate
        assertEquals(CornerSide.Left, activation.side)
        assertEquals(5f, activation.originX, 0f)
        assertEquals(1995f, activation.originY, 0f)
        assertEquals(25f, activation.x, 0f)
        assertEquals(1985f, activation.y, 0f)
        assertTrue(engine.move(0, 1, 35f, 1975f, config) is GestureAction.Update)
        assertTrue(engine.up(0) is GestureAction.Commit)
    }

    @Test
    fun tapAndSubThresholdMovementNeverClaimInput() {
        val engine = CornerGestureEngine()

        assertTrue(engine.down(0, 5f, 1995f, config) is GestureAction.PassThrough)
        assertTrue(engine.move(0, 1, 15f, 1992f, config) is GestureAction.PassThrough)
        assertTrue(engine.up(0) is GestureAction.PassThrough)
        assertFalse(engine.isClaimed)
    }

    @Test
    fun cancelAfterActivationReportsCancellationAndResets() {
        val engine = CornerGestureEngine()
        engine.down(0, 5f, 1995f, config)
        engine.move(0, 1, 25f, 1985f, config)
        assertTrue(engine.cancel() is GestureAction.Cancel)
        assertFalse(engine.isClaimed)
    }

    @Test
    fun secondPointerKeepsTheMenuAndOtherPointersAreIgnored() {
        val engine = CornerGestureEngine()
        engine.down(0, 5f, 1995f, config)
        engine.move(0, 1, 25f, 1985f, config)

        // 多一根手指只带 pointerCount，不影响当前手势。
        assertTrue(engine.move(0, 2, 30f, 1980f, config) is GestureAction.Update)
        assertTrue(engine.isClaimed)

        // 误触的另一根手指：移动或抬起都只忽略，不能把主手势取消掉。
        assertTrue(engine.move(1, 2, 35f, 1975f, config) is GestureAction.Ignore)
        assertTrue(engine.up(1) is GestureAction.Ignore)
        assertTrue(engine.isClaimed)

        // 主手指抬起才提交。
        assertTrue(engine.up(0) is GestureAction.Commit)
        assertFalse(engine.isClaimed)
    }

    @Test
    fun horizontalDragFromCornerIsNotACornerGesture() {
        // 视频进度条、横向滑动的列表就压在触发范围内：从角落起手横向拖动时 upward≈0，
        // 以前只挡了"过于垂直"，这种手势会被当成斜推并抢流，表现为进度条拖不动。
        val engine = CornerGestureEngine()
        engine.down(0, 5f, 1995f, config)
        assertTrue(engine.move(0, 1, 120f, 1993f, config) is GestureAction.PassThrough)
        assertFalse(engine.isClaimed)
        assertTrue(engine.move(0, 1, 300f, 1990f, config) is GestureAction.PassThrough)
        assertFalse(engine.isClaimed)
        // 反向（朝屏幕外）拖动同样不能接管。
        val outward = CornerGestureEngine()
        outward.down(0, 5f, 1995f, config)
        assertTrue(outward.move(0, 1, -80f, 1992f, config) is GestureAction.PassThrough)
        assertFalse(outward.isClaimed)
    }

    @Test
    fun shallowDiagonalIsNotClaimedButSteepDiagonalIs() {
        // 约 8° 的浅斜向（inward 200 / upward 30）：更像横向滑动，不接管。
        val shallow = CornerGestureEngine()
        shallow.down(0, 5f, 1995f, config)
        assertTrue(shallow.move(0, 1, 205f, 1965f, config) is GestureAction.PassThrough)
        assertFalse(shallow.isClaimed)

        // 45°：正常呼出，必须接管。
        val steep = CornerGestureEngine()
        steep.down(0, 5f, 1995f, config)
        assertTrue(steep.move(0, 1, 60f, 1940f, config) is GestureAction.Activate)
        assertTrue(steep.isClaimed)
    }

    @Test
    fun configuredRangeUsesDpWhileMovementThresholdsIgnoreRange() {
        val compact =
            AdaptiveCornerGestureConfig.create(
                displayWidth = 800f,
                displayHeight = 1600f,
                touchSlop = 10f,
                density = 2f,
                triggerRangeDp = 84,
                leftEnabled = true,
                rightEnabled = true,
            )
        val wide =
            AdaptiveCornerGestureConfig.create(
                displayWidth = 1600f,
                displayHeight = 2400f,
                touchSlop = 10f,
                density = 2f,
                triggerRangeDp = 160,
                leftEnabled = true,
                rightEnabled = true,
            )
        val largerTouchSlop =
            AdaptiveCornerGestureConfig.create(
                displayWidth = 800f,
                displayHeight = 1600f,
                touchSlop = 30f,
                density = 2f,
                triggerRangeDp = 84,
                leftEnabled = true,
                rightEnabled = true,
            )

        assertTrue(wide.triggerRadius > compact.triggerRadius)
        assertTrue(largerTouchSlop.triggerRadius == compact.triggerRadius)
        assertTrue(wide.inwardThreshold == compact.inwardThreshold)
        assertTrue(wide.upwardThreshold == compact.upwardThreshold)
        assertTrue(largerTouchSlop.inwardThreshold > compact.inwardThreshold)
    }
}

// ==== 来源：gesture/CornerTriggerRegionTest.kt ====
class CornerTriggerRegionTest {
    @Test
    fun radiusUsesClampedDpAndDensity() {
        assertEquals(48f, CornerTriggerRegion.radiusPx(8, 2f), 0f)
        assertEquals(168f, CornerTriggerRegion.radiusPx(84, 2f), 0f)
        assertEquals(320f, CornerTriggerRegion.radiusPx(200, 2f), 0f)
    }

    @Test
    fun detectsMirroredQuarterCirclesAndHonorsSideSwitches() {
        assertEquals(
            CornerSide.Left,
            CornerTriggerRegion.detectSide(30f, 1960f, 1000f, 2000f, 50f, true, true),
        )
        assertEquals(
            CornerSide.Right,
            CornerTriggerRegion.detectSide(970f, 1960f, 1000f, 2000f, 50f, true, true),
        )
        assertNull(
            CornerTriggerRegion.detectSide(30f, 1960f, 1000f, 2000f, 50f, false, true),
        )
        assertNull(
            CornerTriggerRegion.detectSide(40f, 1960f, 1000f, 2000f, 50f, true, true),
        )
    }
}

// ==== 来源：gesture/HandleSwipeUpModeRemapperTest.kt ====
/**
 * 上滑改写规则：普通小窗上的原生上滑一律换成变迷你，不再区分手势是否来自底部横条。
 */
class HandleSwipeUpModeRemapperTest {
    private fun rewrite(
        mode: Int,
        state: Int,
        enabled: Boolean = true,
    ): Int = HandleSwipeUpModeRemapper.remap(enabled, mode, state)

    @Test
    fun `普通小窗的上滑改为原生变迷你`() {
        assertEquals(4, rewrite(mode = 0, state = 1))
    }

    @Test
    fun `关闭开关后原样放行`() {
        assertEquals(0, rewrite(mode = 0, state = 1, enabled = false))
    }

    @Test
    fun `非上滑或非普通小窗都保留宿主模式`() {
        assertEquals(1, rewrite(1, 1))
        assertEquals(0, rewrite(0, 2))
        assertEquals(-1, rewrite(-1, 1))
        assertEquals(6, rewrite(6, 1))
    }
}

// ==== 来源：gesture/ImeTransitionGuardTest.kt ====
class ImeTransitionGuardTest {
    private val keyboard = ScreenRect(0, 1800, 1272, 2800)
    private val tapOnKeyboard = 640 to 2300
    private val outsideAboveWindow = 100 to 300

    private fun guard(hold: Long = 500L, memory: Long = 1000L) =
        ImeTransitionGuard(transitionHoldMs = hold, regionMemoryMs = memory)

    @Test
    fun `输入法稳定后只拦截输入法区域内的点按`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        guard.observe(600L, visible = true, region = keyboard)

        assertTrue(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 600L))
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 600L))
    }

    @Test
    fun `输入法首次出现后的过渡期内连窗外点也保守拦截`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)

        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 200L))
        assertTrue(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 499L))
        guard.observe(550L, visible = true, region = keyboard)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 550L))
    }

    @Test
    fun `输入法窗口短暂消失或触摸区为空时记住旧区域`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        guard.observe(600L, visible = true, region = keyboard)

        guard.observe(620L, visible = false, region = null)
        assertTrue(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 650L))
        assertTrue(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 1150L))
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1150L))
        assertFalse(guard.blocks(tapOnKeyboard.first, tapOnKeyboard.second, 1700L))
    }

    @Test
    fun `输入法几何变化会重新开始过渡期`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        guard.observe(600L, visible = true, region = keyboard)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 610L))

        val shorter = keyboard.copy(top = 2000)
        guard.observe(620L, visible = true, region = shorter)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 800L))
        assertTrue(guard.blocks(640, 2100, 800L))

        guard.observe(1200L, visible = true, region = shorter)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1200L))
        assertFalse(guard.blocks(640, 1900, 1200L))
    }

    @Test
    fun `输入法可见但拿不到区域时整段保持保守`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = null)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 400L))
        guard.observe(400L, visible = true, region = null)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 700L))
        guard.observe(800L, visible = false, region = null)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1400L))
    }

    @Test
    fun `任务仍在输入法避让态时即使窗口信息缺失也保守拦截`() {
        val guard = guard()
        guard.observe(0L, visible = false, region = null, taskImeActive = true)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 200L))
        guard.observe(300L, visible = false, region = null, taskImeActive = true)
        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 500L))
        guard.observe(800L, visible = false, region = null, taskImeActive = false)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1400L))
    }

    @Test
    fun `输入法收起后的过渡期结束即恢复窗外点击`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        guard.observe(600L, visible = true, region = keyboard)
        guard.observe(700L, visible = false, region = null)

        assertTrue(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 900L))
        guard.observe(1300L, visible = false, region = null)
        assertFalse(guard.blocks(outsideAboveWindow.first, outsideAboveWindow.second, 1300L))
    }

    @Test
    fun `记忆区域过期后不再对外提供`() {
        val guard = guard()
        guard.observe(0L, visible = true, region = keyboard)
        assertTrue(guard.rememberedRegion(900L) == keyboard)
        assertNull(guard.rememberedRegion(1001L))
    }
}

// ==== 来源：gesture/OutsideTapGestureEngineTest.kt ====
class OutsideTapGestureEngineTest {
    private val task = Any()
    private val longPressMs = 500L
    private val touchSlopPx = 8f
    private val doubleTapSlopPx = 40f

    private fun engine(mode: OutsideTapCloseMode) =
        OutsideTapGestureEngine().apply { updateMode(mode) }

    private fun press(
        engine: OutsideTapGestureEngine,
        target: Any? = null,
        x: Float = 0f,
        y: Float = 0f,
        downAt: Long = 0L,
        captured: Boolean = true,
        pointerId: Int = 1,
    ) = engine.begin(target ?: task, pointerId, x, y, downAt, captured)

    private fun release(
        engine: OutsideTapGestureEngine,
        target: Any? = null,
        x: Float = 0f,
        y: Float = 0f,
        eventAt: Long = 10L,
        pointerId: Int = 1,
        pairWindow: Long = DEFAULT_PAIR_WINDOW,
    ) = engine.finish(
        target ?: task,
        pointerId,
        x,
        y,
        eventAt,
        longPressMs,
        touchSlopPx,
        pairWindow,
        doubleTapSlopPx,
    )

    @Test
    fun `单点模式下捕获成功的短点击会关闭`() {
        val engine = engine(OutsideTapCloseMode.SingleTap)
        press(engine, x = 100f, y = 200f, downAt = 10L)
        assertTrue(release(engine, x = 102f, y = 202f, eventAt = 100L))
    }

    @Test
    fun `没有拿到手势所有权时不进入跟踪也不关闭`() {
        val engine = engine(OutsideTapCloseMode.SingleTap)
        press(engine, captured = false)

        assertFalse(engine.isTracking)
        assertFalse(release(engine))
    }

    @Test
    fun `位移或中断立即结束跟踪`() {
        val engine = engine(OutsideTapCloseMode.SingleTap)
        press(engine)
        assertTrue(engine.isTracking)
        engine.move(task, 1, 1, 20f, 0f, touchSlopPx)
        assertFalse(engine.isTracking)

        press(engine, downAt = 10L)
        assertTrue(engine.isTracking)
        engine.interrupt()
        assertFalse(engine.isTracking)
    }

    @Test
    fun `双击模式只在邻近的第二次点击时关闭`() {
        val engine = engine(OutsideTapCloseMode.DoubleTap)
        press(engine, x = 100f, y = 200f, downAt = 10L)
        assertFalse(release(engine, x = 100f, y = 200f, eventAt = 50L))

        press(engine, x = 110f, y = 205f, downAt = 100L)
        assertTrue(release(engine, x = 110f, y = 205f, eventAt = 130L))
    }

    @Test
    fun `超过双击间隔的第二次点击重新计对`() {
        val engine = engine(OutsideTapCloseMode.DoubleTap)
        press(engine, downAt = 0L)
        assertFalse(release(engine, eventAt = 10L, pairWindow = 100L))

        press(engine, downAt = 200L)
        assertFalse(release(engine, eventAt = 210L, pairWindow = 100L))
    }

    @Test
    fun `距离过远或中途取消都不会凑成双击`() {
        val engine = engine(OutsideTapCloseMode.DoubleTap)
        press(engine)
        assertFalse(release(engine, eventAt = 10L))

        press(engine, x = 100f, y = 100f, downAt = 20L)
        assertFalse(release(engine, x = 100f, y = 100f, eventAt = 30L))

        press(engine, x = 100f, y = 100f, downAt = 40L)
        engine.interrupt()
        assertFalse(release(engine, x = 100f, y = 100f, eventAt = 50L))
    }

    @Test
    fun `多指位移与长按都不算关闭`() {
        val moved = engine(OutsideTapCloseMode.SingleTap)
        press(moved)
        moved.move(task, 1, 1, 20f, 0f, touchSlopPx)
        assertFalse(release(moved, x = 20f, eventAt = 50L))

        val multi = engine(OutsideTapCloseMode.SingleTap)
        press(multi)
        multi.move(task, 1, 2, 0f, 0f, touchSlopPx)
        assertFalse(release(multi, eventAt = 50L))

        val held = engine(OutsideTapCloseMode.SingleTap)
        press(held)
        assertFalse(release(held, eventAt = 501L))
    }

    @Test
    fun `任务切换或模式变化会清掉待配对的第一击`() {
        val engine = engine(OutsideTapCloseMode.DoubleTap)
        press(engine)
        assertFalse(release(engine, eventAt = 10L))

        val otherTask = Any()
        press(engine, target = otherTask, downAt = 20L)
        assertFalse(release(engine, target = otherTask, eventAt = 30L))

        engine.updateMode(OutsideTapCloseMode.SingleTap)
        engine.updateMode(OutsideTapCloseMode.DoubleTap)
        press(engine, target = otherTask, downAt = 40L)
        assertFalse(release(engine, target = otherTask, eventAt = 50L))
    }

    private companion object {
        const val DEFAULT_PAIR_WINDOW = 300L
    }
}

// ==== 来源：gesture/PointerStreamGateTest.kt ====
class PointerStreamGateTest {
    @Test
    fun ignoredStreamSkipsContinuationsButNotNextDown() {
        val gate = PointerStreamGate()
        assertFalse(gate.shouldForward(gate.current()))

        val first = gate.begin()
        assertTrue(gate.shouldForward(first))
        gate.ignore(first)
        assertFalse(gate.shouldForward(first))

        val second = gate.begin()
        assertTrue(gate.shouldForward(second))
        gate.ignore(first)
        assertTrue(gate.shouldForward(second))
    }

    @Test
    fun resetInvalidatesCurrentStream() {
        val gate = PointerStreamGate()
        val stream = gate.begin()
        gate.reset()
        assertFalse(gate.shouldForward(gate.current()))
        assertTrue(gate.shouldForward(gate.begin()))
        gate.ignore(stream)
        assertTrue(gate.shouldForward(gate.current()))
    }
}

// ==== 来源：gesture/RadialGeometryTest.kt ====
/**
 * 底角扇形菜单的纯几何：槽位排布、左右镜像、命中圈与展开进度。
 *
 * 这些断言直接决定「手指落在哪一格」，改动前先想清楚会不会让用户点错应用。
 */
class RadialGeometryTest {
    private val tolerance = 0.001f

    private fun menu(
        width: Float = 1000f,
        height: Float = 2000f,
        radius: Float = 400f,
        slots: Int = 7,
        side: CornerSide = CornerSide.Left,
    ): RadialLayout = RadialGeometry.layout(side, width, height, radius, slots)

    /** 图标圆心相对菜单原点的极角（度）。 */
    private fun bearing(layout: RadialLayout, point: GesturePoint): Float =
        (atan2(point.y - layout.origin.y, point.x - layout.origin.x) * 180.0 / PI).toFloat()

    private fun hit(
        layout: RadialLayout,
        x: Float,
        y: Float,
        previous: Int?,
        enter: Float,
        keep: Float,
        progress: Float = 1f,
    ): Int? = RadialGeometry.selection(layout, x, y, previous, enter, keep, progress)

    @Test
    fun `半径为零时原点上不存在可命中项`() {
        val folded = menu(width = 400f, height = 890f, radius = 0f)
        assertNull(hit(folded, 0f, 890f, 0, 0f, 0f))
    }

    @Test
    fun `槽位角度由外侧向角落逐格收拢`() {
        val arc = menu(width = 400f, height = 890f, radius = 242f)
        val expected = floatArrayOf(-81f, -69f, -57f, -45f, -33f, -21f, -9f)
        val measured = arc.itemCenters.map { bearing(arc, it) }
        assertEquals("槽位数", expected.size, measured.size)
        for (slot in expected.indices) {
            assertEquals("第 $slot 格", expected[slot], measured[slot], tolerance)
        }
        val onlyMore = menu(width = 400f, height = 890f, radius = 242f, slots = 1)
        assertEquals(-45f, bearing(onlyMore, onlyMore.itemCenters.single()), tolerance)
    }

    @Test
    fun `左右两侧布局严格镜像`() {
        val left = menu(radius = 400f)
        val right = menu(radius = 400f, side = CornerSide.Right)
        assertEquals("两侧格数", left.itemCenters.size, right.itemCenters.size)
        for (slot in left.itemCenters.indices) {
            assertEquals(1000f, left.itemCenters[slot].x + right.itemCenters[slot].x, tolerance)
            assertEquals(left.itemCenters[slot].y, right.itemCenters[slot].y, tolerance)
        }
    }

    @Test
    fun `保持圈只护住当前格`() {
        val arc = menu(radius = 400f)
        val current = arc.itemCenters[2]
        val neighbor = arc.itemCenters[3]
        // 手指还在保持圈里：格位不变。
        assertEquals(2, hit(arc, current.x + 39f, current.y, 2, 30f, 42f))
        // 保持圈放大到盖住相邻格：即使手指已在邻格上也维持原格。
        assertEquals(2, hit(arc, neighbor.x, neighbor.y, 2, 30f, 100f))
        // 生产路径传 0（无保持圈）：按最近距离立即换格。
        assertEquals(3, hit(arc, neighbor.x, neighbor.y, 2, 30f, 0f))
    }

    @Test
    fun `收起进度下远处坐标不命中`() {
        val arc = menu(radius = 400f)
        val far = arc.itemCenters[3]
        // 展开进度 0：图标尚未铺开，目标格的终点位置不该被认领。
        assertNull(hit(arc, far.x, far.y, null, 120f, 0f, progress = 0f))
        // 进度偏低：命中圈还贴在原点附近，同样不认这个远处坐标。
        assertNull(hit(arc, far.x, far.y, null, 120f, 0f, progress = 0.35f))
    }

    @Test
    fun `命中圈随绘制进度同步缩放`() {
        val arc = menu(radius = 400f)
        val slot = 3
        val destination = arc.itemCenters[slot]
        val halfway = GesturePoint(
            x = arc.origin.x + (destination.x - arc.origin.x) * 0.5f,
            y = arc.origin.y + (destination.y - arc.origin.y) * 0.5f,
        )
        // 展开一半：命中的是「画到一半」的位置。
        assertEquals(slot, hit(arc, halfway.x, halfway.y, null, 120f, 0f, progress = 0.5f))
        // 同一时刻把手放到最终位置：图标还没走到那儿，不该命中。
        assertNull(hit(arc, destination.x, destination.y, null, 120f, 0f, progress = 0.5f))
        // 完全展开后，最终位置自然命中同一格。
        assertEquals(slot, hit(arc, destination.x, destination.y, null, 120f, 0f))
    }

    @Test
    fun `应用格留在屏幕内且更多格贴着底角`() {
        val screenWidth = 1000f
        val screenHeight = 2000f
        val left = menu(width = screenWidth, height = screenHeight, side = CornerSide.Left)
        val right = menu(width = screenWidth, height = screenHeight, side = CornerSide.Right)
        val leftApps = left.itemCenters.dropLast(1)
        val rightApps = right.itemCenters.dropLast(1)
        assertTrue("左侧应用格越出屏幕", leftApps.all { it.x > 0f })
        assertTrue("右侧应用格越出屏幕", rightApps.all { it.x < screenWidth })
        assertTrue("左侧更多格应比所有应用格更靠下", left.itemCenters.last().y > leftApps.maxOf { it.y })
        assertTrue("右侧更多格应比所有应用格更靠下", right.itemCenters.last().y > rightApps.maxOf { it.y })
    }
}
