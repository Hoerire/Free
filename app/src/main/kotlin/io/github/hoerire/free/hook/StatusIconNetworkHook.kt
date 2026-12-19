package io.github.hoerire.free.hook

import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule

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
