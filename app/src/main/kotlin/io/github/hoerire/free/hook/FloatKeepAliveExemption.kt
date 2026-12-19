package io.github.hoerire.free.hook

import io.github.hoerire.free.logic.FloatKeepAliveBackgroundPolicy
import io.github.hoerire.free.log.ModuleLog
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import io.github.hoerire.free.runtime.OemReflection

/**
 * 贴边挂机的省电豁免：贴边浮标出现时给该应用加系统省电白名单（等于「允许完全后台运行」），
 * 离开贴边浮标后撤销。
 *
 * 依据：锁屏后应用仍在播放，但换集要新建连接、解析新域名，会被打盹状态下的后台网络限制卡住，
 * 表现为「这一集播完就停、解锁立刻继续」。加入白名单后待机桶变为 EXEMPTED，不再受限。
 * 豁免只在保活期间生效，退出贴边浮标即撤销，不留长期副作用。
 *
 * ColorOS 的 Hans 冻结不看省电白名单，贴边后息屏时 Hans 会以 `LcdOff` 场景冻结应用
 * （表现为一息屏就停），因此同时维护 Hans 的自定义白名单。找不到 Hans（非 OPlus ROM）时跳过，
 * 不影响其余保活。
 */
internal class FloatKeepAliveExemption(private val state: FloatKeepAliveState) {
    private val exemptExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "free-idle-exempt").apply { isDaemon = true }
        }

    /** 包名 -> userId，只记本模块加过的。 */
    private val exemptedPackages = ConcurrentHashMap<String, Int>()

    private val exemptSweepScheduled = AtomicBoolean(false)

    private var deviceIdleControllerCache: Any? = null

    private var hansInstanceMethod: Method? = null
    private var hansAddMethod: Method? = null
    private var hansRemoveMethod: Method? = null
    private var hansResolved = false

    /** 模块启动时先扫描一次，撤销上次异常退出残留的豁免。 */
    fun installIdleExemption() {
        exemptExecutor.execute {
            sweepExemptions()
        }
    }

    /** 解析 Hans 的白名单接口；整个进程只解析一次，找不到时留一行告警。 */
    fun resolveHans() {
        if (hansResolved) return
        hansResolved = true
        val loader = state.serverLoader ?: return
        runCatching {
            val type = Class.forName(HANS_MANAGER_CLASS, false, loader)
            hansInstanceMethod = type.getDeclaredMethod("getInstance").apply { isAccessible = true }
            hansAddMethod = findHansWhiteMethod(type, "addCustomizeWhiteApp")
            hansRemoveMethod = findHansWhiteMethod(type, "removeCustomizeWhiteApp")
        }
        if (hansAddMethod != null && hansRemoveMethod != null) {
            ModuleLog.install("FLOAT_KEEP_ALIVE_HANS_API_READY")
        } else {
            ModuleLog.warn("FLOAT_KEEP_ALIVE_HANS_API_MISSING")
        }
    }

    /** 贴边浮标任务被接管时加入省电白名单与 Hans 自定义白名单；同一包只加一次。 */
    fun exemptFloat(record: Any?) {
        val pkg = OemReflection.readField(record, "packageName") as? String
        if (pkg.isNullOrEmpty()) return
        val userId = (OemReflection.readField(record, "mUserId") as? Int) ?: 0
        if (exemptedPackages.putIfAbsent(pkg, userId) != null) return
        exemptExecutor.execute {
            val ok = runCatching { deviceIdleCall("addPowerSaveWhitelistApp", pkg) }.getOrDefault(false)
            if (ok) {
                ModuleLog.info("FLOAT_KEEP_ALIVE_EXEMPT_" + pkg)
            } else {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_EXEMPT_FAILED_" + pkg)
            }
            // Hans 冻结不看 doze 白名单，另挂它那套自定义白名单（息屏 LcdOff 时用）。
            hansCustomWhite(pkg, true)
        }
        scheduleExemptSweep()
    }

    /**
     * 贴边动作本身同步白名单。
     *
     * 依据：一次放回全屏（`resetFlexibleTaskToFullScreen`）会让白名单复查把该包当成「已离开贴边浮标」
     * 而撤销白名单；重新贴边时没有任何 ActivityRecord 钩子被触发，接管判定不会重跑，下次息屏 Hans 仍会冻结。
     * 因此白名单在 `addFloatHandle*` 上补挂、在 `removeFloatHandle*` 上撤销，不依赖状态变化。
     */
    fun onFloatHandleAdded(args: List<Any?>) {
        val taskId = FloatKeepAliveReflection.taskIdFromArgs(args)
        if (taskId <= 0) return
        val record = state.keptRecords[taskId]?.get()
        var pkg = OemReflection.readField(record, "packageName") as? String
        if (pkg.isNullOrEmpty()) {
            for (arg in args) {
                val candidate = OemReflection.readField(arg, "packageName") as? String
                if (!candidate.isNullOrEmpty()) {
                    pkg = candidate
                    break
                }
            }
        }
        if (pkg.isNullOrEmpty()) return
        hansCustomWhite(pkg, true)
        if (exemptedPackages.putIfAbsent(pkg, 0) == null) {
            val target = pkg
            exemptExecutor.execute {
                runCatching { deviceIdleCall("addPowerSaveWhitelistApp", target) }
            }
            scheduleExemptSweep()
        }
    }

    /** 贴边浮标被摘时撤销白名单；同包还有别的贴边浮标任务就保留。 */
    fun onFloatHandleRemoved(taskId: Int) {
        val record = state.keptRecords[taskId]?.get() ?: return
        val pkg = OemReflection.readField(record, "packageName") as? String ?: return
        if (state.hasOtherFloatingTask(taskId, pkg)) return
        hansCustomWhite(pkg, false)
        exemptedPackages.remove(pkg)
        exemptExecutor.execute { runCatching { deviceIdleCall("removePowerSaveWhitelistApp", pkg) } }
    }

    private fun scheduleExemptSweep() {
        if (exemptSweepScheduled.compareAndSet(false, true)) {
            state.handler.postDelayed(
                {
                    exemptSweepScheduled.set(false)
                    exemptExecutor.execute { sweepExemptions() }
                },
                EXEMPT_SWEEP_MS,
            )
        }
    }

    /** 撤销已离开贴边浮标的应用的豁免；开关关闭时贴边浮标列表不再计入，全部撤销。 */
    private fun sweepExemptions() {
        val stillFloating = HashSet<String>()
        if (state.effective) {
            state.floatingKeptRecords().forEach { (_, record) ->
                (OemReflection.readField(record, "packageName") as? String)?.let { stillFloating.add(it) }
            }
        }
        val released = FloatKeepAliveBackgroundPolicy.releasedPackages(exemptedPackages.keys, stillFloating)
        released.forEach { pkg ->
            exemptedPackages.remove(pkg)
            val ok = runCatching { deviceIdleCall("removePowerSaveWhitelistApp", pkg) }.getOrDefault(false)
            if (ok) {
                ModuleLog.info("FLOAT_KEEP_ALIVE_EXEMPT_OFF_" + pkg)
            } else {
                ModuleLog.warn("FLOAT_KEEP_ALIVE_EXEMPT_OFF_FAILED_" + pkg)
            }
            hansCustomWhite(pkg, false)
        }
        if (exemptedPackages.isNotEmpty()) scheduleExemptSweep()
    }

    private fun deviceIdleCall(method: String, pkg: String): Boolean {
        val iface = deviceIdleController() ?: return false
        val m = iface.javaClass.getMethod(method, String::class.java)
        m.invoke(iface, pkg)
        return true
    }

    private fun deviceIdleController(): Any? {
        deviceIdleControllerCache?.let { return it }
        val binder =
            Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "deviceidle") as? android.os.IBinder ?: return null
        val stub = Class.forName("android.os.IDeviceIdleController\$Stub")
        val iface =
            stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
                ?: return null
        deviceIdleControllerCache = iface
        return iface
    }

    /** 把包名加入或移出 Hans 的自定义白名单；接口不可用时静默跳过。 */
    private fun hansCustomWhite(pkg: String, add: Boolean) {
        resolveHans()
        val method = (if (add) hansAddMethod else hansRemoveMethod) ?: return
        val getInstance = hansInstanceMethod ?: return
        val instance = runCatching { getInstance.invoke(null) }.getOrNull() ?: return
        val value = if (method.parameterTypes[0].isArray) arrayOf(pkg) else arrayListOf(pkg)
        runCatching { method.invoke(instance, value) }
            .onSuccess { ModuleLog.info("FLOAT_KEEP_ALIVE_HANS_WHITE_" + (if (add) "+" else "-") + pkg) }
            .onFailure { ModuleLog.warn("FLOAT_KEEP_ALIVE_HANS_WHITE_FAILED_" + pkg, it) }
    }

    /** 按名字找单参重载：签名随 ROM 版本变化，参数是集合或 String[] 都接受，集合优先。 */
    private fun findHansWhiteMethod(type: Class<*>, name: String): Method? {
        val candidates =
            (type.methods.asList() + type.declaredMethods.asList())
                .filter { it.name == name && it.parameterCount == 1 }
        val method =
            candidates.firstOrNull { FloatKeepAliveBackgroundPolicy.acceptsCollection(it.parameterTypes[0]) }
                ?: candidates.firstOrNull {
                    FloatKeepAliveBackgroundPolicy.acceptsStringArray(it.parameterTypes[0])
                }
        return method?.apply { isAccessible = true }
    }

    private companion object {
        /** 复查豁免的时间间隔（毫秒）。 */
        const val EXEMPT_SWEEP_MS = 60_000L

        /** ColorOS 的 Hans 冻结管理器：贴边期间要挂它的自定义白名单，息屏才不会被冻结。 */
        const val HANS_MANAGER_CLASS = "com.android.server.am.OplusHansManager"
    }
}
