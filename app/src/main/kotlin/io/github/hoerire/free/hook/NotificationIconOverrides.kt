package io.github.hoerire.free.hook

import android.graphics.Bitmap
import android.graphics.Path
import io.github.hoerire.free.logic.NotificationIconOverrideGlyphData
import io.github.hoerire.free.logic.NotificationIconOverrideRules
import io.github.hoerire.free.logic.NotificationIconOverrideSelection
import io.github.hoerire.free.logic.NotificationIconOverrideTracedData
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import io.github.hoerire.free.logic.MonoIconLogic
import io.github.hoerire.free.logic.NotificationIconOverrideGlyph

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

/**
 * 通知图标字形的位图化：把字形的 Path 按图形自身包围盒缩放、居中画到正方形位图，
 * 暗色页面下把 EVEN_ODD 挖出的内部孔填实。
 */
internal object NotificationIconOverrideRenderer {
    /** 高度兜底比例：正常由调用方按状态栏时钟数字的高度传入。 */
    private const val HEIGHT_FILL = 0.78f

    /**
     * 把字形画进画布：按**图形自身包围盒**高度对齐（高度由调用方传入，与状态栏时钟
     * 数字对齐，缺省时按 [HEIGHT_FILL] 兜底），宽度最多占满画布。
     * [opticalScale] 为光学标定因子：默认 1 保持满盒；Nano 传 NotificationIconOverrides.NANO_OPTICAL_SCALE
     * 把墨迹缩到约 85%，与带内边距的邻图标光学齐平（A 方案，仅 Nano）。
     */
    fun render(
        path: Path,
        color: Int,
        canvas: Int,
        targetHeight: Int = 0,
        fillEnclosedHoles: Boolean = false,
        opticalScale: Float = 1f,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (bounds.width() <= 0f || bounds.height() <= 0f) return bitmap
        val target = Canvas(bitmap)
        // 光学标定（A 方案）：高度对齐目标乘 opticalScale；默认 1 不变，仅 Nano 传 0.85。
        val heightPx = (if (targetHeight > 0) targetHeight.toFloat() else canvas * HEIGHT_FILL) * opticalScale
        // 手绘图形与自动链路同一规则：高度对齐，宽度最多占满画布。
        val scale =
            minOf(
                heightPx / bounds.height(),
                canvas.toFloat() / bounds.width(),
            )
        target.scale(scale, scale)
        target.translate(
            (canvas / scale - bounds.width()) / 2f - bounds.left,
            (canvas / scale - bounds.height()) / 2f - bounds.top,
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        target.drawPath(path, paint)
        if (!fillEnclosedHoles) return bitmap
        // 暗色页面：EVEN_ODD 挖空产生的内部孔填实，外部透明背景保持透明。
        val pixels = IntArray(canvas * canvas)
        bitmap.getPixels(pixels, 0, canvas, 0, 0, canvas, canvas)
        val mask = IntArray(canvas * canvas) { pixels[it] ushr 24 }
        MonoIconLogic.fillEnclosedTransparent(mask, canvas, canvas)
        val colorAlpha = (color ushr 24) and 0xFF
        val rgb = color and 0x00FFFFFF
        val out = IntArray(canvas * canvas)
        for (index in mask.indices) {
            val alpha = mask[index]
            if (alpha <= MonoIconLogic.TRANSPARENT_ALPHA) continue
            out[index] = ((alpha * colorAlpha / 255) shl 24) or rgb
        }
        val filled = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        filled.setPixels(out, 0, canvas, 0, 0, canvas, canvas)
        bitmap.recycle()
        return filled
    }
}

/**
 * 通知图标手绘字形的 Path 构造：每种字形在 24×24 网格上拼成单色剪影，首次使用时构造并缓存。
 *
 * 包名与字形种类的对应关系见 logic/NotificationIconOverrideRules，手写轮廓的坐标见
 * [NotificationIconOverrideGlyphData]。本对象只把几何画成 Path，不做包名判断。
 *
 * 画法约定：
 * - 用 Path 的圆 / 圆角矩形 / 二次贝塞尔拼形，单色剪影；颜色只能靠挖空（`Path.Op.DIFFERENCE`）表达；
 * - 坐标系 y 向下，半圆不可裁反；
 * - 尺寸由 hook/NotificationIconOverrideRenderer 按状态栏时钟数字的高度对齐，字形坐标不必凑满 24。
 *
 * 新增字形的步骤：
 * 1. 量图：从应用的 APK 里解出 launcher 图（mipmap 里的 png / webp），量出各图元的外接框，
 *    再除以「图标边长 / 24」换成 24×24 网格坐标；
 * 2. 画字形：按上述画法约定在本对象加一个构造函数，并加一个对应的 `xxxPath` 缓存字段
 *    （写法同 [appStorePath]）；
 * 3. 登记：在 logic/NotificationIconOverrideRules 的登记表里加「包名集合 → 字形种类」。
 *
 * 字形先经 tmp/icongen/ 下的 Java 预览程序（`BagFinal*.java`，与本文件同一套几何）出预览图，
 * 确认形状后再进包。
 */
internal object NotificationIconOverrideGlyphPaths {
    private var chatPath: Path? = null
    private var phonePath: Path? = null
    private var oneplusCommunityPath: Path? = null
    private var ccPath: Path? = null
    private var softwareUpdatePath: Path? = null
    private var appStorePath: Path? = null
    private var clockPath: Path? = null
    private var taobaoPath: Path? = null
    private var galleryPath: Path? = null
    private var weatherPath: Path? = null
    private var baiduNetdiskPath: Path? = null
    private var securityPermissionPath: Path? = null

