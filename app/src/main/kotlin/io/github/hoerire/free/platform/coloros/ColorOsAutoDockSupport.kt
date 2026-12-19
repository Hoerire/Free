// ColorOS 自动贴边支撑：贴边浮标控制器访问、任务读取与收窗方向。
package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection
import io.github.hoerire.free.logic.AutoDockActionGate
import io.github.hoerire.free.logic.AutoDockActionOrientation
import android.os.SystemClock

/**
 * 贴边浮标控制器的访问：取控制器实例，查询与增删贴边浮标，并构造贴边浮标信息。
 *
 * 只执行宿主读取与动作，不做判断。贴边浮标入列与任务迁移的先后在 ColorOsAutoDockDirectDock，
 * 迁移失败后的处置在 logic/AutoDockRules.kt。
 *
 * 类与方法的查找保留各自的写法，不换成 runtime/OemReflection.kt 的统一查找，依据如下：
 * - 类查找用 Class.forName(name, false, loader)：直接向类加载器解析类，不经过类加载器对 loadClass 的覆写，
 *   OemReflection.loadOrNull 一律调用 loader.loadClass；
 * - FloatHandleController.getInstance 与 createFloatHandleInfo 用 declaredMethods / getDeclaredMethod 只查本类声明的
 *   方法，OemReflection.findMethod 沿继承链查找；
 * - addFloatHandle 按第一个参数能否接受贴边浮标信息筛选，并在 2 参与 3 参的重载里取参数多的一个，
 *   OemReflection.findMethodByArity 只按参数个数取第一个。
 *
 * FloatHandleInfo 与 FlexibleTaskInfo.Builder 的全限定名由本类持有：runtime/OemClasses.kt 未收录这两项。
 *
 * @param controller 宿主的小窗控制器；类加载器从它取。
 * @param logger 日志出口。
 * @param logOnce 同一日志码只记录一次的出口。
 */
