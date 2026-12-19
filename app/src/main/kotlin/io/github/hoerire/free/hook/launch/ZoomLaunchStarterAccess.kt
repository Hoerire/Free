package io.github.hoerire.free.hook.launch

import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.os.UserHandle
import io.github.hoerire.free.config.CallNotificationGuard
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.SidebarToolUserIds
import io.github.hoerire.free.logic.ZoomLaunchRequest
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.hoerire.free.platform.coloros.OplusZoomWindow

/**
 * ActivityStarter 实例的反射访问：读取启动事实、读写启动参数。
 *
 * 只做字段与方法访问，不做判定。读取失败一律返回空值或 0，是否降级由判定与调用方决定。
 */
internal object ZoomLaunchStarterAccess {
    /** 控制中心启动应用时携带的字段。 */
    const val EXTRA_QUICK_SETTINGS = "start_from_systemui_qs"

    /** 分身实例的用户标记（与气泡通知启动链路一致）。 */
    private const val MULTI_APP_CACHED_USER_ID_EXTRA = OplusZoomWindow.EXTRA_CACHED_USER_ID

    private const val TAG = ModuleLog.TAG

    /** ActivityStarter.mRequest。 */
    fun request(starter: Any): Any? = OemReflection.readField(starter, "mRequest")

    /**
     * 本次启动的 Intent。
     *
     * 当前框架实现中，execute() 从 ActivityStarter.mIntent 取意图，
     * executeRequest() 从 ActivityStarter$Request.intent 取（该字段无 m 前缀）。
     */
    fun intent(starter: Any, request: Any?): Intent? =
        OemReflection.readField(starter, "mIntent") as? Intent
            ?: (request?.let { OemReflection.readField(it, "intent") } as? Intent)

    /** 发起方 uid：优先取 ActivityStarter.mCallingUid，取不到（为 0）时取 request.callingUid。 */
    fun callingUid(starter: Any, request: Any?): Int =
        intField(starter, "mCallingUid").takeIf { it > 0 }
            ?: request?.let { intField(it, "callingUid") }
            ?: 0

    /** request.callingPid；字段缺失为 0。 */
    fun callingPid(request: Any?): Int = request?.let { intField(it, "callingPid") } ?: 0

    /**
     * 把 Intent 与 ActivityStarter 上的事实整理为判定输入。
     *
     * 取不到 Intent 时只把 [ZoomLaunchRequest.hasIntent] 置为 false，其余字段保持默认值。
     */
    fun launchRequest(starter: Any, request: Any?, intent: Intent?): ZoomLaunchRequest {
        if (intent == null) return ZoomLaunchRequest(hasIntent = false)
        return ZoomLaunchRequest(
            action = intent.action,
            componentPackage = intent.component?.packageName,
            intentPackage = intent.getPackage(),
            hasData = intent.data != null,
            resolvedPackage =
                (request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo)
                    ?.activityInfo?.packageName,
            callingPackage = request?.let { OemReflection.readField(it, "callingPackage") as? String },
            callingUid = callingUid(starter, request),
            realCallingUid = intField(starter, "mRealCallingUid"),
            requestRealUid = request?.let { intField(it, "realCallingUid") } ?: -1,
            launchUser = request?.let { OemReflection.readField(it, "userId") as? Int } ?: 0,
            cachedUserId =
                runCatching { intent.getIntExtra(MULTI_APP_CACHED_USER_ID_EXTRA, 0) }.getOrDefault(0),
            hasPendingIntent =
                request?.let { OemReflection.readField(it, "originatingPendingIntent") } != null,
            hasResultTo = request?.let { OemReflection.readField(it, "resultTo") } != null,
            markedFullscreen = intent.getBooleanExtra(ModulePreferences.EXTRA_SKIP_ZOOM, false),
            callActivity = CallNotificationGuard.isCallActivity(intent),
            controlCenterMarked = intent.getBooleanExtra(EXTRA_QUICK_SETTINGS, false),
            appliedMark = intent.getIntExtra(ZoomLaunchSpec.EXTRA_APPLIED, 0),
        )
    }

