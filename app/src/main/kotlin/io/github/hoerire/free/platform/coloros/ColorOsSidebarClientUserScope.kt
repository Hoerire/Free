package io.github.hoerire.free.platform.coloros

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.os.UserHandle

/**
 * 取当前前台用户的 Context。
 *
 * 反射链顺序是固定的：先 getCurrentUser，再 UserHandle.of，最后 createContextAsUser；
 * 换成别的入口在部分 ColorOS 版本上会拿到 system 用户而不是前台用户。
 *
 * 这里不使用 OemReflection.contextAsUser：它在取不到值时返回 null，而调用方以异常作为失败信号
 * （会话握手把异常折算成传输故障，常驻绑定捕获 RuntimeException 后安排重试），
 * 并且当前用户编号要由本实现自己取得。
 */
internal object ColorOsSidebarClientUserScope {
    /** 取不到时抛出反射异常或 RuntimeException，由调用方按各自的场景处理。 */
    @SuppressLint("PrivateApi")
    fun current(base: Context): Context {
        val currentUserId =
            ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as Int
        val handle =
            UserHandle::class.java
                .getMethod("of", Int::class.javaPrimitiveType)
                .invoke(null, currentUserId) as UserHandle
        return Context::class.java
            .getMethod("createContextAsUser", UserHandle::class.java, Int::class.javaPrimitiveType)
            .invoke(base, handle, 0) as Context
    }
}
