package io.github.hoerire.free.hook

import android.os.Bundle
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.OemClasses
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ScopeRestartProtocol
import io.github.hoerire.free.config.SettingsBridge
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 系统设置首页入口。
 *
 * 设置首页是 androidx 偏好树：`res/xml/top_level_settings_oplus.xml` 展开成
 * `PreferenceScreen`，下面挂若干 `SettingsPreferenceCategory`，每类再挂条目。
 * 模块入口作为一条普通偏好插进「OPPO AI」所在的组，外观由系统条目自己的布局决定。
 *
 * 挂点分两层：基类 `PreferenceFragmentCompat` 收不到回调（首页 Fragment 覆盖了生命周期
 * 且不调基类），因此同时按具体类名挂 `OplusTopLevelSettings` 的 `onCreate` /
 * `onCreatePreferences`，在视图创建之前完成插入。
 */
internal class SettingsHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val dumped = ConcurrentHashMap.newKeySet<String>()
    private val emitted = AtomicInteger(0)

    fun install(classLoader: ClassLoader) {
        // 首页（设置应用）用 Compat 版基类；自由浮窗设置（com.oplus.pscanvas）用
        // androidx.preference.PreferenceFragment（android.app.Fragment 系），
        // 两个类的方法签名一致，按存在性回退。
        val fragmentClass =
            OemReflection.loadOrNull(classLoader, OemClasses.PREFERENCE_FRAGMENT_COMPAT)
                ?: OemReflection.loadOrNull(classLoader, PREFERENCE_FRAGMENT_LEGACY)
        if (fragmentClass == null) {
            emit("SETTINGS_PROBE_FRAGMENT_CLASS_MISSING")
            return
        }
        emit("SETTINGS_HOOK_ENTER")
        hookLifecycle(fragmentClass, "onCreate", Bundle::class.java, "create")
        hookLifecycle(fragmentClass, "onResume", null, "resume")
        hookCreatePreferences(fragmentClass)
        hookAddPreferencesFromResource(fragmentClass)
        hookConcreteHomeFragment(classLoader)
        hookZoomSettingFragment(classLoader)
        hookOperationRedirect(classLoader)
        emit("SETTINGS_HOOK_DONE")
    }

    /**
     * 在首页 Fragment 自己的生命周期里插入条目。
     *
     * 基类挂点收不到回调：`OplusTopLevelSettings` 覆盖了 `onCreate` / `onCreatePreferences`
     * 且不调用基类实现。若等到 `onResume` 才插入，列表已完成绑定与布局；后插入的条目
     * 可绘制内容却接不到自身点击，命中会落到下一行。
     */
    private fun hookConcreteHomeFragment(fragmentLoader: ClassLoader) {
        val type =
            OemReflection.loadOrNull(fragmentLoader, OemClasses.SETTINGS_HOME_FRAGMENT)
                ?: return emit("SETTINGS_PROBE_HOME_FRAGMENT_MISSING")
        listOf(
            "onCreate" to arrayOf<Class<*>>(Bundle::class.java),
            "onCreatePreferences" to arrayOf<Class<*>>(Bundle::class.java, String::class.java),
        ).forEach { (name, parameters) ->
            val method = OemReflection.findMethod(type, name, *parameters) ?: return@forEach
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.settings.entry_before_view_" + name)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        runCatching { handleFragment(hookCall.thisObject) }
                            .onFailure {
                                emit("SETTINGS_ENTRY_INJECT_FAILED_" + it.javaClass.simpleName)
                            }
                        proceeded
                    }
                emit("SETTINGS_HOOK_CONCRETE_" + name)
            }.onFailure {
                emit("SETTINGS_HOOK_CONCRETE_FAIL_" + name + "_" + it.javaClass.simpleName)
            }
        }
    }

    /**
     * 自由浮窗设置页（com.oplus.pscanvas）的偏好 Fragment 是独立实现，
     * 既不继承 Compat 也不继承 legacy 基类，只能对具体类挂钩。
     * 找不到方法就跳过（该页可能改版），不影响其它注入点。
     */
    private fun hookZoomSettingFragment(fragmentLoader: ClassLoader) {
        val type =
            OemReflection.loadOrNull(fragmentLoader, ZOOM_SETTING_FRAGMENT)
                ?: return emit("SETTINGS_PROBE_ZOOM_FRAGMENT_MISSING")
        listOf(
            "onCreate" to arrayOf<Class<*>>(Bundle::class.java),
            "onCreatePreferences" to arrayOf<Class<*>>(
                Bundle::class.java,
                String::class.java,
            ),
            "onCreateView" to arrayOf<Class<*>>(
                android.view.LayoutInflater::class.java,
                android.view.ViewGroup::class.java,
                Bundle::class.java,
            ),
            "onViewCreated" to arrayOf<Class<*>>(
                android.view.View::class.java,
                Bundle::class.java,
            ),
            "onActivityCreated" to arrayOf<Class<*>>(Bundle::class.java),
            "onResume" to arrayOf<Class<*>>(),
        ).forEach { (name, parameters) ->
            val method = OemReflection.findMethod(type, name, *parameters)
            // 厂商自定义实现：偏好树构建完成的时机不确定，每个生命周期点各挂一次；
            // 找不到的方法记录缺失点，避免「静默未挂载」难以排查。
            if (method == null) {
                emit("SETTINGS_PROBE_ZOOM_METHOD_MISSING_" + name)
                return@forEach
            }
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.settings.zoom." + name)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        runCatching { handleFragment(hookCall.thisObject) }
                        proceeded
                    }
            }
        }
        emit("SETTINGS_HOOK_ZOOM_DONE")
    }

    private fun hookLifecycle(
        fragmentClass: Class<*>,
        name: String,
        parameterType: Class<*>?,
        idSuffix: String,
    ) {
        val method =
            if (parameterType == null) {
                OemReflection.findMethod(fragmentClass, name)
            } else {
                OemReflection.findMethod(fragmentClass, name, parameterType)
            }
        if (method == null) {
            emit("SETTINGS_PROBE_" + name + "_MISSING")
            return
        }
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.settings.entry." + idSuffix)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    runCatching { handleFragment(hookCall.thisObject) }
                        .onFailure { emit("SETTINGS_ENTRY_INJECT_FAILED_" + it.javaClass.simpleName) }
                    proceeded
                }
        }.onFailure { emit("SETTINGS_HOOK_FAILED_" + idSuffix) }
    }

    /** 偏好树在 super 调用里构建完成，因此插桩点取在 proceed 之后。 */
    private fun hookCreatePreferences(fragmentClass: Class<*>) {
        val method =
            OemReflection.findMethod(
                fragmentClass,
                "onCreatePreferences",
                Bundle::class.java,
                String::class.java,
            ) ?: return
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.settings.probe.create_preferences")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    runCatching { handleFragment(hookCall.thisObject) }
                        .onFailure { emit("SETTINGS_ENTRY_INJECT_FAILED_" + it.javaClass.simpleName) }
                    proceeded
                }
        }.onFailure { emit("SETTINGS_HOOK_FAILED_create_preferences") }
    }

    /** XML 资源名直接给出首页用的是哪一份布局，省去按 key 反推。 */
    private fun hookAddPreferencesFromResource(fragmentClass: Class<*>) {
        val method =
            OemReflection.findMethod(
                fragmentClass,
                "addPreferencesFromResource",
                Int::class.javaObjectType,
            ) ?: return
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.settings.probe.resource")
                .intercept { hookCall ->
                    val resourceId = hookCall.args.getOrNull(0) as? Int
                    if (resourceId != null) {
                        emit("SETTINGS_XML_" + resourceName(hookCall.thisObject, resourceId))
                    }
                    hookCall.proceed()
                }
        }.onFailure { emit("SETTINGS_HOOK_FAILED_resource") }
    }

    private fun handleFragment(fragment: Any?) {
        val fragmentName = fragment?.javaClass?.name ?: return
        // 偏好树只在诊断模式开启时展开：正常使用时不在设置进程里产生诊断输出。
        if (configuration.snapshot.verboseLogEnabled && dumped.add(fragmentName)) {
            dumpTree(fragment)
        }
    }

    /**
     * 「操作教程」入口改道：该条目点击后进入 OperationActivity（自由浮窗操作引导页）；
     * hook 其 onCreate，改道启动 Free 模块，原引导页不再显示。
     *
     * 页面主体为 COUI 自绘列表，偏好框架仅作外壳（混淆方法表中无 addPreference 链路），
     * 逐条目注入不可行；将「操作教程」作为模块入口是用户选定的方案。
     */
    private fun hookOperationRedirect(fragmentLoader: ClassLoader) {
        val activityClass =
            OemReflection.loadOrNull(fragmentLoader, OPERATION_ACTIVITY_CLASS)
                ?: return emit("SETTINGS_PROBE_OPERATION_ACTIVITY_MISSING")
        val onCreate = OemReflection.findMethod(activityClass, "onCreate", Bundle::class.java)
            ?: return emit("SETTINGS_PROBE_OPERATION_ONCREATE_MISSING")
        runCatching {
            module
                .hook(onCreate)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.settings.zoom.operation_redirect")
                .intercept { hookCall ->
                    val activity = hookCall.thisObject as? android.app.Activity
                    if (activity == null) {
                        // thisObject 非 Activity（不应发生），保守放行原流程。
                        return@intercept hookCall.proceed()
                    }
                    runCatching {
                        val intent = android.content.Intent()
                            .setComponent(
                                android.content.ComponentName(MODULE_PACKAGE, MODULE_ACTIVITY_CLASS),
                            )
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        activity.startActivity(intent)
                        activity.finish()
                    }.onFailure {
                        // 启动失败时不拦截原页面：放行原 onCreate，操作教程保持可用。
                        emit("SETTINGS_OPERATION_REDIRECT_FAILED_" + it.javaClass.simpleName)
                        return@intercept hookCall.proceed()
                    }
                    // 改道后跳过原 onCreate，不构建引导页。
                    null
                }
            emit("SETTINGS_HOOK_OPERATION_REDIRECT_OK")
        }.onFailure { emit("SETTINGS_HOOK_OPERATION_REDIRECT_FAILED_" + it.javaClass.simpleName) }
    }

    private fun resourceName(fragment: Any?, resourceId: Int): String {
        val resources =
            OemReflection.callNoArg(fragment, "getResources") as? android.content.res.Resources
        return resources?.let { runCatching { it.getResourceName(resourceId) }.getOrNull() }
            ?: ("0x" + Integer.toHexString(resourceId))
    }

    private fun dumpTree(fragment: Any?) {
        val screen = OemReflection.callNoArg(fragment, "getPreferenceScreen")
        if (screen == null) {
            emit("SETTINGS_SCREEN_ABSENT_" + shortName(fragment?.javaClass?.name))
            return
        }
        emit("SETTINGS_SCREEN_k" + keyOf(screen))
        walk(screen, 0)
    }

    private fun walk(group: Any?, depth: Int) {
        if (group == null || depth > MAX_DEPTH) return
        val count = OemReflection.callNoArg(group, "getPreferenceCount") as? Int ?: return
        for (index in 0 until count) {
            val child = OemReflection.call(group, "getPreference", index) ?: continue
            emit(
                "SETTINGS_PREF_" + depth +
                    "_k" + keyOf(child) +
                    "_t" + titleOf(child) +
                    "_c" + shortName(child.javaClass.name),
            )
            walk(child, depth + 1)
        }
    }

    private fun keyOf(preference: Any?): String =
        (OemReflection.callNoArg(preference, "getKey") as? String)?.let(::clean) ?: "null"

    private fun titleOf(preference: Any?): String =
        (OemReflection.callNoArg(preference, "getTitle") as? CharSequence)?.let {
            clean(it.toString())
        } ?: "null"

    /** 日志按行写入，标题中的换行会破坏字段解析；统一压为单行并截断。 */
    private fun clean(value: String): String {
        val single = value.replace('\n', ' ').replace('\r', ' ').trim()
        return if (single.length <= MAX_TITLE_LENGTH) single else single.take(MAX_TITLE_LENGTH)
    }

    private fun shortName(className: String?): String =
        className?.substringAfterLast('.') ?: "unknown"

    private fun emit(code: String) {
        if (emitted.incrementAndGet() > MAX_ENTRIES) return
        ModuleLog.info(code)
    }

    private companion object {


        /** 自由浮窗的操作引导页：点「操作教程」进入，hook 其 onCreate 改道。 */
        const val OPERATION_ACTIVITY_CLASS = "com.oplus.flexibletask.setting.OperationActivity"
        const val MODULE_PACKAGE = KnownPackages.MODULE
        const val MODULE_ACTIVITY_CLASS = "$MODULE_PACKAGE.MainActivity"
        /** 自由浮窗设置页的偏好 Fragment（com.oplus.pscanvas，独立实现）。 */
        const val ZOOM_SETTING_FRAGMENT = "com.oplus.flexibletask.setting.fragment.SettingFragment"
        /** pscanvas 侧的老版偏好 Fragment 基类（android.app.Fragment 系）。 */
        const val PREFERENCE_FRAGMENT_LEGACY = "androidx.preference.PreferenceFragment"
        const val MAX_DEPTH = 3
        const val MAX_ENTRIES = 400
        const val MAX_TITLE_LENGTH = 60
    }
}