    /** 本次启动原始的 ActivityOptions；宿主未提供时为 null。 */
    fun optionsBundle(starter: Any, request: Any?): Bundle? {
        val options =
            OemReflection.readField(starter, "mOptions")
                ?: request?.let { OemReflection.readField(it, "activityOptions") }
                ?: return null
        return runCatching {
            val toBundle = options.javaClass.getMethod("toBundle")
            toBundle.apply { isAccessible = true }
            toBundle.invoke(options) as? Bundle
        }.getOrNull()
    }

    /** 经 setActivityOptions 写入启动参数；宿主没有该方法时返回 false，由调用方改写字段。 */
    fun setActivityOptions(starter: Any, bundle: Bundle, callingPid: Int, callingUid: Int): Boolean {
        val method =
            starter.javaClass.declaredMethods.firstOrNull { candidate ->
                candidate.name == "setActivityOptions" &&
                    candidate.parameterCount == 3 &&
                    candidate.parameterTypes[0] == Bundle::class.java
            } ?: return false
        method.apply { isAccessible = true }
        method.invoke(starter, bundle, callingPid, callingUid)
        return true
    }

    /** setActivityOptions 不可用时，将 ActivityOptions 直接写回 ActivityStarter。 */
    fun writeOptions(starter: Any, bundle: Bundle) {
        val fromBundle =
            Class.forName("android.app.ActivityOptions").getMethod("fromBundle", Bundle::class.java)
        fromBundle.apply { isAccessible = true }
        val options = fromBundle.invoke(null, bundle)
        var current: Class<*>? = starter.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField("mOptions")
                field.apply { isAccessible = true }
                field.set(starter, options)
                return
            } catch (caught: NoSuchFieldException) {
                current = current.superclass
            }
        }
    }

    /** 当前用户 id（UserHandle.myUserId）；取不到按 0。 */
    fun currentUserId(): Int =
        runCatching {
            Class.forName("android.os.UserHandle").getMethod("myUserId").invoke(null) as? Int ?: 0
        }.getOrDefault(0)

    /**
     * 为跨用户（分身）的系统 zoom 代发解析显式组件。
     *
     * ColorOS 多应用服务会把不带显式组件的隐式启动改写回主用户，因此代发前必须按目标用户
     * 解析出组件。顺序：目标用户上下文里的 PackageManager（原始意图与限定目标包各查一次）→
     * ActivityStarter 已解析的 ResolveInfo → LauncherApps 的启动入口 → getLaunchIntentForPackage。
     * Intent 已有显式组件时原样返回；解析失败返回 null，由调用方放弃改走系统入口。
     */
    fun resolveLaunchComponent(
        intent: Intent,
        targetPackage: String?,
        userId: Int,
        request: Any?,
    ): ComponentName? {
        intent.component?.let { return it }
        val base = OemReflection.systemContext() ?: return null
        val user = UserHandle.getUserHandleForUid(SidebarToolUserIds.uidOfUserId(userId))
        val context =
            if (userId == 0) {
                base
            } else {
                OemReflection.contextAsUser(base, user)
            }
        if (context != null) {
            val packageManager = context.packageManager
            val probes = mutableListOf(Intent(intent))
            if (targetPackage != null && intent.getPackage() == null) {
                probes += Intent(intent).setPackage(targetPackage)
            }
            for (probe in probes) {
                val resolved =
                    runCatching {
                        packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
                    }.getOrNull()
                        ?: runCatching { packageManager.resolveActivity(probe, 0) }.getOrNull()
                val activity = resolved?.activityInfo
                if (activity != null && (targetPackage == null || activity.packageName == targetPackage)) {
                    return ComponentName(activity.packageName, activity.name)
                }
                val matches =
                    runCatching { packageManager.queryIntentActivities(probe, 0) }.getOrNull()
                val hit =
                    matches?.firstOrNull { candidate ->
                        val info = candidate.activityInfo
                        info != null && (targetPackage == null || info.packageName == targetPackage)
                    }
                val matched = hit?.activityInfo
                if (matched != null) return ComponentName(matched.packageName, matched.name)
            }
        }
        val resolvedInfo = request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
        resolvedInfo?.activityInfo?.let { activity ->
            if (targetPackage == null || activity.packageName == targetPackage) {
                return ComponentName(activity.packageName, activity.name)
            }
        }
        if (targetPackage != null) {
            val launcherApps = base.getSystemService(LauncherApps::class.java)
            runCatching {
                launcherApps?.getActivityList(targetPackage, user)?.firstOrNull()?.componentName
            }.getOrNull()?.let { return it }
            context?.let { userContext ->
                runCatching {
                    userContext.packageManager.getLaunchIntentForPackage(targetPackage)?.component
                }.getOrNull()?.let { return it }
            }
        }
        return null
    }

    /**
     * 气泡通知这次点开的目标「实例」：包名 + 用户。
     *
     * 主应用与分身包名相同，只比包名会把另一个实例的小窗留下，导致被系统当成超限关掉。
     */
    fun bubbleTargetIdentity(starter: Any?): Pair<String?, Int> {
        if (starter == null) return null to 0
        val request = request(starter)
        val intent = intent(starter, request) ?: return null to 0
        val packageName = intent.component?.packageName ?: intent.getPackage()
        val userId = runCatching {
            intent.getIntExtra(MULTI_APP_CACHED_USER_ID_EXTRA, 0)
        }.getOrDefault(0)
        return packageName to userId
    }

    /**
     * 启动来源探针：只读，不改写任何字段，仅在「诊断模式」开启时输出一行。
     *
     * 记录发起包、uid、解析出的目标、action、PendingIntent/resultTo/grants 标志与 intent flags，
     * 排障时据此判断某次启动是否应当被接管。
     */
    fun trace(starter: Any?, stage: String) {
        if (starter == null) return
        if (!VerboseLog.enabled) return
        val request = request(starter)
        val intent = intent(starter, request)
        val resolveInfo = request?.let { OemReflection.readField(it, "resolveInfo") } as? ResolveInfo
        val target =
            intent?.component?.packageName
                ?: resolveInfo?.activityInfo?.packageName
                ?: intent?.getPackage()
        val parts =
            listOf(
                "m=" + stage,
                "cp=" + (request?.let { OemReflection.readField(it, "callingPackage") } as? String).orEmpty(),
                "cu=" + intField(starter, "mCallingUid"),
                "ru=" + intField(starter, "mRealCallingUid"),
                "rr=" + (request?.let { intField(it, "realCallingUid") } ?: -1),
                "tg=" + target.orEmpty(),
                "ac=" + (intent?.let { it.action }.orEmpty()),
                "pi=" + (if (request?.let { OemReflection.readField(it, "originatingPendingIntent") } != null) 1 else 0),
                "rt=" + (if (request?.let { OemReflection.readField(it, "resultTo") } != null) 1 else 0),
                "gr=" + (if (request?.let { OemReflection.readField(it, "intentGrants") } != null) 1 else 0),
                "fl=" + (intent?.let { "0x" + Integer.toHexString(it.flags) }.orEmpty()),
                "cn=" + (intent?.component?.className ?: "-"),
            )
        ModuleLog.debug(TAG) { "ZOOM_TRACE " + parts.joinToString(" ") }
    }

    /** 沿父类链读取名为 [name] 的 int 字段；找不到时返回 0。 */
    fun intField(instance: Any, name: String): Int {
        var current: Class<*>? = instance.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                field.apply { isAccessible = true }
                return field.getInt(instance)
            } catch (caught: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return 0
    }
}