    /** 返回 [glyph] 对应的 Path；首次调用构造并缓存，之后的调用返回缓存实例。 */
    fun pathOf(glyph: NotificationIconOverrideGlyph): Path =
        when (glyph) {
            NotificationIconOverrideGlyph.CHAT -> chat()
            NotificationIconOverrideGlyph.PHONE -> phone()
            NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY -> oneplusCommunity()
            NotificationIconOverrideGlyph.CC -> cc()
            NotificationIconOverrideGlyph.SOFTWARE_UPDATE -> softwareUpdate()
            NotificationIconOverrideGlyph.APP_STORE -> appStore()
            NotificationIconOverrideGlyph.CLOCK -> clock()
            NotificationIconOverrideGlyph.GALLERY -> gallery()
            NotificationIconOverrideGlyph.TAOBAO -> taobao()
            NotificationIconOverrideGlyph.BAIDU_NETDISK -> baiduNetdisk()
            NotificationIconOverrideGlyph.WEATHER -> weather()
            NotificationIconOverrideGlyph.SECURITY_PERMISSION -> securityPermission()
        }

    /** 短信：标准气泡，圆角矩形 + 左下尾巴，三个圆点挖空。 */
    private fun chat(): Path {
        chatPath?.let { return it }
        val path = Path()
        path.addRoundRect(RectF(2f, 3f, 22f, 17f), 4.5f, 4.5f, Path.Direction.CW)
        val tail = Path()
        tail.moveTo(6.5f, 16.5f)
        tail.lineTo(6.5f, 22f)
        tail.lineTo(11.5f, 16.5f)
        tail.close()
        path.op(tail, Path.Op.UNION)
        val dots = Path()
        dots.addCircle(8.2f, 9.8f, 1.45f, Path.Direction.CW)
        dots.addCircle(12f, 9.8f, 1.45f, Path.Direction.CW)
        dots.addCircle(15.8f, 9.8f, 1.45f, Path.Direction.CW)
        path.op(dots, Path.Op.DIFFERENCE)
        chatPath = path
        return path
    }

