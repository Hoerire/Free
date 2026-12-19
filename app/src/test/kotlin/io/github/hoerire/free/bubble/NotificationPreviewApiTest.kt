package io.github.hoerire.free.bubble

import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier
import io.github.hoerire.free.bubble.preview.NotificationPreviewView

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
