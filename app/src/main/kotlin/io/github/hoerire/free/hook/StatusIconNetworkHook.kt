package io.github.hoerire.free.hook

import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import io.github.hoerire.free.logic.NetSpeedRules
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import io.github.hoerire.free.runtime.ProcessConfiguration

/**
 * 隐藏图标中网络相关图标的宿主侧钩子：网络制式文字（Compose）与上下行箭头。
 *
 * - [hookNetworkType]、[hookActivityDrawables]、[hookStackedActivity] 在宿主生成内容时兜底：
 *   未勾「信号」而单独勾选「网络制式」「网络指示」时，让宿主自身不再产出对应内容；
 * - [hookComposeNetworkText] 建立制式文字的 alpha 状态，[applyComposeState] 每拍写入当前显现程度。
 */
internal class StatusIconNetworkHook(
    private val module: XposedModule,
    private val owner: StatusIconHider,
) {
    /** 制式文字的 Compose alpha 状态（snapshot state，写值会触发读取它的图层重放）。 */
    @Volatile
    private var typeAlphaState: Any? = null
    private var typeAlphaGet: java.lang.reflect.Method? = null
    private var typeAlphaSet: java.lang.reflect.Method? = null

    /**
     * 上下行箭头的可见性状态（snapshot state）。
     * 在 VM getter 中读取：该读取发生在 Compose 组合内，会被记录为依赖；
     * 写值即可触发重组，箭头才会随收起 / 下拉变化，而非停留在组合时的状态。
     */
    @Volatile
    private var activityVisibleState: Any? = null
    private var activityVisibleGet: java.lang.reflect.Method? = null
    private var activityVisibleSet: java.lang.reflect.Method? = null

    /**
     * 网络制式（5G/4G 文字）：单独勾「网络制式」时把 getNetworkTypeTextInfo 置空（组合期兜底）。
     * 勾选「信号」时完全放行，整组隐藏由信号包装负责。
     */
    internal fun hookNetworkType(classLoader: ClassLoader) {
        val type =
            runCatching {
                classLoader.loadClass(
                    "com.oplus.systemui.statusbar.pipeline.ui.viewmodel" +
                        ".OplusStackedMobileIconViewModelImpl",
                )
            }.getOrNull() ?: return
        val method = runCatching { type.getMethod("getNetworkTypeTextInfo") }.getOrNull() ?: return
        method.apply { isAccessible = true }
        var logged = false
        module
            .hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .setId("free.hide_icons.type")
            .intercept { hookCall ->
                val proceeded = hookCall.proceed()
                val hide =
                    !owner.selectedForHide(StatusIconOption.Signal.key) &&
                        owner.shouldHide(StatusIconOption.NetworkType.key)
                if (proceeded == null || !hide) {
                    proceeded
                } else {
                    if (!logged) {
                        logged = true
                        ModuleLog.info("HIDE_ICON_TYPE_applied")
                    }
                    null
                }
            }
    }

    /** 网络指示（上/下活动箭头）：加载期换透明图（组合 / 加载期兜底）。 */
    internal fun hookActivityDrawables() {
        val resources = android.content.res.Resources::class.java
        val targets =
            runCatching {
                listOf(
                    resources.getDeclaredMethod(
                        "getDrawableForDensity",
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        android.content.res.Resources.Theme::class.java,
                    ),
                    resources.getDeclaredMethod(
                        "getDrawable",
                        Int::class.javaPrimitiveType,
                        android.content.res.Resources.Theme::class.java,
                    ),
                )
            }.getOrNull() ?: return
        var logged = false
        for (method in targets) {
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.activity")
                .intercept { hookCall ->
                    if (owner.selectedForHide(StatusIconOption.Signal.key)) {
                        return@intercept hookCall.proceed()
                    }
                    if (!owner.shouldHide(StatusIconOption.NetworkActivity.key)) {
                        return@intercept hookCall.proceed()
                    }
                    val id = hookCall.args?.getOrNull(0) as? Int
                    if (id == null || id == 0) return@intercept hookCall.proceed()
                    val res = hookCall.thisObject as? android.content.res.Resources
                        ?: return@intercept hookCall.proceed()
                    val empty =
                        runCatching {
                            if (res.getResourcePackageName(id) != KnownPackages.SYSTEM_UI) {
                                null
                            } else {
                                val name = res.getResourceEntryName(id)
                                if (name.contains("activity") && name.contains("inout")) {
                                    android.graphics.drawable.ColorDrawable(
                                        android.graphics.Color.TRANSPARENT,
                                    )
                                } else {
                                    null
                                }
                            }
                        }.getOrNull()
                    if (empty == null) {
                        hookCall.proceed()
                    } else {
                        if (!logged) {
                            logged = true
                            ModuleLog.info("HIDE_ICON_ACTIVITY_applied")
                        }
                        empty
                    }
                }
        }
    }

    /** 在宿主侧创建 Compose snapshot state；返回 [state, getValue, setValue]，任一环节缺失返回 null。 */
    private fun createHostState(classLoader: ClassLoader, initial: Any): Array<Any?>? {
        val runtime =
            runCatching { classLoader.loadClass("androidx.compose.runtime.SnapshotStateKt") }
                .getOrNull() ?: return null
        val mutableStateType =
            runCatching { classLoader.loadClass("androidx.compose.runtime.MutableState") }
                .getOrNull() ?: return null
        val state =
            runCatching {
                val direct =
                    runtime.methods.firstOrNull {
                        it.name == "mutableStateOf" && it.parameterCount == 2
                    }
                if (direct != null) {
                    val policy = runtime.getMethod("structuralEqualityPolicy").invoke(null)
                    direct.invoke(null, initial, policy)
                } else {
                    val withDefault =
                        runtime.methods.firstOrNull {
                            it.name == "mutableStateOf" + '$' + "default" &&
                                it.parameterCount == 4
                        } ?: return null
                    withDefault.invoke(null, initial, null, 2, null)
                }
            }.getOrNull() ?: return null
        val get = runCatching { mutableStateType.getMethod("getValue") }.getOrNull() ?: return null
        val set =
            runCatching { mutableStateType.getMethod("setValue", Any::class.java) }.getOrNull()
                ?: return null
        return arrayOf(state, get, set)
    }

    /**
     * 合并（堆叠）布局的制式文字。
     *
     * hook `NetworkTypeText` / `TigoFiveGNetworkTypeText` 的 Modifier 参数（下标 3），
     * 追加一个 graphicsLayer；alpha 读取宿主侧 snapshot state，每 200ms 写入一次
     * drawReveal(NetworkType)。写入 snapshot state 会触发读取它的图层重放，
     * 无需整棵 Compose 重组，也不会出现「图层停住不恢复」。
     */
    internal fun hookComposeNetworkText(classLoader: ClassLoader) {
        val modifierType =
            runCatching { classLoader.loadClass("androidx.compose.ui.Modifier") }.getOrNull()
                ?: return
        val runtime =
            runCatching { classLoader.loadClass("androidx.compose.runtime.SnapshotStateKt") }
                .getOrNull() ?: return
        val mutableStateType =
            runCatching { classLoader.loadClass("androidx.compose.runtime.MutableState") }
                .getOrNull() ?: return
        val state =
            runCatching {
                val direct =
                    runtime.methods.firstOrNull {
                        it.name == "mutableStateOf" && it.parameterCount == 2
                    }
                if (direct != null) {
                    val policy = runtime.getMethod("structuralEqualityPolicy").invoke(null)
                    direct.invoke(null, 1f, policy)
                } else {
                    val withDefault =
                        runtime.methods.firstOrNull {
                            it.name == "mutableStateOf" + '$' + "default" &&
                                it.parameterCount == 4
                        } ?: return
                    withDefault.invoke(null, 1f, null, 2, null)
                }
            }.getOrNull() ?: return
        val getValue =
            runCatching { mutableStateType.getMethod("getValue") }.getOrNull() ?: return
        val setValue =
            runCatching { mutableStateType.getMethod("setValue", Any::class.java) }
                .getOrNull() ?: return
        val gfxType =
            runCatching {
                classLoader.loadClass("androidx.compose.ui.graphics.GraphicsLayerModifierKt")
            }.getOrNull() ?: return
        val scopeType =
            runCatching {
                classLoader.loadClass("androidx.compose.ui.graphics.GraphicsLayerScope")
            }.getOrNull() ?: return
        val functionType =
            runCatching { classLoader.loadClass("kotlin.jvm.functions.Function1") }.getOrNull()
                ?: return
        val graphicsLayer =
            runCatching {
                gfxType.declaredMethods.firstOrNull { method ->
                    method.name == "graphicsLayer" && method.parameterCount == 2 &&
                        method.parameterTypes[0] == modifierType &&
                        method.parameterTypes[1] == functionType
                }
            }.getOrNull() ?: return
        val setAlpha =
            runCatching { scopeType.getMethod("setAlpha", Float::class.javaPrimitiveType) }
                .getOrNull() ?: return
        val block =
            java.lang.reflect.Proxy.newProxyInstance(
                functionType.classLoader,
                arrayOf(functionType),
            ) { proxy, method, args ->
                when (method.name) {
                    "invoke" -> {
                        val scope = args?.getOrNull(0)
                        if (scope != null) {
                            val alpha =
                                runCatching { getValue.invoke(state) as? Float }.getOrNull() ?: 1f
                            runCatching { setAlpha.invoke(scope, alpha) }
                        }
                        null
                    }
                    "getArity" -> 1
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "FreeTypeAlpha"
                    else -> null
                }
            }
        graphicsLayer.apply { isAccessible = true }
        var installed = 0
        for (className in COMPOSE_TYPE_TEXT_CLASSES) {
            val type = runCatching { classLoader.loadClass(className) }.getOrNull() ?: continue
            for (method in type.declaredMethods) {
                if (!method.name.startsWith("NetworkTypeText") &&
                    !method.name.startsWith("TigoFiveGNetworkTypeText")
                ) continue
                val params = method.parameterTypes
                if (params.size <= 3 || params[3] != modifierType) continue
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.compose_type")
                        .intercept { hookCall ->
                            val args = hookCall.args ?: return@intercept hookCall.proceed()
                            val original = args.getOrNull(3) ?: return@intercept hookCall.proceed()
                            val wrapped =
                                runCatching { graphicsLayer.invoke(null, original, block) }
                                    .getOrNull() ?: return@intercept hookCall.proceed()
                            val next = ArrayList<Any?>(args)
                            next[3] = wrapped
                            hookCall.proceed(next.toTypedArray())
                        }
                }.onSuccess { installed++ }
                    .onFailure { ModuleLog.warn("HIDE_ICON_COMPOSE_TYPE_HOOK_FAILED", it) }
            }
        }
        typeAlphaState = state
        typeAlphaGet = getValue
        typeAlphaSet = setValue
        if (installed > 0) ModuleLog.info("HIDE_ICON_COMPOSE_TYPE_HOOKED_" + installed)
    }

    /**
     * 合并布局的上下行箭头：可见性由 VM 的 activity*Visible 布尔控制，
     * 单独勾选「网络指示」时使其返回 false（宿主自身不再绘制箭头容器）。
     */
    internal fun hookStackedActivity(classLoader: ClassLoader) {
        // 布尔 snapshot state：在 getter 里读 → 组合期记录依赖；写值 → 触发重组。
        val created = createHostState(classLoader, true)
        if (created != null) {
            activityVisibleState = created[0]
            activityVisibleGet = created[1] as? java.lang.reflect.Method
            activityVisibleSet = created[2] as? java.lang.reflect.Method
        }
        var installed = 0
        for (className in STACKED_ACTIVITY_CLASSES) {
            val type = runCatching { classLoader.loadClass(className) }.getOrNull() ?: continue
            for (methodName in ACTIVITY_VISIBLE_METHODS) {
                val method = runCatching { type.getMethod(methodName) }.getOrNull() ?: continue
                // 仅接管返回布尔的方法。CellularIconViewModel 的同名 getter 返回
                // kotlinx.coroutines.flow.Flow（已通过反编译核对），强行将返回值改为 false
                // 会在 LSPosed 桥接层抛 ClassCastException（Return value's type ...
                // does not match the hooked method），直接导致宿主崩溃：
                // SystemUI 死亡后 KeyguardService 随之重启，keyguard 重新显示
                // （日志显示重启框架后首次解锁出现二次锁屏）。
                if (!isBooleanReturn(method)) {
                    ModuleLog.info(
                        "HIDE_ICON_STACKED_ACTIVITY_SKIP_" + type.simpleName + "_" +
                            methodName + "_" + method.returnType.simpleName,
                    )
                    continue
                }
                method.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.stacked_activity")
                        .intercept { hookCall ->
                            val real = hookCall.proceed()
                            val visible =
                                runCatching {
                                    activityVisibleGet?.invoke(activityVisibleState) as? Boolean
                                }.getOrNull() ?: true
                            if (visible) real else false
                        }
                }.onSuccess { installed++ }
                    .onFailure { ModuleLog.warn("HIDE_ICON_STACKED_ACTIVITY_HOOK_FAILED", it) }
            }
            // 合并布局真正画箭头的是 activityIndicatorIconResId 指向的图；置 0 让它画不出来。
            var searchClass: Class<*>? = type
            var foundIdMethod: java.lang.reflect.Method? = null
            while (searchClass != null && foundIdMethod == null) {
                foundIdMethod =
                    runCatching {
                        searchClass!!.declaredMethods.firstOrNull {
                            it.name == "getActivityIndicatorIconResId" && it.parameterCount == 0
                        }
                    }.getOrNull()
                searchClass = searchClass.superclass
            }
            val iconIdMethod = foundIdMethod
            if (iconIdMethod != null) {
                iconIdMethod.apply { isAccessible = true }
                runCatching {
                    module
                        .hook(iconIdMethod)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("free.hide_icons.stacked_activity_id")
                        .intercept { hookCall ->
                            val visible =
                                runCatching {
                                    activityVisibleGet?.invoke(activityVisibleState) as? Boolean
                                }.getOrNull() ?: true
                            if (visible) hookCall.proceed() else 0
                        }
                }.onSuccess { installed++ }
                    .onFailure { ModuleLog.warn("HIDE_ICON_STACKED_ACTIVITY_ID_FAILED", it) }
            }
        }
        if (installed > 0) ModuleLog.info("HIDE_ICON_STACKED_ACTIVITY_HOOKED_" + installed)
    }

    /** 方法返回值是 boolean / Boolean 才允许接管（强塞其它类型会让宿主崩溃）。 */
    private fun isBooleanReturn(method: java.lang.reflect.Method): Boolean {
        val returnType = method.returnType
        return returnType == Boolean::class.javaPrimitiveType ||
            returnType == java.lang.Boolean::class.java
    }

    /**
     * 每拍把当前显现程度写入两个 snapshot state（仅主状态栏执行）。
     *
     * 整组「信号」被隐藏时箭头固定写入 true（完全交给宿主），不随面板翻转：
     * 箭头容器宽度跟随该值（日志显示为 86 与 88 px 两种宽度）；面板每次展开 / 收起各改一次，
     * 图标容器就要多排一次版。收起时补位又被宿主对旧槽位的 200ms 动画阻挡，
     * 须待动画结束才补上，相邻图标表现为先停留原位、再一次性跳转。
     * 整组本身 alpha=0，箭头按宿主原生逻辑显示 / 隐藏即可，
     * 与 hookActivityDrawables / hookNetworkType 的「整组隐藏时不细分处理」一致。
     */
    internal fun applyComposeState() {
        // 合并布局制式文字的 Compose alpha（写 snapshot state，图层会自行重放）。
        runCatching {
            val state = typeAlphaState
            val setter = typeAlphaSet
            if (state != null && setter != null) {
                setter.invoke(state, owner.drawReveal(StatusIconOption.NetworkType.key))
            }
        }
        // 合并布局箭头：写入布尔 state，读取其 getter 会触发重组。
        runCatching {
            val state = activityVisibleState
            val setter = activityVisibleSet
            if (state != null && setter != null) {
                val visible =
                    if (owner.selectedForHide(StatusIconOption.Signal.key)) {
                        true
                    } else {
                        !owner.shouldHide(StatusIconOption.NetworkActivity.key)
                    }
                setter.invoke(state, visible)
            }
        }
    }

    private companion object {
        /** 合并（堆叠）布局里绘制制式文字的 composable 所在类（Modifier 在第 4 个参数）。 */
        val COMPOSE_TYPE_TEXT_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.shared.ui.composable" +
                    ".OplusStackedMobileIconLayoutStrategyKt",
                "com.android.systemui.statusbar.pipeline.shared.ui.composable" +
                    ".TigoFiveGStackedMobileIconLayoutStrategyKt",
            )

        /** 控制上下行箭头可见性的 VM 实现。 */
        val STACKED_ACTIVITY_CLASSES =
            listOf(
                "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel" +
                    ".StackedMobileIconViewModelImpl",
                "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel" +
                    ".CellularIconViewModel",
                // 合并布局实际用的是 Oplus 的 VM 实现（NetworkTypeText / 箭头都读取它）。
                "com.oplus.systemui.statusbar.pipeline.ui.viewmodel" +
                    ".OplusStackedMobileIconViewModelImpl",
            )

        val ACTIVITY_VISIBLE_METHODS =
            listOf(
                "getActivityContainerVisible",
                "getActivityInVisible",
                "getActivityOutVisible",
            )
    }
}