/**
 * 设置快照的跨进程推送接收器：每个作用域进程只装一份。
 *
 * 集中实现的三点：
 * - **注册时机**：接收器使用 applicationContext，并由 [ScopeRestartInstaller] 在
 *   `Instrumentation.callApplicationOnCreate` 中调用，保证进程早期即可安装——
 *   侧边栏的 `:edgepanel` 等既走不到 install()、也不 bind 服务的子进程因此也能收到推送。
 * - **置位顺序**：仅在注册成功时置位；注册抛异常的进程仍保留下次机会，不会一次性锁死。
 * - **发送方校验**：接收器若为 EXPORTED 且不校验发送方，任意应用发送一条携带
 *   `settings_map` 的广播即可改写这些进程的内存配置。注册时要求发送方持有模块签名级
 *   权限 [PUSH_PERMISSION]，由系统在投递前校验，不依赖 `sentFromUid`；若模块未持有
 *   该权限则退回无权限注册，仍由 [isTrustedSender] 按模块 UID 校验，读不到 UID 时
 *   保持放行（不因无法取得身份而丢弃真实推送）。
 */
internal object SettingsPushRegistrar {
    private val installed = AtomicBoolean(false)

    /**
     * 注册失败 WARN 的一次性去重标记，键为 tag+日志码。
     *
     * 永久失败时调用方的重试循环（如 system_server 的 2s→15s 退避）每轮都会触发同一
     * WARN，不去重约每天刷上万行。每 tag 首次保留 WARN 供诊断，后续重复静默。
     * 必须按 tag 而非进程级共享：侧边栏/桌面/媒体进程同装 SCOPE 与自身 tag
     * （见 ModuleMain 的作用域安装），共享标记会让 SCOPE 先失败吞掉自身 tag 的首次 WARN。
     */
    private val warnedOnce = ConcurrentHashMap<String, AtomicBoolean>()