internal class ColorOsAutoDockFloatHandles(
    private val controller: Any,
    private val logger: (String, Throwable?) -> Unit,
    private val logOnce: (String) -> Unit,
) {

    /** 宿主的类加载器。 */
    private val loader: ClassLoader? get() = controller.javaClass.classLoader

    /** 贴边浮标控制器实例（FloatHandleController.getInstance）；取不到返回 null。 */
    fun instance(): Any? =
        runCatching {
            Class.forName(OemClasses.FLOAT_HANDLE_CONTROLLER, false, loader)
                .getDeclaredMethod("getInstance")
                .apply { isAccessible = true }
                .invoke(null)
        }.getOrNull()

    /** 该任务是否已在贴边浮标列表里；读不到返回 null。 */
    fun isFloating(handle: Any, taskId: Int): Boolean? =
        runCatching { OemReflection.call(handle, "isInFloatingList", taskId) as? Boolean }.getOrNull()

    /**
     * 把贴边浮标信息加入贴边浮标列表：addFloatHandle(info, 1, true)。
     *
     * 第二个参数 1 是 FloatHandleController.FLAG_ADD_FLOAT。第三参 needGrowthAnim 必须传 true：
     * 传 false 时窗口已建立但停在不可见状态（mViewVisibility=0x4），贴边浮标不会显示。
     * 宿主只有 2 参重载时不传该参数。
     *
     * @return 是否调用成功；找不到可用的重载或调用抛出异常时返回 false。
     */
    fun add(handle: Any, info: Any): Boolean =
        runCatching {
            val add =
                handle.javaClass.declaredMethods
                    .filter { method ->
                        method.name == "addFloatHandle" &&
                            (method.parameterCount == 2 || method.parameterCount == 3) &&
                            method.parameterTypes[0].isAssignableFrom(info.javaClass)
                    }
                    .maxByOrNull { it.parameterCount }
                    ?: return@runCatching false
            add.apply { isAccessible = true }
            if (add.parameterCount == 3) {
                add.invoke(handle, info, FLOAT_FLAG_ADD, true)
            } else {
                add.invoke(handle, info, FLOAT_FLAG_ADD)
            }
            true
        }.getOrDefault(false)

    /** 把该任务的贴边浮标移出贴边浮标列表；宿主没有对应方法时不做任何事。 */
    fun remove(handle: Any, taskId: Int, task: Any) {
        runCatching {
            OemReflection.findMethodByArity(handle.javaClass, "removeFloatHandle", 4)
                ?.apply { isAccessible = true }
                ?.invoke(handle, taskId, task, false, 0)
        }
    }

    /**
     * 构造贴边浮标信息，只带「普通小窗」语义；拿不到返回 null。
     *
     * @param centerX 贴边浮标的横向锚点。
     * @param top 贴边浮标的纵向锚点。
     * @param orientation 收窗时定下的屏幕方向；小于 0 表示取不到，不写入。
     */
    fun createInfo(
        handle: Any,
        task: Any,
        packageName: String,
        centerX: Int,
        top: Int,
        orientation: Int,
    ): Any? {
        val flexibleTaskInfo = buildBareFlexibleTaskInfo(loader) ?: return null
        val create =
            handle.javaClass.declaredMethods
                .filter { method ->
                    method.name == "createFloatHandleInfo" &&
                        method.parameterCount == 4 &&
                        method.parameterTypes.last().isAssignableFrom(task.javaClass)
                }
                .onEach { runCatching { it.isAccessible = true } }
        if (create.isEmpty()) {
            logOnce("AUTO_DOCK_DIRECT_NO_CREATE_INFO")
            return null
        }
        for (method in create) {
            var intSeen = 0
            val filled =
                method.parameterTypes.map { type ->
                    when {
                        type.isAssignableFrom(task.javaClass) -> task
                        type == Int::class.javaPrimitiveType -> {
                            val value = if (intSeen == 0) centerX else top
                            intSeen++
                            value
                        }
                        type.isAssignableFrom(flexibleTaskInfo.javaClass) -> flexibleTaskInfo
                        else -> null
                    }
                }
            val info =
                runCatching { method.invoke(handle, *filled.toTypedArray()) }.getOrNull()
                    ?: continue
            // 点开贴边浮标时 startActivityByFloatInfo 会用 info.appOrientation 调
            // calcDefaultLaunchBounds（反编译确认）。模块侧构造的信息默认 -2（未指定），
            // 横屏应用会被算成竖屏的普通小窗，因此写入收窗时定下的屏幕方向。
            if (orientation >= 0) {
                runCatching { OemReflection.writeField(info, "appOrientation", orientation) }
                runCatching {
                    OemReflection.writeField(flexibleTaskInfo, "appOrientation", orientation)
                }
            }
            // createFloatHandleInfo 用 componentName 推导包名，个别任务推导不出来：缺省时补写。
            runCatching {
                if (OemReflection.readField(info, "packageName") == null) {
                    val field = OemReflection.findField(info.javaClass, "packageName")
                    if (field != null) {
                        field.apply { isAccessible = true }
                        field.set(info, packageName)
                    }
                }
            }
            runCatching {
                OemReflection.requireMethod(info.javaClass, "setFlexibleTaskState", 1)
                    .invoke(info, ColorOsFlexibleWindowState.ORDINARY)
            }
            return info
        }
        return null
    }

    /**
     * 空的 FlexibleTaskInfo：launchBounds 留空（点开贴边浮标时系统自己算普通小窗的 bounds），
     * flexibleState 标成普通小窗，resizeMode 1 = 可缩放。
     */
    private fun buildBareFlexibleTaskInfo(loader: ClassLoader?): Any? {
        val classLoader = loader ?: return null
        val builderClass =
            runCatching { Class.forName(FLEXIBLE_TASK_INFO_BUILDER, false, classLoader) }
                .getOrNull() ?: return null
        val builder =
            runCatching {
                builderClass.declaredConstructors.firstOrNull { it.parameterCount == 1 }
                    ?.apply { isAccessible = true }
                    ?.newInstance(null)
            }.getOrNull() ?: return null
        runCatching {
            builderClass.getMethod("setLaunchBounds", Rect::class.java).invoke(builder, Rect())
            builderClass.getMethod("setScale", Float::class.javaPrimitiveType)
                .invoke(builder, 1.0f)
            builderClass.getMethod("setResizeMode", Int::class.javaPrimitiveType).invoke(builder, 1)
            builderClass.getMethod("setFlexibleState", Int::class.javaPrimitiveType)
                .invoke(builder, ColorOsFlexibleWindowState.ORDINARY)
            builderClass.getMethod("setCornerRadius", Int::class.javaPrimitiveType).invoke(builder, -1)
        }.onFailure { logger("AUTO_DOCK_DIRECT_INFO_BUILD_ERROR", it as? RuntimeException) }
        return runCatching { builderClass.getMethod("build").invoke(builder) }.getOrNull()
    }

    /** 直建贴边浮标所需的宿主成员是否可用。 */
    class ApiReadiness(
        /** 贴边浮标控制器实例取得到。 */
        val handle: Boolean,
        /** 贴边浮标控制器有至少 2 参的 addFloatHandle。 */
        val add: Boolean,
        /** 小窗控制器有 4 参的 exitFlexibleTask。 */
        val exit: Boolean,
        /** FlexibleTaskInfo.Builder 类存在。 */
        val builder: Boolean,
        /** FloatHandleInfo 类存在。 */
        val info: Boolean,
    )

    /** 探测直建贴边浮标所需的宿主成员是否可用；各项分别探测，一项缺失不影响其余项的结果。 */
    fun apiReadiness(): ApiReadiness {
        val handle = instance()
        val addReady =
            handle?.javaClass?.declaredMethods
                ?.any { it.name == "addFloatHandle" && it.parameterCount >= 2 } == true
        val exitReady =
            OemReflection.findMethodByArity(controller.javaClass, "exitFlexibleTask", 4) != null
        val builderReady =
            runCatching { Class.forName(FLEXIBLE_TASK_INFO_BUILDER, false, loader) }.isSuccess
        val infoReady =
            runCatching { Class.forName(FLOAT_HANDLE_INFO_CLASS, false, loader) }.isSuccess
        return ApiReadiness(
            handle = handle != null,
            add = addReady,
            exit = exitReady,
            builder = builderReady,
            info = infoReady,
        )
    }

    private companion object {
        /** FloatHandleController.FLAG_ADD_FLOAT：新加一个贴边浮标。 */
        const val FLOAT_FLAG_ADD = 1

        const val FLOAT_HANDLE_INFO_CLASS =
            "com.android.server.wm.floathandle.FloatHandleInfo"

        const val FLEXIBLE_TASK_INFO_BUILDER =
            "com.android.server.wm.FlexibleTaskInfo\$Builder"
    }
}

