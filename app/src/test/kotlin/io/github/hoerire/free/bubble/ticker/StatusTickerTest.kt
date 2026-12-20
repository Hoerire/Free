package io.github.hoerire.free.bubble.ticker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.ticker.HorizontalTickerMotion
import io.github.hoerire.free.bubble.ticker.MusicNotificationPolicy
import io.github.hoerire.free.bubble.ticker.StatusTickerBounds
import io.github.hoerire.free.bubble.ticker.StatusTickerRepeatGate
import io.github.hoerire.free.bubble.ticker.StatusTickerText
import io.github.hoerire.free.bubble.ticker.TextRasterTiles
import io.github.hoerire.free.bubble.ticker.TickerTextRange
import io.github.hoerire.free.config.ModulePreferences

// ==== 来源：bubble/HorizontalTickerMotionTest.kt ====
class HorizontalTickerMotionTest {
    @Test
    fun sharedSpeedSettingUsesPixelsPerSecondAcrossItsRange() {
        for (speed in listOf(
            ModulePreferences.MIN_STATUS_SCROLL_SPEED,
            ModulePreferences.DEFAULT_STATUS_SCROLL_SPEED,
            ModulePreferences.MAX_STATUS_SCROLL_SPEED,
        )) {
            val configured = ModulePreferences.coerceStatusScrollSpeed(speed).toFloat()
            assertEquals(-configured, HorizontalTickerMotion.advanceOffset(0f, 1000L, configured, 2000f), 0.01f)
        }
    }

    @Test
    fun previewScrollEndsWhenTextTailReachesViewportEdge() {
        // 内容卡是 TextView：最大滚动量是「文本宽 - 视口宽」，不是整条文本宽。
        val textWidth = 1000f
        val viewport = 400f
        val scrollRange = textWidth - viewport
        val result = HorizontalTickerMotion.advanceOffset(0f, 60_000L, 100f, scrollRange)
        assertEquals(-scrollRange, result, 0.01f)
    }

    @Test
    fun changingSpeedContinuesFromCurrentProgress() {
        val first = HorizontalTickerMotion.advanceOffset(0f, 500L, 40f, 2000f)
        val updated = HorizontalTickerMotion.advanceOffset(first, 500L, 300f, 2000f)
        assertEquals(-20f, first, 0.01f)
        assertEquals(-170f, updated, 0.01f)
    }

    @Test
    fun `长文本比可视区宽时才滚`() {
        assertTrue(HorizontalTickerMotion.shouldScroll(900f, 523f))
        assertFalse(HorizontalTickerMotion.shouldScroll(523f, 523f))
        assertFalse(HorizontalTickerMotion.shouldScroll(120f, 523f))
        assertFalse(HorizontalTickerMotion.shouldScroll(900f, 0f))
        assertFalse(HorizontalTickerMotion.shouldScroll(0f, 523f))
    }

    @Test
    fun `流体云遮挡时短消息也强制滚动`() {
        // 正常短消息（中点判定）不滚
        assertFalse(HorizontalTickerMotion.shouldScroll(120f, 523f))
        assertFalse(HorizontalTickerMotion.shouldScroll(120f, 523f, fluidCloudCovers = false))
        // 被流体云盖住时短消息也滚
        assertTrue(HorizontalTickerMotion.shouldScroll(120f, 523f, fluidCloudCovers = true))
        assertTrue(HorizontalTickerMotion.shouldScroll(523f, 523f, fluidCloudCovers = true))
        // 长消息本来就滚
        assertTrue(HorizontalTickerMotion.shouldScroll(900f, 523f, fluidCloudCovers = true))
        // 非法尺寸即使有流体云也不滚
        assertFalse(HorizontalTickerMotion.shouldScroll(0f, 523f, fluidCloudCovers = true))
        assertFalse(HorizontalTickerMotion.shouldScroll(120f, 0f, fluidCloudCovers = true))
    }

    @Test
    fun `位移按像素每秒恒定推进`() {
        // 100ms 走 92px/s × 0.1s = 9.2px，起点 0 表示铺满可见
        assertEquals(-9.2f, HorizontalTickerMotion.advanceOffset(0f, 100L, 92f, 900f), 0.01f)
    }

