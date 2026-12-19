package io.github.hoerire.free.bubble

import android.os.Handler
import android.service.notification.StatusBarNotification
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import android.app.Notification
import android.content.Context
import android.content.pm.LauncherApps
import android.app.Person
import android.content.pm.ShortcutInfo
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.text.TextUtils
import io.github.hoerire.free.runtime.OemReflection
import android.app.PendingIntent
import android.graphics.Rect

/**
 * 通知管线的安装器：只负责挂监听、把事件投到主线程。
 *
 * 与队列/窗口分开后，这里可以整段跳过（例如白名单为空时）而不影响其它部分；
 * 出现问题也能在一屏内读完。
 */
internal class BubblePipeline(
    private val module: XposedModule,
    private val handler: Handler,
    private val logger: (code: String, throwable: Throwable?) -> Unit,
) {
    interface Sink {
        fun onPosted(sbn: StatusBarNotification)

        fun onRemoved(sbn: StatusBarNotification, reason: Int)
    }

    fun install(classLoader: ClassLoader, sink: Sink): Int {
        var count = 0
        for (className in LISTENER_CLASSES) {
            val listenerClass =
                runCatching { Class.forName(className, false, classLoader) }.getOrNull() ?: continue
            count +=
                installPosted(listenerClass, sink) +
                    installConnected(listenerClass, sink) +
                    installRemoved(listenerClass, sink)
            if (count > 0) break
        }
        logger("BUBBLE_PIPELINE_HOOKS_" + count, null)
        return count
    }

    private fun installPosted(listenerClass: Class<*>, sink: Sink): Int {
        var count = 0
        for (method in listenerClass.declaredMethods) {
            if (method.name != "onNotificationPosted") continue
            val parameters = method.parameterTypes
            if (parameters.isEmpty()) continue
            if (!StatusBarNotification::class.java.isAssignableFrom(parameters[0])) continue
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.bubble.posted." + method.parameterCount)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.args?.firstOrNull() as? StatusBarNotification)?.let { sbn ->
                        handler.post { sink.onPosted(sbn) }
                    }
                    proceeded
                }
            count++
        }
        return count
    }

    private fun installRemoved(listenerClass: Class<*>, sink: Sink): Int {
        // ColorOS 会同时声明多个 onNotificationRemoved 重载；取参数最多的重载（reason 在最后）。
        val method =
            listenerClass.declaredMethods
                .filter {
                    it.name == "onNotificationRemoved" &&
                        it.parameterTypes.isNotEmpty() &&
                        StatusBarNotification::class.java.isAssignableFrom(it.parameterTypes[0])
                }
                .maxByOrNull { it.parameterCount }
                ?: return 0
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.bubble.removed")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                (hookCall.args.firstOrNull() as? StatusBarNotification)?.let { sbn ->
                    val reason = hookCall.args?.filterIsInstance<Int>()?.lastOrNull() ?: -1
                    handler.post { sink.onRemoved(sbn, reason) }
                }
                proceeded
            }
        return 1
    }

    private fun installConnected(listenerClass: Class<*>, sink: Sink): Int {
        val method = findMethod(listenerClass, "onListenerConnected", 0) ?: return 0
        method.apply { isAccessible = true }
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.bubble.connected")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val listener = hookCall.thisObject
                handler.post { rescan(listener, sink) }
                proceeded
            }
        return 1
    }

    /** 进程启动晚于通知到达时补扫一次，避免漏掉开机后已存在的通知。 */
    private fun rescan(listener: Any?, sink: Sink) {
        if (listener == null) return
        runCatching {
            val method = findMethod(listener.javaClass, "getActiveNotifications", 0) ?: return
            method.apply { isAccessible = true }
            val active = method.invoke(listener) as? Array<*> ?: return
            active.forEach { item ->
                (item as? StatusBarNotification)?.let(sink::onPosted)
            }
            logger("BUBBLE_RESCAN_" + active.size, null)
        }.onFailure { logger("BUBBLE_RESCAN_FAILED", it) }
    }

    private fun findMethod(type: Class<*>, name: String, parameterCount: Int): Method? {
        var current: Class<*>? = type
        while (current != null && current != Any::class.java) {
            current.declaredMethods.firstOrNull {
                it.name == name && it.parameterCount == parameterCount
            }?.let { return it }
            current = current.superclass
        }
        return null
    }

    private companion object {
        val LISTENER_CLASSES =
            listOf(
                "com.android.systemui.statusbar.NotificationListener",
                "com.android.systemui.statusbar.phone.NotificationListenerWithPlugins",
                "com.oplus.systemui.statusbar.NotificationListener",
                "com.oplus.systemui.statusbar.phone.NotificationListenerWithPlugins",
                "com.oplus.systemui.statusbar.notification.NotificationListener",
            )
    }
}