/**
 * 网速刷新（系统相关）。
 *
 * 原厂网速不准的根因是「仅缩短了重发间隔，未修改差分窗口」：分母忽大忽小，
 * 瞬时抖动被放大，日志显示 1.2 KB/s 会显示为 7.00。此处不修改原厂定时器，
 * 而是接管**数值来源与刷新频率**：
 *
 * 1. 每秒读取 `/proc/net/dev`，**仅累加物理出口网卡**，按真实时间差计算 B/s；
 * 2. hook `NetworkSpeedIconState.getSpeedText()` 返回模块侧的值（原厂返回的即为字节/秒，
 *    单位换算、KB/s ↔ MB/s、小数位、显隐均交由原厂）；
 * 3. 每秒反射调用一次 `NetworkSpeedView.applyNetworkState(mState)`，使显示跟随真实值
 *    （原厂 4 秒才刷新一次 TextView，计算再快也看不出来）。
 *
 * 约束（见 ColorOS-SignalStack 的 CONSTRAINTS.md，均为已遇到的问题）：
 * - **不能使用 TrafficStats**：走 VPN/代理时同一份流量经 `tun0` 与 `wlan0` 被计算两次，日志显示翻倍；
 *   SystemUI 读不到 `/sys/class/net`，只能依赖 `/proc/net/dev` + 名字前缀区分接口；
 * - 多实例表**不能按 isAttachedToWindow() 淘汰**：通知中心/锁屏的实例收起时本已 detach，
 *   删除后系统再次展开不会重新驱动它（表现为通知中心网速不动）；此处使用 WeakHashMap 交由 GC；
 * - 原厂以负值表示「隐藏」，此类返回值必须原样放行；
 * - 某些重新挂载路径会将宽度计算为 0，仅 requestLayout 不足，须将 LayoutParams.width 固定回见过的最大值；
 * - 不向 StatusIconContainer 插入 View，不修改 gravity/padding，仅修改数值与宽度。
 *
 * 本 hook 不创建图标：原厂网速显示仍要用户在系统设置里打开，否则没有 View 可驱动。
 */
