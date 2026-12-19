package io.github.hoerire.free.hook

import android.graphics.Bitmap
import android.graphics.Path
import io.github.hoerire.free.logic.NotificationIconOverrideGlyphData
import io.github.hoerire.free.logic.NotificationIconOverrideRules
import io.github.hoerire.free.logic.NotificationIconOverrideSelection
import io.github.hoerire.free.logic.NotificationIconOverrideTracedData

/**
 * 通知图标按包名替换字形的入口：按通知的包名与 category / tag / channel 选出手绘或描摹字形，
 * 并把字形绘制成位图；没有命中时交给自动链路。
 *
 * 选择规则（未接来电 → 手绘登记表 → 描摹数据表 → 软件更新）在 logic/NotificationIconOverrideRules，
 * 手绘字形的 Path 构造在 hook/NotificationIconOverrideGlyphPaths，位图化在
 * hook/NotificationIconOverrideRenderer。本对象的函数名与签名是对外约定，
 * 调用方为 [NotificationIconMonoAppIconRenderer]。
 *
 * 只有自动链路认不出来的应用才登记字形。美团这类「白底 + 彩色图案」的图标，自动链路的
 * 浅色底分割就能拿到完整剪影（见 io.github.hoerire.free.logic.MonoIconLogic.extractFlatBackgroundMask），
 * 不按包名登记；其余未登记的应用一律走 [NotificationIconMonoAppIconRenderer] 的多层取图。
 */
internal object NotificationIconOverrides {
    /**
     * Nano 光学标定因子（A 方案）：描摹的「R」是实心粗体字形，按满盒高度对齐会比
     * 相邻带内边距的原生图标光学显大；仅把 Nano 的墨迹缩到 drawing box 的约 85%，
     * 与描边邻图标光学齐平。其它包传 opticalScale=1 保持满盒不变。
     */
    const val NANO_OPTICAL_SCALE = 0.85f

    /**
     * 按通知与包名选择手绘 / 描摹字形；没有命中返回 null。
     *
     * 未接来电、软件更新用通知元数据识别；调用方没有 StatusBarNotification 时传 null，
     * 此时只按 pkg 匹配包名表。
     *
     * @param pkg      通知所属应用包名
     * @param category 通知 category（未接来电 = missed_call）
     * @param tag      通知 tag（ColorOS 是 MissedCallNotifierImplExt）
     * @param channel  通知 channel id（ColorOS 是 contacts_missed_call_notification_channel_id）
     */
    fun pathFor(pkg: String?, category: String?, tag: String?, channel: String?): Path? =
        when (val selection = NotificationIconOverrideRules.select(pkg, category, tag, channel)) {
            is NotificationIconOverrideSelection.HandDrawn ->
                NotificationIconOverrideGlyphPaths.pathOf(selection.glyph)
            is NotificationIconOverrideSelection.Traced -> traced(selection.data)
            NotificationIconOverrideSelection.None -> null
        }

    /**
     * 该包名是否走描摹字形（EVEN_ODD 挖空）。
     *
     * 暗色页面下这类字形的内部孔会被 [render] 填实；手绘字形（用 Path.Op.DIFFERENCE
     * 表达眼睛 / 刻度等细节）不受影响，亮色页面仍按 EVEN_ODD 渲染。
     */
    fun isTracedGlyph(pkg: String?): Boolean = NotificationIconOverrideRules.isTracedGlyph(pkg)

    /** 供纯 JVM 单测校验描摹字形数据（只读字符串，不构造 [Path]）。 */
    internal fun tracedGlyphData(pkg: String?): String? =
        pkg?.let { NotificationIconOverrideGlyphData.TRACED_GLYPHS[it] }

    /**
     * 该包名是否在按包名登记的手绘 / 描摹 / 软件更新字形表里。
     *
     * 只查字符串集合，不构造 [Path]，也不看通知的 category / tag / channel，
     * 供纯 JVM 单测验证包名表，以及调用方按包名判断是否有 override。
     */
    fun hasPackageOverride(pkg: String?): Boolean =
        NotificationIconOverrideRules.hasPackageOverride(pkg)

    /** 把字形画进位图，缩放与填孔规则见 [NotificationIconOverrideRenderer.render]。 */
    fun render(
        path: Path,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        fillEnclosedHoles: Boolean = false,
        opticalScale: Float = 1f,
    ): Bitmap =
        NotificationIconOverrideRenderer.render(
            path,
            color,
            canvas,
            targetHeight,
            fillEnclosedHoles,
            opticalScale,
        )

    /**
     * 描摹数据串 → Path：每个环 moveTo 首点、lineTo 其余点后 close，填充规则 EVEN_ODD。
     * 数据串里没有任何成环的坐标时返回 null，调用方按「没有命中」继续走自动链路。
     */
    private fun traced(data: String): Path? {
        val loops = NotificationIconOverrideTracedData.loops(data)
        if (loops.isEmpty()) return null
        val path = Path()
        path.fillType = Path.FillType.EVEN_ODD
        for (points in loops) {
            path.moveTo(points.first().first, points.first().second)
            for (i in 1 until points.size) path.lineTo(points[i].first, points[i].second)
            path.close()
        }
        return path
    }
}