/**
 * 通知 → 气泡内容的唯一转换点。
 *
 * 图标优先级与系统通知一致：大图标 > 会话头像 > 快捷方式图标 > 应用图标 > 小图标。
 * 分身通知用该用户的 LauncherApps 取 badged icon，主应用与分身因此看起来是同一个
 * 应用、不同实例。任何一步失败都退回下一级，绝不抛异常给通知监听线程。
 */
internal class BubblePayloadFactory(private val context: Context) {
    private val density: Int
        get() = context.resources.displayMetrics.densityDpi

    private val launcherApps: LauncherApps?
        get() = context.getSystemService(LauncherApps::class.java)

    fun build(sbn: StatusBarNotification): BubblePayload {
        val packageName = sbn.packageName
        val notification = sbn.notification
        val user = sbn.user
        val userContext = userContext(user)
        val packageContext =
            runCatching { userContext.createPackageContext(packageName, 0) }.getOrNull()
                ?: userContext
        val appActivity = activityOf(packageName, user)
        val label =
            runCatching { appActivity?.label?.toString()?.trim() }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: runCatching {
                    launcherApps?.getApplicationInfo(packageName, 0, user)
                        ?.loadLabel(context.packageManager)
                        ?.toString()
                        ?.trim()
                }.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: packageName
        val appIcon =
            runCatching { appActivity?.getBadgedIcon(density) }.getOrNull()
                ?: runCatching {
                    context.packageManager.getApplicationInfo(packageName, 0)
                        .loadIcon(context.packageManager)
                }.getOrNull()
        // 气泡中心图标优先使用无角标的应用图标：
        // 带角标的那张是「图标 + 小角标」合成的位图，图标本体在画布内有缩进，
        // 直接画进圆形气泡时圆形裁剪覆盖不到它，结果呈方形。角标由 appBadge 单独绘制。
        val plainAppIcon =
            runCatching {
                userContext.packageManager.getApplicationInfo(packageName, 0)
                    .loadIcon(userContext.packageManager)
            }.getOrNull()
        // 头像（大图）优先：取到时中心显示头像，右下角显示应用角标。
        val avatarIcon =
            runCatching { notification.getLargeIcon()?.loadDrawable(packageContext) }.getOrNull()
                ?: personIcon(notification, packageContext)
                ?: shortcutIcon(sbn)
        // 无头像时使用通知内的图标（通知中心展示的那张），不取桌面启动器的合成图标：
        // 后者为容纳角标整体缩小过，画进气泡会偏小且呈方形。
        val notificationIcon =
            runCatching { notification.getSmallIcon()?.loadDrawable(packageContext) }.getOrNull()
        val icon =
            avatarIcon
                ?: notificationIcon
                ?: plainAppIcon
                ?: appIcon
                ?: runCatching { context.getDrawable(android.R.drawable.sym_def_app_icon) }.getOrNull()
        val extras = notification.extras
        val title: String
        val body: String
        if (extras == null) {
            title = ""
            body = ""
        } else {
            val messages =
                runCatching {
                    extras.getParcelableArray(EXTRA_MESSAGES)
                        ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
                }.getOrNull().orEmpty()
            var resolvedTitle =
                extras.getCharSequence(EXTRA_CONVERSATION_TITLE)
                    ?: extras.getCharSequence(EXTRA_TITLE)
            var resolvedBody: CharSequence? = null
            val last = messages.lastOrNull()
            if (last != null) {
                resolvedBody = last.text
                if (TextUtils.isEmpty(resolvedTitle)) {
                    resolvedTitle = last.senderPerson?.name
                }
            }
            if (TextUtils.isEmpty(resolvedBody)) {
                resolvedBody = extras.getCharSequence(EXTRA_BIG_TEXT)
            }
            if (TextUtils.isEmpty(resolvedBody)) {
                resolvedBody = extras.getCharSequence(EXTRA_TEXT)
            }
            if (TextUtils.isEmpty(resolvedBody)) {
                resolvedBody = extras.getCharSequence(EXTRA_SUB_TEXT)
            }
            title = resolvedTitle?.toString().orEmpty()
            body = resolvedBody?.toString().orEmpty()
        }
        // 取不到头像时中心图标就是应用图标，不再叠加右下角角标。
        return BubblePayload(
            icon,
            appIcon,
            label,
            title,
            body,
            showAppBadge = avatarIcon != null,
            iconIsApp = avatarIcon == null,
        )
    }