    /** 听筒（斜置）：上下两个圆角盖 + 中间弯柄，电话/未接来电通用。 */
    private fun phone(): Path {
        phonePath?.let { return it }
        val path = Path()
        path.moveTo(6.6f, 12.2f)
        path.cubicTo(4.9f, 9.9f, 4.6f, 7.1f, 5.7f, 5.7f)
        path.cubicTo(6.5f, 4.7f, 7.9f, 4.5f, 9.0f, 5.0f)
        path.lineTo(10.7f, 5.8f)
        path.cubicTo(11.7f, 6.2f, 12.1f, 7.4f, 11.7f, 8.4f)
        path.lineTo(11.0f, 10.1f)
        path.cubicTo(10.8f, 10.6f, 10.9f, 11.1f, 11.3f, 11.5f)
        path.cubicTo(12.2f, 12.4f, 13.2f, 13.1f, 14.3f, 13.6f)
        path.cubicTo(14.8f, 13.8f, 15.4f, 13.8f, 15.9f, 13.4f)
        path.lineTo(17.6f, 12.2f)
        path.cubicTo(18.5f, 11.6f, 19.7f, 11.8f, 20.4f, 12.6f)
        path.lineTo(21.4f, 13.9f)
        path.cubicTo(22.1f, 14.8f, 21.9f, 16.1f, 21.0f, 16.8f)
        path.cubicTo(19.7f, 17.8f, 18.1f, 18.2f, 16.4f, 18.1f)
        path.cubicTo(12.7f, 17.7f, 9.0f, 15.6f, 6.6f, 12.2f)
        path.close()
        phonePath = path
        return path
    }

    /**
     * CC 加速器：按 [NotificationIconOverrideGlyphData.CC_CONTOURS] 逐环连线，
     * 每条轮廓 moveTo 首点、lineTo 其余点后 close。
     */
    private fun cc(): Path {
        ccPath?.let { return it }
        val path = Path()
        for (contour in NotificationIconOverrideGlyphData.CC_CONTOURS) {
            path.moveTo(contour[0], contour[1])
            var i = 2
            while (i + 1 < contour.size) {
                path.lineTo(contour[i], contour[i + 1])
                i += 2
            }
            path.close()
        }
        ccPath = path
        return path
    }

    /**
     * 软件更新：直接画「17」两个数字。
     *
     * 原图标是「彩底 + 软件包图形」，自动取图在不同机型上结果差别很大：有的机型能抠出图案，
     * 有的只剩一团杂边，认不出是更新通知。本实现不做抠图，按通知本身的含义画版本数字，
     * 小尺寸下也能辨认。
     */
    private fun softwareUpdate(): Path {
        softwareUpdatePath?.let { return it }
        val path = Path()
        // 「1」：带旗的 1。旗在左上，竖笔 2.9 单位宽。
        path.moveTo(3.8f, 9.6f)
        path.lineTo(7.2f, 6.4f)
        path.lineTo(10.2f, 6.4f)
        path.lineTo(10.2f, 19.6f)
        path.lineTo(7.3f, 19.6f)
        path.lineTo(7.3f, 10.2f)
        path.close()
        // 「7」：横笔 + 向左下的斜笔，横笔与 1 之间留 1.6 单位间距。
        path.moveTo(11.8f, 6.4f)
        path.lineTo(21.0f, 6.4f)
        path.lineTo(17.2f, 19.6f)
        path.lineTo(14.2f, 19.6f)
        path.lineTo(17.4f, 9.3f)
        path.lineTo(11.8f, 9.3f)
        path.close()
        softwareUpdatePath = path
        return path
    }

