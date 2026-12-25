package io.github.hoerire.free.hook.fluidcloud

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.service.notification.StatusBarNotification
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.fluidcloud.FluidCloudPluginProfile
import io.github.hoerire.free.logic.fluidcloud.FluidCloudPluginProfiles
import io.github.hoerire.free.logic.fluidcloud.FluidCloudPublishQueueRules
import io.github.hoerire.free.runtime.OemReflection
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * 取插件类的方法，**不经过** [OemReflection.findMethod] 的全局缓存。
 *
 * 那份缓存按「类名」建键、从不清理。插件重新加载后类名不变但类是新的：缓存交回来的仍是上一个类加载器里的
 * [Method]，拿它去构造或调用时类型对不上，会被误判成合同不匹配，灵动通知在这次进程内不再出现。
 * 所以凡是插件类加载器里的类，一律用这里对类本身查找：先查它自己声明的方法，找不到再沿父类链向上。
 *
 * @param type 插件类（必须是本次连接的类加载器加载出来的那个类）。
 * @return 已设为可访问的方法；找不到时为 null。
 */
internal fun pluginMethod(type: Class<*>, name: String, vararg parameterTypes: Class<*>): Method? {
    var current: Class<*> = type
    while (true) {
        val found = runCatching { current.getDeclaredMethod(name, *parameterTypes) }.getOrNull()
        if (found != null) return found.apply { isAccessible = true }
        current = current.superclass ?: return null
    }
}

/**
 * 厂商流体云插件（SystemUIPlugin.apk，扁平化 r8 布局与 legacy 未混淆数据管线）的反射合同与发布链。
 *
 * 流体云的胶囊不是自绘：把通知包装成插件自己的「通知模型」交给插件原生的入口监听器，
 * 由原生 CapsuleContainer 画出来。这里只做转发：
 *
 * - H1：[onPluginConnected] 由宿主 `SeedlingPluginManager.onPluginConnected(SeedlingPlugin, Context)`
 *   的后置回调触发，拿到插件类加载器后才解析候选 profile 的插件类；每次连接都按新的插件实例处理，插件断开时整体释放；
 * - 合同按**特征**检测（构造器参数类型、方法签名、静态自类型字段），类名只是入口：
 *   任一项缺失即打 `FLUID_CLOUD_CONTRACT_MISMATCH_<名称>` 并放弃，原通知保留；
 * - 插件类的方法一律经 [pluginMethod] 对类本身查找，不走 OemReflection 的全局缓存（插件重新加载后缓存里是旧类的方法）；
 * - H2：[installContainerHooks] 在原生胶囊容器首次 inflate / 测量时记下它的 Context，
 *   作为解析器的插件侧 Context（上游同款取法）；容器尚未出现时退回 H1 的 pluginContext；
 * - 发布：`解析器.b(sbn) → 模型(SBN, data, ENTRY_STATUS_BAR).prepare()`，再经
 *   `监听器(仓库单例, ENTRY_STATUS_BAR).b(list)` 交给原生仓库。`b(list)` 替换的是**这个监听器自己那一份**，
 *   不是整个入口的列表：原生仓库为每个入口维护一份共享列表，系统原生流体云的各个监听器与本模块的监听器各占其中一份，
 *   `b(list)` 只把本监听器上次提交的模型换成这次的，系统自己的那几份不受影响；发空列表即收回本模块的全部胶囊。
 *
 * 同时适配 ColorOS 17 的扁平化 r8 布局（FLATTENED_R8）与 legacy 未混淆数据管线布局（LEGACY_UNOBFUSCATED）；
 * 不适配 ColorOS 16 的短名布局。
 */
