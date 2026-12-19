package io.github.hoerire.free.bubble

import android.app.KeyguardManager
import android.app.Notification
import android.os.Bundle
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 横幅裁决：命中气泡白名单时，重建一个 `shouldInterrupt=false` 的决策对象。
 *
 * 仅承担这一职责，不涉及气泡与窗口。判定顺序与原实现一致：
 * 屏幕/锁屏 → 前台应用 → 白名单 → 有内容 → 非分组摘要/常驻。
 */
internal class BubbleHeadsUpGate(
    private val module: XposedModule,
    private val context: android.content.Context,
    private val settings: () -> BubbleSettings,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val installed = AtomicBoolean(false)
    // shouldSuppress 在通知线程被调用：环境缓存的线程安全由 BubbleEnvironmentGate 内部同步保证。
    private val environment = BubbleEnvironmentGate(context)

    /**
     * 安装钩子并返回命中数；0 表示类加载失败等瞬时原因，调用方按同一口径重试。
     *
     * 部分成功（命中数 > 0）原样返回、不触发重试：重试会以新实例再挂同一 setId，
     * 已挂方法会被重复钩住。
     */
    fun install(classLoader: ClassLoader): Int {
        if (!installed.compareAndSet(false, true)) return 0
        val modern = installModern(classLoader)
        val legacy =
            if (modern == 0) {
                runCatching { installLegacy(classLoader) }.getOrElse {
                    logger("BUBBLE_HEADSUP_LEGACY_FAILED", it)
                    0
                }
            } else {
                0
            }
        logger(
            if (modern + legacy > 0) "BUBBLE_HEADSUP_HOOKS_" + (modern + legacy)
            else "BUBBLE_HEADSUP_HOOKS_NONE",
            null,
        )
        return modern + legacy
    }

    private fun installModern(classLoader: ClassLoader): Int =
        runCatching {
            val provider =
                Class.forName(PROVIDER_CLASS, false, classLoader)
            var count = 0
            for (method in provider.declaredMethods) {
                if (method.name != "makeAndLogHeadsUpDecision" &&
                    method.name != "makeUnloggedHeadsUpDecision"
                ) {
                    continue
                }
                // 按方法隔离：单个方法失败不把已挂方法的命中数归零，
                // 否则调用方按 0 重试会再挂同一 setId（重复 hook）。
                runCatching {
                    method.apply { isAccessible = true }
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.bubble.headsup." + method.name)
                        .intercept { hookCall ->
                            var result = hookCall.proceed()
                            val entry = findEntry(hookCall.args)
                            if (entry != null && shouldSuppress(entry)) {
                                logger("BUBBLE_HEADSUP_SUPPRESSED", null)
                                result = suppress(hookCall.thisObject, result)
                            }
                            result
                        }
                }.onSuccess { count++ }
                    .onFailure { logger("BUBBLE_HEADSUP_MODERN_METHOD_FAILED", it) }
            }
            count
        }.getOrElse {
            logger("BUBBLE_HEADSUP_MODERN_FAILED", it)
            0
        }

    /** 旧版 SystemUI 只有 boolean 返回值的 interrupt provider。 */
    private fun installLegacy(classLoader: ClassLoader): Int {
        var count = 0
        for (name in LEGACY_PROVIDERS) {
            val provider =
                runCatching { Class.forName(name, false, classLoader) }.getOrNull() ?: continue
            for (method in provider.declaredMethods) {
                val lower = method.name.lowercase()
                if (method.returnType != Boolean::class.javaPrimitiveType) continue
                if (!lower.contains("headsup") && !lower.contains("interrupt")) continue
                val acceptsEntry =
                    method.parameterTypes.any { type ->
                        !type.isPrimitive && type != String::class.java && type != Bundle::class.java
                    }
                if (!acceptsEntry) continue
                val isHeadsUp = lower.contains("headsup")
                // 与 modern 同口径按方法隔离：部分成功返回命中数，不触发重复挂载重试。
                runCatching {
                    method.apply { isAccessible = true }
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.bubble.headsup.legacy." + name + "." + method.name)
                        .intercept { hookCall ->
                            val proceeded = hookCall.proceed()
                            val entry = findEntry(hookCall.args)
                            if (isHeadsUp && entry != null && shouldSuppress(entry)) {
                                false
                            } else {
                                proceeded
                            }
                        }
                }.onSuccess { count++ }
                    .onFailure { logger("BUBBLE_HEADSUP_LEGACY_METHOD_FAILED", it) }
            }
            if (count > 0) break
        }
        return count
    }

    fun shouldSuppress(entry: Any?): Boolean {
        return runCatching {
            val config = settings()
            val sbn = sbnOf(entry) ?: return false
            val notification = sbn.notification ?: return false
            // 通话只由「来电通知（接管全屏）」决定是否拦截：
            // 不受气泡总闸、白名单与免打扰约束，也不受「接管横幅」开关影响。
            if (CallNotificationGuard.isCallNotification(notification)) {
                return config.takeoverFullscreen &&
                    CallNotificationGuard.shouldTakeOver(context, sbn.packageName)
            }
            // 非通话通知：气泡总闸与「接管横幅」开关都要打开。
            if (!config.active) return false
            if (!config.previewSuppressBanner) return false
            if (isGroupSummaryOrOngoing(notification)) return false
            val identity = BubbleIdentity(sbn.packageName, sbn.userId, sbn.key)
            if (!config.accepts(identity)) return false
            // 锁屏时气泡在锁屏后面，保留系统横幅作为唯一可见入口。
            if (isDeviceLocked()) return false
            // 免打扰场景下不显示气泡，横幅仍由系统发出；否则该通知没有任何提示。
            environment.suppressionReason(sbn.packageName, sbn.userId, config)?.let { return false }
            true
        }.getOrElse {
            logger("BUBBLE_HEADSUP_DECISION_FAILED", it)
            false
        }
    }

    private fun isDeviceLocked(): Boolean =
        runCatching {
            context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrElse { false }

    private fun isGroupSummaryOrOngoing(notification: Notification): Boolean =
        (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0

    /** 重建一个不打断的决策对象；构造器签名随 SystemUI 版本变化，依次尝试。 */
    private fun suppress(provider: Any?, decision: Any?): Any? {
        if (decision == null) return null
        runCatching {
            for (constructor in decision.javaClass.declaredConstructors) {
                constructor.apply { isAccessible = true }
                val types = constructor.parameterTypes
                when {
                    types.size == 3 &&
                        types[0].isInstance(provider) &&
                        types[1] == Boolean::class.javaPrimitiveType &&
                        types[2] == String::class.java ->
                        return constructor.newInstance(provider, false, SUPPRESS_REASON)
                    types.size == 2 &&
                        types[0] == Boolean::class.javaPrimitiveType &&
                        types[1] == String::class.java ->
                        return constructor.newInstance(false, SUPPRESS_REASON)
                }
            }
        }.onFailure { logger("BUBBLE_HEADSUP_REBUILD_FAILED", it) }
        // 有些版本把标志放在基类：直接改字段，返回同一个决策对象。
        if (setBooleanField(decision, "shouldInterrupt", false)) return decision
        logger("BUBBLE_HEADSUP_UNSUPPORTED_DECISION", null)
        return decision
    }

    private fun setBooleanField(target: Any, name: String, value: Boolean): Boolean {
        var type: Class<*>? = target.javaClass
        while (type != null && type != Any::class.java) {
            runCatching {
                val field: Field = type.getDeclaredField(name)
                field.apply { isAccessible = true }
                field.setBoolean(target, value)
                return true
            }
            type = type.superclass
        }
        return false
    }

    private fun findEntry(args: List<Any?>?): Any? {
        if (args == null) return null
        for (arg in args) {
            if (arg == null) continue
            if (sbnOf(arg) != null) return arg
        }
        return null
    }

    /** NotificationEntry 的 getSbn 是包内可见方法，只能沿声明层级反射。 */
    private fun sbnOf(entry: Any?): StatusBarNotification? {
        if (entry == null) return null
        (entry as? StatusBarNotification)?.let { return it }
        var type: Class<*>? = entry.javaClass
        while (type != null && type != Any::class.java) {
            for (method in type.declaredMethods) {
                if (method.parameterCount != 0) continue
                if (method.name != "getSbn" && method.name != "getStatusBarNotification") continue
                if (!StatusBarNotification::class.java.isAssignableFrom(method.returnType)) continue
                runCatching {
                    method.apply { isAccessible = true }
                    (method.invoke(entry) as? StatusBarNotification)?.let { return it }
                }
            }
            type = type.superclass
        }
        type = entry.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                if (!StatusBarNotification::class.java.isAssignableFrom(field.type)) continue
                runCatching {
                    field.apply { isAccessible = true }
                    (field.get(entry) as? StatusBarNotification)?.let { return it }
                }
            }
            type = type.superclass
        }
        return null
    }

    private companion object {
        const val PROVIDER_CLASS =
            "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl"
        const val SUPPRESS_REASON = "suppressed by Free bubble notification"
        val LEGACY_PROVIDERS =
            listOf(
                "com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl",
                "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProvider",
                "com.android.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl",
                "com.oplus.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl",
                "com.oplus.systemui.statusbar.notification.interruption.VisualInterruptionDecisionProviderImpl",
            )
    }
}
