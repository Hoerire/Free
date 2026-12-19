package io.github.hoerire.free.bubble

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.platform.coloros.OplusZoomWindow
import android.app.ActivityManager
import android.app.KeyguardManager
import android.os.PowerManager
import io.github.hoerire.free.config.ColorOsSystemSettings
import android.app.Notification
import android.service.notification.StatusBarNotification
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 按身份打开通知对应的实例。
 *
 * 分身的关键不是「用包名启动」，而是让这次启动带上 ColorOS 多应用的两个内部标记：
 * `oplus.intent.extra.cached_userId`（钉住实例）和 `OPLUS_FLAG_MULTI_APP_SKIP_CHOOSER`
 *（不要弹「选择打开的应用」）。只调 `LauncherApps.startMainActivity` 会正常打开，
 * 但系统仍会先弹出分身选择器——用户点击气泡时出现三个微信即由此产生。
 *
 * 顺序：先在该用户的上下文里显式 startActivity（带标记，保留通知深链），
 * 失败才退回 LauncherApps，最后才用 contentIntent 兜底。
 */
internal class BubbleLauncher(
    private val context: Context,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    private val launcherApps: LauncherApps?
        get() = context.getSystemService(LauncherApps::class.java)

    fun open(item: BubbleItem): Boolean {
        val identity = item.identity
        // 先留一个时间戳：气泡点开小窗时，数量满了要让旧窗口退成迷你窗，而不是被关掉。
        markBubbleOpen()
        if (identity.isClone) {
            // 分身：优先用「通知自己那条深链」。system_server 在通知入库时把原始 Intent 捕获到
            // Settings.Global（[CloneDeepLinkStore]），这里取回后在分身用户上下文里重建并发送，
            // 于是点气泡与在通知中心点同一条通知落到同一个聊天页。
            if (openCloneDeepLink(item)) return true
            // 退路：把启动请求包成「目标用户 = 分身」的 PendingIntent，并带上
            // cached_userId / SKIP_CHOOSER / EXTRA_SKIP_ZOOM 三个标记。这样 ActivityStarter
            // 直接落在分身上，也不会被模块侧的 ActivityStarterZoomInjector 改写成主用户小窗。
            if (startAsUserViaPendingIntent(identity)) return true
            if (startZoomWindow(identity)) return true
            if (openInUserContext(identity)) return true
            if (startMainActivity(identity)) return true
            // 分身通知的 contentIntent 由主用户实例签发，发送后会落回主应用，因此排最后。
            if (sendContentIntent(item.contentIntent, identity)) return true
        } else {
            if (sendContentIntent(item.contentIntent, identity)) return true
            if (openInUserContext(identity)) return true
            if (startMainActivity(identity)) return true
        }
        logger("BUBBLE_OPEN_FAILED_" + identity.whitelistKey, null)
        return false
    }

    private fun markBubbleOpen() {
        runCatching {
            android.provider.Settings.Global.putLong(
                context.contentResolver,
                ModulePreferences.KEY_BUBBLE_OPEN_AT,
                SystemClock.elapsedRealtime(),
            )
        }
    }

    /**
     * 分身深链：用通知里那个原始 Intent，在分身用户上下文里重建 PendingIntent 再发送。
     *
     * 分身通知的 `contentIntent` 由分身实例签发，但 SystemUI 手里只有不透明的 PendingIntent，
     * 直接 `send()` 会按它的签发用户落到主应用，会话参数也拿不到。原始 Intent 由 system_server
     * 在通知入库时捕获（见 `hook/NotifBundleHook.kt`），这里只做「取回 + 以目标用户
     * 重建 + 发送」，与通知中心点击那条已经跑通的系统路径同构。
     *
     * 取不到就返回 false，由调用方退回原有启动方式：这是纯增益分支，失败不改变现状。
     */
    private fun openCloneDeepLink(item: BubbleItem): Boolean {
        val identity = item.identity
        val notificationKey = item.notificationKey
        if (notificationKey.isNullOrEmpty()) return false
        val raw =
            runCatching {
                Settings.Global.getString(
                    context.contentResolver,
                    ModulePreferences.KEY_CLONE_DEEP_LINK,
                )
            }.getOrNull()
        val link =
            CloneDeepLinkStore.lookup(
                raw,
                notificationKey,
                identity.userId,
                System.currentTimeMillis(),
            )
        val entry = link.entry
        if (entry == null) {
            logger("BUBBLE_DEEPLINK_MISS_" + link.reason + "_" + identity.whitelistKey, null)
            return false
        }
        return runCatching {
            val intent = entry.intent
            // 与分身的其他启动入口用同一套多应用标记：钉住实例、跳过「选择打开的应用」。
            applyMultiAppHint(intent, entry.userId)
            val pending = activityPendingAsUser(intent, entry.userId) ?: return false
            pending.send()
            logger("BUBBLE_OPEN_CLONE_DEEPLINK_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            val cause = it.cause ?: it
            logger(
                "BUBBLE_OPEN_CLONE_DEEPLINK_FAILED_" + identity.whitelistKey + "_" +
                    cause.javaClass.simpleName + "_" + cause.message,
                cause,
            )
            false
        }
    }

    /**
     * 以目标用户身份发送一个 PendingIntent。
     *
     * `PendingIntent.getActivityAsUser` 是隐藏 API，但 SystemUI 属于系统应用、又持有
     * INTERACT_ACROSS_USERS_FULL，反射可用。Intent 里的 `cached_userId` 与
     * `OPLUS_FLAG_MULTI_APP_SKIP_CHOOSER` 让 ColorOS 把这次启动钉在分身上。
     */
    private fun startAsUserViaPendingIntent(identity: BubbleIdentity): Boolean {
        val apps = launcherApps ?: return false
        val user = userOf(identity.userId)
        return runCatching {
            val component =
                apps.getActivityList(identity.packageName, user)
                    .firstOrNull()
                    ?.componentName
                    ?: return false
            val intent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // 模块侧自己的 ActivityStarterZoomInjector 会把 SystemUI 发起的启动改写成
            // 主用户小窗（日志 ZOOM_DECISION_execute...tgcom.tencent.mm），分身身份因此丢失。
            // 打上「模块代发、保持原样」标记，让注入器放行这条启动。
            intent.putExtra(ModulePreferences.EXTRA_SKIP_ZOOM, true)
            applyMultiAppHint(intent, identity.userId)
            // 创建 PendingIntent 时不能再带 pendingIntentBackgroundActivityStartMode
            // （系统会抛 IllegalArgumentException）；SystemUI 本身有
            // START_ACTIVITIES_FROM_BACKGROUND，发送时不需要这个 mode。
            val pending = activityPendingAsUser(intent, identity.userId) ?: return false
            pending.send()
            logger("BUBBLE_OPEN_PENDING_USER_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            val cause = it.cause ?: it
            logger(
                "BUBBLE_OPEN_PENDING_USER_FAILED_" + identity.whitelistKey + "_" +
                    cause.javaClass.simpleName + "_" + cause.message,
                cause,
            )
            false
        }
    }

    /** 以目标用户身份构造一个 activity PendingIntent；反射不可用时返回 null。 */
    private fun activityPendingAsUser(intent: Intent, userId: Int): PendingIntent? =
        runCatching {
            val method =
                PendingIntent::class.java.getMethod(
                    "getActivityAsUser",
                    Context::class.java,
                    Int::class.javaPrimitiveType,
                    Intent::class.java,
                    Int::class.javaPrimitiveType,
                    Bundle::class.java,
                    UserHandle::class.java,
                )
            method.invoke(
                null,
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                null,
                userOf(userId),
            ) as? PendingIntent
        }.getOrNull()

    /**
     * 厂商小窗入口：与侧边栏/自由窗同一条路径，第三参数就是目标 userId。
     *
     * ROM 把 userId 直接交给 ActivityStarter，不经过多应用解析，因此不会弹
     * 「选择打开的应用」。
     */
    private fun startZoomWindow(identity: BubbleIdentity): Boolean {
        val apps = launcherApps ?: return false
        val user = userOf(identity.userId)
        return runCatching {
            val component =
                apps.getActivityList(identity.packageName, user)
                    .firstOrNull()
                    ?.componentName
                    ?: return false
            val intent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component)
                    .setPackage(identity.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.putExtra(ModulePreferences.EXTRA_SKIP_ZOOM, true)
            // 这里**不加** cached_userId / SKIP_CHOOSER。
            // 这两个标记会让 ROM 跳过解析器并选「默认实例」（= 主应用）；
            // 分身身份只靠 startZoomWindow 的第三个参数 userId 传下去。
            val options =
                Bundle().apply {
                    putInt(OplusZoomWindow.EXTRA_LAUNCH_DISPLAY_ID, 0)
                    putInt(OplusZoomWindow.EXTRA_WINDOW_MODE, OplusZoomWindow.WINDOW_MODE_ZOOM)
                }
            if (OplusZoomWindow.start(intent, options, identity.userId, ZOOM_CALLER)) {
                logger("BUBBLE_OPEN_ZOOM_WINDOW_" + identity.whitelistKey, null)
                true
            } else {
                false
            }
        }.getOrElse {
            logger("BUBBLE_OPEN_ZOOM_WINDOW_FAILED_" + identity.whitelistKey, it)
            false
        }
    }

    /** 在目标用户上下文里显式启动；带 OPPO 多应用标记，避免弹出分身选择器。 */
    private fun openInUserContext(identity: BubbleIdentity): Boolean {
        val userContext = contextForUser(identity.userId)
        return runCatching {
            val intent =
                userContext.packageManager.getLaunchIntentForPackage(identity.packageName)
                    ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.putExtra(ModulePreferences.EXTRA_SKIP_ZOOM, true)
            applyMultiAppHint(intent, identity.userId)
            userContext.startActivity(intent, backgroundStartOptions())
            logger("BUBBLE_OPEN_USER_CONTEXT_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            logger("BUBBLE_OPEN_USER_CONTEXT_FAILED_" + identity.whitelistKey, it)
            false
        }
    }

    private fun sendContentIntent(intent: PendingIntent?, identity: BubbleIdentity): Boolean {
        if (intent == null) return false
        return runCatching {
            val fillIn =
                Intent().apply {
                    putExtra(MULTI_APP_CACHED_USER_ID_EXTRA, identity.userId)
                    addSkipChooserFlag(this)
                }
            intent.send(context, 0, fillIn, null, null, null, backgroundStartOptions())
            logger("BUBBLE_OPEN_CONTENT_INTENT_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            logger("BUBBLE_CONTENT_INTENT_FAILED_" + identity.whitelistKey, it)
            false
        }
    }

    private fun startMainActivity(identity: BubbleIdentity): Boolean {
        val apps = launcherApps ?: return false
        val user = userOf(identity.userId)
        return runCatching {
            val component =
                apps.getActivityList(identity.packageName, user)
                    .firstOrNull()
                    ?.componentName
                    ?: return false
            apps.startMainActivity(component, user, null, backgroundStartOptions())
            logger("BUBBLE_OPEN_LAUNCHER_APPS_" + identity.whitelistKey, null)
            true
        }.getOrElse {
            logger("BUBBLE_LAUNCHER_ACTIVITY_FAILED_" + identity.whitelistKey, it)
            false
        }
    }

    private fun backgroundStartOptions(): Bundle? =
        runCatching {
            val options = ActivityOptions.makeBasic()
            options.setPendingIntentBackgroundActivityLaunchAllowed(true)
            options.setLaunchDisplayId(0)
            options.toBundle()
        }.getOrNull()

    private fun userOf(userId: Int): UserHandle =
        runCatching { UserHandle.getUserHandleForUid(userId * PER_USER_RANGE) }
            .getOrElse { Process.myUserHandle() }

    private fun contextForUser(userId: Int): Context {
        if (userId <= 0) return context
        return OemReflection.contextAsUser(context, userOf(userId)).also {
            logger("BUBBLE_CONTEXT_U" + userId + "_" + (it != null), null)
        } ?: context
    }

    /**
     * ColorOS 多应用提示：把这次启动钉在通知所属实例上，并跳过「选择打开的应用」。
     * 两个标识都是 OPPO 内部字段，失败即忽略。
     */
    private fun applyMultiAppHint(intent: Intent, userId: Int) {
        runCatching { intent.putExtra(MULTI_APP_CACHED_USER_ID_EXTRA, userId) }
        addSkipChooserFlag(intent)
    }

    private fun addSkipChooserFlag(intent: Intent) {
        runCatching {
            val extClass = Class.forName("android.content.IIntentExt")
            val skipChooser = extClass.getField("OPLUS_FLAG_MULTI_APP_SKIP_CHOOSER").getInt(null)
            val ext = Intent::class.java.getMethod("getIntentExt").invoke(intent) ?: return
            ext.javaClass.getMethod("addOplusFlags", Int::class.javaPrimitiveType)
                .invoke(ext, skipChooser)
        }
    }

    private companion object {
        const val MULTI_APP_CACHED_USER_ID_EXTRA = OplusZoomWindow.EXTRA_CACHED_USER_ID
        const val PER_USER_RANGE = 100000
        /** 系统侧边栏：ROM 的 zoom 入口只认这个调用方。 */
        const val ZOOM_CALLER = KnownPackages.SIDEBAR
    }
}

/**
 * 显示环境的统一判定：前台应用、锁屏、息屏、游戏模式。
 *
 * 气泡、滚动通知与即时建议共用同一份结论，避免各写一套。
 * 结论做短缓存：通知密集到达时不必每条都过一次 binder。建议路径的锁屏判定例外，
 * 必须实时（见 [isLockedNow]）：200ms 的缓存会丢弃刚解锁那一刻到达的建议。
 *
 * 「前台应用」是**包名 + 用户**：分身应用跑在另一个 Android 用户下，包名与主应用相同，
 * 只比包名会把「主应用在前台」误当成「分身也在前台」，于是分身通知被错误豁免。
 *
 * 缓存字段统一在 [cacheLock] 下读写：横幅裁决在通知线程调用，协调器在主线程调用，
 * 无同步的「时刻 + 值」两字段会出现撕裂读（旧时刻配新值或反之）。
 */
internal class BubbleEnvironmentGate(context: Context) {
    private val appContext = context.applicationContext ?: context

    /** 前台应用：包名可能取不到，userId 取不到时按主用户（0）处理。 */
    data class ForegroundApp(val packageName: String?, val userId: Int)

    private val cacheLock = Any()
    private var foregroundAt = 0L
    private var foreground = ForegroundApp(null, 0)

    private var gameAt = 0L
    private var game: Boolean = false

    private var lockedAt = 0L
    private var locked: Boolean = false

    /**
     * 即时建议的抑制判定：仅「锁屏与息屏」「游戏」两项生效。
     *
     * 建议不是某个应用的通知（来源常为系统自身，如常亮、文件保存），
     * 按包名比对前台会误拦，故不参与「当前应用」免打扰。
     */
    fun suggestionSuppressionReason(settings: BubbleSettings): String? {
        // 锁屏取实时值：200ms 缓存会将刚解锁时到达的建议误判为锁屏状态并整条丢弃。
        if (settings.skipLocked && (isLockedNow() || !isScreenInteractive())) return "LOCKED"
        if (settings.skipGame && isGameMode()) return "GAME"
        return null
    }

    /** 该包此刻是否应当被抑制；返回原因码，null 表示可以显示。 */
    fun suppressionReason(packageName: String, userId: Int, settings: BubbleSettings): String? {
        if (settings.skipLocked && (isLocked() || !isScreenInteractive())) return "LOCKED"
        if (settings.skipGame && isGameMode()) return "GAME"
        if (settings.skipForeground && matchesForeground(foreground(), packageName, userId)) {
            return "FOREGROUND"
        }
        return null
    }

    fun foreground(): ForegroundApp = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - foregroundAt < FOREGROUND_TTL_MS) return foreground
        foregroundAt = now
        foreground = readForeground()
        foreground
    }

    fun foregroundPackage(): String? = foreground().packageName

    private fun readForeground(): ForegroundApp =
        runCatching {
            val manager = appContext.getSystemService(ActivityManager::class.java)
                ?: return ForegroundApp(null, 0)
            val task = manager.getRunningTasks(1).firstOrNull()
                ?: return ForegroundApp(null, 0)
            val packageName = task.topActivity?.packageName
            // TaskInfo.userId 在 SDK 里是隐藏字段，运行时存在；取不到按主用户处理。
            val userId =
                runCatching {
                    task.javaClass.getField("userId").getInt(task)
                }.getOrDefault(0)
            ForegroundApp(packageName, userId)
        }.getOrDefault(ForegroundApp(null, 0))

    /**
     * 游戏模式：只认系统开关——ColorOS 在游戏空间/游戏模式下把 `debug_gamemode_value` 置 1。
     *
     * 不按「前台应用的 appCategory 是 game」兜底：用户要的「游戏免打扰」指的是系统
     * 游戏模式开关，前台恰好是个游戏应用并不代表开了游戏模式，按分类兜底会把这类
     * 前台下的建议整批拦掉。
     */
    fun isGameMode(): Boolean = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - gameAt < GAME_TTL_MS) return game
        gameAt = now
        game = readGameMode()
        game
    }

    /** 游戏模式开关变化时清掉缓存，下一次判定立刻读到新值。 */
    fun invalidateGameCache() {
        synchronized(cacheLock) { gameAt = 0L }
    }

    private fun readGameMode(): Boolean =
        runCatching {
            Settings.Global.getInt(appContext.contentResolver, GAME_MODE_KEY, 0) == 1
        }.getOrDefault(false)

    fun isLocked(): Boolean = synchronized(cacheLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - lockedAt < LOCKED_TTL_MS) return locked
        lockedAt = now
        locked = readLocked()
        locked
    }

    /**
     * 实时锁屏状态：跳过 [LOCKED_TTL_MS] 缓存，每次询问 KeyguardManager。
     *
     * 供建议路径使用：建议可能恰好落在解锁那一刻，缓存会把屏幕仍算作锁定，整条建议被
     * 静默丢弃。读到的新值同时回写缓存，随后的 [isLocked] 不会读到旧值。
     */
    fun isLockedNow(): Boolean = synchronized(cacheLock) {
        lockedAt = SystemClock.elapsedRealtime()
        locked = readLocked()
        locked
    }

    private fun readLocked(): Boolean =
        runCatching {
            appContext.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrDefault(false)

    fun isScreenInteractive(): Boolean =
        runCatching {
            appContext.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        }.getOrDefault(true)

    companion object {
        /**
         * 前台应用是否就是这条通知的来源。
         *
         * 包名相同还不够：主应用与分身包名一致、用户不同，只看包名会把分身的通知
         * 在主应用前台时错误豁免，反之亦然。
         */
        fun matchesForeground(fg: ForegroundApp, packageName: String, userId: Int): Boolean =
            fg.packageName == packageName && fg.userId == userId

        /** 供监听方使用：游戏模式开关的 `Settings.Global` URI。 */
        fun gameModeUri(context: Context): android.net.Uri =
            Settings.Global.getUriFor(GAME_MODE_KEY)

        private const val FOREGROUND_TTL_MS = 500L
        private const val GAME_TTL_MS = 1_000L
        private const val LOCKED_TTL_MS = 200L

        /** ColorOS 游戏模式开关；游戏空间内为 1。 */
        private const val GAME_MODE_KEY = ColorOsSystemSettings.GAME_MODE
    }
}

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