internal class NetSpeedRefreshHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {

    private val handler = Handler(Looper.getMainLooper())

    /** 开关（含模块总开关）。关闭时 hook 原样放行、ticker 停止。只在主线程写。 */
    @Volatile
    private var enabled = false

    /** 当前速率（B/s）。getSpeedText 在其它线程被调用时也能读到。 */
    @Volatile
    private var speedBps = 0L

    private var lastRx = 0L
    private var lastTx = 0L
    private var lastSampleMs = 0L

    /** 出现过的网速格。弱引用即可：不按 attached 淘汰，见类注释。 */
    private val views = WeakHashMap<View, Boolean>()

    /** 见过的网速格最大宽度（px）：宽度被算成 0 时用它钉回去。 */
    private var maxCellWidth = 0

    /**
     * 被固定过宽度（LayoutParams.width）的视图 → 原始宽度。
     *
     * 固定宽度用于修复「重新挂载后宽度计算为 0」；但原厂将网速设为隐藏时宽度本为 0，
     * 此时再固定回最大值会使状态栏**无法收回该格**（右侧留下空白）。隐藏态必须
     * 撤销固定，由宿主重新布局收回空档。
     */
    private val pinnedWidths = WeakHashMap<View, Int>()

    /** mState 字段与 applyNetworkState 方法的反射缓存（按类缓存，一次查找反复使用）。 */
    private val stateFields = HashMap<Class<*>, Cached<Field>>()
    /** 键是**视图类**，值是该视图上的 applyNetworkState。 */
    private val applyMethods = HashMap<Class<*>, Cached<Method>>()

