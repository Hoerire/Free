package io.github.hoerire.free.hook.fluidcloud

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.platform.coloros.core.ColorOsPlatform
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

/**
 * 流体云通知（SystemUI 侧）的安装器：只负责接线，判定与发布都在 [FluidCloudController]。
 *
 * 由 SystemUiHookInstaller 经 installStep("SYSTEM_FLUID_CLOUD_INSTALL_FAILED") 调用，
 * 任何失败只记录、不影响其它功能。安装项：
 * - H1 `SeedlingPluginManager.onPluginConnected / onPluginDisconnected`：拿插件类加载器，
 *   之后才解析 r8 合并类（[FluidCloudPluginBinding]），并在同一时机装胶囊布局与尺寸/透明外观、文字滚动、
 *   只读（不可点击）与系统胶囊顶替（灵动通知激活期间隐藏系统胶囊）钩子；
 * - 宿主 `CapsulePluginContainerController.notifyRect`：顶替期间状态栏避让区不宽于本模块胶囊的占用宽度，
 *   避免宿主按插件报来的宽度收起时钟（[FluidCloudCapsulePlaceholderHook]）；
 * - H5 `KeyguardStateControllerImpl.notifyKeyguardState`：锁屏／解锁时重算（锁屏发空列表）；
 * - 息屏／亮屏广播（ACTION_SCREEN_OFF / ACTION_SCREEN_ON）：补一次重算，
 *   免打扰的「锁屏或息屏时跳过」在息屏时也生效，不依赖锁屏回调；
 * - 通知事件：[FluidCloudController] 作为与滚动通知平级的消费者接入同一条通知管线；
 * - 气泡内容卡：[FluidCloudPreviewWatch] 只读地观察内容卡，出现内容卡时灵动通知让位；
 * - 设置变化：`configuration.observe`，开关关闭立即收回胶囊。
 *
 * 只在 ColorOS 17+（扁平化 r8 或 legacy 未混淆插件布局）安装；只在快照 `fluidCloudActive` 为真时工作。
 */
