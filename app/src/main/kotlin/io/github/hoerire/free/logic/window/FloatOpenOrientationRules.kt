package io.github.hoerire.free.logic.window

/**
 * 贴边浮标 / 灵动窗口打开横屏应用时的屏幕方向修正规则（纯逻辑，不读系统状态）。
 *
 * 背景：横屏应用收成贴边浮标后，系统会先跟随新前台（桌面）把显示转回竖屏，任务
 * configuration 也随之变成竖屏。若贴边浮标信息里的 appOrientation 取到了这个已转竖屏的
 * configuration，点开浮标 / 灵动窗口卡片时系统会按竖屏重算小窗 bounds，横屏应用就停在竖屏。
 * 修正原则：优先采用目标 Activity 自身请求的方向（运行时 requestedOrientation / 静态声明），
 * 其次采用回桌面前记下的方向，再退到任务最近一次收到的配置 / 当前配置 / bounds；只把
 * 明确横屏或明确竖屏的请求归一成 ActivityInfo 的 LANDSCAPE(0) / PORTRAIT(1)，其余保持原样。
 */
internal object FloatOpenOrientationRules {
    /** ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE。 */
    const val LANDSCAPE = 0

    /** ActivityInfo.SCREEN_ORIENTATION_PORTRAIT。 */
    const val PORTRAIT = 1

    /** 回桌面前记下的方向仅在这一次收窗里可信的时长（毫秒）。 */
    const val REMEMBERED_TTL_MS = 30_000L

    const val SOURCE_REQUESTED = "requested"
    const val SOURCE_REMEMBERED = "remembered"
    const val SOURCE_DECLARED = "declared"
    const val SOURCE_LAST_REPORTED = "lastReported"
    const val SOURCE_CONFIGURATION = "config"
    const val SOURCE_BOUNDS = "bounds"
    const val SOURCE_CURRENT = "current"
    const val SOURCE_NONE = "none"

    /** 明确请求横屏的 ActivityInfo.screenOrientation：LANDSCAPE / SENSOR_LANDSCAPE / REVERSE_LANDSCAPE / USER_LANDSCAPE。 */
    private val LANDSCAPE_REQUESTS = setOf(0, 6, 8, 11)

    /** 明确请求竖屏的 ActivityInfo.screenOrientation：PORTRAIT / SENSOR_PORTRAIT / REVERSE_PORTRAIT。 */
    private val PORTRAIT_REQUESTS = setOf(1, 7, 9)

    /** 选定的方向与来源；方向为 null 表示无法判断，保持系统默认行为。 */
    class Choice(val orientation: Int?, val source: String)

    /**
     * 把 ActivityInfo.screenOrientation 归一成 LANDSCAPE / PORTRAIT。
     * UNSPECIFIED、USER、BEHIND、SENSOR、NOSENSOR、FULL_SENSOR、LOCKED 等无法确定固定方向的值返回 null。
     */
    fun canonicalOrientation(screenOrientation: Int?): Int? {
        val value = screenOrientation ?: return null
        return when (value) {
            in LANDSCAPE_REQUESTS -> LANDSCAPE
            in PORTRAIT_REQUESTS -> PORTRAIT
            else -> null
        }
    }

    /** Configuration.orientation（1 竖屏、2 横屏）换成 LANDSCAPE / PORTRAIT；其余返回 null。 */
    fun ofConfiguration(configurationOrientation: Int?): Int? =
        when (configurationOrientation) {
            2 -> LANDSCAPE
            1 -> PORTRAIT
            else -> null
        }

    /** 按任务 bounds 的横竖定方向；宽高任一不大于 0 时返回 null。 */
    fun ofBounds(widthPx: Int, heightPx: Int): Int? {
        if (widthPx <= 0 || heightPx <= 0) return null
        return if (widthPx > heightPx) LANDSCAPE else PORTRAIT
    }

