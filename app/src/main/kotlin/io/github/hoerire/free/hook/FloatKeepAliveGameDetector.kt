package io.github.hoerire.free.hook

import io.github.hoerire.free.logic.FloatKeepAliveGamePolicy
import io.github.hoerire.free.log.ModuleLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import io.github.hoerire.free.runtime.OemReflection

/**
 * 游戏应用识别：判断包名是不是游戏，供可见性守卫与移出守卫区分游戏与其它应用。
 *
 * 判定依据见 [FloatKeepAliveGamePolicy]；本类只负责取数：先问 ColorOS 自己的游戏识别
 * （GameManagerServiceExtImpl，云端包名表），问不到再读 ApplicationInfo 的类别与引擎库目录。
 * 结果按包名缓存，每个包名只判定一次。
 */
internal class FloatKeepAliveGameDetector(private val module: XposedModule) {
    /** GameManagerServiceExtImpl 的实例与方法：宿主第一次调用 `isGamePkg` 时捕获，之后用来查询。 */
    private var gameExtInstance: Any? = null
    private var gameExtMethod: Method? = null

    /** 游戏判定缓存：包名 -> 是否游戏。 */
    private val gameCache = ConcurrentHashMap<String, Boolean>()
    private val gameDetectLogged = ConcurrentHashMap<String, Boolean>()

    /**
     * 捕获 ColorOS 的游戏识别入口。
     *
     * GameManagerServiceExtImpl 没有公开的取实例方法，宿主会频繁调用它的 `isGamePkg(String)`。
     * 这里挂观察钩子：第一次被调用时记住实例，之后就能按需查询任意包名，
     * 顺带把宿主已经判定的结果写入缓存。
     */
    fun install(classLoader: ClassLoader) {
        val type = runCatching { classLoader.loadClass(GAME_MANAGER_EXT) }.getOrNull()
        if (type == null) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_GAME_EXT")
            return
        }
        val methods =
            FloatKeepAliveReflection.declaredMethodsNamed(type, "isGamePkg")
                .filter { it.parameterCount == 1 && it.parameterTypes[0] == String::class.java }
        if (methods.isEmpty()) {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_NO_IS_GAME_PKG")
            return
        }
        methods.forEachIndexed { index, method ->
            if (gameExtMethod == null) gameExtMethod = method
            runCatching {
                module
                    .hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("free.game_detect_$index")
                    .intercept { hookCall ->
                        val proceeded = hookCall.proceed()
                        val instance = hookCall.thisObject
                        if (instance != null) gameExtInstance = instance
                        val pkg = hookCall.getArg(0) as? String
                        if (pkg != null && proceeded is Boolean) gameCache[pkg] = proceeded
                        proceeded
                    }
            }
        }
        ModuleLog.install("FLOAT_KEEP_ALIVE_GAME_DETECT_HOOKED_" + methods.size)
    }

    /** ActivityRecord 是否属于游戏应用：按记录的包名判断。 */
    fun isGameRecord(record: Any?): Boolean =
        isGamePackage(OemReflection.readField(record, "packageName") as? String)

    /**
     * 包名是否属于游戏应用。缓存未命中时先问宿主的游戏识别，再按应用类别与引擎库判定；
     * 每个包名的判定结果记一行日志。
     */
    fun isGamePackage(pkg: String?): Boolean {
        if (pkg.isNullOrEmpty()) return false
        gameCache[pkg]?.let { return it }
        var result = false
        runCatching {
            val method = gameExtMethod
            val instance = gameExtInstance
            if (method != null) {
                method.apply { isAccessible = true }
                val value = if (instance != null) method.invoke(instance, pkg) else method.invoke(null, pkg)
                if (value is Boolean) result = value
            }
        }
        if (!result) {
            runCatching {
                val pm = Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null)
                val info =
                    pm.javaClass
                        .getMethod(
                            "getApplicationInfo",
                            String::class.java,
                            Int::class.javaPrimitiveType,
                            Int::class.javaPrimitiveType,
                        ).invoke(pm, pkg, 0, 0)
                val category =
                    info?.javaClass?.getField("category")?.getInt(info)
                        ?: FloatKeepAliveGamePolicy.CATEGORY_UNDEFINED
                result = FloatKeepAliveGamePolicy.isGame(category) { info != null && hasGameEngineLibrary(info) }
            }
        }
        gameCache[pkg] = result
        if (gameDetectLogged.putIfAbsent(pkg, true) == null) {
            ModuleLog.info("FLOAT_KEEP_ALIVE_GAME_DETECT_" + pkg + "_" + result)
        }
        return result
    }

    /**
     * 按 APK 自带的引擎库判定是不是游戏：只读 nativeLibraryDir 的目录名，不解析 APK，
     * 代价是一次目录列举。比 Activity 名更稳：游戏更换自定义启动 Activity 后引擎库仍然存在。
     */
    private fun hasGameEngineLibrary(info: Any): Boolean =
        runCatching {
            val dir = info.javaClass.getField("nativeLibraryDir").get(info) as? String ?: return false
            java.io.File(dir).list()?.any { it in FloatKeepAliveGamePolicy.GAME_ENGINE_LIBS } == true
        }.getOrDefault(false)

    private companion object {
        /** ColorOS 的游戏识别入口（云端包名表）。 */
        const val GAME_MANAGER_EXT = "com.android.server.app.GameManagerServiceExtImpl"
    }
}
