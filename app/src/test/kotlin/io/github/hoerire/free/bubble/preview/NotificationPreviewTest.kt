package io.github.hoerire.free.bubble.preview

import android.widget.LinearLayout
import java.lang.reflect.Modifier
import org.junit.Assert.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.coordinator.BubbleIdentity
import io.github.hoerire.free.bubble.preview.FluidCloudRules
import io.github.hoerire.free.bubble.preview.NotificationPreviewView
import io.github.hoerire.free.bubble.preview.PreviewTickerGate
import io.github.hoerire.free.bubble.ticker.HorizontalTickerMotion
import io.github.hoerire.free.bubble.ticker.StatusTickerBounds

// ==== 来源：bubble/FluidCloudRulesTest.kt ====
class FluidCloudRulesTest {
    private val maxHeight = 480f
    private val screenWidth = 1272

    @Test
    fun `普通状态栏视图不会误判为流体云`() {
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "android.widget.LinearLayout status_bar_contents",
                width = 1272,
                height = 96,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.android.systemui.statusbar.phone.PhoneStatusBarView status_bar",
                width = 1272,
                height = 96,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "android.widget.TextView clock",
                width = 140,
                height = 72,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
    }

    @Test
    fun `自身滚动条和内容卡视图不会误判为流体云`() {
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "io.github.hoerire.free.bubble.ticker.StatusScrollOverlay",
                width = 600,
                height = 96,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "io.github.hoerire.free.bubble.preview.NotificationPreviewView capsule",
                width = 600,
                height = 96,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
    }

    @Test
    fun `ColorOS 常驻胶囊容器铺满状态栏时不算流体云`() {
        // 本机 ColorOS status_bar.xml 里的真实类名与 tag，match_parent 铺满整条状态栏。
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.oplus.systemui.statusbar.seeding.CapsulePluginContainer " +
                    "status_bar_capsule_container",
                width = screenWidth,
                height = 96,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "android.widget.FrameLayout capsule_fake_container " +
                    "status_bar_capsule_fake_container",
                width = 900,
                height = 96,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.oplus.systemui.notification.lockscreen.capsule." +
                    "NotificationCapsuleContainer oplus_notification_capsule_container",
                width = 800,
                height = 200,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        // 即使名字里没有 container，铺满整窗的视图也只是状态栏容器。
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.oplus.systemui.statusbar.seeding.StatusBarCapsuleHost",
                width = screenWidth,
                height = 96,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
    }