    /** 键是 state 类：copy()、speedText 字段、visible 字段。 */
    private val copyMethods = HashMap<Class<*>, Cached<Method>>()
    private val speedFields = HashMap<Class<*>, Cached<Field>>()
    private val visibleFields = HashMap<Class<*>, Cached<Field>>()

    private var applyFailureLogged = false

    /** 上一轮刷新的耗时（毫秒）：和滚动停顿对时间戳用。 */
    private var tickCostMs = 0L
    private var noViewLogged = false

    private val tick =
        object : Runnable {
            override fun run() {
                if (!enabled) return
                val started = SystemClock.uptimeMillis()
                runCatching {
                    if (sample()) repaint()
                }.onFailure {
                    ModuleLog.warn("NET_SPEED_TICK_FAILED", it)
                }
                tickCostMs = SystemClock.uptimeMillis() - started
                handler.postDelayed(this, INTERVAL_MS)
            }
        }

    fun install(classLoader: ClassLoader) {
        val stateClass =
            runCatching {
                Class.forName(STATE_CLASS, false, classLoader)
            }.getOrNull()
        if (stateClass == null) {
            // 类没加载到不算失败：其它厂商/版本没有这个类，功能保持关闭即可。
            ModuleLog.warn("NET_SPEED_HOOK_NO_CLASS")
            return
        }
        val getSpeedText =
            runCatching { stateClass.getDeclaredMethod("getSpeedText") }.getOrNull()
        if (getSpeedText == null) {
            ModuleLog.warn("NET_SPEED_HOOK_NO_GET")
            return
        }
        runCatching {
            module
                .hook(getSpeedText)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.netspeed.value")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    // proceed() 可能被其它 hook 改成 null：拿不到原值就原样放行。
                    val originalValue = proceeded as? Long
                    if (!enabled || originalValue == null || originalValue < 0L) {
                        // 原厂负值表示隐藏（无网络/数据关闭），此类值不可覆盖。
                        proceeded
                    } else {
                        speedBps
                    }
                }
        }.onSuccess {
            ModuleLog.info("NET_SPEED_HOOK_INSTALLED_1")
        }.onFailure {
            ModuleLog.warn("NET_SPEED_HOOK_INSTALL_FAILED", it)
        }