internal class FluidCloudPluginBinding(
    private val module: XposedModule,
    private val handler: Handler,
    private val hostContext: () -> Context?,
) {
    /** 已解析的合同；为 null 表示插件未连接或合同不匹配。 */
    @Volatile
    private var contract: Contract? = null

    /** H2：原生胶囊容器；解析器的插件侧 Context 优先取它的 Context。 */
    @Volatile
    private var container: View? = null

    /**
     * 已装容器钩子的插件类加载器；为 null 表示当前插件还没有装上容器钩子。
     *
     * 插件重新加载后类是新的，钩子必须装到新类上；同一个类加载器再次连接（插件实例重建、类没有变）时，
     * 已经装上的钩子仍然有效，不重复安装。
     */
    @Volatile
    private var containerHookedFor: ClassLoader? = null

    /** 诊断：插件连接次数（每次连接/断开都留痕，不受 info 一次性去重限制）。 */
    @Volatile
    private var connectCount = 0

    /** 诊断：最近一次连接的插件类名（供重放 profile/connected 摘要时带上插件身份）。 */
    @Volatile
    private var lastPluginClass = "-"

    /** 诊断：最近一次合同失配的部位（"<profile>:<part>" 或 "NONE:<part>"），成功时清空。 */
    @Volatile
    private var lastMismatch: String? = null

    /** 诊断：最近一次解析使用的插件类加载器（失配时用它描述锚类现状）。 */
    @Volatile
    private var resolveLoader: ClassLoader? = null

    /** 本模块构造的模型（弱引用、按实例判等）：用来分辨原生入口里的条目是不是我们交出去的模型。 */
    private val ownedModels = ModuleModels()

    /** 插件合同是否已就绪（可以构造模型并发布）。 */
    val isReady: Boolean get() = contract != null

    /** 当前插件类加载器（供诊断与第二阶段扩展使用）；未连接时为 null。 */
    val pluginClassLoader: ClassLoader?
        get() = contract?.loader

    /**
     * H1：插件已连接。
     *
     * 每次连接都按新的插件实例处理：上一个实例的容器引用作废，容器钩子装到这次连接的类上。
     * 宿主可能只回调连接、不先回调断开，所以这份重置不能只放在 [onPluginDisconnected] 里。
     *
     * @param plugin `SeedlingPlugin` 实例，其类加载器即插件类加载器。
     * @param pluginContext 宿主交给插件的 Context（含插件资源）。
     */
    fun onPluginConnected(plugin: Any?, pluginContext: Context?) {
        connectCount++
        val pluginClass = runCatching { plugin?.javaClass?.name }.getOrNull() ?: "-"
        lastPluginClass = pluginClass
        val loader = runCatching { plugin?.javaClass?.classLoader }.getOrNull()
        if (loader == null) {
            mismatch("PLUGIN_CLASS_LOADER", null)
            ModuleLog.infoRepeatable(
                ("FLUID_CLOUD_PLUGIN_CONNECT_FAILED_n" + connectCount + "_plugin" + pluginClass +
                    "_reasonCLASS_LOADER").take(480)
            )
            ModuleLog.brief("FLUID_CLOUD_PLUGIN_STATE_" + stateSummary())
            return
        }
        resetContainer(loader)
        val resolved = runCatching { resolve(loader) }
            .onFailure { mismatch("RESOLVE", it) }
            .getOrNull()
        if (resolved == null) {
            contract = null
            // 连接失败也留痕：诊断关闭期间进启动摘要，开启时可见失配部位与插件身份。
            ModuleLog.infoRepeatable(
                ("FLUID_CLOUD_PLUGIN_CONNECT_FAILED_n" + connectCount + "_plugin" + pluginClass +
                    "_mismatch" + (lastMismatch ?: "-") + "_" +
                    pluginFacts(plugin, pluginContext)).take(520)
            )
            ModuleLog.brief("FLUID_CLOUD_PLUGIN_STATE_" + stateSummary())
            return
        }
        resolved.pluginContext = pluginContext
        contract = resolved
        lastMismatch = null
        // 可重复 INFO：插件重连/重载每次都有记录，不再被进程内一次性去重吃掉。
        ModuleLog.infoRepeatable(
            (FluidCloudPluginProfiles.profileLogCode(resolved.profile) +
                "_plugin" + pluginClass + "_n" + connectCount + "_" +
                pluginFacts(plugin, pluginContext)).take(520)
        )
        ModuleLog.infoRepeatable(
            "FLUID_CLOUD_PLUGIN_CONNECTED_profile" + resolved.profile.logName +
                "_plugin" + pluginClass + "_n" + connectCount
        )
        ModuleLog.brief("FLUID_CLOUD_PLUGIN_STATE_" + stateSummary())
        installContainerHooks(loader)
    }

    /** H1：插件断开。原生侧随插件一起消失，这里只释放引用；下次连接重新解析。 */
    fun onPluginDisconnected() {
        val ready = contract != null
        val profile = contract?.profile?.logName ?: "-"
        if (!ready) {
            // 合同未就绪时的断开同样留痕：否则「一直没连上」与「连上又断开」在日志里无法区分。
            ModuleLog.infoRepeatable("FLUID_CLOUD_PLUGIN_DISCONNECTED_ready0")
            ModuleLog.brief("FLUID_CLOUD_PLUGIN_STATE_" + stateSummary())
            return
        }
        contract = null
        resetContainer(null)
        ModuleLog.infoRepeatable("FLUID_CLOUD_PLUGIN_DISCONNECTED_ready1_profile" + profile)
        ModuleLog.brief("FLUID_CLOUD_PLUGIN_STATE_" + stateSummary())
    }

    /**
     * 诊断状态摘要：是否连接过、合同是否就绪、采用的 profile 与最近失配部位。
     *
     * 供 `FLUID_CLOUD_WAIT_PLUGIN`、`FLUID_CLOUD_STATE` 与启动摘要拼接，回答
     * 「胶囊没出来是因为插件没连、合同不匹配，还是功能没开」。
     */
    fun stateSummary(): String =
        "connected" + (if (connectCount > 0) 1 else 0) +
            "_ready" + (if (contract != null) 1 else 0) +
            "_profile" + (contract?.profile?.logName ?: "-") +
            "_mismatch" + (lastMismatch ?: "-") +
            "_n" + connectCount

    /**
     * 诊断重放：当前合同已就绪时再输出一次 profile/connected 摘要（带插件类名与重连次数）。
     *
     * 插件连接发生在 SystemUI 启动早期，首批日志可能早于日志镜像就绪；首次真正构造模型（运行期）
     * 与诊断模式开启时各补一次，保证日志里能看到最终采用的 profile 与插件身份。
     */
    fun logReadySummary() {
        val current = contract ?: return
        ModuleLog.infoRepeatable(
            "FLUID_CLOUD_PLUGIN_CONNECTED_profile" + current.profile.logName +
                "_plugin" + lastPluginClass + "_n" + connectCount + "_replay1"
        )
    }

    /** 插件身份：类名、插件 Context 的包名/版本、APK 路径尾部（不含任何凭据）。 */
    private fun pluginFacts(plugin: Any?, pluginContext: Context?): String {
        val cls = runCatching { plugin?.javaClass?.name }.getOrNull() ?: "-"
        val pkg = runCatching { pluginContext?.packageName }.getOrNull() ?: "-"
        val version =
            runCatching {
                    if (pluginContext == null || pkg == "-") {
                        null
                    } else {
                        pluginContext.packageManager.getPackageInfo(pkg, 0).versionName
                    }
                }
                .getOrNull() ?: "-"
        val path =
            runCatching { plugin?.javaClass?.protectionDomain?.codeSource?.location?.path }
                .getOrNull() ?: "-"
        return "cls" + cls + "_pkg" + pkg + "_ver" + version + "_apk" + path.takeLast(48)
    }

    /** 描述一个锚类在当前插件类加载器里的现状：缺 / 有 + 构造器数量与参数类型。 */
    private fun describeAnchor(loader: ClassLoader?, className: String): String {
        if (loader == null) return "?"
        val cls = OemReflection.loadOrNull(loader, className) ?: return "缺"
        val ctors = cls.declaredConstructors
        val signature =
            ctors.joinToString("|", limit = 3) { ctor ->
                ctor.parameterTypes.joinToString(",", "(", ")") { it.simpleName }
            }
        return "有" + ctors.size + signature.take(70)
    }

    /** 某 profile 的三个锚类现状摘要。 */
    private fun anchorFacts(loader: ClassLoader?, profile: FluidCloudPluginProfile): String =
        ("model" + describeAnchor(loader, profile.modelClass) +
                "_parser" + describeAnchor(loader, profile.parserClass) +
                "_listener" + describeAnchor(loader, profile.listenerClass))
            .take(360)

    /** 所有候选 profile 的锚类存在情况（model/parser/listener 各 0/1），用于 PROFILE 失配定位。 */
    private fun presentAnchors(loader: ClassLoader?): String =
        FluidCloudPluginProfiles.candidates.joinToString(";") { profile ->
            fun present(name: String): String =
                if (loader != null && OemReflection.loadOrNull(loader, name) != null) "1" else "0"
            profile.logName + "=m" + present(profile.modelClass) +
                "/p" + present(profile.parserClass) +
                "/l" + present(profile.listenerClass)
        }

    /** 记下 H2 的容器；重复到达只保留第一个。 */
    fun onContainerAttached(view: View?) {
        if (view == null || container != null) return
        container = view
        ModuleLog.debug { "FLUID_CLOUD_CONTAINER_ATTACHED" }
    }

    /**
     * 为一条通知构造新模型：解析 → 构造 → prepare。
     *
     * 返回 null 表示解析失败或合同未就绪，调用方跳过这一条。任何异常都在内部捕获并记录。
     */
    fun createModel(sbn: StatusBarNotification): Any? {
        val current = contract ?: return null
        return runCatching {
            val parser = parser(current) ?: return null
            val data = current.parse.invoke(parser, sbn) ?: return null
            val model = current.modelConstructor.newInstance(sbn, data, current.entry)
            current.prepare.invoke(model)
            reportProfileOnce(current)
            // 登记为模块自己的胶囊模型：只有这些模型画出的胶囊文字才会滚动，
            // 也只认这些模型为「本模块的」，原生入口里其余的模型一律让位。
            FluidCloudCapsuleMarqueeHook.claim(model, sbn.key)
            ownedModels.add(model)
            model
        }.onFailure { ModuleLog.warn("FLUID_CLOUD_MODEL_CREATE_FAILED", it) }.getOrNull()
    }

    /**
     * 同一条通知更新：重新解析，把新的 SBN 与数据写回已有模型并刷新视图。
     *
     * 扁平化 profile 不重新 prepare：prepare 会重置原生侧的优先级与计时；视图刷新走 `B()`。
     * legacy profile 的目标原生流程在写回字段后先 `A()` 再 `B()`，由 profile 的
     * [FluidCloudPluginProfile.prepareOnUpdate] 决定是否补这一步。
     * 返回 false 表示解析失败，调用方应改为构造新模型。
     */
    fun updateModel(model: Any, sbn: StatusBarNotification): Boolean {
        val current = contract ?: return false
        return runCatching {
            val parser = parser(current) ?: return false
            val data = current.parse.invoke(parser, sbn) ?: return false
            current.source.set(model, sbn)
            current.data.set(model, data)
            if (current.profile.prepareOnUpdate) current.prepare.invoke(model)
            current.updateViews.invoke(model)
            true
        }.onFailure { ModuleLog.warn("FLUID_CLOUD_MODEL_UPDATE_FAILED", it) }.getOrDefault(false)
    }

    /**
     * 把一份模型列表交给原生入口监听器：列表里是本模块此刻要显示的全部模型，
     * 空列表即收回本模块的全部胶囊。系统原生流体云提交的模型不在这份列表里，也不会被它动到
     * （`b(list)` 只替换本监听器自己那一份，见类说明）。
     *
     * 必须在主线程调用（原生侧在当前线程构建视图）。失败不向宿主抛异常：记录日志，
     * 并在监听器方法已经执行过的情况下做一次补偿移除（[rollback]）。
     *
     * @return 是否发布成功。
     */
    fun publish(models: List<Any>): Boolean {
        val current = contract ?: return false
        return runCatching { current.publish.invoke(current.listener, models); true }
            .onFailure { failure ->
                ModuleLog.warn("FLUID_CLOUD_PUBLISH_FAILED", failure)
                // 只有监听器方法自己抛了异常，它才可能已经改过原生入口的共享列表。
                // 调用在进入方法之前就被拒绝（参数、访问权限不对）时它根本没有执行，不需要补偿。
                if (failure is InvocationTargetException) rollback(current, models)
            }
            .getOrDefault(false)
    }

    /**
     * 原生入口里来自别的来源的模型数量：大于 0 表示系统自己的胶囊（音乐、导航、充电等）正在显示或在排队。
     *
     * 只读：通过仓库的只读查询（`a(EntryType)`，返回这个入口当前的条目列表）查看，不改动任何原生状态。
     * 查询入口不在合同里、或者读取时出错，都返回 0——给原生胶囊让位只是尽量不去打断它，
     * 不能反过来挡住本模块自己的通知。必须在主线程调用：与发布在同一线程，看到的列表就是发布时的列表。
     */
    fun foreignModelCount(): Int {
        val current = contract ?: return 0
        val probe = current.probe ?: return 0
        return runCatching {
            val entries = probe.list.invoke(current.repository, current.entry) as? List<*>
                ?: return@runCatching 0
            var foreign = 0
            for (item in entries) {
                if (item != null && isForeignModel(probe, item)) foreign++
            }
            foreign
        }
            .onFailure { ModuleLog.debug("FLUID_CLOUD_NATIVE_LIST_UNREADABLE", it) { "entry list" } }
            .getOrDefault(0)
    }

    /**
     * 原生入口当前列表里的一项是否来自别的来源；规则见 [FluidCloudPublishQueueRules.isForeignModel]。
     *
     * 本模块构造的模型按实例识别（[ownedModels]）。原生入口里的条目是原生对模型的包装
     * （扁平化 `r8.jm0` / legacy `seedling.data.interactor.m`），
     * 包装类自己也实现了模型接口，所以先解包取出里面的模型再判断：
     * 轮换时上一条通知的包装还在原生列表里，它包着的是本模块的模型，不算别的来源，不必让位。
     */
    private fun isForeignModel(probe: EntryProbe, item: Any): Boolean =
        FluidCloudPublishQueueRules.isForeignModel(
            item = item,
            isOwned = ownedModels::contains,
            wrappedModelOf = probe::wrappedModelOf,
            isModel = probe.modelInterface::isInstance,
        )

    /**
     * 发布中途失败的补偿移除。
     *
     * `b(list)` 的顺序是：先从共享列表里移掉本监听器上一次的模型、放入这次的，然后通知原生侧，最后才把
     * 这一份记成「本监听器的」。通知那一步抛异常时，这次的模型已经进了共享列表，却没有记到本监听器名下，
     * 之后再发空列表也移不掉它，胶囊就一直留着。这里对同一份模型调用监听器的 `d(list)`（移除），
     * 把共享列表和监听器的记录一起还原。移除本身出错只记日志。
     */
    private fun rollback(current: Contract, models: List<Any>) {
        if (models.isEmpty()) return
        val remove = current.remove
        if (remove == null) {
            ModuleLog.warn("FLUID_CLOUD_PUBLISH_ROLLBACK_UNAVAILABLE", null)
            return
        }
        runCatching { remove.invoke(current.listener, models) }
            .onSuccess { ModuleLog.warn("FLUID_CLOUD_PUBLISH_ROLLBACK_OK", null) }
            .onFailure { ModuleLog.warn("FLUID_CLOUD_PUBLISH_ROLLBACK_FAILED", it) }
    }

    /**
     * 第一次真正构造模型时再记一条 profile 诊断日志。
     *
     * 插件通常在 SystemUI 启动阶段连接，连接时的 INFO 日志可能早于日志镜像就绪或被安装汇总收走；
     * 这里用 DEBUG 级别（诊断模式开启时记录、不参与 INFO 去重）在运行期补一条，
     * 保证真机日志里能确认最终采用的 profile。
     */
    private fun reportProfileOnce(current: Contract) {
        if (current.profileReported) return
        current.profileReported = true
        ModuleLog.debug { FluidCloudPluginProfiles.profileLogCode(current.profile) }
        logReadySummary()
    }

    /** 解析器实例：首次使用时按「容器 Context → 插件 Context」取插件侧 Context。 */
    private fun parser(current: Contract): Any? {
        current.parser?.let { return it }
        val pluginSide = container?.context ?: current.pluginContext ?: return null
        val hostSide = hostContext() ?: return null
        val created =
            runCatching { current.parserConstructor.newInstance(pluginSide, hostSide) }
                .onFailure { ModuleLog.warn("FLUID_CLOUD_PARSER_CREATE_FAILED", it) }
                .getOrNull()
                ?: return null
        current.parser = created
        return created
    }

    /**
     * 插件实例更换时作废 H2 的状态：容器引用属于上一个实例的视图，不再使用。
     * 容器钩子只在类加载器变了的时候作废——类没有变时已经装上的钩子仍然有效，
     * 重复安装只会让同一个回调触发多次。
     *
     * @param loader 这次连接的插件类加载器；插件断开时为 null，一律作废。
     */
    private fun resetContainer(loader: ClassLoader?) {
        container = null
        if (containerHookedFor !== loader) containerHookedFor = null
    }

    /** H2：挂原生容器的 inflate / 测量后置回调，捕获容器实例。 */
    private fun installContainerHooks(loader: ClassLoader) {
        if (containerHookedFor === loader) return
        val containerClass = OemReflection.loadOrNull(loader, CAPSULE_CONTAINER) ?: return
        val targets =
            listOf<Pair<String, Array<Class<*>>>>(
                "onFinishInflate" to emptyArray(),
                "onMeasure" to arrayOf(
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                ),
            )
        var hooked = 0
        for ((name, parameters) in targets) {
            runCatching {
                val method = containerClass.getDeclaredMethod(name, *parameters)
                method.isAccessible = true
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.systemui.fluid_cloud.container." + name)
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        runCatching { onContainerAttached(hookCall.thisObject as? View) }
                        proceeded
                    }
                hooked++
            }.onFailure { ModuleLog.debug { "FLUID_CLOUD_CONTAINER_HOOK_FAILED_" + name } }
        }
        containerHookedFor = if (hooked > 0) loader else null
    }

    /**
     * 按候选 profile 解析合同：先按锚类判断哪些 profile 与本次插件有关，再逐个做完整签名校验；
     * 只有全部检查通过才采用。
     *
     * 类名来自两套固件的反编译证据（扁平化 r8 类与 legacy 未混淆类），但每一项都再用签名核对；
     * 未知布局或任一 profile 不匹配时记录 FLUID_CLOUD_CONTRACT_MISMATCH_* 并整体放弃，原通知保留。
     */
    @SuppressLint("PrivateApi")
    private fun resolve(loader: ClassLoader): Contract? {
        resolveLoader = loader
        val profiles =
            FluidCloudPluginProfiles.select { className ->
                OemReflection.loadOrNull(loader, className) != null
            }
        if (profiles.isEmpty()) return mismatch("PROFILE", null)
        ModuleLog.debug {
            "FLUID_CLOUD_PLUGIN_PROFILES_" + profiles.joinToString(",") { it.logName }
        }
        for (profile in profiles) {
            resolveProfile(loader, profile)?.let { return it }
        }
        return null
    }

    /** 按一个 profile 的类名入口做完整签名/成员校验；不匹配时记录该 profile 的 mismatch 码并返回 null。 */
    private fun resolveProfile(loader: ClassLoader, profile: FluidCloudPluginProfile): Contract? {
        val entryType =
            OemReflection.loadOrNull(loader, ENTRY_TYPE)
                ?: return mismatch(profile, "ENTRY_TYPE", null)
        val entry = enumConstant(entryType, "ENTRY_STATUS_BAR")
            ?: return mismatch(profile, "ENTRY_STATUS_BAR", null)
        val containerClass =
            OemReflection.loadOrNull(loader, CAPSULE_CONTAINER)
                ?: return mismatch(profile, "CAPSULE_CONTAINER", null)
        if (!isSupportedContainer(containerClass, profile)) {
            val part = if (profile.flattenedLayout) "CAPSULE_CONTAINER_FLAT" else "CAPSULE_CONTAINER_STRUCTURE"
            return mismatch(profile, part, null)
        }

        val modelClass =
            OemReflection.loadOrNull(loader, profile.modelClass)
                ?: return mismatch(profile, "MODEL", null)
        val modelConstructor =
            modelClass.declaredConstructors.firstOrNull {
                it.parameterCount == 3 &&
                    it.parameterTypes[0] == StatusBarNotification::class.java &&
                    it.parameterTypes[2] == entryType
            } ?: return mismatch(profile, "MODEL_CONSTRUCTOR", null)
        modelConstructor.isAccessible = true
        val dataType = modelConstructor.parameterTypes[1]
        if (dataType.name != profile.dataClass) return mismatch(profile, "MODEL_DATA_TYPE", null)
        val prepare = pluginMethod(modelClass, "A") ?: return mismatch(profile, "MODEL_PREPARE", null)
        val updateViews = pluginMethod(modelClass, "B") ?: return mismatch(profile, "MODEL_UPDATE_VIEWS", null)
        val source = instanceFieldOf(modelClass, StatusBarNotification::class.java)
            ?: return mismatch(profile, "MODEL_SOURCE", null)
        val data = instanceFieldOf(modelClass, dataType)
            ?: return mismatch(profile, "MODEL_DATA", null)

        val parserClass =
            OemReflection.loadOrNull(loader, profile.parserClass)
                ?: return mismatch(profile, "PARSER", null)
        val parserConstructor =
            parserClass.declaredConstructors.firstOrNull {
                it.parameterCount == 2 && it.parameterTypes.all(Context::class.java::isAssignableFrom)
            } ?: return mismatch(profile, "PARSER_CONSTRUCTOR", null)
        parserConstructor.isAccessible = true
        val parse =
            parserClass.declaredMethods.firstOrNull {
                it.returnType == dataType &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == StatusBarNotification::class.java
            } ?: return mismatch(profile, "PARSER_PARSE", null)
        parse.isAccessible = true

        val listenerClass =
            OemReflection.loadOrNull(loader, profile.listenerClass)
                ?: return mismatch(profile, "LISTENER", null)
        val listenerConstructor =
            listenerClass.declaredConstructors.firstOrNull {
                it.parameterCount == 2 && it.parameterTypes[1] == entryType
            } ?: return mismatch(profile, "LISTENER_CONSTRUCTOR", null)
        listenerConstructor.isAccessible = true
        val repositoryClass = listenerConstructor.parameterTypes[0]
        if (repositoryClass.name != profile.repositoryClass) {
            return mismatch(profile, "REPOSITORY", null)
        }
        // 发布方法按名字取，不在同签名的方法里挑。监听器有 b / c / d 三个签名完全相同的方法
        // （都是「(List): void」的实例方法），只有名字区分语义：
        //   b = 把本监听器那一份换成这份列表，c = 追加，d = 移除。
        // 按签名取第一个的话，取到哪个取决于 getDeclaredMethods 的顺序（规范不保证）：
        // 取到 c 时空列表撤不下胶囊，取到 d 时永远不会显示。语义见反编译证据 tmp/evidence-fluid-cloud/jadx/…r8.zl0.java
        // 与 legacy 的 seedling.data.interactor.d.java。
        val publish = listenerListMethod(listenerClass, PUBLISH) ?: return mismatch(profile, "PUBLISH", null)
        // d(List)：发布中途失败后用它做补偿移除（见 rollback）。合同里没有它只是不能补偿，不影响发布。
        val remove = listenerListMethod(listenerClass, REMOVE)
        val singleton =
            repositoryClass.declaredFields.firstOrNull {
                Modifier.isStatic(it.modifiers) && it.type == repositoryClass
            } ?: return mismatch(profile, "REPOSITORY", null)
        singleton.isAccessible = true
        val repository =
            runCatching { singleton.get(null) }.getOrNull() ?: return mismatch(profile, "REPOSITORY", null)
        val listener =
            runCatching { listenerConstructor.newInstance(repository, entry) }.getOrNull()
                ?: return mismatch(profile, "LISTENER_CONSTRUCTOR", null)
        val probe = entryProbe(repositoryClass, entryType, modelClass)

        return Contract(
            loader = loader,
            profile = profile,
            entry = entry,
            modelConstructor = modelConstructor,
            prepare = prepare,
            updateViews = updateViews,
            source = source,
            data = data,
            parserConstructor = parserConstructor,
            parse = parse,
            repository = repository,
            listener = listener,
            publish = publish,
            remove = remove,
            probe = probe,
        )
    }

    /**
     * 监听器里名为 [name]、签名是「(List): void」的实例方法；没有这个名字、或者类型不符时为 null。
     * 只按名字取，见 [resolve] 里对 b / c / d 的说明。
     */
    private fun listenerListMethod(listenerClass: Class<*>, name: String): Method? {
        val method = pluginMethod(listenerClass, name, List::class.java) ?: return null
        val matches = !Modifier.isStatic(method.modifiers) && method.returnType == Void.TYPE
        return if (matches) method else null
    }

    /**
     * 建立只读探针（可选的合同项）：仓库里「恰好一个参数、类型是入口枚举、返回 List」的实例方法，
     * 以及模型类实现的那个插件接口。任何一项认不出都返回 null：只是不再给原生胶囊让位，不影响发布。
     */
    private fun entryProbe(repositoryClass: Class<*>, entryType: Class<*>, modelClass: Class<*>): EntryProbe? {
        val list =
            repositoryClass.declaredMethods.singleOrNull { candidate ->
                !Modifier.isStatic(candidate.modifiers) &&
                    candidate.parameterCount == 1 &&
                    candidate.parameterTypes[0] == entryType &&
                    candidate.returnType == List::class.java
            }
        if (list == null) {
            ModuleLog.debug { "FLUID_CLOUD_NATIVE_LIST_UNAVAILABLE" }
            return null
        }
        list.isAccessible = true
        val modelInterface = modelClass.interfaces.singleOrNull()
        if (modelInterface == null) {
            ModuleLog.debug { "FLUID_CLOUD_MODEL_INTERFACE_UNAVAILABLE" }
            return null
        }
        return EntryProbe(list, modelInterface)
    }

    /**
     * 容器结构前提：两种 profile 都要求容器持有 ContentState 实例字段（状态判断用）。
     * 扁平化 profile 仍按原判定要求 getController() 返回 r8 类；legacy profile 不限制 getController
     * 的返回类型，但要求 H2 容器钩子依赖的 onFinishInflate/onMeasure 存在。
     */
    private fun isSupportedContainer(containerClass: Class<*>, profile: FluidCloudPluginProfile): Boolean {
        val contentState =
            containerClass.declaredFields.any {
                !Modifier.isStatic(it.modifiers) && it.type.name.endsWith("ContentState")
            }
        if (!contentState) return false
        if (profile.flattenedLayout) {
            val controller = pluginMethod(containerClass, "getController") ?: return false
            return controller.returnType.name.startsWith(FLATTENED_PREFIX)
        }
        if (pluginMethod(containerClass, "onFinishInflate") == null) return false
        return pluginMethod(
            containerClass,
            "onMeasure",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        ) != null
    }

    /**
     * 取枚举常量：先用枚举类自己的 `valueOf(String)`，失败再按 toString() 遍历 `values()`。
     * 两个方法都经 [pluginMethod] 取，不走全局缓存。
     */
    private fun enumConstant(type: Class<*>, name: String): Any? {
        runCatching { pluginMethod(type, "valueOf", String::class.java)?.invoke(null, name) }
            .getOrNull()
            ?.let { return it }
        return enumByName(type, name)
    }

    /** 遍历 values()：反射返回的是原始数组，先转成对象数组，再按 toString() 找同名常量。 */
    private fun enumByName(type: Class<*>, name: String): Any? =
        runCatching {
            val values = pluginMethod(type, "values")?.invoke(null) as? Array<*>
                ?: return@runCatching null
            values.firstOrNull { candidate -> candidate.toString() == name }
        }.getOrNull()

    /** 类型为 [type] 的唯一实例字段。 */
    private fun instanceFieldOf(type: Class<*>, fieldType: Class<*>): Field? =
        type.declaredFields.firstOrNull { !Modifier.isStatic(it.modifiers) && it.type == fieldType }
            ?.apply { isAccessible = true }

    /** 记录指定 profile 的合同不匹配并返回 null：扁平化沿用原日志码，legacy 带 LEGACY_ 前缀。 */
    private fun mismatch(profile: FluidCloudPluginProfile, name: String, throwable: Throwable?): Nothing? {
        val code = FluidCloudPluginProfiles.mismatchCode(profile, name)
        lastMismatch = profile.logName + ":" + name
        ModuleLog.warn(code, throwable)
        // 补充现场：哪个 profile 的哪一项、三个锚类现状（缺类/构造器签名），便于插件版本适配。
        ModuleLog.infoRepeatable(
            ("FLUID_CLOUD_CONTRACT_DETAIL_profile" + profile.logName + "_part" + name +
                "_" + anchorFacts(resolveLoader, profile)).take(520)
        )
        ModuleLog.debug { code }
        return null
    }

    /** 记录与具体 profile 无关的合同不匹配并返回 null：整体放弃，不影响其它功能。 */
    private fun mismatch(name: String, throwable: Throwable?): Nothing? {
        val code = "FLUID_CLOUD_CONTRACT_MISMATCH_" + name
        lastMismatch = "NONE:" + name
        ModuleLog.warn(code, throwable)
        ModuleLog.infoRepeatable(
            ("FLUID_CLOUD_CONTRACT_DETAIL_profileNONE_part" + name +
                "_anchors" + presentAnchors(resolveLoader)).take(520)
        )
        ModuleLog.debug { code }
        return null
    }

    /**
     * 本模块构造的模型的登记：按实例判等，只持弱引用。
     *
     * 原生侧按通知 key 判等，同一个 key 的新旧两个模型在它看来是同一个；这里要回答的是
     * 「原生入口里的这一项是不是我们交出去的那个对象」，所以必须按实例比较。
     * Java 没有现成的弱引用身份表，用弱引用列表代替，每次读写时顺手清掉已经被回收的项。
     * 只在主线程读写。
     */
    private class ModuleModels {
        private val references = ArrayList<WeakReference<Any>>()

        /** 登记一个本模块构造的模型；重复登记无副作用。 */
        fun add(model: Any) {
            dropCollected()
            references += WeakReference(model)
        }

        /** 这个对象是否是本模块构造并登记过的模型（按实例比较）。 */
        fun contains(model: Any): Boolean {
            dropCollected()
            return references.any { it.get() === model }
        }

        private fun dropCollected() {
            references.removeAll { it.get() == null }
        }
    }

    /**
     * 只读探针：仓库的「某个入口当前的条目列表」查询，以及怎样从条目里取出它包着的模型。
     * 只在主线程使用（与发布同一线程）。
     */
    private class EntryProbe(
        /** 仓库的只读查询 `a(EntryType): List`。 */
        val list: Method,
        /** 模型实现的插件接口：原生入口里的条目包着的对象、以及本模块的模型都是它的实例。 */
        val modelInterface: Class<*>,
    ) {
        /** 条目类 → 条目里包着模型的那个字段。 */
        private val wrapperFields = HashMap<Class<*>, Field>()

        /** 没有这种字段的条目类。 */
        private val noWrapperField = HashSet<Class<*>>()

        /** 条目包着的模型；条目的结构认不出（没有类型为模型接口的实例字段）时为 null。 */
        fun wrappedModelOf(item: Any): Any? {
            val type = item.javaClass
            val cached = wrapperFields[type]
            val field =
                if (cached != null) {
                    cached
                } else if (noWrapperField.contains(type)) {
                    null
                } else {
                    val found =
                        type.declaredFields.singleOrNull {
                            !Modifier.isStatic(it.modifiers) && it.type == modelInterface
                        }?.apply { isAccessible = true }
                    if (found == null) noWrapperField += type else wrapperFields[type] = found
                    found
                }
            return field?.let { runCatching { it.get(item) }.getOrNull() }
        }
    }

    /** 已解析的插件合同；所有成员均已通过签名核对并设为可访问。 */
    private class Contract(
        val loader: ClassLoader,
        /** 解析本合同时采用的 profile（决定类名入口与更新语义）。 */
        val profile: FluidCloudPluginProfile,
        /** 插件枚举 `EntryType.ENTRY_STATUS_BAR`。 */
        val entry: Any,
        val modelConstructor: Constructor<*>,
        /** 模型 `A()`：prepare。 */
        val prepare: Method,
        /** 模型 `B()`：刷新已构建的视图。 */
        val updateViews: Method,
        val source: Field,
        val data: Field,
        val parserConstructor: Constructor<*>,
        /** 解析器 `b(SBN): data`。 */
        val parse: Method,
        /** 仓库单例（插件的 LiveAlertInteractorImpl）：各个来源提交的模型都汇到它这里。 */
        val repository: Any,
        /** 监听器实例 `zl0(仓库, ENTRY_STATUS_BAR)`：本模块在仓库里的一份由它提交。 */
        val listener: Any,
        /** 监听器 `b(List)`：把本监听器那一份换成这份列表；空列表即收回本模块的全部胶囊。 */
        val publish: Method,
        /** 监听器 `d(List)`：把这些模型从本监听器那一份里移除，发布中途失败后用来补偿；合同里没有时为 null。 */
        val remove: Method?,
        /** 只读探针：查原生入口当前的条目列表，用来给原生胶囊让位；合同项不齐时为 null。 */
        val probe: EntryProbe?,
        @Volatile var parser: Any? = null,
        @Volatile var pluginContext: Context? = null,
        /** 运行期是否已经补记过 profile 诊断日志（见 [reportProfileOnce]）。 */
        @Volatile var profileReported: Boolean = false,
    )

    private companion object {
        /** 宿主侧插件管理器（SystemUI.apk）。 */
        const val SEEDLING_PLUGIN_MANAGER = "com.oplus.systemui.statusbar.seeding.SeedlingPluginManager"

        /** 宿主侧插件接口，用于按参数类型锁定 onPluginConnected 重载。 */
        const val SEEDLING_PLUGIN = "com.android.systemui.plugins.statusbar.SeedlingPlugin"

        /** 插件 r8 扁平化包前缀（容器布局判定用；其余类名由 profile 提供）。 */
        const val FLATTENED_PREFIX = "com.oplus.systemui.plugins.r8."

        /** 插件入口枚举（未混淆）。 */
        const val ENTRY_TYPE = "com.oplus.systemui.plugins.livealert.lib.EntryType"

        /** 原生胶囊容器（未混淆）。 */
        const val CAPSULE_CONTAINER =
            "com.oplus.systemui.plugins.seedling.capsule.ui.view.CapsuleContainer"

        /** 监听器的方法名：把本监听器那一份换成这份列表。 */
        const val PUBLISH = "b"

        /** 监听器的方法名：把这些模型从本监听器那一份里移除。 */
        const val REMOVE = "d"
    }
}