    @Test
    fun `长短通知的快慢一致`() {
        val shortStep = HorizontalTickerMotion.advanceOffset(0f, 1000L, 92f, 600f)
        val longStep = HorizontalTickerMotion.advanceOffset(0f, 1000L, 92f, 1800f)
        assertEquals(-92f, shortStep, 0.01f)
        assertEquals(-92f, longStep, 0.01f)
    }

    @Test
    fun `滚到终点后停在负的文本宽度`() {
        assertEquals(-900f, HorizontalTickerMotion.advanceOffset(0f, 60_000L, 92f, 900f), 0.01f)
    }

    @Test
    fun `零时长不会把位移往回推`() {
        assertEquals(0f, HorizontalTickerMotion.advanceOffset(0f, 0L, 92f, 900f), 0.01f)
        assertEquals(-5f, HorizontalTickerMotion.advanceOffset(-5f, -5L, 92f, 900f), 0.01f)
    }

    @Test
    fun `位移夹在起点与终点之间`() {
        assertEquals(-200f, HorizontalTickerMotion.clampOffset(-200f, 900f), 0.01f)
        assertEquals(0f, HorizontalTickerMotion.clampOffset(800f, 900f), 0.01f)
        assertEquals(-900f, HorizontalTickerMotion.clampOffset(-2000f, 900f), 0.01f)
        assertEquals(0f, HorizontalTickerMotion.clampOffset(-120f, 0f), 0.01f)
    }

    @Test
    fun `轮次够了才收场`() {
        assertFalse(HorizontalTickerMotion.isFinished(0, 1))
        assertTrue(HorizontalTickerMotion.isFinished(1, 1))
        assertTrue(HorizontalTickerMotion.isFinished(3, 2))
    }

    @Test
    fun `两端渐隐宽度不超过可视区的一半`() {
        // 正常状态栏：10dp 的渐隐远小于可视区宽度的一半，原样返回
        assertEquals(35f, HorizontalTickerMotion.maxEdgeFade(523f, 35f), 0.01f)
        // 窄可视区：两边各让一半，不会整条发虚
        assertEquals(30f, HorizontalTickerMotion.maxEdgeFade(60f, 35f), 0.01f)
        assertEquals(0f, HorizontalTickerMotion.maxEdgeFade(0f, 35f), 0.01f)
        assertEquals(0f, HorizontalTickerMotion.maxEdgeFade(523f, 0f), 0.01f)
    }

    @Test
    fun `左端渐隐从零长出来`() {
        // 起点：第一个字不淡
        assertEquals(0f, HorizontalTickerMotion.leftFadeWidth(0f, 523f, 35f), 0.01f)
        // 已经滚出去 12px：左端淡 12px
        assertEquals(12f, HorizontalTickerMotion.leftFadeWidth(-12f, 523f, 35f), 0.01f)
        // 滚得够远：封顶在最大渐隐宽度
        assertEquals(35f, HorizontalTickerMotion.leftFadeWidth(-400f, 523f, 35f), 0.01f)
        // 位移仍在起点右侧（异常输入）：不淡
        assertEquals(0f, HorizontalTickerMotion.leftFadeWidth(20f, 523f, 35f), 0.01f)
    }

    @Test
    fun `右端渐隐随文本收尾收窄`() {
        // 起点：文本还伸出右界 300px，右端淡满
        assertEquals(35f, HorizontalTickerMotion.rightFadeWidth(0f, 523f, 823f, 35f), 0.01f)
        // 只剩 8px 伸出右界：右端只淡 8px
        assertEquals(8f, HorizontalTickerMotion.rightFadeWidth(-292f, 523f, 823f, 35f), 0.01f)
        // 最后一段完全在可视区内：右端不淡
        assertEquals(0f, HorizontalTickerMotion.rightFadeWidth(-600f, 523f, 823f, 35f), 0.01f)
    }