        installApplyHook(classLoader)

        // 初始状态与后续变更都走同一个入口：快照里的 effective 已经包含模块总开关。
        configuration.observe { snapshot -> dispatchActive(snapshot.netSpeedRefreshEffective) }
    }

    /**
     * hook NetworkSpeedView.applyNetworkState(state)，把入参换成「带模块速率的新 state」。
     *
     * 必须更换对象的原因：原厂每次更新均 copy() 出新 state 再应用，
     * 对同一实例反复 apply 不产生可见变化（日志显示每秒均调用，画面仍为 4 秒一跳）。
     * 如此连原厂 4 秒一次的 apply 也会显示模块侧的值，不会出现两种数值互相覆盖。
     */
    private fun installApplyHook(classLoader: ClassLoader) {
        val viewClass =
            runCatching { Class.forName(VIEW_CLASS, false, classLoader) }.getOrNull()
        if (viewClass == null) {
            ModuleLog.warn("NET_SPEED_HOOK_NO_VIEW_CLASS")
            return
        }
        val method =
            runCatching {
                viewClass.declaredMethods.firstOrNull {
                    it.name == APPLY_METHOD && it.parameterCount == 1
                }
            }.getOrNull()
        if (method == null) {
            ModuleLog.warn("NET_SPEED_HOOK_NO_APPLY")
            return
        }
        runCatching {
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.systemui.netspeed.apply")
                .intercept { hookCall ->
                    // 原厂每 4 秒必对**真正在屏幕上的**实例调用 apply：
                    // 顺势登记该实例，比扫描 WindowManagerGlobal 可靠（日志显示扫到的均为影子实例）。
                    (hookCall.thisObject as? View)?.let { views[it] = true }
                    if (!enabled) return@intercept hookCall.proceed()
                    val state = hookCall.args?.getOrNull(0) ?: return@intercept hookCall.proceed()
                    val patched = patchedState(state) ?: return@intercept hookCall.proceed()
                    hookCall.proceed(arrayOf<Any?>(patched))
                }
        }.onSuccess {
            ModuleLog.info("NET_SPEED_APPLY_HOOK_INSTALLED_1")
        }.onFailure {
            ModuleLog.warn("NET_SPEED_APPLY_HOOK_FAILED", it)
        }
    }

    /**
     * 复制一份当前 state 并写入模块的速率；取不到就返回 null（原样放行）。
     *
     * 原厂以 visible=false / 负值表示隐藏，此类状态必须原样交由原厂处理，不得替换为模块侧的值。
     */
    private fun patchedState(state: Any): Any? =
        try {
            val stateClass = state.javaClass
            val visibleField =
                visibleFields.getOrPut(stateClass) {
                    Cached(findField(stateClass, VISIBLE_FIELD))
                }.value
            if (visibleField != null) {
                visibleField.apply { isAccessible = true }
                if (!visibleField.getBoolean(state)) return null
            }
            val speedField =
                speedFields.getOrPut(stateClass) {
                    Cached(findField(stateClass, SPEED_FIELD))
                }.value ?: return null
            speedField.apply { isAccessible = true }
            // 原厂负值表示隐藏（无网络/数据关闭），此类状态整份放行，不覆盖。
            if (speedField.getLong(state) < 0L) return null
            val copy =
                copyMethods.getOrPut(stateClass) {
                    Cached(findMethod(stateClass, COPY_METHOD, parameterCount = 0))
                }.value ?: return null
            copy.apply { isAccessible = true }
            val fresh = copy.invoke(state) ?: return null
            speedField.setLong(fresh, speedBps)
            fresh
        } catch (_: Throwable) {
            null
        }

    /** observe 可能来自任意线程（安装期在主线程，广播在接收线程），统一切回主线程。 */
    private fun dispatchActive(next: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            setActive(next)
        } else {
            handler.post { setActive(next) }
        }
    }

    private fun setActive(next: Boolean) {
        if (next == enabled) return
        enabled = next
        handler.removeCallbacks(tick)
        if (!next) {
            // 关闭：立即停止覆盖，速度清零，还原固定过的宽度，由原厂 4 秒刷新重新接管。
            speedBps = 0L
            lastSampleMs = 0L
            restorePinnedWidths()
            return
        }
        // 开启：先建立基线（第一拍只记累计值），下一秒开始才有速率。
        lastSampleMs = 0L
        lastRx = 0L
        lastTx = 0L
        handler.post(tick)
    }

    // ==================== 采样 ====================

    /** @return 是否算出了新速率（建立基线的那一拍返回 false）。 */
    private fun sample(): Boolean {
        val timestamp = SystemClock.uptimeMillis()
        val bytes = readBytes()
        if (lastSampleMs == 0L) {
            lastRx = bytes[0]
            lastTx = bytes[1]
            lastSampleMs = timestamp
            speedBps = 0L
            return false
        }
        val elapsed = timestamp - lastSampleMs
        if (elapsed < MIN_SAMPLE_WINDOW_MS) return false
        var delta = (bytes[0] - lastRx) + (bytes[1] - lastTx)
        if (delta < 0L) delta = 0L // 计数器回绕按 0 处理
        speedBps = delta * 1000L / elapsed
        lastRx = bytes[0]
        lastTx = bytes[1]
        lastSampleMs = timestamp
        return true
    }

    /**
     * 读累计收发字节，只算物理出口接口。
     *
     * 不能使用 TrafficStats.getTotalRxBytes()：VPN/代理下同一份数据先经 tun0 再经 wlan0 被计算两次。
     * SystemUI 域读不到 /sys/class/net，只能按名字前缀判断。
     */
    private fun readBytes(): LongArray {
        var rx = 0L
        var tx = 0L
        runCatching {
            java.io.File(PROC_NET_DEV).bufferedReader().use { reader ->
                // 前两行是表头。
                reader.readLine()
                reader.readLine()
                while (true) {
                    val line = reader.readLine() ?: break
                    val colon = line.indexOf(':')
                    if (colon < 0) continue
                    val name = line.substring(0, colon).trim()
                    if (!NetSpeedRules.isPhysicalIface(name)) continue
                    val fields = line.substring(colon + 1).trim().split(WHITESPACE)
                    if (fields.size < 9) continue
                    rx += fields[0].toLongOrNull() ?: 0L
                    tx += fields[8].toLongOrNull() ?: 0L
                }
            }
        }
        return longArrayOf(rx, tx)
    }

    // ==================== 重绘 ====================

    private fun repaint() {
        scanViews(deep = false)
        var applied = applyAll()
        // 无可见实例 → 持有的均为旧实例：同一轮重新扫描并补一次，
        // 否则需等下一秒才显示，表现为「网速短暂消失」。
        if (visibleCount() == 0) {
            scanViews(deep = true)
            applied += applyAll()
        }
        if (applied == 0) {
            if (!noViewLogged) {
                noViewLogged = true
                // 不是错误：用户可能没在系统设置里打开网速显示（本功能不创建图标）。
                ModuleLog.debug(ModuleLog.TAG) { "NET_SPEED_NO_VIEW_n" + views.size }
            }
        } else {
            noViewLogged = false
        }
        ModuleLog.debug(ModuleLog.TAG) {
            "NET_SPEED_TICK_s" + speedBps + "_n" + views.size + "_a" + applied +
                "_sh" + visibleCount() +
                "_v" + views.keys.count { it.visibility == View.VISIBLE } +
                "_w" + maxCellWidth + "_ms" + tickCostMs
        }
    }

    /**
     * 扫一遍所有窗口，登记网速格。
     *
     * [deep] 为 true 时额外按资源 id 名（含 network_speed）兜底：
     * 仅在「未找到任何可见实例」时启用，避免每秒对整棵视图树做资源名查找。
     */
    private fun scanViews(deep: Boolean) {
        val roots =
            runCatching {
                val global = Class.forName("android.view.WindowManagerGlobal")
                val instance = global.getMethod("getInstance").invoke(null)
                val windowViews =
                    global.getMethod("getWindowViews").invoke(instance) as? List<*>
                windowViews.orEmpty().filterIsInstance<View>()
            }.getOrDefault(emptyList())
        for (root in roots) collect(root, 0, deep)
    }

    private fun collect(view: View, depth: Int, deep: Boolean) {
        if (depth > MAX_SCAN_DEPTH) return
        if (isSpeedView(view, deep)) views[view] = true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index) ?: continue
                collect(child, depth + 1, deep)
            }
        }
    }

    private fun isSpeedView(view: View, deep: Boolean): Boolean {
        if (view.javaClass.simpleName == SPEED_VIEW_CLASS) return true
        if (!deep) return false
        val id = view.id
        if (id == View.NO_ID) return false
        return runCatching {
            view.resources.getResourceEntryName(id).contains(SPEED_VIEW_ID_NAME)
        }.getOrDefault(false)
    }

    /** 真正在屏幕上的实例数（通知中心/锁屏收起时是 detach 的，不算「可见」）。 */
    private fun visibleCount(): Int = views.keys.count { runCatching { it.isShown }.getOrDefault(false) }

    /** 对每个可见实例把当前状态重新 apply 一次，返回成功次数。 */
    private fun applyAll(): Int {
        var applied = 0
        // 快照遍历：apply.invoke 会走进被 hook 的 applyNetworkState 并把实例再 put 回 views，
        // 直接遍历活键集会撞 ConcurrentModificationException。
        for (view in ArrayList(views.keys)) {
            if (view.visibility != View.VISIBLE) continue
            try {
                val state = stateOf(view) ?: continue
                val apply = applyMethodOf(view.javaClass, state.javaClass) ?: continue
                apply.invoke(view, state)
                applied++
                pinWidth(view, state)
            } catch (throwable: Throwable) {
                if (!applyFailureLogged) {
                    applyFailureLogged = true
                    ModuleLog.warn("NET_SPEED_APPLY_FAILED", throwable)
                }
            }
        }
        return applied
    }

    /** 沿继承链找 mState（NetworkSpeedView 的当前状态对象）。 */
    private fun stateOf(view: View): Any? {
        val field =
            stateFields.getOrPut(view.javaClass) {
                Cached(findField(view.javaClass, STATE_FIELD))
            }.value ?: return null
        field.apply { isAccessible = true }
        return field.get(view)
    }

    /**
     * 找 applyNetworkState(state)。
     *
     * **必须沿视图类的继承链查找**（17.99.02 上声明在 NetworkSpeedView 自身），
     * 而非沿 state 类继承链：按 state 类查找会一路走到 Object，始终找不到。
     * 参数按实际 state 类型匹配（含子类）。
     */
    private fun applyMethodOf(viewClass: Class<*>, stateClass: Class<*>): Method? {
        val cached = applyMethods[viewClass]
        if (cached != null) {
            val value = cached.value
            if (value != null && value.parameterTypes[0].isAssignableFrom(stateClass)) return value
        }
        var found: Method? = null
        for (clazz in generateSequence(viewClass) { it.superclass }) {
            // declaredMethods：applyNetworkState 未必是 public，也不一定声明在当前类上。
            for (method in clazz.declaredMethods) {
                if (method.name != APPLY_METHOD || method.parameterCount != 1) continue
                if (!method.parameterTypes[0].isAssignableFrom(stateClass)) continue
                found = method
                break
            }
            if (found != null) break
        }
        found?.apply { isAccessible = true }
        applyMethods[viewClass] = Cached(found)
        return found
    }

    private fun findMethod(clazz: Class<*>, name: String, parameterCount: Int): Method? {
        for (current in generateSequence(clazz) { it.superclass }) {
            val method =
                runCatching {
                    current.declaredMethods.firstOrNull {
                        it.name == name && it.parameterCount == parameterCount
                    }
                }.getOrNull() ?: continue
            return method
        }
        return null
    }

    private fun findField(clazz: Class<*>, name: String): Field? {
        for (current in generateSequence(clazz) { it.superclass }) {
            val field =
                runCatching { current.getDeclaredField(name) }.getOrNull() ?: continue
            return field
        }
        return null
    }

    /**
     * 宽度归零的兜底：某些重新挂载路径不会重走 measure，宽度停留在 0。
     * 仅修改 LayoutParams.width（不改 gravity/padding），固定回见过的最大宽度。
     *
     * 仅在原厂显示网速时固定；原厂隐藏（visible=false / speedText<0）时还原宽度，
     * 否则隐藏后该格持续占用宽度，状态栏无法收回。
     */
    private fun pinWidth(view: View, state: Any) {
        if (!stateVisible(state) || stateSpeed(state) < 0L) {
            val original = pinnedWidths.remove(view) ?: return
            val params = view.layoutParams ?: return
            if (params.width == maxCellWidth) {
                params.width = original
                view.layoutParams = params
                ModuleLog.debug(ModuleLog.TAG) { "NET_SPEED_UNPIN_WIDTH_$original" }
            }
            return
        }
        val width = view.width
        if (width > maxCellWidth) maxCellWidth = width
        if (width != 0 || maxCellWidth <= 0) return
        val params = view.layoutParams ?: return
        if (params.width == maxCellWidth) return
        if (!pinnedWidths.containsKey(view)) pinnedWidths[view] = params.width
        params.width = maxCellWidth
        view.layoutParams = params
        ModuleLog.debug(ModuleLog.TAG) { "NET_SPEED_PIN_WIDTH_$maxCellWidth" }
    }

    /** 关闭网速刷新时把所有钉过的宽度还原（原厂会按自己的布局重新量）。 */
    private fun restorePinnedWidths() {
        if (pinnedWidths.isEmpty()) return
        for ((view, original) in pinnedWidths) {
            val params = view.layoutParams ?: continue
            if (params.width == maxCellWidth) {
                params.width = original
                view.layoutParams = params
            }
        }
        pinnedWidths.clear()
    }

    private fun stateVisible(state: Any): Boolean =
        try {
            val field =
                visibleFields.getOrPut(state.javaClass) {
                    Cached(findField(state.javaClass, VISIBLE_FIELD))
                }.value ?: return true
            field.apply { isAccessible = true }
            field.getBoolean(state)
        } catch (_: Throwable) {
            true
        }

    private fun stateSpeed(state: Any): Long =
        try {
            val field =
                speedFields.getOrPut(state.javaClass) {
                    Cached(findField(state.javaClass, SPEED_FIELD))
                }.value ?: return Long.MAX_VALUE
            field.apply { isAccessible = true }
            field.getLong(state)
        } catch (_: Throwable) {
            Long.MAX_VALUE
        }

    /** 反射缓存的空值标记：[HashMap] 里 null 值无法区分「没查过」与「查过没有」。 */
    private class Cached<T>(val value: T?)

    private companion object {
        const val INTERVAL_MS = 1000L
        const val MIN_SAMPLE_WINDOW_MS = 200L
        const val PROC_NET_DEV = "/proc/net/dev"
        const val STATE_CLASS =
            "com.oplus.systemui.statusbar.phone.netspeed.NetworkSpeedIconState"
        const val SPEED_VIEW_CLASS = "NetworkSpeedView"
        const val SPEED_VIEW_ID_NAME = "network_speed"
        const val STATE_FIELD = "mState"
        const val SPEED_FIELD = "speedText"
        const val VISIBLE_FIELD = "visible"
        const val COPY_METHOD = "copy"
        const val VIEW_CLASS =
            "com.oplus.systemui.statusbar.phone.netspeed.widget.NetworkSpeedView"
        const val APPLY_METHOD = "applyNetworkState"
        const val MAX_SCAN_DEPTH = 12
        val WHITESPACE = Regex("\\s+")
    }
}
