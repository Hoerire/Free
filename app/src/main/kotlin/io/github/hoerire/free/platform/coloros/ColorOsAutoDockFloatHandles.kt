package io.github.hoerire.free.platform.coloros

import android.graphics.Rect
import io.github.hoerire.free.runtime.OemClasses
import io.github.hoerire.free.runtime.OemReflection

/**
 * 贴边浮标控制器的访问：取控制器实例，查询与增删贴边浮标，并构造贴边浮标信息。
 *
 * 只执行宿主读取与动作，不做判断。贴边浮标入列与任务迁移的先后在 ColorOsAutoDockDirectDock，
 * 迁移失败后的处置在 logic/AutoDockActionOutcome.kt。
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