    /** 同一 tag+日志码只 warn 一次；注册/重试/权限校验逻辑不受影响。 */
    private fun warnOnce(code: String, throwable: Throwable?) {
        if (warnedOnce.getOrPut(code) { AtomicBoolean(false) }.compareAndSet(false, true)) {
            ModuleLog.warn(code, throwable)
        }
    }

    /** 本进程是否已经装好接收器（供需要重试拿 Context 的调用方判断）。 */
    val isRegistered: Boolean get() = installed.get()

    /**
     * 安装一次。传入 null 或不合适的 Context 时不做任何操作，调用方可稍后重试。
     *
     * @param tag 日志前缀，用于区分由哪个作用域注册成功。
     */
    fun install(context: Context?, configuration: ProcessConfiguration, tag: String) {
        if (installed.get()) return
        val host = runCatching { context?.applicationContext ?: context }.getOrNull() ?: return
        synchronized(this) {
            if (installed.get()) return
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(receiverContext: Context?, intent: Intent?) {
                        if (intent?.action != ModulePreferences.ACTION_PINNED_TARGETS_CHANGED) return
                        // sentFromUid 是 BroadcastReceiver 上的方法（发送端已开 shareIdentity）。
                        val senderUid = runCatching { sentFromUid }.getOrNull()
                        if (!isTrustedSender(host, senderUid)) {
                            ModuleLog.info(tag + "_SETTINGS_REJECTED_SENDER")
                            return
                        }
                        val pushed =
                            SettingsBridge.readMap(intent.extras)?.let { map ->
                                runCatching { SettingsBridge.decode(map) }.getOrNull()
                            }
                        if (pushed != null) {
                            configuration.override(pushed)
                        } else {
                            configuration.forceReload()
                        }
                    }
                }
            val registered = registerPushReceiver(host, receiver, tag)
            if (!registered) {
                warnOnce(tag + "_SETTINGS_SYNC_FAILED", null)
                return
            }
            installed.set(true)
            // 注册成功前遗漏的推送不会重放：补读一次磁盘，将内存快照更新至最新。
            runCatching { configuration.forceReload() }
            ModuleLog.info(tag + "_SETTINGS_SYNC_REGISTERED")
        }
    }

    /**
     * 优先以模块签名级权限限制发送方：系统在投递时校验发送方是否持有该权限，
     * 任意第三方应用因此无法靠伪造广播写入内存快照，也不受 `sentFromUid` 取不到的影响。
     * 模块未授予该权限或 ROM 不接受带权限的动态注册时，退回原注册方式保持兼容。
     */
    private fun registerPushReceiver(
        host: Context,
        receiver: BroadcastReceiver,
        tag: String,
    ): Boolean {
        val filter = IntentFilter(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED)
        if (senderPermissionGranted(host)) {
            val restricted =
                runCatching {
                    host.registerReceiver(
                        receiver,
                        filter,
                        PUSH_PERMISSION,
                        null,
                        Context.RECEIVER_EXPORTED,
                    )
                }
            if (restricted.isSuccess) return true
            warnOnce(tag + "_SETTINGS_SYNC_PERMISSION_FALLBACK", restricted.exceptionOrNull())
        }
        return runCatching {
            host.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        }.isSuccess
    }

    /** 模块应用是否已持有清单中声明的签名级推送权限。 */
    private fun senderPermissionGranted(host: Context): Boolean =
        runCatching {
            host.packageManager.checkPermission(
                PUSH_PERMISSION,
                ScopeRestartProtocol.MODULE_PACKAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    /**
     * 权限层之外的第二道校验：只拒绝**明确来自其它应用**的推送。
     *
     * 日志显示在 SystemUI / 媒体存储 / 侧边栏等进程中，`sentFromUid` 与 UID→包名解析
     * 经常不可用（返回 -1 或空）；严格校验会连同模块应用自身的推送一并拒绝，
     * 表现为「所有开关不再实时」。因此判定口径为：能确认身份且非模块应用才拒绝，
     * 读不到身份一律放行——功能正确性优先于该层纵深防御。
     */
    private fun isTrustedSender(host: Context, senderUid: Int?): Boolean {
        val uid = senderUid ?: return true
        if (uid <= 0) return true
        val packages =
            runCatching { host.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull()
        if (packages.isNullOrEmpty()) return true
        return packages.any { it == ScopeRestartProtocol.MODULE_PACKAGE }
    }

    /** 清单中定义的模块签名级权限（protectionLevel="signature"）。 */
    private const val PUSH_PERMISSION =
        ScopeRestartProtocol.MODULE_PACKAGE + ".permission.REQUEST_ENTRY_CATALOG"
}

/**
 * 安装项的统一执行入口：[installStep] 原样执行安装块；安装块抛出异常时只记录失败码与异常，不向外抛出。
 *
 * 不经此入口的安装项一旦在安装阶段抛出异常，异常会沿安装器的 `install()` 外抛：
 * 同一安装器内其后的安装项全部不安装，日志里也没有对应的失败码可查。
 *
 * 取舍：
 * - 形态取 `inline` 函数，不取安装项列表或包装类。安装块保持原有书写形式
 *   （先构造再安装、多行实参、块前注释），列表化要求逐项改写并调整控制流；
 *   `inline` 把安装块原位展开，不增加对象分配，栈轨迹与就地书写 `try` 一致。
 * - 捕获范围取 [Throwable]。安装阶段的异常既有反射查找失败与 [LinkageError]，
 *   也有挂钩注册、目标方法抛出的运行时异常，按类型逐个列举必然遗漏；
 *   该范围与既有 `runCatching` 包裹的安装项一致。
 * - 失败只经 [ModuleLog.warn] 输出。`warn` 不受「诊断模式」开关影响，
 *   安装阶段并入 `InstallReport` 的失败汇总，失败码即汇总行里的项目名；成功路径不产生日志。
 * - 已自带 `runCatching` 的安装项不套用本入口，同一次失败只保留一条记录。
 *   自带 `try` 的安装函数只处理反射查找失败，挂钩注册抛出的其它异常仍会外抛，
 *   因此这类函数的调用点照常经本入口执行；函数内已处理的异常不会再次抛出，同一次失败同样只记录一次。
 *
 * 失败码沿用既有命名：安装器前缀、安装项、`_FAILED` 或 `_INSTALL_FAILED`，与安装项自身的诊断码相互区分。
 */
internal inline fun installStep(failureCode: String, block: () -> Unit) {
    try {
        block()
    } catch (caught: Throwable) {
        ModuleLog.warn(failureCode, caught)
    }
}
