package io.github.hoerire.free.platform.coloros

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import io.github.hoerire.free.log.ModuleLog

/**
 * 统一启动层用到的后台启动 AppOp 纠正。
 *
 * 目标宿主一旦被系统判成 `RUN_ANY_IN_BACKGROUND: ignore`，连 uid 1000 的
 * `startForegroundService` 都会被拒（AMS 日志 "Background start not allowed"）。
 * 原来只给识屏宿主 `com.coloros.colordirectservice` 开机纠正一次；
 * 现在抽成 [ensureAllowed]：任何工具目标服务首次启动失败时都可按需纠正再重试，
 * 开机仍为识屏宿主预热一次（[ensure]）。
 *
 * 模块跑在 system_server 内，持有 `MANAGE_APP_OPS_MODES`；`setMode` 是系统接口，走反射。
 */
internal object ScreenIdentifyAppOps {
    private const val TAG = ModuleLog.TAG
    private const val OP_RUN_ANY_IN_BACKGROUND = "android:run_any_in_background"

    /** 开机给识屏宿主保底一次（保持原有诊断码不变）。 */
    fun ensure(context: Context?) {
        ensureAllowed(context, ToolLaunchPolicy.DIRECT_SERVICE_PACKAGE, "SCREEN_IDENTIFY")
    }

    /**
     * 确保目标应用允许后台运行；返回是否已经处于 allowed（或成功改成了 allowed）。
     * 目标不存在、读不到模式或写入失败返回 false。
     */
    fun ensureAllowed(context: Context?, packageName: String, tag: String): Boolean {
        if (context == null || packageName.isBlank()) return false
        val manager = runCatching { context.getSystemService(AppOpsManager::class.java) }.getOrNull()
        if (manager == null) {
            ModuleLog.debug(TAG) { tag + "_APPOPS_NO_MANAGER" }
            return false
        }
        val uid =
            runCatching {
                context.packageManager
                    .getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
                    .uid
            }.getOrNull()
        if (uid == null) {
            ModuleLog.debug(TAG) { tag + "_APPOPS_NO_HOST" }
            return false
        }
        val before = readMode(manager, uid, packageName)
        if (before == AppOpsManager.MODE_ALLOWED) {
            ModuleLog.debug(TAG) { tag + "_APPOPS_ALREADY_ALLOWED" }
            return true
        }
        val failure = writeAllowed(manager, uid, packageName)
        if (failure != null) {
            ModuleLog.debug(TAG) {
                tag + "_APPOPS_WRITE_FAILED_" + failure.javaClass.simpleName
            }
            return false
        }
        ModuleLog.info(tag + "_APPOPS_ALLOWED_" + (before ?: -1) + "_to_" + (readMode(manager, uid, packageName) ?: -1))
        return true
    }

    @Suppress("DEPRECATION")
    private fun readMode(manager: AppOpsManager, uid: Int, packageName: String): Int? =
        runCatching {
            manager.checkOpNoThrow(OP_RUN_ANY_IN_BACKGROUND, uid, packageName)
        }.getOrNull()

    /** 先试字符串重载，再退到 int 重载；两者都是系统接口，只能反射调用。 */
    private fun writeAllowed(manager: AppOpsManager, uid: Int, packageName: String): Throwable? =
        try {
            val byName =
                runCatching {
                    AppOpsManager::class.java.getMethod(
                        "setMode",
                        String::class.java,
                        Int::class.javaPrimitiveType,
                        String::class.java,
                        Int::class.javaPrimitiveType,
                    )
                }.getOrNull()
            if (byName != null) {
                byName.invoke(manager, OP_RUN_ANY_IN_BACKGROUND, uid, packageName, AppOpsManager.MODE_ALLOWED)
            } else {
                val op =
                    AppOpsManager::class.java
                        .getField("OP_RUN_ANY_IN_BACKGROUND")
                        .getInt(null)
                AppOpsManager::class.java
                    .getMethod(
                        "setMode",
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        String::class.java,
                        Int::class.javaPrimitiveType,
                    )
                    .invoke(manager, op, uid, packageName, AppOpsManager.MODE_ALLOWED)
            }
            null
        } catch (t: Throwable) {
            (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
        }
}