    @Test
    fun `渐隐遮罩的四个位置单调且落在 0 到 1 之间`() {
        val normal = HorizontalTickerMotion.fadeStopOffsets(523f, 35f, 35f)
        assertEquals(4, normal.size)
        assertEquals(0f, normal[0], 0.0001f)
        assertEquals(1f, normal[3], 0.0001f)
        assertEquals(35f / 523f, normal[1], 0.0001f)
        assertEquals(1f - 35f / 523f, normal[2], 0.0001f)
        assertTrue(normal[1] < normal[2])

        // 两端渐隐加起来超过可视区：各让一半，位置仍单调
        val tight = HorizontalTickerMotion.fadeStopOffsets(40f, 30f, 30f)
        assertEquals(0.5f, tight[1], 0.0001f)
        assertEquals(0.5f, tight[2], 0.0001f)

        // 非法宽度：给一组安全值，不抛异常
        val degenerate = HorizontalTickerMotion.fadeStopOffsets(0f, 10f, 10f)
        assertEquals(4, degenerate.size)
    }

    @Test
    fun stalledFrameUsesFixedBudgetInsteadOfCatchingUp() {
        // 正常帧：预算就是真实间隔。
        assertEquals(16L, HorizontalTickerMotion.stepBudgetMs(16L))
        // 拖慢到 60ms：只按 50ms 预算走，多出来的 10ms 丢掉。
        assertEquals(HorizontalTickerMotion.MAX_STEP_MS, HorizontalTickerMotion.stepBudgetMs(60L))
        // 严重卡顿（400ms）：丢掉积压，不出现「一口气滑一大段」。
        assertEquals(
            -20f,
            HorizontalTickerMotion.advanceOffset(
                offset = 0f,
                elapsedMs = HorizontalTickerMotion.stepBudgetMs(400L),
                pxPerSecond = 400f,
                textWidth = 2000f,
            ),
            0.01f,
        )
        // 0/负间隔不推进。
        assertEquals(0L, HorizontalTickerMotion.stepBudgetMs(0L))
        assertEquals(0L, HorizontalTickerMotion.stepBudgetMs(-8L))
    }
}

// ==== 来源：bubble/StatusTickerBoundsTest.kt ====
class StatusTickerBoundsTest {
    @Test fun portraitUsesScreenMidpoint() {
        assertEquals(636, StatusTickerBounds.rightBoundary(0, 1272, 0))
    }

    @Test fun hostOffsetIsSubtractedOnlyOnce() {
        assertEquals(568, StatusTickerBounds.rightBoundary(0, 1272, 68))
    }

    @Test fun nestedHostStillEndsAtSameScreenCoordinate() {
        val screenLeft = 28
        val hostLeft = 96
        val right = StatusTickerBounds.rightBoundary(screenLeft, 1272, hostLeft)
        assertEquals(664, hostLeft + right)
    }

    @Test fun landscapeUsesCurrentScreenWidth() {
        assertEquals(1400, StatusTickerBounds.rightBoundary(0, 2800, 0))
    }

    @Test fun hostBeyondMidpointCannotProduceNegativeWidth() {
        assertEquals(0, StatusTickerBounds.rightBoundary(0, 1272, 700))
    }

    @Test fun missingScreenWidthCannotProduceNegativeBoundary() {
        assertEquals(0, StatusTickerBounds.rightBoundary(0, 0, 68))
    }

    @Test fun fluidCloudOverlapRequiresRealIntersection() {
        // 流体云与状态栏滚动区域相交
        assert(StatusTickerBounds.overlaps(0, 28, 700, 132, 500, 20, 900, 120))
        // 只接触边界不算相交
        assert(!StatusTickerBounds.overlaps(0, 28, 700, 132, 700, 20, 900, 120))
        assert(!StatusTickerBounds.overlaps(0, 28, 700, 132, 500, 132, 900, 240))
        // 无效矩形不相交
        assert(!StatusTickerBounds.overlaps(0, 28, 700, 132, 800, 20, 800, 120))
        assert(!StatusTickerBounds.overlaps(0, 28, 0, 132, 500, 20, 900, 120))
        assert(!StatusTickerBounds.overlaps(0, 28, 700, 132, 500, 120, 900, 120))
    }