    /** 同一张 Drawable 被多个气泡共享时，动画会互相改 bounds；取一份可变的副本。 */
    fun clone(drawable: Drawable?): Drawable? {
        if (drawable == null) return null
        val state = drawable.constantState ?: return drawable
        return runCatching {
            state.newDrawable(context.resources).mutate()
        }.getOrElse { drawable }
    }

    private fun activityOf(packageName: String, user: UserHandle) =
        runCatching {
            launcherApps?.getActivityList(packageName, user)?.firstOrNull()
        }.getOrNull()

    /**
     * 分身上下文：`createContextAsUser` 是隐藏 API，但 SystemUI（uid 1000）属于平台调用方，
     * 反射可用；失败就退回 SystemUI 自己的上下文——图标可能落回主应用，但不影响通知本身。
     */
    private fun userContext(user: UserHandle): Context {
        if (user == Process.myUserHandle()) return context
        return OemReflection.contextAsUser(context, user) ?: context
    }

    private fun personIcon(notification: Notification, packageContext: Context): Drawable? {
        val extras = notification.extras ?: return null
        val messages =
            runCatching {
                extras.getParcelableArray(EXTRA_MESSAGES)
                    ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
            }.getOrNull().orEmpty()
        for (index in messages.indices.reversed()) {
            val icon = messages[index].senderPerson?.icon ?: continue
            val drawable = runCatching { icon.loadDrawable(packageContext) }.getOrNull()
            if (drawable != null) return drawable
        }
        val people =
            runCatching {
                extras.getParcelableArrayList(EXTRA_PEOPLE_LIST, Person::class.java)
            }.getOrNull().orEmpty()
        for (person in people) {
            val icon = person?.icon ?: continue
            val drawable = runCatching { icon.loadDrawable(packageContext) }.getOrNull()
            if (drawable != null) return drawable
        }
        return null
    }

    private fun shortcutIcon(sbn: StatusBarNotification): Drawable? {
        val shortcutId = sbn.notification.shortcutId
        if (TextUtils.isEmpty(shortcutId)) return null
        return runCatching {
            val apps = launcherApps ?: return null
            val query =
                LauncherApps.ShortcutQuery()
                    .setPackage(sbn.packageName)
                    .setShortcutIds(listOf(shortcutId))
                    .setQueryFlags(SHORTCUT_QUERY_FLAGS)
            val shortcuts: List<ShortcutInfo>? = apps.getShortcuts(query, sbn.user)
            val shortcut = shortcuts?.firstOrNull() ?: return null
            apps.getShortcutIconDrawable(shortcut, density)
        }.getOrNull()
    }

    private companion object {
        const val SHORTCUT_QUERY_FLAGS = 19
        const val EXTRA_MESSAGES = "android.messages"
        const val EXTRA_CONVERSATION_TITLE = "android.conversationTitle"
        const val EXTRA_TITLE = "android.title"
        const val EXTRA_BIG_TEXT = "android.bigText"
        const val EXTRA_TEXT = "android.text"
        const val EXTRA_SUB_TEXT = "android.subText"
        const val EXTRA_PEOPLE_LIST = "android.people.list"
    }
}

/** 一条通知在气泡里需要的全部内容；由 [BubblePayloadFactory] 一次算好。 */
internal data class BubblePayload(
    val icon: Drawable?,
    val appIcon: Drawable?,
    val appName: String,
    val title: String,
    val body: String,
    /**
     * 是否显示右下角的应用角标。
     *
     * 仅取到大图头像时显示（头像 + 应用角标是消息类气泡的常规形态）；
     * 取不到头像时中心图标本身就是应用图标，再叠加同样角标属于重复且视觉杂乱。
     */
    val showAppBadge: Boolean = true,
    /**
     * 中心图标是否就是「应用图标」（没取到头像）。
     *
     * 应用图标位图通常自带留白/白底，直接绘制会偏小且呈方形；
     * 这类图标绘制时需放大铺满圆形，边角由圆形裁剪去除。
     */
    val iconIsApp: Boolean = false,
) {
    val hasContent: Boolean get() = title.isNotEmpty() || body.isNotEmpty()
}