/**
 * 自动贴边的任务读取：取焦点显示上的任务表，并读出单个任务的包名、任务号、焦点、可见性、窗口形态、bounds 与屏幕方向。
 *
 * 只读宿主状态，不做判断；收窗条件在 logic/AutoDockRules.kt。
 * 反射取不到值时返回 null、false 或 -1，由调用方决定降级方式。
 *
 * 不复用 ColorOsFreeformTaskReader：两者的读取语义不同，换用会改变自动贴边的行为。
 * 任务树的下钻深度上限这里是 8、ColorOsFreeformTaskReader 是 12；
 * 任务表扫描失败时这里要记录日志码 AUTO_DOCK_TASK_SCAN_FAILED，ColorOsFreeformTaskReader 不记录。
 *
 * @param controller 宿主的小窗控制器；任务表与浮动场景判据都从它取。
 * @param logger 任务表扫描失败时的日志出口。
 */
internal class ColorOsAutoDockTaskReader(
    private val controller: Any,
    private val logger: (String, Throwable?) -> Unit,
) {

    /** 焦点显示上的全部任务；取不到返回 null，并记录扫描失败的日志码。 */
    fun tasksOfFocusedDisplay(): List<Any>? =
        try {
            val atms = OemReflection.readField(controller, "mAtms") ?: return null
            val root = OemReflection.readField(atms, "mRootWindowContainer") ?: return null
            val display =
                OemReflection.requireMethod(root.javaClass, "getTopFocusedDisplayContent", 0)
                    .invoke(root) ?: return null
            val collected = ArrayList<Any>(8)
            collectTasks(display, collected, 0)
            collected
        } catch (caught: ReflectiveOperationException) {
            logger("AUTO_DOCK_TASK_SCAN_FAILED", caught)
            null
        } catch (caught: RuntimeException) {
            logger("AUTO_DOCK_TASK_SCAN_FAILED", caught)
            null
        }

    /** 只沿 DisplayArea / DisplayContent 下钻；任务节点一命中就收。 */
    private fun collectTasks(container: Any, out: MutableList<Any>, depth: Int) {
        if (depth > MAX_TASK_WALK_DEPTH) return
        val self = OemReflection.requireMethod(container.javaClass, "asTask", 0).invoke(container)
        if (self != null) {
            out.add(self)
            return
        }
        val typeName = container.javaClass.name
        if (!typeName.contains("DisplayArea") &&
            !typeName.contains("DisplayContent") &&
            !typeName.contains("RootWindowContainer")
        ) {
            return
        }
        val count =
            OemReflection.requireMethod(container.javaClass, "getChildCount", 0).invoke(container)
                as? Int ?: 0
        if (count <= 0) return
        val childAt = OemReflection.requireMethod(container.javaClass, "getChildAt", 1)
        for (index in 0 until count) {
            val child = childAt.invoke(container, index) ?: continue
            collectTasks(child, out, depth + 1)
        }
    }

    /** 宿主的判据：该任务是否属于浮动窗口场景（普通小窗、迷你窗、贴边浮标都算）。 */
    fun isFlexibleScenario(task: Any): Boolean =
        runCatching {
            OemReflection.call(controller, "isTaskInFlexibleScenario", task) as? Boolean ?: false
        }.getOrDefault(false)

    /** 该任务此刻是不是焦点任务（Task#isFocused 是包内方法，要放开可访问性）。 */
    fun isTaskFocused(task: Any): Boolean =
        runCatching {
            val method = OemReflection.findMethod(task.javaClass, "isFocused")
            method?.apply { isAccessible = true }
            method?.invoke(task) as? Boolean ?: false
        }.getOrDefault(false)

    /** 任务此刻是否在屏幕上可见。 */
    fun isTaskVisible(task: Any): Boolean =
        runCatching { OemReflection.call(task, "isVisible") as? Boolean ?: false }.getOrDefault(false)

    /**
     * 任务是不是只占一部分屏幕（画中画 / 分屏 / 自由窗 / 多窗口）。
     * 取不到 windowing mode 时按全屏处理：保持原有收窗路径，不因反射缺失而失效。
     */
    fun isPartialWindow(task: Any): Boolean {
        val windowingMode =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getWindowingMode", 0)
                    .invoke(task) as? Int
            }.getOrNull()
        return AutoDockActionGate.isPartialWindowingMode(windowingMode)
    }

    /** 任务编号；读不到返回 -1。 */
    fun taskIdOf(task: Any): Int =
        OemReflection.readField(task, "mTaskId") as? Int ?: -1

    /** 任务此刻的 bounds；读不到返回 null。 */
    fun boundsOf(task: Any): Rect? =
        runCatching {
            OemReflection.requireMethod(task.javaClass, "getBounds", 0).invoke(task) as? Rect
        }.getOrNull()

    /**
     * 原始任务声明的屏幕方向：ActivityInfo.screenOrientation（0 = 横屏，1 = 竖屏…）。
     * 取不到时返回「未指定」，保持系统默认行为。
     */
    fun declaredOrientationOf(task: Any): Int {
        val activity =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getTopNonFinishingActivity", 0)
                    .invoke(task)
            }.getOrNull() ?: return AutoDockActionOrientation.UNSPECIFIED
        val activityInfo =
            OemReflection.readField(activity, "info")
                ?: OemReflection.readField(activity, "mActivityInfo")
                ?: return AutoDockActionOrientation.UNSPECIFIED
        return OemReflection.readField(activityInfo, "screenOrientation") as? Int
            ?: AutoDockActionOrientation.UNSPECIFIED
    }

    /** 任务 configuration 的方向换算成的屏幕方向；读不到返回「未指定」。 */
    fun configurationOrientationOf(task: Any): Int {
        val config =
            runCatching {
                OemReflection.requireMethod(task.javaClass, "getConfiguration", 0).invoke(task)
            }.getOrNull() ?: return AutoDockActionOrientation.UNSPECIFIED
        return AutoDockActionOrientation.ofConfiguration(
            OemReflection.readField(config, "orientation") as? Int,
        )
    }

    /** 任务清单快照（诊断用）：包名|f焦点v可见z形态。 */
    fun describe(tasks: List<Any>): String =
        tasks.take(6).joinToString(",") { task ->
            val packageName = packageOfTask(task) ?: "?"
            val focus = if (isTaskFocused(task)) 1 else 0
            val visible = if (isTaskVisible(task)) 1 else 0
            packageName + "|f" + focus + "v" + visible + "z" +
                ColorOsFlexibleWindowState.zoomStateOf(task)
        }

    /**
     * 任务所属包。
     *
     * 依次读 baseIntent 的组件、realActivity、顶层 / 根 Activity 的 packageName：
     * 被收成贴边浮标的任务前两者可能为空，只认 baseIntent 会匹配不到，收窗判定整体失效。
     */
    fun packageOfTask(task: Any): String? {
        runCatching {
            val intent = OemReflection.requireMethod(task.javaClass, "getBaseIntent", 0)
                .invoke(task) as? android.content.Intent
            intent?.component?.packageName
        }.getOrNull()?.let { return it }
        runCatching {
            (OemReflection.requireMethod(task.javaClass, "getRealActivity", 0).invoke(task)
                as? android.content.ComponentName)?.packageName
        }.getOrNull()?.let { return it }
        listOf("topRunningActivity", "getRootActivity", "getTopNonFinishingActivity").forEach { name ->
            runCatching {
                val activity = OemReflection.requireMethod(task.javaClass, name, 0).invoke(task)
                    ?: return@runCatching null
                OemReflection.readField(activity, "packageName") as? String
            }.getOrNull()?.let { return it }
        }
        return null
    }

    private companion object {
        /** 任务树下钻的最大深度。 */
        const val MAX_TASK_WALK_DEPTH = 8
    }
}