    @Test
    fun `shortTextCoverageUsesActualTextRectNotWholeTickerViewport`() {
        // 滚动条屏幕矩形 68..637，但短消息文字只画 131..481。
        // 胶囊落在视口右侧空白区（520..820）：与视口相交，但没盖住文字。
        assert(
            StatusTickerBounds.overlaps(68, 30, 637, 134, 520, 24, 820, 120),
        )
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 520,
                cloudTop = 24,
                cloudRight = 820,
                cloudBottom = 120,
            ),
        )
        // 胶囊压到文字尾部：覆盖。
        assert(
            StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 480,
                cloudTop = 24,
                cloudRight = 700,
                cloudBottom = 120,
            ),
        )
        // 只接触文字右边界/上下边界不算覆盖。
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 481,
                cloudTop = 24,
                cloudRight = 700,
                cloudBottom = 120,
            ),
        )
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 200,
                cloudTop = 134,
                cloudRight = 500,
                cloudBottom = 200,
            ),
        )
        // 无效文字宽度或无效胶囊矩形不触发。
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 0f,
                cloudLeft = 200,
                cloudTop = 24,
                cloudRight = 500,
                cloudBottom = 120,
            ),
        )
        assert(
            !StatusTickerBounds.coversShortText(
                tickerScreenLeft = 68,
                tickerScreenTop = 30,
                tickerScreenHeight = 104,
                textStartOffset = 63,
                textWidth = 350f,
                cloudLeft = 500,
                cloudTop = 24,
                cloudRight = 500,
                cloudBottom = 120,
            ),
        )
    }
}

// ==== 来源：bubble/StatusTickerRepeatPolicyTest.kt ====
class StatusTickerRepeatPolicyTest {
    @Test
    fun `普通通知不参与常驻去重`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("k", persistent = false, music = false, contentKey = ""))
        assertTrue(gate.allow("k", persistent = false, music = false, contentKey = ""))
    }

    @Test
    fun `常驻非音乐通知同一key只滚一次`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("k", persistent = true, music = false, contentKey = "a"))
        assertFalse(gate.allow("k", persistent = true, music = false, contentKey = "a"))
        // 即使文案变化（下载进度等），常驻非音乐也仍然只滚一次
        assertFalse(gate.allow("k", persistent = true, music = false, contentKey = "b"))
    }

    @Test
    fun `不同key各自允许一次`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("k1", persistent = true, music = false, contentKey = ""))
        assertTrue(gate.allow("k2", persistent = true, music = false, contentKey = ""))
        assertFalse(gate.allow("k1", persistent = true, music = false, contentKey = ""))
    }

    @Test
    fun `音乐切歌内容变化允许再滚一次而同曲刷新跳过`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("music", persistent = true, music = true, contentKey = "歌A|歌手A"))
        assertFalse(gate.allow("music", persistent = true, music = true, contentKey = "歌A|歌手A"))
        assertTrue(gate.allow("music", persistent = true, music = true, contentKey = "歌B|歌手B"))
        assertFalse(gate.allow("music", persistent = true, music = true, contentKey = "歌B|歌手B"))
        // 切回上一首也算新的内容变化
        assertTrue(gate.allow("music", persistent = true, music = true, contentKey = "歌A|歌手A"))
    }

    @Test
    fun `音乐通知未标记常驻时也按曲目去重`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("m", persistent = false, music = true, contentKey = "A"))
        assertFalse(gate.allow("m", persistent = false, music = true, contentKey = "A"))
        assertTrue(gate.allow("m", persistent = false, music = true, contentKey = "B"))
    }

    @Test
    fun `记录数量有上限并淘汰最旧项`() {
        val gate = StatusTickerRepeatGate(maxEntries = 2)
        assertTrue(gate.allow("k1", persistent = true, music = false, contentKey = ""))
        assertTrue(gate.allow("k2", persistent = true, music = false, contentKey = ""))
        assertFalse(gate.allow("k2", persistent = true, music = false, contentKey = ""))
        assertTrue(gate.allow("k3", persistent = true, music = false, contentKey = ""))
        // k1 已被淘汰，重新出现时按新条目处理
        assertTrue(gate.allow("k1", persistent = true, music = false, contentKey = ""))
        assertFalse(gate.allow("k3", persistent = true, music = false, contentKey = ""))
    }
}