/** 队列条目：身份 + 内容 + 打开入口。 */
internal data class BubbleItem(
    val identity: BubbleIdentity,
    val payload: BubblePayload,
    val contentIntent: PendingIntent?,
    /** 即时建议：点气泡时直接执行，不走通知/启动。 */
    val directAction: (() -> Unit)? = null,
    /**
     * 建议停留覆盖：null/0 跟随「气泡停留」设置；-1 常驻不计时。
     *
     * -1 仅手电筒建议使用：手电亮着期间「关闭手电筒」入口必须一直在，
     * 到点收起会让用户找不到关灯入口；只在关灯或用户划掉时收回。
     */
    val timeoutOverride: Int? = null,
    /** 建议 id（如 flashlight / clipboard:phone）；普通通知为 null。 */
    val suggestionId: String? = null,
    /**
     * 通话类通知（category=call / voip 通道）。
     *
     * 通话是特殊状态：用户没接听、或对方没挂断时，气泡与内容卡都不能自动收起/变暗，
     * 否则来电提示会在响铃中途消失。等通知被移除（接听/挂断/用户划掉）再收。
     */
    val isCall: Boolean = false,
) {
    /**
     * 是否仍允许自动展示内容卡。
     *
     * 新到达的通知为 true；一旦用户点开/展开堆叠/点击堆叠条目/打开内容卡/滑走，或该气泡
     * 只是队首离开后顶上来的旧条目，就置为 false。被消费后的气泡仍可点击、仍留在队列/堆叠里，
     * 但后续 promotion、堆叠收起、贴边补弹、设置同步都不得再自动弹出内容卡。
     */
    var previewEligible: Boolean = true

    val notificationKey: String? get() = identity.notificationKey
    val packageName: String get() = identity.packageName
    val userId: Int get() = identity.userId

    /** 常驻建议（-1，仅手电筒）：不参与「气泡停留」计时，见 [timeoutOverride]。 */
    val keepsUntilDismissed: Boolean
        get() = timeoutOverride == ImmediateSuggestionController.KEEP_UNTIL_DISMISSED
}

/**
 * 通知被系统移除时，气泡是否一并收回。
 *
 * 仅按「用户主动清除」一类原因判定；应用自行 cancel 刚发出的通知（进度、临时提示）
 * 不代表用户已查看，气泡保留。该策略为纯函数，可单测。
 */
internal object BubbleRemovalPolicy {
    fun shouldDrop(reason: Int): Boolean =
        when (reason) {
            // 用户主动清除类原因码：REASON_CLICK / CANCEL / CANCEL_ALL / USER_STOPPED / PACKAGE_BANNED /
            // 其余清除类原因码：LISTENER_CANCEL(_ALL) / GROUP_SUMMARY_CANCELED / CLEAR_DATA / CHANNEL_BANNED /
            // SNOOZED / TIMEOUT / OEM 变体
            1, 2, 3, 6, 7, 10, 11, 12, 15, 16, 17, 18, 19, 20, 21 -> true
            // 13(GROUP_OPTIMIZATION)/14(PACKAGE_SUSPENDED) 是系统整理/挂起，8/9 是应用自行 cancel，
            // 都不是用户主动清除，气泡保留。
            // 负数来自没有 reason 的回调（原生流体云那条），按用户清除处理。
            else -> reason < 0
        }
}

/**
 * 气泡队列：纯数据结构，不碰 View、不碰窗口。
 *
 * 队首为当前显示的气泡；其余在后排队。[add] 先移除同 key 的旧条目，
 * 因此同一条通知更新不会产生第二颗气泡。上限 64 条。
 *
 * 同 key 判定只用 `notificationKey`：同一条通知的更新与移除都靠它定位，
 * 白名单/分身判定则在 [BubbleSettings.accepts] 里按身份做，两件事不混在队列里。
 */
internal class BubbleQueue(private val capacity: Int = 64) {
    private val entries = ArrayDeque<BubbleItem>()

    val size: Int get() = entries.size
    val head: BubbleItem? get() = entries.firstOrNull()

    fun snapshot(): List<BubbleItem> = entries.toList()

    /** 同 key 去重后放到队首。 */
    fun add(item: BubbleItem) {
        item.notificationKey?.let { key -> entries.removeAll { it.notificationKey == key } }
        entries.addFirst(item)
        while (entries.size > capacity) entries.removeLast()
    }

    fun removeHead(): BubbleItem? = entries.removeFirstOrNull()

    fun remove(key: String?): BubbleItem? {
        if (key == null) return null
        val removed = entries.firstOrNull { it.notificationKey == key } ?: return null
        entries.remove(removed)
        return removed
    }

    fun clear() = entries.clear()

