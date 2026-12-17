package io.github.hoerire.free.logic
import io.github.hoerire.free.config.KnownPackages

/**
 * 自动贴边：选中的应用**回到后台**时自动收成贴边浮标。
 *
 * 「回到后台」按一次真实的前台切换判定：名单里的应用不再是前台，且新前台是另一个
 * 真实界面——桌面、最近任务、别的应用都算，不再要求终点必须是桌面。
 *
 * 唯一的例外是流程性的临时界面（权限弹窗、分享面板、文件选择、应用锁、锁屏所在的
 * SystemUI 等）：它们只是盖在原应用上面等一个结果，原应用并没有真正退到后台，
 * 这时收成浮标会打断回传。临时界面结束后的去向由调用方继续观察：回到原应用则什么
 * 都不发生，去了桌面或别的应用则在那一刻按「回到后台」处理。
 */
internal object AutoDockPolicy {

    /**
     * 流程性临时界面所在的包：它们成为前台不算原应用回到后台。
     *
     * 权限、分享/选择器、文档选择、应用锁守卫与 SystemUI（锁屏、通知栏、控制中心）
     * 都是「盖上去等结果」的界面；名单与启动改写那边的跳过名单保持同一口径，
     * 另补文档选择与应用锁守卫。
     */
    val TRANSIENT_FOREGROUND_PACKAGES =
        setOf(
            "android",
            KnownPackages.SYSTEM_UI,
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.intentresolver",
            "com.google.android.intentresolver",
            "com.android.documentsui",
            "com.google.android.documentsui",
            "com.oplus.safecenter",
            "com.coloros.safecenter",
            // ColorOS 应用启动确认弹窗（真机日志里它成为前台时误触发过收窗）。
            "com.oplus.securitypermission",
            "com.oplusos.securitypermission",
        )

    /** 新前台是不是流程性临时界面（不算原应用回到后台）。 */
    fun isTransientForeground(packageName: String?): Boolean =
        packageName != null && packageName in TRANSIENT_FOREGROUND_PACKAGES

    /**
     * 一次前台切换是否构成「名单里的应用回到后台」。
     *
     * 已经在小窗/迷你/贴边的任务由调用方按任务状态排除；用户主动关窗也由调用方排除。
     *
     * [sameInstance] 表示切换前后是**同一个任务实例**（包名与任务号都一致）。分身与
     * 主应用共用包名，只看包名会把「主应用 ↔ 分身」当成「没切换」——两个微信互相
     * 覆盖时自动贴边就失效了；调用方按任务号判断后把它传进来。
     */
    fun shouldDock(
        moduleEnabled: Boolean,
        packages: Collection<String>,
        previousPackage: String?,
        newForegroundPackage: String?,
        sameInstance: Boolean =
            previousPackage != null && previousPackage == newForegroundPackage,
    ): Boolean =
        moduleEnabled &&
            packages.isNotEmpty() &&
            previousPackage != null &&
            packages.contains(previousPackage) &&
            newForegroundPackage != null &&
            !sameInstance &&
            !isTransientForeground(newForegroundPackage)

    /**
     * 名单应用被暂停时，保活守卫是否要在浮标建好之前就接管这次暂停。
     *
     * 切到别的应用时，系统先暂停旧应用、再恢复新应用；而自动贴边的判定入口是
     * 「新应用已恢复」，挂起标记因此总是比暂停晚一步（真机日志：抖音 onPause
     * 已下发约 13ms 后新应用才 resume）。回桌面时顺序不同，所以回桌面能挂机、
     * 应用间切换不能。暂停这一刻能拿到的可靠信号是 userLeaving：为 true 表示
     * 用户离开了这个应用（切走/回桌面），为 false 多是应用内跳转，不能拦。
     */
    fun shouldKeepAliveOnPause(
        keepAliveEffective: Boolean,
        packages: Collection<String>,
        packageName: String?,
        userLeaving: Boolean,
    ): Boolean =
        keepAliveEffective &&
            userLeaving &&
            packageName != null &&
            packages.contains(packageName)
}