internal class FluidCloudHookInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var binding: FluidCloudPluginBinding? = null

    @Volatile
    private var controller: FluidCloudController? = null

    /** 最近一次已处理的插件实例：两个 onPluginConnected 重载会对同一次连接各回调一次。 */
    @Volatile
    private var connectedPlugin: Any? = null

    /** 息屏、亮屏：转一拍交给控制器重算（与气泡协调器的屏幕广播接收器同一写法）。 */
    private val screenReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON ->
                        handler.post { controller?.onScreenChanged() }
                }
            }
        }

    fun install(classLoader: ClassLoader) {
        if (!ColorOsPlatform.isFluidCloudSupported) {
            ModuleLog.info("FLUID_CLOUD_SKIPPED_UNSUPPORTED_ROM_" + android.os.Build.VERSION.SDK_INT)
            return
        }
        val context = OemReflection.currentApplicationContext()
        if (context == null) {
            ModuleLog.warn("FLUID_CLOUD_CONTEXT_UNAVAILABLE", null)
            return
        }
        val pluginBinding = FluidCloudPluginBinding(module, handler) {
            OemReflection.currentApplicationContext() ?: context
        }
        lateinit var consumer: FluidCloudController
        val previews = FluidCloudPreviewWatch { identity -> consumer.onPreviewBegan(identity) }
        consumer = FluidCloudController(context, module, { configuration.snapshot }, pluginBinding, previews)
        binding = pluginBinding
        controller = consumer
        configuration.observe { next -> handler.post { consumer.onSettings(next) } }
        // 诊断模式重新开启：投递一拍输出当前状态快照（插件合同/开关/模型数）。
        io.github.hoerire.free.log.VerboseLog.addListener { enabled ->
            if (enabled) handler.post { runCatching { consumer.logStateSnapshot() } }
        }
        consumer.install(classLoader)
        // 状态栏避让区：顶替期间避让区不宽于本模块胶囊实际占用的宽度（宿主类，不依赖插件类加载器）。
        runCatching { FluidCloudCapsulePlaceholderHook(module).install(classLoader) }
            .onFailure { ModuleLog.warn("FLUID_CAPSULE_PLACEHOLDER_HOOK_FAILED", it) }
        installPluginHooks(classLoader, pluginBinding, consumer)
        installKeyguardHook(classLoader, consumer)
        registerScreenReceiver(context)
        ModuleLog.info("FLUID_CLOUD_HOOK_INSTALLED")
    }

    /** H1：插件连接／断开。 */
    private fun installPluginHooks(
        classLoader: ClassLoader,
        pluginBinding: FluidCloudPluginBinding,
        consumer: FluidCloudController,
    ) {
        val managerClass =
            OemReflection.loadOrNull(classLoader, SEEDLING_PLUGIN_MANAGER) ?: run {
                ModuleLog.warn("FLUID_CLOUD_HOST_CLASS_MISSING_SEEDLING_PLUGIN_MANAGER", null)
                return
            }
        var hooked = 0
        for (method in managerClass.declaredMethods) {
            val parameters = method.parameterTypes
            val connect =
                method.name == "onPluginConnected" &&
                    method.parameterCount == 2 &&
                    (parameters[0].name == SEEDLING_PLUGIN || parameters[0].name == PLUGIN)
            val disconnect =
                method.name == "onPluginDisconnected" &&
                    method.parameterCount == 1 &&
                    (parameters[0].name == SEEDLING_PLUGIN || parameters[0].name == PLUGIN)
            if (!connect && !disconnect) continue
            method.isAccessible = true
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.systemui.fluid_cloud.plugin." + (if (connect) "connected" else "disconnected"))
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        runCatching {
                            val plugin = hookCall.args.getOrNull(0)
                            if (connect) {
                                onPluginConnected(pluginBinding, consumer, plugin, hookCall.args.getOrNull(1) as? Context)
                            } else {
                                onPluginDisconnected(pluginBinding, consumer)
                            }
                        }
                        proceeded
                    }
                hooked++
            }.onFailure { ModuleLog.warn("FLUID_CLOUD_PLUGIN_HOOK_FAILED", it) }
        }
        if (hooked == 0) {
            ModuleLog.warn("FLUID_CLOUD_HOST_METHOD_MISSING_ON_PLUGIN_CONNECTED", null)
        }
    }

    private fun onPluginConnected(
        pluginBinding: FluidCloudPluginBinding,
        consumer: FluidCloudController,
        plugin: Any?,
        pluginContext: Context?,
    ) {
        if (plugin === connectedPlugin && pluginBinding.isReady) return
        connectedPlugin = plugin
        pluginBinding.onPluginConnected(plugin, pluginContext)
        // 胶囊尺寸与透明外观钩子需要插件类加载器：与 H2 同批安装，重复安装由钩子自身幂等处理。
        pluginBinding.pluginClassLoader?.let { loader ->
            runCatching { FluidCloudCapsuleSizingHook(module).install(loader) }
                .onFailure { ModuleLog.warn("FLUID_CAPSULE_SIZE_HOOK_FAILED", it) }
            // 胶囊文字滚动同样需要插件类加载器：与尺寸钩子同批安装。
            runCatching { FluidCloudCapsuleMarqueeHook(module).install(loader) }
                .onFailure { ModuleLog.warn("FLUID_CAPSULE_MARQUEE_HOOK_FAILED", it) }
            // 本模块的胶囊只读（不响应点击、触摸穿透）：同样需要插件类加载器。
            runCatching { FluidCloudCapsuleReadonlyHook(module).install(loader) }
                .onFailure { ModuleLog.debug { "FLUID_CAPSULE_READONLY_HOOK_FAILED" } }
            // 系统胶囊顶替：本模块胶囊激活期间隐藏系统胶囊，收起后由原生恢复；同样需要插件类加载器。
            runCatching { FluidCloudCapsulePreemptHook(module).install(loader) }
                .onFailure { ModuleLog.warn("FLUID_CAPSULE_PREEMPT_HOOK_FAILED", it) }
        }
        consumer.onPluginConnected()
    }

    private fun onPluginDisconnected(
        pluginBinding: FluidCloudPluginBinding,
        consumer: FluidCloudController,
    ) {
        connectedPlugin = null
        pluginBinding.onPluginDisconnected()
        consumer.onPluginDisconnected()
    }

    /** H5：锁屏状态变化。 */
    private fun installKeyguardHook(classLoader: ClassLoader, consumer: FluidCloudController) {
        runCatching {
            val type =
                OemReflection.loadOrNull(classLoader, KEYGUARD_STATE_CONTROLLER_IMPL)
                    ?: throw NoSuchMethodException(KEYGUARD_STATE_CONTROLLER_IMPL)
            val method =
                OemReflection.findMethod(
                    type,
                    "notifyKeyguardState",
                    Boolean::class.javaPrimitiveType!!,
                    Boolean::class.javaPrimitiveType!!,
                ) ?: throw NoSuchMethodException("notifyKeyguardState")
            method.isAccessible = true
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.fluid_cloud.keyguard")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    val showing = hookCall.args.getOrNull(0) as? Boolean
                    if (showing != null) {
                        runCatching { consumer.onKeyguardChanged(showing) }
                    }
                    proceeded
                }
        }.onFailure { ModuleLog.debug { "FLUID_CLOUD_KEYGUARD_HOOK_SKIPPED" } }
    }

    /**
     * 息屏、亮屏广播：注册失败只记录，不影响其余功能。
     *
     * 两个广播都由系统发出，接收器不导出（与气泡协调器的屏幕接收器相同）；
     * 注册在宿主的应用上下文上，随 SystemUI 进程存活，不重复注册。
     */
    private fun registerScreenReceiver(context: Context) {
        runCatching {
            context.registerReceiver(
                screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                },
                Context.RECEIVER_NOT_EXPORTED,
            )
            ModuleLog.debug { "FLUID_CLOUD_SCREEN_RECEIVER_REGISTERED" }
        }.onFailure { ModuleLog.debug("FLUID_CLOUD_SCREEN_RECEIVER_FAILED", it) { "screen receiver" } }
    }

    private companion object {
        const val SEEDLING_PLUGIN_MANAGER =
            "com.oplus.systemui.statusbar.seeding.SeedlingPluginManager"
        const val SEEDLING_PLUGIN = "com.android.systemui.plugins.statusbar.SeedlingPlugin"
        const val PLUGIN = "com.android.systemui.plugins.Plugin"
        const val KEYGUARD_STATE_CONTROLLER_IMPL =
            "com.android.systemui.statusbar.policy.KeyguardStateControllerImpl"
    }
}