    @Test
    fun `紧凑可见的真实流体云胶囊仍是候选`() {
        assertTrue(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.oplus.systemui.plugins.seedling.base.a",
                width = 360,
                height = 90,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertTrue(
            FluidCloudRules.isCapsuleCandidate(
                identity = "android.view.View capsule_content_layout",
                width = 320,
                height = 84,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertTrue(
            FluidCloudRules.isCapsuleCandidate(
                identity = "android.widget.FrameLayout fluid_cloud",
                width = 280,
                height = 80,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        // 独立窄胶囊窗口：根视图本身宽度就等于胶囊宽度，仍是有效候选。
        assertTrue(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.oplus.systemui.plugins.seedling.base.a",
                width = 360,
                height = 90,
                maxHeightPx = maxHeight,
                rootWidth = 360,
            ),
        )
    }

    @Test
    fun `无效或过大的视图不会成为流体云候选`() {
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.oplus.systemui.plugins.seedling.base.a",
                width = 0,
                height = 90,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.oplus.systemui.plugins.seedling.base.a",
                width = 360,
                height = 0,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "com.oplus.systemui.plugins.seedling.base.a",
                width = 360,
                height = 600,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
        assertFalse(
            FluidCloudRules.isCapsuleCandidate(
                identity = "",
                width = 360,
                height = 90,
                maxHeightPx = maxHeight,
                rootWidth = screenWidth,
            ),
        )
    }

    @Test
    fun `隐藏或无效的视图不会被视为真实显示的流体云`() {
        assertTrue(
            FluidCloudRules.isActuallyDisplayed(
                attachedToWindow = true,
                shown = true,
                windowVisible = true,
                viewVisible = true,
                alpha = 1f,
                width = 300,
                height = 90,
            ),
        )
        // 未挂载/被父级隐藏/不可见/窗口不可见/透明/尺寸为 0 都不是真实显示
        assertFalse(FluidCloudRules.isActuallyDisplayed(false, true, true, true, 1f, 300, 90))
        assertFalse(FluidCloudRules.isActuallyDisplayed(true, false, true, true, 1f, 300, 90))
        assertFalse(FluidCloudRules.isActuallyDisplayed(true, true, false, true, 1f, 300, 90))
        assertFalse(FluidCloudRules.isActuallyDisplayed(true, true, true, false, 1f, 300, 90))
        assertFalse(FluidCloudRules.isActuallyDisplayed(true, true, true, true, 0.01f, 300, 90))
        assertFalse(FluidCloudRules.isActuallyDisplayed(true, true, true, true, 0f, 300, 90))
        assertFalse(FluidCloudRules.isActuallyDisplayed(true, true, true, true, 1f, 0, 90))
        assertFalse(FluidCloudRules.isActuallyDisplayed(true, true, true, true, 1f, 300, 0))
    }

    @Test
    fun `短消息只在真实流体云盖住文字区域时才滚动`() {
        val contentWidth = 505f
        val shortText = 350f
        val longText = 900f
        // 滚动条视口一直延伸到屏幕中点（右沿 637），但短消息文字只从 131 画到 481。
        val tickerLeft = 68
        val tickerTop = 30
        val tickerHeight = 104
        val textStartOffset = 63

        fun covered(cloud: IntArray) =
            StatusTickerBounds.coversShortText(
                tickerScreenLeft = tickerLeft,
                tickerScreenTop = tickerTop,
                tickerScreenHeight = tickerHeight,
                textStartOffset = textStartOffset,
                textWidth = shortText,
                cloudLeft = cloud[0],
                cloudTop = cloud[1],
                cloudRight = cloud[2],
                cloudBottom = cloud[3],
            )

        // 1) 普通状态栏胶囊容器不是流体云 → 不会强制滚动。
        val normalStatusBarIsCloud = FluidCloudRules.isCapsuleCandidate(
            identity = "com.oplus.systemui.statusbar.seeding.CapsulePluginContainer " +
                "status_bar_capsule_container",
            width = 1272,
            height = 96,
            maxHeightPx = maxHeight,
            rootWidth = screenWidth,
        )
        assertFalse(normalStatusBarIsCloud)

        // 2) 真实胶囊落在滚动条视口右半的空白区（520..820，与视口 68..637 相交），
        //    但没碰到短消息文字（131..481）→ 短消息保持不滚。
        val capsuleInViewportButRightOfText = intArrayOf(520, 24, 820, 120)
        val realCapsuleIsCloud = FluidCloudRules.isCapsuleCandidate(
            identity = "com.oplus.systemui.plugins.seedling.capsule.ui.view.CapsuleView capsule_view",
            width = capsuleInViewportButRightOfText[2] - capsuleInViewportButRightOfText[0],
            height = capsuleInViewportButRightOfText[3] - capsuleInViewportButRightOfText[1],
            maxHeightPx = maxHeight,
            rootWidth = screenWidth,
        )
        assertTrue(realCapsuleIsCloud)
        assertFalse(covered(capsuleInViewportButRightOfText))
        assertFalse(
            HorizontalTickerMotion.shouldScroll(
                shortText,
                contentWidth,
                fluidCloudCovers = realCapsuleIsCloud && covered(capsuleInViewportButRightOfText),
            ),
        )

        // 3) 真实胶囊盖住短消息文字区域 → 短消息也滚。
        val capsuleOverText = intArrayOf(400, 24, 700, 120)
        assertTrue(covered(capsuleOverText))
        assertTrue(
            HorizontalTickerMotion.shouldScroll(
                shortText,
                contentWidth,
                fluidCloudCovers = realCapsuleIsCloud && covered(capsuleOverText),
            ),
        )

        // 4) 真实胶囊在文字右侧很远、完全不相交 → 不滚。
        val capsuleAway = intArrayOf(800, 24, 1100, 120)
        assertFalse(covered(capsuleAway))
        assertFalse(
            HorizontalTickerMotion.shouldScroll(
                shortText,
                contentWidth,
                fluidCloudCovers = realCapsuleIsCloud && covered(capsuleAway),
            ),
        )

        // 5) 长消息无论有没有流体云都正常滚动。
        assertTrue(HorizontalTickerMotion.shouldScroll(longText, contentWidth, fluidCloudCovers = false))
        assertTrue(HorizontalTickerMotion.shouldScroll(longText, contentWidth, fluidCloudCovers = true))
    }
}

// ==== 来源：bubble/NotificationPreviewApiTest.kt ====
/**
 * 气泡通知内容卡视图对外入口的回归清单。
 *
 * 协调器与窗口宿主直接调用这些方法，拆分协作类时入口的名称、参数与返回类型必须保持不变。
 * 清单只含公开入口；onLayout、dispatchDraw、onDetachedFromWindow 等受保护的视图回调由框架调用，不在清单内。
 */
class NotificationPreviewApiTest {

    @Test
    fun publicEntryPointsStayUnchanged() {
        val actual = NotificationPreviewView::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
            .map { method ->
                val parameters = method.parameterTypes.joinToString(",") { type -> type.simpleName }
                method.name + "(" + parameters + "):" + method.returnType.simpleName
            }
            .toSet()
        assertEquals(EXPECTED_ENTRY_POINTS, actual)
    }

    @Test
    fun constructorKeepsItsNineParameters() {
        val constructors = NotificationPreviewView::class.java.declaredConstructors
        assertEquals(1, constructors.size)
        assertEquals(
            listOf("Context", "String", "String", "String", "int", "boolean", "int", "int", "int"),
            constructors.single().parameterTypes.map { type -> type.simpleName },
        )
    }

    @Test
    fun viewStaysAttachedToTheWindowManagerAsALinearLayout() {
        // 内容卡自身就是窗口视图：窗口管理器挂载的是它，流体云检测排除的也是它。
        assertTrue(LinearLayout::class.java.isAssignableFrom(NotificationPreviewView::class.java))
    }

    private companion object {
        val EXPECTED_ENTRY_POINTS = setOf(
            "show(Rect,int):boolean",
            "updateAnchor(Rect):void",
            "setScrollSpeed(int):void",
            "setKeepAlive(boolean):void",
            "getShowError():Throwable",
            "setOnPreviewClickListener(Function0):void",
            "setOnDismissedListener(Function0):void",
            "setOnContentSettledListener(Function0):void",
            "dismiss():void",
            "removeImmediately():void",
        )
    }
}

// ==== 来源：bubble/PreviewTickerGateTest.kt ====
class PreviewTickerGateTest {
    @Test fun previewBlocksEveryNotificationFromSameAppAndUser() {
        val gate = PreviewTickerGate()
        gate.begin(Any(), BubbleIdentity("app", 0, "first"))
        assertTrue(gate.blocks(BubbleIdentity("app", 0, "second")))
        assertFalse(gate.blocks(BubbleIdentity("other", 0, "first")))
        assertFalse(gate.blocks(BubbleIdentity("app", 999, "first")))
    }

    @Test fun dismissalAllowsFutureNotificationsAgain() {
        val gate = PreviewTickerGate()
        val owner = Any()
        val identity = BubbleIdentity("app", 0)
        gate.begin(owner, identity)
        gate.end(owner)
        assertFalse(gate.blocks(identity))
    }

    @Test fun delayedDismissalOfOldCardCannotUnblockNewCard() {
        val gate = PreviewTickerGate()
        val old = Any()
        val current = Any()
        gate.begin(old, BubbleIdentity("old", 0))
        gate.begin(current, BubbleIdentity("new", 0))
        gate.end(old)
        assertTrue(gate.blocks(BubbleIdentity("new", 0)))
        assertFalse(gate.blocks(BubbleIdentity("old", 0)))
    }
}