/**
 * 自动贴边的收窗方向：前台切换时记下目标应用的屏幕方向，收窗时按来源优先级定下写进贴边浮标信息的方向。
 *
 * 方向要在「目标应用刚回到后台」这一刻记录：切走时系统会先把显示转回新前台的方向。
 * 日志显示回桌面时 CF 的 ROTATION_90 → ROTATION_0 发生在收窗之前（相隔约 0.14 秒），
 * 转场结束后再读任务 bounds 与 configuration 得到的已是竖屏，据此定方向会出错。
 *
 * 记录与读取来自不同线程（前台观察在 binder 线程，收窗在主线程），记下的三项字段在同一把锁内读写。
 * 来源的选择在 logic/AutoDockRules.kt，本类只读取宿主状态。
 */
internal class ColorOsAutoDockOrientation(private val reader: ColorOsAutoDockTaskReader) {

    private val lock = Any()
    private var rememberedPackage: String? = null
    private var rememberedOrientation = AutoDockActionOrientation.UNSPECIFIED
    private var rememberedAt = 0L

    /**
     * 在「目标应用刚回到后台」这一刻记下它的实际方向。
     * 读取失败时放弃记录：收窗时仍会按其余来源定方向，前台观察不因自动贴边抛出异常。
     */
    fun remember(packageName: String) {
        runCatching {
            val tasks = reader.tasksOfFocusedDisplay() ?: return
            val task = tasks.firstOrNull { reader.packageOfTask(it) == packageName } ?: return
            val value = taskOrientationOf(task)
            if (value < 0) return
            synchronized(lock) {
                rememberedPackage = packageName
                rememberedOrientation = value
                rememberedAt = SystemClock.uptimeMillis()
            }
        }
    }

