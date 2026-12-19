package io.github.hoerire.free.hook

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import io.github.hoerire.free.config.ModulePreferences
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.hoerire.free.runtime.ProcessConfiguration
import io.github.hoerire.free.runtime.OemReflection

/**
 * system_server 侧的「即将休眠」检测，供常亮建议使用。
 *
 * `PowerManagerService` 每次重算用户活动汇总时会给出屏幕所处的阶段：
 * 仅 DIMMED 位（2）或汇总为 0，表示屏幕正在变暗、即将休眠。此处将结论写入
 * [ModulePreferences.KEY_PRE_SLEEP_ARMED]；SystemUI 侧轮询该标志后弹出「保持常亮」气泡。
 *
 * 两条约束：
 * 1. 钩子运行于 PowerManagerService 的持锁路径，函数内不执行 binder 调用，
 *    写入一律交主线程；
 * 2. 仅在取值变化时写入一次 `Settings.Global`，避免用户每次触摸都写入设置。
 */
internal class PreSleepDetectionHook(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())

    /** 已落盘值的进程内镜像；[ARMED_UNRECORDED] 表示镜像不可信，下一次判定必须重新写一次。 */
    @Volatile
    private var lastArmed = ARMED_UNRECORDED

    /** 上一次判定时「常亮建议」是否处于开启状态：翻转时 [lastArmed] 必须作废，见 [detect]。 */
    @Volatile
    private var lastWatching = false

    fun install(classLoader: ClassLoader) {
        val powerClass =
            runCatching {
                Class.forName("com.android.server.power.PowerManagerService", false, classLoader)
            }.getOrNull()
        if (powerClass == null) {
            logger(Log.INFO, "PRESLEEP_HOOKS_NONE", null)
            return
        }
        val methods =
            powerClass.declaredMethods.filter {
                it.name == "updateUserActivitySummaryLocked" &&
                    it.parameterTypes.any { type -> type == Long::class.javaPrimitiveType }
            }
        if (methods.isEmpty()) {
            logger(Log.INFO, "PRESLEEP_HOOKS_NONE", null)
            return
        }
        methods.forEachIndexed { index, method ->
            method.apply { isAccessible = true }
            module
                .hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.presleep.$index")
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    runCatching { detect(hookCall.thisObject) }
                    proceeded
                }
        }
        logger(Log.INFO, "PRESLEEP_HOOKS_" + methods.size, null)
        // 上一轮进程留下的标志是不准的，启动即清一次。
        handler.post { write(0) }
    }

    private fun detect(service: Any?) {
        val snapshot = configuration.snapshot
        val watching = snapshot.suggestionsActive && snapshot.suggestionKeepAwake
        // 开关状态翻转时作废镜像（置为「未记录」）：展示端 setEnabled 与灭屏均会将
        // KEY_PRE_SLEEP_ARMED 置 0，注入侧收不到该次写入。若镜像保持旧值，
        // 重新开启后的首次变暗会因 armed == lastArmed 提前返回，本轮状态不再落盘。
        // 关闭期间仅作废镜像、不写 Settings；置 0 仍由展示端单向负责。
        if (!watching || !lastWatching) lastArmed = ARMED_UNRECORDED
        lastWatching = watching
        if (!watching) return
        val armed = if (isDimOrSleepImminent(service)) 1 else 0
        if (armed == lastArmed) return
        probe(service, armed)
        handler.post { write(armed) }
    }

    /**
     * 诊断：把判定所看到的原始信号打出来。
     *
     * 走 DEBUG 通道（不受 `info` 的按 code 去重影响），仅在取值翻转时输出，
     * 每次翻转一行。播放视频时屏幕本不应休眠（应用持有 `FLAG_KEEP_SCREEN_ON`）；
     * 若此时仍判定为「即将休眠」，该行将显示具体出错的字段。
     */
    private fun probe(service: Any?, armed: Int) {
        runCatching {
            val legacy = OemReflection.readField(service, "mUserActivitySummary")
            val stayOn = OemReflection.readField(service, "mStayOn")
            val override =
                OemReflection.readField(service, "mUserActivityTimeoutOverrideFromWindowManager")
            val groups =
                powerGroupsOf(service).map { group ->
                    val wakefulness = OemReflection.readField(group, "mWakefulness")
                    val summary = OemReflection.readField(group, "mUserActivitySummary")
                    val timeout = OemReflection.readField(group, "mScreenOffTimeout")
                    "w" + wakefulness + "s" + summary + "t" + timeout
                }
            logger(
                Log.DEBUG,
                "PRESLEEP_PROBE_arm" + armed + "_legacy[" + legacy + "]_groups" + groups +
                    "_stayOn" + stayOn + "_ovr" + override,
                null,
            )
        }
    }

    /**
     * 屏幕是否正处在「变暗 / 即将息屏」。
     *
     * 两个来源都要看：
     * - Android 16 起将用户活动汇总移入 `PowerGroup`（PSM 上仅有 `mPowerGroups`），
     *   旧版本才在 `PowerManagerService` 上直接持有 `mUserActivitySummary`；
     * - 汇总值：BRIGHT=1，DIMMED=2，0 表示没有可继续的屏幕状态（即将息屏）。
     *   还须确认该组的 wakefulness 为 AWAKE，否则息屏后汇总同为 0，会误判。
     */
    private fun isDimOrSleepImminent(service: Any?): Boolean {
        (OemReflection.readField(service, "mUserActivitySummary") as? Int)?.let { summary ->
            return (summary and DIMMED_BIT) != 0 || summary == 0
        }
        for (group in powerGroupsOf(service)) {
            val wakefulness = OemReflection.readField(group, "mWakefulness") as? Int
            if (wakefulness != WAKEFULNESS_AWAKE) continue
            val summary = OemReflection.readField(group, "mUserActivitySummary") as? Int ?: continue
            if ((summary and DIMMED_BIT) != 0 || summary == 0) return true
        }
        return false
    }

    /** `mPowerGroups` 是 `SparseArray<PowerGroup>`，反射取一遍值。 */
    private fun powerGroupsOf(service: Any?): List<Any?> {
        val raw = OemReflection.readField(service, "mPowerGroups") ?: return emptyList()
        return when (raw) {
            is Map<*, *> -> raw.values.filterNotNull()
            is Iterable<*> -> raw.filterNotNull()
            is Array<*> -> raw.filterNotNull()
            else -> sparseArrayValues(raw)
        }
    }

    private fun sparseArrayValues(array: Any): List<Any?> =
        runCatching {
            val size = array.javaClass.getMethod("size").invoke(array) as Int
            val valueAt = array.javaClass.getMethod("valueAt", Int::class.javaPrimitiveType!!)
            (0 until size).mapNotNull { index -> valueAt.invoke(array, index) }
        }.getOrDefault(emptyList())

    private fun write(armed: Int) {
        val context = systemContext() ?: return
        val resolver = context.contentResolver
        runCatching {
            val current =
                Settings.Global.getInt(
                    resolver,
                    ModulePreferences.KEY_PRE_SLEEP_ARMED,
                    0,
                )
            if (current != armed) {
                Settings.Global.putInt(
                    resolver,
                    ModulePreferences.KEY_PRE_SLEEP_ARMED,
                    armed,
                )
            }
            lastArmed = armed
        }.onFailure { logger(Log.WARN, "PRESLEEP_WRITE_FAILED", it) }
    }

    /** system_server 里没有现成 Context，ActivityThread 的系统上下文是唯一稳定来源。 */
    private fun systemContext(): Context? = OemReflection.systemContext()

    private companion object {
        /** 「未记录」：与 0/1 都不同，保证开关翻转后的第一次判定一定写入。 */
        const val ARMED_UNRECORDED = Int.MIN_VALUE

        /** 用户活动汇总里的 DIMMED 位。 */
        const val DIMMED_BIT = 2

        /** 亮屏唤醒态：PowerManagerInternal.WAKEFULNESS_AWAKE */
        const val WAKEFULNESS_AWAKE = 1
    }
}
