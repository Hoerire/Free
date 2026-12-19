package io.github.hoerire.free.hook

import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Handler
import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.logic.MonoIconGeometry
import io.github.hoerire.free.logic.MonoIconLogic
import io.github.hoerire.free.logic.MonoIconViewRules
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import io.github.hoerire.free.runtime.OemReflection

/**
 * 息屏显示（AOD）通知图标行的接管：定位图标行并挂钩它的两条取图路径。
 *
 * 息屏内容挂在 NotificationShade 窗口的子树里，根视图既不是 StatusBarWindowView
 * 也不是 KeyguardRootView，所以「通知图标」的视图作用域判定不命中；而且图标行不是
 * ImageView 列表，而是 VariUIEngine 的 NotificationView 自己 onDraw 位图。
 * 它的类由插件 APK 的 ClassLoader 加载，只有一个实例在手才能拿到 Class，
 * 所以在 AOD 根布局创建后延迟几次遍历，找到就挂上。
 *
 * 是否转换由 [NotificationIconMonoState.aodEnabled] 把关，与状态栏开关无关；
 * 取图复用 [NotificationIconMonoRenderer.renderMonoIcon]。
 */
internal class NotificationIconMonoAodHook(
    private val module: XposedModule,
    private val handler: Handler,
    private val state: NotificationIconMonoState,
    private val renderer: NotificationIconMonoRenderer,
    private val bitmaps: NotificationIconMonoBitmaps,
) {
    private companion object {
        /** 息屏显示（AOD）通知图标行：VariUIEngine 里自己 onDraw 位图的自定义 View。 */
        const val EG_NOTIFICATION_VIEW = "com.oplus.egview.widget.NotificationView"

        /** AOD 根布局创建后延迟探测图标行的时刻（毫秒）。 */
        val PROBE_DELAYS_MS = longArrayOf(250L, 700L, 1400L, 2500L, 4000L)

        /** AOD 子树里查找图标行的最大深度。 */
        const val MAX_PROBE_DEPTH = 24
    }

    /** 已挂钩的 AOD 图标行类（由插件 APK 的 ClassLoader 加载，按类名去重）。 */
    private val egHooked = Collections.synchronizedSet(HashSet<String>())

    /**
     * AOD 展示时定位图标行并挂钩。
     *
     * 不论当前是否选了「单色图标」都要把钩子装上：用户可能在本次开机后
     * 才把息屏显示改成单色，而 AOD 根布局通常只创建一次，晚了就再也装不上。
     * 转换本身由 aodEnabled 把关，所以这里只负责定位与挂钩。
     */
    fun hookTreeProbe(classLoader: ClassLoader) {
        val controller =
            OemReflection.loadOrNull(
                classLoader,
                "com.oplus.systemui.aod.controller.BaseAodClockLayoutController",
            ) ?: return
        val method = OemReflection.findMethodByArity(controller, "createAndInitRootView", 0)
            ?: return
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.systemui.mono_icon.aod_tree")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val target = hookCall.thisObject
                for (delay in PROBE_DELAYS_MS) {
                    handler.postDelayed({ probeTree(target) }, delay)
                }
                proceeded
            }
    }

    private fun probeTree(controller: Any?) {
        if (controller == null) return
        val root = OemReflection.callNoArg(controller, "getRootLayout") as? View ?: return
        if (!root.isAttachedToWindow) return
        findEgNotificationView(root, 0)
    }

    /** 在 AOD 子树里找 VariUIEngine 的 NotificationView；找到就挂一次钩。 */
    private fun findEgNotificationView(view: View, depth: Int) {
        if (depth > MAX_PROBE_DEPTH) return
        if (view.javaClass.name == EG_NOTIFICATION_VIEW) {
            hookEgNotificationView(view)
            return
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findEgNotificationView(view.getChildAt(index), depth + 1)
            }
        }
    }

    /**
     * 接管 AOD 图标行的两条取图路径。
     *
     * 1. getPackageDrawable：状态栏通知 → 应用图标 → 圆角位图，直接把返回值换成单色；
     * 2. updateNotificationView：包名 + 原图（锁屏 / 批量数据路径），换掉 mIconMap 里的值。
     * 两条都写进同一个 mIconMap，onDraw 只认这个 map，所以换完就落屏。
     */
    private fun hookEgNotificationView(view: View) {
        val type = view.javaClass
        if (!egHooked.add(type.name)) return
        ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_AOD_EG_HOOK " + type.name }
        runCatching {
            val method =
                OemReflection.findMethod(
                    type,
                    "getPackageDrawable",
                    List::class.java,
                    String::class.java,
                    android.service.notification.StatusBarNotification::class.java,
                ) ?: throw NoSuchMethodException("getPackageDrawable")
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.eg_package")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? View
                    val pkg = hookCall.args.getOrNull(1) as? String
                    val sbn = hookCall.args.getOrNull(2)
                    val appSource = proceeded as? Drawable
                    if (state.aodEnabled && host != null && pkg != null && appSource != null &&
                        !aodIconRowFull(host)
                    ) {
                        // 系统 / Shell / 框架通知在这个入口拿到的是应用图标（通用系统图标），
                        // 改用 StatusBarNotification 自带的 smallIcon 作单色来源；这里没解析到时，
                        // monoAodDrawable / renderMonoIcon 会用同一个 SBN 再兜底解析一次。
                        val source =
                            if (MonoIconLogic.usesNotificationIconSource(
                                    pkg,
                                    renderer.isSystemNotificationPackage(host.context, pkg),
                                )
                            ) {
                                NotificationIconMonoNotificationReader.smallIconDrawable(host.context, sbn)
                            } else {
                                appSource
                            }
                        val mono =
                            runCatching { monoAodDrawable(host, pkg, source, sbn) }.getOrNull()
                        if (mono != null) return@intercept mono
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_EG_PACKAGE_HOOK_FAILED", it) }
        runCatching {
            val method =
                OemReflection.findMethod(
                    type,
                    "updateNotificationView",
                    String::class.java,
                    Drawable::class.java,
                ) ?: throw NoSuchMethodException("updateNotificationView")
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.mono_icon.eg_update")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val host = hookCall.thisObject as? View
                    val pkg = hookCall.args.getOrNull(0) as? String
                    val source = hookCall.args.getOrNull(1) as? Drawable
                    if (state.aodEnabled && host != null && pkg != null && source != null &&
                        !aodIconRowFull(host)
                    ) {
                        runCatching { replaceEgIcon(host, pkg, source, null) }
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.warn("MONO_ICON_EG_UPDATE_HOOK_FAILED", it) }
    }

    /** 图标行最多 6 个，第 6 个起系统画的是「…」，不转换。 */
    private fun aodIconRowFull(host: View): Boolean {
        val shown =
            OemReflection.readField(host, "mHasShowNotificationList") as? Collection<*> ?: return false
        return MonoIconViewRules.isAodIconRowFull(shown.size)
    }

    private fun replaceEgIcon(host: View, pkg: String, source: Drawable?, notification: Any?) {
        val map = OemReflection.readField(host, "mIconMap") as? MutableMap<Any?, Any?> ?: return
        val mono = monoAodDrawable(host, pkg, source, notification) ?: return
        map[pkg] = mono
        host.postInvalidate()
        if (state.diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) { "MONO_ICON_AOD_ICON pkg=" + pkg + " src=update" }
        }
    }

    /**
     * 一条通知的图标 → 单色 Drawable。
     *
     * 尺寸取 NotificationView 自己的 mIconSize（dp_16 对应的像素），颜色取它的
     * 「更多」文字色（AOD 前景色，通常纯白）。普通应用只按包名取应用图标；系统 / Shell /
     * 框架通知用 [source]（通知自带 smallIcon），取图完全复用状态栏 / 滚动通知那一套。
     */
    private fun monoAodDrawable(
        host: View,
        pkg: String,
        source: Drawable?,
        notification: Any? = null,
    ): Drawable? {
        val size =
            MonoIconGeometry.aodIconSizePx(
                density = host.resources.displayMetrics.density,
                fieldSize = (OemReflection.readField(host, "mIconSize") as? Int),
            )
        val color =
            (OemReflection.readField(host, "mMoreTextPaint") as? Paint)?.color
                ?.takeIf { MonoIconViewRules.hasAlpha(it) }
                ?: Color.WHITE
        val bitmap =
            renderer.renderMonoIcon(host.context, source, pkg, color, size, notification = notification)
                ?: return null
        if (state.diagSeen.add("aod:" + pkg)) {
            ModuleLog.debug(ModuleLog.TAG) {
                "MONO_ICON_AOD_ICON pkg=" + pkg +
                    " size=" + size +
                    " color=" + Integer.toHexString(color) +
                    " ink=" + bitmaps.inkPercent(bitmap) + "%"
            }
        }
        return NotificationIconMonoBitmaps.SizedBitmapDrawable(host.resources, bitmap, bitmap.width, bitmap.height)
    }
}