    /**
     * 应用商店：照原图标画的手提袋，由上窄下宽的包身、细而宽的提手和四个应用格组成。
     *
     * 原图标是「绿底 + 拱形提手 + 2×2 四个圆角块」，通知图标走自动抠图只剩一圈碎边，
     * 因此把整只袋子重画。包身按原图标量取的比例（上沿 6.0–18.0、下沿 4.8–19.2、圆角 2.4），
     * 提手粗 0.96、跨 9.2，四个应用格用挖空表达（缩到 20px 时自然模糊，不影响袋子轮廓）。
     */
    private fun appStore(): Path {
        appStorePath?.let { return it }
        // 提手：细而宽的拱形，两端落在包口上沿。
        val path = archBand(7.4f, 10.4f, 12f, 1.2f, 16.6f, 10.4f, 0.48f)
        // 包身：上窄下宽，两侧带一点外扩，四角圆。
        val body = Path()
        body.moveTo(6.0f, 10.2f)
        body.lineTo(18.0f, 10.2f)
        body.quadTo(19.2f, 10.2f, 19.6f, 18.2f)
        body.quadTo(19.2f, 20.6f, 16.8f, 20.6f)
        body.lineTo(7.2f, 20.6f)
        body.quadTo(4.8f, 20.6f, 4.4f, 18.2f)
        body.quadTo(4.8f, 10.2f, 6.0f, 10.2f)
        body.close()
        path.op(body, Path.Op.UNION)
        // 四个应用格：与原图标同位置同尺寸，挖空。
        val cells = Path()
        for (cx in floatArrayOf(9.95f, 14.05f)) {
            for (cy in floatArrayOf(13.6f, 16.9f)) {
                cells.addRoundRect(
                    RectF(cx - 1.45f, cy - 1.45f, cx + 1.45f, cy + 1.45f),
                    1.15f,
                    1.15f,
                    Path.Direction.CW,
                )
            }
        }
        path.op(cells, Path.Op.DIFFERENCE)
        appStorePath = path
        return path
    }

    /**
     * 天气：云 + 后面的太阳。
     *
     * 参照原图标：太阳圆盘在云的右上角后面，只露出上半；云由三团 + 圆角底座并成。
     * 两者同色会糊成一团，因此先把云外扩 0.65 再从太阳里扣掉，留一条缝表示「云在太阳前面」。
     */
    private fun weather(): Path {
        weatherPath?.let { return it }
        val cloud = cloudShape(0f)
        val sun = Path()
        sun.addCircle(16.8f, 9.0f, 4.4f, Path.Direction.CW)
        sun.op(cloudShape(0.65f), Path.Op.DIFFERENCE)
        val path = Path()
        path.op(sun, Path.Op.UNION)
        path.op(cloud, Path.Op.UNION)
        weatherPath = path
        return path
    }

    /**
     * 安全隐私（权限管理）：照原图标重画的盾牌 + 钥匙孔。
     *
     * 原图标是蓝底上的细线白盾牌（线宽约 6/213px，换算到 24 网格只有约 1 格），
     * 自动提取后在状态栏 20 多像素下只剩 1px 细线，几乎不可见。本实现按原图比例保留
     * 盾牌外形和中间的圆环 + 竖柄钥匙孔，把线宽统一加粗到约 1.9 格（盾牌外框
     * 外 15.8 × 高 20.2；钥匙孔圆心 (12, 9.5)、外径 3.8 / 内径 1.9），小尺寸下也清楚。
     */
    private fun securityPermission(): Path {
        securityPermissionPath?.let { return it }
        val outer = Path()
        outer.moveTo(12f, 2f)
        outer.lineTo(19f, 3.6f)
        outer.quadTo(19.9f, 3.9f, 19.9f, 5.3f)
        outer.lineTo(19.9f, 14.6f)
        outer.cubicTo(19.9f, 17.2f, 17f, 19.6f, 13.2f, 21.6f)
        outer.quadTo(12f, 22.2f, 10.8f, 21.6f)
        outer.cubicTo(7f, 19.6f, 4.1f, 17.2f, 4.1f, 14.6f)
        outer.lineTo(4.1f, 5.3f)
        outer.quadTo(4.1f, 3.9f, 5f, 3.6f)
        outer.close()
        val inner = Path()
        inner.moveTo(12f, 3.95f)
        inner.lineTo(17.55f, 5.16f)
        inner.quadTo(18f, 5.5f, 18f, 6.2f)
        inner.lineTo(18f, 13.8f)
        inner.cubicTo(18f, 15.8f, 15.6f, 18f, 13.1f, 19.85f)
        inner.quadTo(12f, 20.45f, 10.9f, 19.85f)
        inner.cubicTo(8.4f, 18f, 6f, 15.8f, 6f, 13.8f)
        inner.lineTo(6f, 6.2f)
        inner.quadTo(6f, 5.5f, 6.45f, 5.16f)
        inner.close()
        val shield = Path()
        shield.op(outer, inner, Path.Op.DIFFERENCE)
        val ring = Path()
        ring.addCircle(12f, 9.5f, 3.8f, Path.Direction.CW)
        val hole = Path()
        hole.addCircle(12f, 9.5f, 1.9f, Path.Direction.CW)
        ring.op(hole, Path.Op.DIFFERENCE)
        val stem = Path()
        stem.addRoundRect(RectF(11.05f, 11.4f, 12.95f, 16.6f), 0.95f, 0.95f, Path.Direction.CW)
        ring.op(stem, Path.Op.UNION)
        shield.op(ring, Path.Op.UNION)
        securityPermissionPath = shield
        return shield
    }

