package io.github.hoerire.free.bubble

import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Modifier
import io.github.hoerire.free.bubble.surface.BubbleSurfaceView

/**
 * 气泡视图对外入口的回归清单。
 *
 * 协调器与窗口宿主直接调用这些方法与回调接口，拆分协作类时入口的名称、参数与返回类型必须保持不变。
 * 清单只含公开入口；onDraw、onConfigurationChanged 等受保护的视图回调由框架调用，不在清单内。
 */
class BubbleSurfaceApiTest {

    @Test
    fun publicEntryPointsStayUnchanged() {
        val actual = BubbleSurfaceView::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
            .map { method ->
                val parameters = method.parameterTypes.joinToString(",") { type -> simpleName(type) }
                method.name + "(" + parameters + "):" + simpleName(method.returnType)
            }
            .toSet()
        assertEquals(EXPECTED_ENTRY_POINTS, actual)
    }

    @Test
    fun constructorKeepsItsTwoParameters() {
        val constructors = BubbleSurfaceView::class.java.declaredConstructors
        assertEquals(1, constructors.size)
        assertEquals(
            listOf("Context", "BubbleVisualConfig"),
            constructors.single().parameterTypes.map { type -> simpleName(type) },
        )
    }

    @Test
    fun listenersKeepTheirSingleCallback() {
        assertEquals(
            "onPositionChanged(boolean,int,int,int)",
            signature(BubbleSurfaceView.PositionListener::class.java),
        )
        assertEquals("onSwipe(boolean)", signature(BubbleSurfaceView.SwipeListener::class.java))
    }

    private fun signature(type: Class<*>): String {
        val callback = type.declaredMethods.single { Modifier.isAbstract(it.modifiers) && !it.isSynthetic }
        return callback.name + "(" + callback.parameterTypes.joinToString(",") { it.simpleName } + ")"
    }

    private fun simpleName(type: Class<*>): String =
        type.name.substringAfterLast('.').replace("BubbleSurfaceView$", "")

    private companion object {
        val EXPECTED_ENTRY_POINTS = setOf(
            "setIcon(Drawable):void",
            "setIconAnimated(Drawable):void",
            "setAppBadge(Drawable):void",
            "playPreviewAbsorb():void",
            "setStackCount(int):void",
            "applyAppearance(int,int,boolean):void",
            "applyBadgeSizePercent(int):void",
            "setStackExpanded(boolean):void",
            "setOnExpandGestureAction(Function0):void",
            "setOnClickAction(Function0):void",
            "setOnDismissingAction(Function0):void",
            "setOnDismissedAction(Function0):void",
            "setOnPositionChangedListener(PositionListener):void",
            "setOnDragStartedAction(Function0):void",
            "setOnBottomDismissAction(Function0):void",
            "setOnConfigurationChangedAction(Function0):void",
            "setOnLayoutChangedAction(Function0):void",
            "setOnLongPressAction(Function0):void",
            "setAutoDismissValidator(Function0):void",
            "setOnSwipeListener(SwipeListener):void",
            "getWindowBounds():Rect",
            "getCoreBounds():Rect",
            "previewAnchorBounds():Rect",
            "isDocked():boolean",
            "getDockEdge():int",
            "isAttached():boolean",
            "applyRuntimePosition(int,int,int):void",
            "applyPersistedPosition(int,int,int):void",
            "show(int,boolean,boolean,boolean):boolean",
            "getShowError():Throwable",
            "suspendTimeout():void",
            "resumeTimeout():void",
            "updateTimeout(int,boolean,boolean,boolean):void",
            "setLandingAnimationSuppressed(boolean):void",
            "dismiss():void",
            "playBurst(Function0):void",
            "removeImmediately():void",
            "onTouchEvent(MotionEvent):boolean",
            "performClick():boolean",
            "setDockingEnabled(boolean):void",
            "popOut():void",
        )
    }
}
