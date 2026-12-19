package io.github.hoerire.free.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.hook.icon.findNotificationBindMethods

/**
 * 通知绑定入口定位的回归（不实例化 ImageView / XposedModule）。
 *
 * StatusBarIconView.setNotification 只认首参为 StatusBarNotification 的重载：同名且首参是
 * 其它类型的重载不是通知绑定入口，挂上去捕获不到通知对象。
 */
class NotificationIconMonoHooksTest {

    /** ColorOS 17 的 StatusBarIconView 形态：一参与两参重载，另有同名的非通知重载。 */
    class FakeIconView {
        fun setNotification(sbn: android.service.notification.StatusBarNotification) {}

        fun setNotification(sbn: android.service.notification.StatusBarNotification, text: CharSequence?) {}

        fun setNotification(slot: String) {}

        fun updateNotification(sbn: android.service.notification.StatusBarNotification) {}
    }

    @Test
    fun findsOnlyStatusBarNotificationOverloads() {
        val methods = findNotificationBindMethods(FakeIconView::class.java)
        assertEquals(listOf(1, 2), methods.map { it.parameterTypes.size }.sorted())
        assertTrue(methods.all { it.name == "setNotification" })
        assertTrue(
            methods.all {
                it.parameterTypes[0].name == "android.service.notification.StatusBarNotification"
            },
        )
    }

    @Test
    fun missingBindMethodYieldsEmptyList() {
        class NoBind {
            fun setNotification(slot: String) {}
        }
        assertTrue(findNotificationBindMethods(NoBind::class.java).isEmpty())
    }
}