    /** 云：三团椭圆 + 圆角底座；[inflate] 用于生成"云外扩一圈"的形状。 */
    private fun cloudShape(inflate: Float): Path {
        val d = inflate
        val path = Path()
        // 左下这一团必须和底板同一条底边（18.6）：多探 1 个单位会在云底留下一个
        // 小尖角，状态栏 24px 下就是"左下角多出来一点点"。
        path.addOval(RectF(4.4f - d, 11.6f - d, 11.4f + d, 18.6f + d), Path.Direction.CW)
        path.addOval(RectF(7.2f - d, 8.6f - d, 16.4f + d, 17.8f + d), Path.Direction.CW)
        path.addOval(RectF(12.2f - d, 8.9f - d, 21.2f + d, 17.9f + d), Path.Direction.CW)
        path.addRoundRect(
            RectF(4.6f - d, 14.0f - d, 19.6f + d, 18.6f + d),
            3.4f + d,
            3.4f + d,
            Path.Direction.CW,
        )
        return path
    }

    /**
     * 相册：相框 + 两座山 + 太阳。
     *
     * 系统通知的图标经状态栏包装后提取失败，因此直接画图形：圆角相框减去内框，留出约 2.4 单位宽的
     * 边框；框内两座山峰，右上角一个太阳。
     */
    private fun gallery(): Path {
        galleryPath?.let { return it }
        val path = Path()
        // 圆角相框：外框减去内框，留出约 2.4 单位宽的边框
        path.addRoundRect(RectF(2f, 3.5f, 22f, 20.5f), 3.2f, 3.2f, Path.Direction.CW)
        val inner = Path()
        inner.addRoundRect(RectF(4.6f, 6.1f, 19.4f, 17.9f), 1.2f, 1.2f, Path.Direction.CW)
        path.op(inner, Path.Op.DIFFERENCE)
        // 两座山峰
        val mountain1 = Path()
        mountain1.moveTo(5.4f, 17.2f)
        mountain1.lineTo(9.7f, 11.3f)
        mountain1.lineTo(13.3f, 17.2f)
        mountain1.close()
        path.op(mountain1, Path.Op.UNION)
        val mountain2 = Path()
        mountain2.moveTo(11.6f, 17.2f)
        mountain2.lineTo(14.9f, 12.8f)
        mountain2.lineTo(18.6f, 17.2f)
        mountain2.close()
        path.op(mountain2, Path.Op.UNION)
        // 右上太阳
        val sun = Path()
        sun.addCircle(16.4f, 9.2f, 1.35f, Path.Direction.CW)
        path.op(sun, Path.Op.UNION)
        galleryPath = path
        return path
    }

