package io.github.hoerire.free.hook.launch

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.os.UserHandle
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import io.github.hoerire.free.runtime.ModuleEnvironmentState
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.logic.SidebarToolUserIds
import io.github.hoerire.free.logic.ZoomLaunchHost
import io.github.hoerire.free.logic.ZoomLaunchNoticeScene
import io.github.hoerire.free.logic.ZoomLaunchRequest
import io.github.hoerire.free.logic.ZoomLaunchRules

/**
 * [ZoomLaunchHost] 的注入侧实现：读取环境状态、包管理与厂商记录。
 *
 * 只读状态，不做判定。实例与注入器同寿，持有系统界面 uid 与桌面 uid 两项缓存；
 * 每次启动经 [forLaunch] 得到绑定该次 ActivityStarter 的读取结果 [ZoomLaunchReadout]。
 */
internal class ZoomLaunchHostQueries(
    private val configuration: ProcessConfiguration,
    private val environment: ModuleEnvironmentState?,
    private val interAppTracker: InterAppLaunchTracker?,
) {
    private var cachedSystemUiUid: Int? = null

    /** 桌面的 uid；[ZoomLaunchRules.LAUNCHER_PACKAGES] 列出的包名都计入。 */
    private val launcherUids: Set<Int> by lazy {
        ZoomLaunchRules.LAUNCHER_PACKAGES.mapNotNull { pkg ->
            runCatching {
                systemContext()
                    ?.packageManager
                    ?.getApplicationInfo(pkg, 0)
                    ?.uid
            }.getOrNull()
        }.toSet()
    }

    /** 读取一次启动在 ActivityStarter 上的对象，并建立绑定这次启动的查询入口。 */
    fun forLaunch(starter: Any): ZoomLaunchReadout {
        val request = ZoomLaunchStarterAccess.request(starter)
        val intent = ZoomLaunchStarterAccess.intent(starter, request)
        return ZoomLaunchReadout(starter, request, intent)
    }

    private fun systemContext(): Context? = OemReflection.systemContext()

    /** 是否为非系统应用；无法判定时按系统应用处理，不改写。 */
    private fun isThirdPartyApplication(packageName: String): Boolean =
        runCatching {
            val info = systemContext()?.packageManager?.getApplicationInfo(packageName, 0)
            info != null && (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0
        }.getOrDefault(false)

    /** 查询系统记录的「来自控制中心」包名。 */
    private fun fromControlCenter(packageName: String): Boolean =
        runCatching {
            val cls = Class.forName(OPLUS_LIST_MANAGER)
            val instance = cls.getMethod("getInstance").invoke(null)
            val method = cls.getMethod("isFromControlCenterPkg", String::class.java)
            method.invoke(instance, packageName) as? Boolean ?: false
        }.getOrDefault(false)

    private fun systemUiUid(): Int {
        cachedSystemUiUid?.let { return it }
        val uid = runCatching {
            systemContext()?.packageManager?.getApplicationInfo(SYSTEM_UI_PACKAGE, 0)?.uid ?: 0
        }.getOrDefault(0)
        cachedSystemUiUid = uid
        return uid
    }

    /** 由 uid 反查所属包名；一个 uid 对应多个包时取第一个。 */
    private fun owningPackageOf(uid: Int): String? =
        runCatching {
            if (uid <= 0) null
            else systemContext()?.packageManager?.getPackagesForUid(uid)?.firstOrNull()
        }.getOrNull()

    /**
     * 一次启动在 ActivityStarter 上读取到的对象与判定输入，同时是这次启动的 [ZoomLaunchHost]。
     *
     * 判定输入与启动参数都在首次需要时才读取：被前置门禁拦下的启动不读取 Intent 附加字段，
     * 与「关闭后该分支不做任何改动」的口径一致。
     */
    inner class ZoomLaunchReadout(
        private val starter: Any,
        /** ActivityStarter.mRequest。 */
        val starterRequest: Any?,
        /** 本次启动的 Intent；取不到时为 null。 */
        val intent: Intent?,
    ) : ZoomLaunchHost {
        val facts: ZoomLaunchRequest by lazy {
            ZoomLaunchStarterAccess.launchRequest(starter, starterRequest, intent)
        }

        private val optionsBundle: Bundle? by lazy {
            ZoomLaunchStarterAccess.optionsBundle(starter, starterRequest)
        }

        /** 本次启动原始的 ActivityOptions；宿主未提供时为 null。 */
        fun launchOptions(): Bundle? = optionsBundle

        override val settings: ModuleSettingsSnapshot
            get() = configuration.snapshot

        override fun currentUserId(): Int = ZoomLaunchStarterAccess.currentUserId()

        override fun systemUiUid(): Int = this@ZoomLaunchHostQueries.systemUiUid()

        // 环境状态不可用时的取值：名单类按未命中；锁屏状态取不到时不按锁屏拦截，
        // 否则环境状态暂不可用期间所有启动都会被当成本机仍锁定。
        override fun isDeviceUnlocked(): Boolean =
            environment == null || environment.isDeviceUnlocked(refreshKeyguard = true)

        override fun isForegroundExcluded(): Boolean = environment?.isForegroundExcluded() == true

        override fun isForegroundZoomExcluded(): Boolean =
            environment?.isForegroundZoomExcluded() == true

        override fun isZoomExcluded(packageName: String?): Boolean =
            environment?.isZoomExcluded(packageName) == true

        override fun isExcluded(packageName: String?): Boolean =
            environment?.isExcluded(packageName) == true

        override fun previousForeground(): String? = environment?.previousForeground()

        override fun isThirdPartyApplication(packageName: String): Boolean =
            this@ZoomLaunchHostQueries.isThirdPartyApplication(packageName)

        override fun resolveImplicitTarget(userId: Int): String? =
            runCatching {
                val launchIntent = intent ?: return@runCatching null
                // 系统已解析过时直接沿用（对应目标用户）：executeRequest 阶段可省一次解析，
                // 分身用户上下文不可用时也能拿到系统按该用户解析出的目标。
                val resolved =
                    starterRequest?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
                resolved?.activityInfo?.packageName?.let { return@runCatching it }
                val base = systemContext() ?: return@runCatching null
                val context =
                    if (userId == 0) {
                        base
                    } else {
                        val user = UserHandle.getUserHandleForUid(SidebarToolUserIds.uidOfUserId(userId))
                        OemReflection.contextAsUser(base, user) ?: return@runCatching null
                    }
                context.packageManager.resolveActivity(launchIntent, 0)?.activityInfo?.packageName
            }.getOrNull()

        override fun launcherUids(): Set<Int> = this@ZoomLaunchHostQueries.launcherUids

        /**
         * 经系统分发服务转交的启动，返回其真实发起者；不属于该情形时返回 null。
         *
         * 分发服务自己不是发起方，只是替原应用把 Intent 交出去，发起方身份需回查 uid。
         */
        override fun pendingDispatchOwner(): String? {
            val callingPackage = facts.callingPackage
            if (callingPackage == null || callingPackage !in ZoomLaunchRules.PENDING_DISPATCH_PACKAGES) {
                return null
            }
            val owner =
                owningPackageOf(facts.realCallingUid)
                    ?: owningPackageOf(facts.requestRealUid)
                    ?: return null
            return owner.takeIf { this@ZoomLaunchHostQueries.isThirdPartyApplication(it) }
        }

        override fun isFromControlCenter(packageName: String): Boolean =
            fromControlCenter(packageName)

        override fun notificationScene(): ZoomLaunchNoticeScene =
            noticeSceneOf(
                ZoomLaunchSpec.consumeScene(
                    systemContext()?.contentResolver,
                    ZoomLaunchSpec.sceneLaunchId(intent),
                ),
            )

        override fun launchOptionsAlreadyZoom(): Boolean = ZoomLaunchSpec.alreadyZoom(optionsBundle)

        override fun consumeInterAppReturn(callingPackage: String?, target: String): Boolean =
            interAppTracker?.consumeIfReturning(callingPackage, target) == true
    }

    companion object {
        private const val SYSTEM_UI_PACKAGE = KnownPackages.SYSTEM_UI
        private const val OPLUS_LIST_MANAGER = "com.android.server.OplusListManagerImpl"

        /** 把系统界面发布的场景值换算为场景；未知或过期的值按 [ZoomLaunchNoticeScene.Unknown]。 */
        fun noticeSceneOf(rawScene: Int): ZoomLaunchNoticeScene =
            when (rawScene) {
                ZoomLaunchSpec.SCENE_HEADS_UP -> ZoomLaunchNoticeScene.HeadsUp
                ZoomLaunchSpec.SCENE_NOTICE -> ZoomLaunchNoticeScene.Notice
                else -> ZoomLaunchNoticeScene.Unknown
            }
    }
}