    /**
     * 收窗时定方向：前台时刻记下的方向 → 声明值 → 任务配置 → bounds 横竖。
     * 返回值的 source 同时是日志码 AUTO_DOCK_ORIENT_* 里 src 后的取值。
     *
     * @param bounds 收窗动画起点所用的 bounds；为空时不按 bounds 定方向。
     */
    fun resolveFor(
        task: Any,
        bounds: Rect?,
        packageName: String,
    ): AutoDockActionOrientation.Choice =
        AutoDockActionOrientation.resolve(
            remembered = { rememberedOrientationOf(packageName) },
            declared = { reader.declaredOrientationOf(task) },
            fromConfiguration = { reader.configurationOrientationOf(task) },
            fromBounds = {
                if (bounds == null) {
                    AutoDockActionOrientation.UNSPECIFIED
                } else {
                    AutoDockActionOrientation.ofBounds(bounds.width(), bounds.height())
                }
            },
        )

    /** 前台时刻记下的方向只在这一次收窗里可信；包名不同或已过有效期时返回「未指定」。 */
    private fun rememberedOrientationOf(packageName: String): Int =
        synchronized(lock) {
            if (
                rememberedPackage == packageName &&
                    SystemClock.uptimeMillis() - rememberedAt <=
                    AutoDockActionOrientation.REMEMBERED_TTL_MS
            ) {
                rememberedOrientation
            } else {
                AutoDockActionOrientation.UNSPECIFIED
            }
        }

    /**
     * 任务此刻的实际方向：声明值 → 任务配置 → bounds 横竖；取不到返回「未指定」。
     * bounds 只在声明值与任务配置都给不出方向时读取，且只读取一次。
     */
    private fun taskOrientationOf(task: Any): Int {
        val bounds = lazy(LazyThreadSafetyMode.NONE) { reader.boundsOf(task) }
        return AutoDockActionOrientation.resolve(
            remembered = { AutoDockActionOrientation.UNSPECIFIED },
            declared = { reader.declaredOrientationOf(task) },
            fromConfiguration = { reader.configurationOrientationOf(task) },
            fromBounds = {
                bounds.value
                    ?.let { AutoDockActionOrientation.ofBounds(it.width(), it.height()) }
                    ?: AutoDockActionOrientation.UNSPECIFIED
            },
        ).orientation
    }
}