    /**
     * 百度网盘：三个环套在一起，右下那个留一道开口（原图标的主体）。
     *
     * 24×24 网格：三个等宽圆环（上、左下、右下）互相咬合；先用 Paint.getFillPath
     * 把描边转成实心轮廓，再从右下挖一道楔形缺口，对应原图标那个开口。
     */
    private fun baiduNetdisk(): Path {
        baiduNetdiskPath?.let { return it }
        val rings = Path()
        rings.addCircle(12.3f, 9.2f, 3.7f, Path.Direction.CW)
        rings.addCircle(7.7f, 14.4f, 3.1f, Path.Direction.CW)
        rings.addCircle(16.5f, 14.6f, 2.9f, Path.Direction.CW)
        val stroke = Paint()
        stroke.style = Paint.Style.STROKE
        stroke.strokeWidth = 2f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        val path = Path()
        stroke.getFillPath(rings, path)
        val gap = Path()
        gap.moveTo(15.2f, 19f)
        gap.lineTo(19.8f, 19f)
        gap.lineTo(18f, 14.6f)
        gap.close()
        path.op(gap, Path.Op.DIFFERENCE)
        baiduNetdiskPath = path
        return path
    }

    /**
     * 淘宝：「淘」字，按 [NotificationIconOverrideGlyphData.TAOBAO_CONTOURS] 逐环连线。
     * 原图标是橙底白「淘」+ 左上黄点，通知里解析不出来，因此直接描字形。
     */
    private fun taobao(): Path {
        taobaoPath?.let { return it }
        val path = Path()
        for (contour in NotificationIconOverrideGlyphData.TAOBAO_CONTOURS) {
            path.moveTo(contour[0], contour[1])
            var i = 2
            while (i + 1 < contour.size) {
                path.lineTo(contour[i], contour[i + 1])
                i += 2
            }
            path.close()
        }
        taobaoPath = path
        return path
    }

    /**
     * 时钟：表圈 + 12 个刻钟 + 时针 / 分针 + 中心点。
     *
     * 参照原图标（Clock.apk 的 ic_launcher_clock.png）：60 个分钟刻度在 24px 下会糊成一片，
     * 本实现保留 12 个刻钟，其中 3 / 6 / 9 / 12 四个正点刻度更长更粗；指针角度也照原图，
     * 时针指向左上（9 点略偏上），分针指向上偏右（约 1:50）。
     */
    private fun clock(): Path {
        clockPath?.let { return it }
        val ring = Path()
        ring.addCircle(12f, 12f, 9.4f, Path.Direction.CW)
        val inner = Path()
        // 表圈：外 9.4 / 内 8.1（粗 1.3）——原版 0.9 在 20px 下太细。
        inner.addCircle(12f, 12f, 8.1f, Path.Direction.CW)
        ring.op(inner, Path.Op.DIFFERENCE)
        for (i in 0 until 12) {
            val major = i % 3 == 0
            ring.op(
                tick(i * 30f, if (major) 7.85f else 7.75f, if (major) 6.3f else 6.8f, if (major) 1.15f else 0.85f),
                Path.Op.UNION,
            )
        }
        ring.op(hand(-4.9f, -1.1f, 1.7f), Path.Op.UNION)
        ring.op(hand(3.6f, -4.0f, 1.4f), Path.Op.UNION)
        val center = Path()
        center.addCircle(12f, 12f, 1.2f, Path.Direction.CW)
        ring.op(center, Path.Op.UNION)
        clockPath = ring
        return ring
    }

    /** 表盘上的一个刻钟：从半径 [r0] 到 [r1] 的粗线（圆头）。角度 0 = 12 点方向，顺时针。 */
    private fun tick(angleDeg: Float, r0: Float, r1: Float, width: Float): Path {
        val a = Math.toRadians(angleDeg.toDouble())
        val sin = kotlin.math.sin(a).toFloat()
        val cos = kotlin.math.cos(a).toFloat()
        val x0 = 12f + sin * r0
        val y0 = 12f - cos * r0
        val x1 = 12f + sin * r1
        val y1 = 12f - cos * r1
        val len = kotlin.math.hypot(x1 - x0, y1 - y0).takeIf { it > 0f } ?: 1f
        val nx = -(y1 - y0) / len * width / 2f
        val ny = (x1 - x0) / len * width / 2f
        val path = Path()
        path.moveTo(x0 - nx, y0 - ny)
        path.lineTo(x1 - nx, y1 - ny)
        path.lineTo(x1 + nx, y1 + ny)
        path.lineTo(x0 + nx, y0 + ny)
        path.close()
        path.addCircle(x0, y0, width / 2f, Path.Direction.CW)
        path.addCircle(x1, y1, width / 2f, Path.Direction.CW)
        return path
    }