    fun prune(keep: (BubbleItem) -> Boolean) {
        entries.removeAll { !keep(it) }
    }
}

/**
 * 单槽浮层引用（纯逻辑，可在 JVM 单测里直接验证）。
 *
 * 协调器只通过窗口宿主持有「当前这一张」浮层。浮层自己收起（堆叠行点空白 / 空闲超时）
 * 时会异步回调协调器，所以宿主必须能在回调里按身份清掉引用；否则引用会永久指向已经
 * 离开 WindowManager 的旧视图，后续内容卡会一直按「堆叠仍展开」被跳过。
 *
 * 回调只应处理仍属于本槽的视图：被宿主主动收回（[remove] 已清空）或仍是当前视图时
 * 接受；若槽位已经换成了更新的视图，旧视图迟到的回调不能再清掉新引用。
 */
internal class BubbleOverlaySlot<T : Any> {
    var current: T? = null
        private set

    fun install(view: T) {
        current = view
    }

    fun forget(view: T) {
        if (current === view) current = null
    }

    fun remove(): T? {
        val view = current
        current = null
        return view
    }

    fun acceptsCollapse(view: T): Boolean = current == null || current === view
}

/**
 * 窗口宿主：**唯一**持有三类浮层引用的地方。
 *
 * 职责只有“同一时刻每类窗口最多一个”和“任何 WMS 异常不外抛”。气泡的显示时机、
 * 队列语义、点击行为都在 Coordinator 里——这里不判断业务，只保证装/卸幂等。
 */
internal class BubbleWindowHost(private val logger: (code: String, throwable: Throwable?) -> Unit) {
    private var bubbleView: BubbleSurfaceView? = null
    private val stackSlot = BubbleOverlaySlot<BubbleStackOverlay>()
    private var previewView: NotificationPreviewView? = null

    val bubble: BubbleSurfaceView? get() = bubbleView
    val stack: BubbleStackOverlay? get() = stackSlot.current
    val preview: NotificationPreviewView? get() = previewView

    fun showBubble(
        view: BubbleSurfaceView,
        timeoutSeconds: Int,
        dimOnTimeout: Boolean,
        dismissOnTimeout: Boolean,
        noticeOnly: Boolean,
    ): Boolean {
        if (bubbleView != null && bubbleView !== view) {
            runCatching { bubbleView?.dismiss() }
        }
        val shown =
            runCatching {
                view.show(timeoutSeconds, dimOnTimeout, dismissOnTimeout, noticeOnly)
            }.getOrElse {
                logger("BUBBLE_WINDOW_ADD_FAILED", it)
                false
            }
        bubbleView = if (shown) view else null
        return shown
    }

    fun forgetBubble(view: BubbleSurfaceView) {
        if (bubbleView === view) bubbleView = null
    }

    fun showStack(overlay: BubbleStackOverlay): Boolean {
        val existing = stackSlot.remove()
        if (existing != null && existing !== overlay) {
            runCatching { existing.dismiss() }
        }
        val shown =
            runCatching { overlay.show() }.getOrElse {
                logger("BUBBLE_STACK_SHOW_FAILED", it)
                false
            }
        if (shown) stackSlot.install(overlay)
        return shown
    }

    /** 展开列表中被打开的条目：从该排移除，其余重新排位。 */
    fun removeStackItem(index: Int) {
        stackSlot.current?.removeItem(index)
    }

    /** 堆叠行自行收起后清掉宿主引用；只有仍是当前视图（或已由 dismissStack 清空）才处理。 */
    fun acceptsStackCollapse(overlay: BubbleStackOverlay): Boolean =
        stackSlot.acceptsCollapse(overlay)

    fun forgetStack(overlay: BubbleStackOverlay) {
        stackSlot.forget(overlay)
    }

    fun dismissStack() {
        val overlay = stackSlot.remove() ?: return
        runCatching { overlay.dismiss() }
    }

    fun showPreview(overlay: NotificationPreviewView, anchor: Rect, position: Int): Boolean {
        val shown =
            runCatching { overlay.show(anchor, position) }.getOrElse {
                logger("BUBBLE_PREVIEW_SHOW_FAILED", it)
                false
            }
        previewView = if (shown) overlay else null
        return shown
    }

    fun forgetPreview(overlay: NotificationPreviewView) {
        if (previewView === overlay) previewView = null
    }

    fun dismissPreview(animated: Boolean) {
        val overlay = previewView ?: return
        previewView = null
        runCatching {
            if (animated) overlay.dismiss() else overlay.removeImmediately()
        }
    }
}