    /**
     * 按优先级定方向：目标 Activity 请求方向 → 回桌面前记住的方向 → Activity 声明方向 →
     * 最近一次上报给应用的配置 → 当前任务配置 → bounds 横竖 → 现有浮标信息里的方向。
     *
     * @param requested 目标 Activity 运行时 requestedOrientation / overrideOrientation 原始值。
     * @param remembered 回桌面前记下的方向（LANDSCAPE / PORTRAIT，或 null）。
     * @param declared 目标 ActivityInfo.screenOrientation 原始值。
     * @param lastReported 目标 Activity 最近一次上报配置的 orientation 原始值（1 竖 / 2 横）。
     * @param configuration 任务当前 configuration.orientation 原始值（1 竖 / 2 横）。
     * @param bounds 任务当前 bounds 换算的方向（LANDSCAPE / PORTRAIT，或 null）。
     * @param current 浮标信息里现有的 appOrientation。
     */
    fun resolve(
        requested: Int? = null,
        remembered: Int? = null,
        declared: Int? = null,
        lastReported: Int? = null,
        configuration: Int? = null,
        bounds: Int? = null,
        current: Int? = null,
    ): Choice {
        canonicalOrientation(requested)?.let { return Choice(it, SOURCE_REQUESTED) }
        remembered?.takeIf { it == LANDSCAPE || it == PORTRAIT }?.let {
            return Choice(it, SOURCE_REMEMBERED)
        }
        canonicalOrientation(declared)?.let { return Choice(it, SOURCE_DECLARED) }
        ofConfiguration(lastReported)?.let { return Choice(it, SOURCE_LAST_REPORTED) }
        ofConfiguration(configuration)?.let { return Choice(it, SOURCE_CONFIGURATION) }
        bounds?.takeIf { it == LANDSCAPE || it == PORTRAIT }?.let {
            return Choice(it, SOURCE_BOUNDS)
        }
        canonicalOrientation(current)?.let { return Choice(it, SOURCE_CURRENT) }
        return Choice(null, SOURCE_NONE)
    }

    /** 现有 appOrientation 与解析结果不同且解析结果有效时才需要改写。 */
    fun shouldRewrite(current: Int?, resolved: Int?): Boolean =
        resolved != null && (resolved == LANDSCAPE || resolved == PORTRAIT) && resolved != current
}

/**
 * 手动贴边回桌面前记下的方向：按任务号保存，带有效期；只保存 LANDSCAPE / PORTRAIT。
 * 线程安全：轻击横条请求在 system_server 主线程 / binder 线程记录，收窗与打开时读取。
 */
internal class FloatOpenOrientationMemory(
    private val ttlMs: Long = FloatOpenOrientationRules.REMEMBERED_TTL_MS,
) {
    private data class Entry(
        val packageName: String?,
        val orientation: Int,
        val atMs: Long,
    )

    private val lock = Any()
    private val entries = HashMap<Int, Entry>()

    fun remember(taskId: Int, packageName: String?, orientation: Int?, nowMs: Long) {
        if (taskId <= 0 || orientation == null) return
        if (orientation != FloatOpenOrientationRules.LANDSCAPE &&
            orientation != FloatOpenOrientationRules.PORTRAIT
        ) {
            return
        }
        synchronized(lock) {
            prune(nowMs)
            entries[taskId] = Entry(packageName, orientation, nowMs)
        }
    }

    fun lookup(taskId: Int, packageName: String?, nowMs: Long): Int? {
        if (taskId <= 0) return null
        synchronized(lock) {
            val entry = entries[taskId] ?: return null
            if (nowMs - entry.atMs !in 0L..ttlMs) {
                entries.remove(taskId)
                return null
            }
            if (!packageName.isNullOrEmpty() &&
                !entry.packageName.isNullOrEmpty() &&
                entry.packageName != packageName
            ) {
                return null
            }
            return entry.orientation
        }
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    private fun prune(nowMs: Long) {
        entries.entries.removeIf { nowMs - it.value.atMs !in 0L..ttlMs }
    }
}