    /** 从表心出发的指针：[dx]/[dy] 是尖端相对表心的偏移（24 网格），圆头。 */
    private fun hand(dx: Float, dy: Float, width: Float): Path {
        val len = kotlin.math.hypot(dx, dy).takeIf { it > 0f } ?: 1f
        val nx = -dy / len * width / 2f
        val ny = dx / len * width / 2f
        val path = Path()
        path.moveTo(12f - nx, 12f - ny)
        path.lineTo(12f + dx - nx, 12f + dy - ny)
        path.lineTo(12f + dx + nx, 12f + dy + ny)
        path.lineTo(12f + nx, 12f + ny)
        path.close()
        path.addCircle(12f + dx, 12f + dy, width / 2f, Path.Direction.CW)
        return path
    }

    /**
     * 把一条二次曲线描成等厚、圆头端点的填充带。
     *
     * Android 的 Path 只能填充、不能描边，因此沿曲线采样后按法线向两侧各偏 [half]，
     * 拼成闭合多边形，两端补圆。采样数取 24：24 网格下弦高误差远小于 0.1 单位，视觉上不可分辨。
     */
    private fun archBand(
        p0x: Float,
        p0y: Float,
        cx: Float,
        cy: Float,
        p2x: Float,
        p2y: Float,
        half: Float,
    ): Path {
        val steps = 24
        val xs = FloatArray(steps + 1)
        val ys = FloatArray(steps + 1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val m = 1f - t
            xs[i] = m * m * p0x + 2f * m * t * cx + t * t * p2x
            ys[i] = m * m * p0y + 2f * m * t * cy + t * t * p2y
        }
        fun offset(i: Int, sign: Float): FloatArray {
            val i0 = (i - 1).coerceAtLeast(0)
            val i1 = (i + 1).coerceAtMost(steps)
            val dx = xs[i1] - xs[i0]
            val dy = ys[i1] - ys[i0]
            val len = kotlin.math.hypot(dx, dy).takeIf { it > 0f } ?: 1f
            return floatArrayOf(xs[i] - dy / len * half * sign, ys[i] + dx / len * half * sign)
        }
        val path = Path()
        for (i in 0..steps) {
            val o = offset(i, 1f)
            if (i == 0) path.moveTo(o[0], o[1]) else path.lineTo(o[0], o[1])
        }
        for (i in steps downTo 0) {
            val o = offset(i, -1f)
            path.lineTo(o[0], o[1])
        }
        path.close()
        path.addCircle(xs[0], ys[0], half, Path.Direction.CW)
        path.addCircle(xs[steps], ys[steps], half, Path.Direction.CW)
        return path
    }

    /**
     * 一加社区：OnePlus 的「1+」标记。
     *
     * 原生图标是红底 + 白色 1，抠图只剩一个数字，和系统里的"数字角标"分不开；
     * 画成"带旗的 1 + 右上角上标加号"，既保留原图标里的 1，又带上品牌识别。
     */
    private fun oneplusCommunity(): Path {
        oneplusCommunityPath?.let { return it }
        val path = Path()
        path.moveTo(5.8f, 9.2f)
        path.lineTo(8.6f, 6.4f)
        path.lineTo(11.2f, 6.4f)
        path.lineTo(11.2f, 20.0f)
        path.lineTo(8.2f, 20.0f)
        path.lineTo(8.2f, 10.2f)
        path.close()
        val plus = Path()
        plus.addRect(RectF(16.55f, 6.3f, 18.3f, 10.9f), Path.Direction.CW)
        plus.addRect(RectF(15.7f, 7.75f, 19.15f, 9.45f), Path.Direction.CW)
        path.op(plus, Path.Op.UNION)
        oneplusCommunityPath = path
        return path
    }
}