class MusicNotificationPolicyTest {
    @Test
    fun `transport类别识别为音乐`() {
        assertTrue(MusicNotificationPolicy.isMusic("com.example.app", "transport", null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.example.app", "TRANSPORT", null, false))
    }

    @Test
    fun `MediaStyle模板或mediaSession识别为音乐`() {
        assertTrue(
            MusicNotificationPolicy.isMusic(
                "com.example.app",
                null,
                "android.app.Notification.MediaStyle",
                false,
            ),
        )
        assertTrue(MusicNotificationPolicy.isMusic("com.example.app", null, null, true))
    }

    @Test
    fun `主流音乐包名兜底识别`() {
        assertTrue(MusicNotificationPolicy.isMusic("com.netease.cloudmusic", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.tencent.qqmusic", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.kugou.android", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("cn.kuwo.player", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.ximalaya.ting.android", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.luna.music", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.miui.player", null, null, false))
    }

    @Test
    fun `普通应用不误判为音乐`() {
        assertFalse(MusicNotificationPolicy.isMusic("com.tencent.mm", null, null, false))
        assertFalse(MusicNotificationPolicy.isMusic("com.example.downloader", null, null, false))
        assertFalse(MusicNotificationPolicy.isMusic("", null, null, false))
        assertFalse(MusicNotificationPolicy.isMusic(null, null, null, false))
    }
}

// ==== 来源：bubble/StatusTickerTextTest.kt ====
class StatusTickerTextTest {

    @Test
    fun wechatMultiMessageKeepsCountAndDropsName() {
        // 实测形状：title=无渡, text=[5条]无渡: 8888
        assertEquals(
            "无渡 [5条] 8888",
            StatusTickerText.compose("无渡", "[5条]无渡: 8888"),
        )
    }

    @Test
    fun countMarkerWithoutDuplicateNameStaysAsIs() {
        assertEquals("无渡 [5条] 8888", StatusTickerText.compose("无渡", "[5条] 8888"))
    }

    @Test
    fun duplicatedSenderIsStripped() {
        assertEquals(
            "无渡 [3条] 88888",
            StatusTickerText.compose("无渡 [3条]", "无渡: 88888"),
        )
    }

    @Test
    fun duplicatedTitleWithoutSuffixIsStripped() {
        assertEquals("无渡 88888", StatusTickerText.compose("无渡", "无渡: 88888"))
    }

    @Test
    fun asciiColonAlsoStripped() {
        assertEquals("Alice hello", StatusTickerText.compose("Alice", "Alice: hello"))
    }

    @Test
    fun plainBodyIsKept() {
        assertEquals("无渡 88888", StatusTickerText.compose("无渡", "88888"))
    }

    @Test
    fun bodyThatOnlyRepeatsTitleIsKept() {
        assertEquals("无渡 无渡:", StatusTickerText.compose("无渡", "无渡:"))
    }

    @Test
    fun titleOnly() {
        assertEquals("无渡", StatusTickerText.compose("无渡", ""))
    }

    @Test
    fun bodyOnly() {
        assertEquals("88888", StatusTickerText.compose("", "88888"))
    }

    @Test
    fun bodyStartingWithSameWordButNoSeparatorIsKept() {
        assertEquals("无渡 无渡山", StatusTickerText.compose("无渡", "无渡山"))
    }
}

// ==== 来源：bubble/TextRasterTilesTest.kt ====
/** 滚动文字的位图切片：片数、每片宽度与可见范围。 */
class TextRasterTilesTest {
    @Test
    fun shortTextUsesSingleTile() {
        assertEquals(1, TextRasterTiles.tileCount(600f))
        assertEquals(602, TextRasterTiles.tileWidth(600f, 0))
    }

    @Test
    fun longTextSplitsIntoTiles() {
        // 2002px → 两片：1024 + 978
        assertEquals(2, TextRasterTiles.tileCount(2000f))
        assertEquals(1024, TextRasterTiles.tileWidth(2000f, 0))
        assertEquals(978, TextRasterTiles.tileWidth(2000f, 1))
        assertEquals(0, TextRasterTiles.tileWidth(2000f, 2))
    }

    @Test
    fun veryLongTextFallsBackToDirectDraw() {
        val limit = TextRasterTiles.TILE_PX * TextRasterTiles.MAX_TILES
        assertEquals(TextRasterTiles.MAX_TILES, TextRasterTiles.tileCount((limit - 2).toFloat()))
        assertEquals(0, TextRasterTiles.tileCount((limit + 100).toFloat()))
    }

    @Test
    fun visibleRangeOnlyCoversViewport() {
        // 三片，文字起点在 0：视口 [0,500) 只看第 0 片。
        assertEquals(0..0, TextRasterTiles.visibleTiles(0f, 0f, 500f, 3))
        // 视口 [900,1500)：第 0 片尾巴与第 1 片均可见。
        assertEquals(0..1, TextRasterTiles.visibleTiles(0f, 900f, 1500f, 3))
        // 已经滚过一段：起点 -1800，视口 [0,600) 落在第 1、2 片上。
        assertEquals(1..2, TextRasterTiles.visibleTiles(-1800f, 0f, 600f, 3))
    }

    @Test
    fun nothingVisibleReturnsEmptyRange() {
        // 整条文字已经滚出左边。
        assertTrue(TextRasterTiles.visibleTiles(-5000f, 0f, 600f, 3).isEmpty())
        // 整条文字还在右边之外。
        assertTrue(TextRasterTiles.visibleTiles(5000f, 0f, 600f, 3).isEmpty())
        // 没有切片。
        assertTrue(TextRasterTiles.visibleTiles(0f, 0f, 600f, 0).isEmpty())
    }
}

// ==== 来源：bubble/TickerTextRangeTest.kt ====
/** 超长文字的可见字符范围：只画与视口相交的那一段。 */
class TickerTextRangeTest {
    // 4 个字符，每个 10px：左缘 0 / 10 / 20 / 30，总宽 40。
    private val widths = floatArrayOf(0f, 10f, 20f, 30f, 40f)

    @Test
    fun coversCharactersInsideViewport() {
        assertEquals(0..2, TickerTextRange.visible(widths, 0f, 25f))
        assertEquals(1..3, TickerTextRange.visible(widths, 15f, 35f))
    }

    @Test
    fun partialCharacterAtEdgeStaysVisible() {
        // 视口只压住第 2 个字符的右半：它仍要画出来（由画布裁掉超出部分）。
        assertEquals(2..2, TickerTextRange.visible(widths, 21f, 29f))
    }

    @Test
    fun scrolledPastTextIsEmpty() {
        assertTrue(TickerTextRange.visible(widths, 100f, 200f).isEmpty())
        assertTrue(TickerTextRange.visible(widths, 40f, 60f).isEmpty())
    }

    @Test
    fun wholeTextVisibleWhenViewportCoversIt() {
        assertEquals(0..3, TickerTextRange.visible(widths, -50f, 1000f))
    }

    @Test
    fun partialWidthTableOnlyUsesIndexedPrefix() {
        // 懒测量：数组容量比已量的前缀大，后面几格还是 0。
        // 只量了前 2 个字符（前缀宽 20），后面 30/40 还没算出来。
        val partial = floatArrayOf(0f, 10f, 20f, 0f, 0f)
        assertEquals(0..1, TickerTextRange.visible(partial, 2, 0f, 15f))
        assertEquals(1..1, TickerTextRange.visible(partial, 2, 15f, 1000f))
        // 视口已经完全滚到已量前缀之外：这一帧没东西可画，绝不能把
        // 还没量到的字符（宽度记作 0）当成"文字到此为止"。
        assertTrue(TickerTextRange.visible(partial, 2, 25f, 1000f).isEmpty())
        assertTrue(TickerTextRange.visible(partial, 0, 0f, 10f).isEmpty())
    }

    @Test
    fun degenerateInputIsEmpty() {
        assertTrue(TickerTextRange.visible(FloatArray(0), 0f, 10f).isEmpty())
        assertTrue(TickerTextRange.visible(floatArrayOf(0f), 0f, 10f).isEmpty())
        assertTrue(TickerTextRange.visible(widths, 20f, 20f).isEmpty())
    }
}
