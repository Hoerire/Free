package io.github.hoerire.free.hook

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * 少数几个"看原图标认不出来"的通知，用手绘字形顶上（24×24 网格，纯几何图元 + 贝塞尔）。
 *
 * - 短信：ColorOS 给的图标是"绿底板 + 两个浅色气泡"，抠掉底板只剩前气泡，画个标准气泡更清楚；
 * - 未接来电：这个通知的图标是**电话本应用的图标**（com.android.contacts），剪影出来是个"人像"，
 *   跟电话没关系，所以按通知的 category/tag/channel 识别后换成听筒；
 * - 一加社区：原生图标是"红底 + 白色数字 1"，抠图后只剩一个数字，认不出是哪个应用，
 *   改画 OnePlus 的「1+」标记；
 * - CC 加速器：通知图标就是桌面图标（深色底 + 青色 CC 旋涡 + 发光 + "永久免费"文字），
 *   区域生长会顺着发光把主图案吃掉，只剩文字碎片，改画「CC」两个环；
 * - 软件更新：图标的取图结果在各机型上不一致（有的机型只剩一团像素，认不出是更新），
 *   直接画「17」两个数字，一眼能认出是系统更新通知。
 *
 * 美团这类"白底 + 彩色图案"的图标**不在这里**：自动链路的四角底色分割就能拿到完整剪影
 * （见 [NotificationIconMonoHook.flatBackgroundMask]），不必按包名写死。
 *
 * 其余应用一律走 [NotificationIconMonoHook] 的多层取图，不在这里堆图标表。
 */
internal object NotificationIconOverrides {
    private val SMS_PACKAGES: Set<String> =
        setOf(
            "com.android.mms",
            "com.android.messaging",
            "com.google.android.apps.messaging",
        )

    /** 一加社区：老版本包名是 com.oneplus.community，一并兜住。 */
    private val ONEPLUS_COMMUNITY_PACKAGES: Set<String> =
        setOf(
            "com.oneplus.member",
            "com.oneplus.community",
        )

    /** 高度兜底比例：正常由调用方按状态栏时钟数字的高度传入。 */
    private const val HEIGHT_FILL = 0.78f

    /** CC 加速器。 */
    private val CC_PACKAGES: Set<String> = setOf("cn.ccspeed.hw")

    /**
     * 应用商店：ColorOS 是 com.heytap.market（可可商店），老 OPPO 机型是 com.oppo.market。
     *
     * 原图标是渐变底上的购物袋，抠图后只剩一圈碎边，认不出是商店。
     */
    private val APP_STORE_PACKAGES: Set<String> =
        setOf(
            "com.heytap.market",
            "com.oppo.market",
        )

    /** Scene（com.omarea.vtools）：原图标是「蓝圆底 + 黄齿轮」压在半个机器人脑袋上。 */
    private val SCENE_PACKAGES: Set<String> = setOf("com.omarea.vtools")

    /** 软件更新 / 系统升级：不同机型包名不同，三个都兜住（channel/tag 里带 ota 的也算）。 */
    private val SOFTWARE_UPDATE_PACKAGES: Set<String> =
        setOf(
            "com.oplus.ota",
            "com.oplus.romupdate",
            "com.oplus.cota",
        )

    private var chatPath: Path? = null
    private var phonePath: Path? = null
    private var oneplusCommunityPath: Path? = null
    private var ccPath: Path? = null
    private var softwareUpdatePath: Path? = null
    private var appStorePath: Path? = null
    private var scenePath: Path? = null

    /**
     * 单色通知的手绘字形登记表：包名集合 → 字形工厂。
     *
     * ## 什么时候才加一条
     * 只有**自动链路认不出来**的应用才加，不是"手绘更好看"就加。自动链路的顺序见
     * [NotificationIconMonoHook.onView]：系统给的图 → adaptive `monochrome`/`foreground` →
     * 通知自带的 `smallIcon`（系统那张图是整块底板时优先）→ 平底色分割 → 区域生长 →
     * 照片式 stencil → 兜底气泡。
     *
     * ## 怎么加（三步）
     * 1. 量图：从应用的 APK 里解出 launcher 图（mipmap 里的 png / webp 都行），
     *    量出各图元的外接框，再除以 `图标边长 / 24` 换成 24×24 网格坐标；
     * 2. 画字形：用 `Path` 的圆 / 圆角矩 / 二次贝塞尔拼，单色剪影，颜色只能靠挖空
     *    （`Path.Op.DIFFERENCE`）表达；坐标系 **y 向下**，别把半圆裁反；
     * 3. 登记：在下面加 `包名集合 to ::字形函数`，对象里加一个 `xxxPath` 缓存字段
     *    （写法照 [appStore]、[scene]）。
     *
     * ## 预览再进包
     * `tmp/icongen/` 下有同一套几何的 Java 预览程序（`BagFinal*.java`、`SceneFinal*.java`），
     * 改完先出预览图，别直接装机试。尺寸由 [render] 按状态栏时钟数字高度对齐，
     * 所以字形坐标不必凑满 24。
     */
    private val GLYPHS: List<Pair<Set<String>, () -> Path>> =
        listOf(
            SMS_PACKAGES to ::chat,
            ONEPLUS_COMMUNITY_PACKAGES to ::oneplusCommunity,
            CC_PACKAGES to ::cc,
            APP_STORE_PACKAGES to ::appStore,
            SCENE_PACKAGES to ::scene,
        )

    /**
     * @param category 通知 category（未接来电 = missed_call）
     * @param tag     通知 tag（ColorOS 是 MissedCallNotifierImplExt）
     * @param channel 通知 channel id（ColorOS 是 contacts_missed_call_notification_channel_id）
     */
    fun pathFor(pkg: String?, category: String?, tag: String?, channel: String?): Path? {
        if (isMissedCall(category, tag, channel)) return phone()
        if (pkg != null) {
            GLYPHS.firstOrNull { pkg in it.first }?.let { return it.second() }
        }
        if (isSoftwareUpdate(pkg, category, tag, channel)) return softwareUpdate()
        return null
    }

    private fun isMissedCall(category: String?, tag: String?, channel: String?): Boolean {
        if (category == "missed_call") return true
        val haystack =
            ((tag ?: "") + " " + (channel ?: "")).lowercase()
        return haystack.contains("missedcall") || haystack.contains("missed_call")
    }

    /**
     * 把字形画进画布：按**图形自身包围盒**缩放到画布的 92%；
     * 高度由调用方传入（与状态栏时钟数字对齐），缺省时按 [HEIGHT_FILL] 兜底。
     */
    fun render(path: Path, color: Int, canvas: Int, targetHeight: Int = 0): Bitmap {
        val bitmap = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (bounds.width() <= 0f || bounds.height() <= 0f) return bitmap
        val target = Canvas(bitmap)
        val heightPx = if (targetHeight > 0) targetHeight.toFloat() else canvas * HEIGHT_FILL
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
        return bitmap
    }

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
     * CC 加速器：直接描摹官方图标的标记（不是手摆的形状）。
     *
     * 数据来源 mipmap-xxhdpi/ic_launcher.png（144px）：取青色标记 → 1px 闭运算把飘带
     * 渐变处的细缝接上 → Moore 轮廓跟踪 → RDP 抽稀 → 三点平滑三轮 → 按弧长重采样，
     * 再整体除以 6 换算到 24 网格。两条轮廓分别是「左 C + 飘带」和「右 C + 尾巴」。
     * 要重描：重跑描摹脚本覆盖 [CC_CONTOURS] 即可，不用动下面的函数。
     */
    private fun cc(): Path {
        ccPath?.let { return it }
        val path = Path()
        for (contour in CC_CONTOURS) {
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

    private val CC_CONTOURS: Array<FloatArray> =
        arrayOf(
            floatArrayOf(
                15.50f, 3.92f, 16.10f, 4.03f, 16.12f, 4.42f, 15.65f, 4.82f, 15.13f, 5.16f, 14.60f, 5.48f,
                14.05f, 5.77f, 13.50f, 6.05f, 12.93f, 6.30f, 12.35f, 6.53f, 11.76f, 6.71f, 11.16f, 6.83f,
                10.54f, 6.90f, 9.92f, 6.95f, 9.30f, 6.99f, 8.68f, 7.04f, 8.07f, 7.11f, 7.45f, 7.20f,
                6.85f, 7.34f, 6.28f, 7.58f, 5.77f, 7.93f, 5.35f, 8.39f, 5.02f, 8.91f, 4.82f, 9.49f,
                4.75f, 10.11f, 4.80f, 10.72f, 4.98f, 11.32f, 5.29f, 11.85f, 5.69f, 12.32f, 6.15f, 12.74f,
                6.66f, 13.09f, 7.23f, 13.34f, 7.84f, 13.43f, 8.46f, 13.37f, 9.07f, 13.28f, 9.69f, 13.29f,
                10.27f, 13.49f, 10.75f, 13.88f, 11.09f, 14.40f, 10.99f, 14.99f, 10.56f, 15.42f, 10.02f, 15.74f,
                9.44f, 15.94f, 8.83f, 16.05f, 8.21f, 16.09f, 7.59f, 16.09f, 6.97f, 16.02f, 6.37f, 15.88f,
                5.80f, 15.64f, 5.25f, 15.35f, 4.73f, 15.01f, 4.24f, 14.63f, 3.78f, 14.22f, 3.34f, 13.79f,
                2.93f, 13.32f, 2.57f, 12.81f, 2.27f, 12.27f, 2.06f, 11.69f, 1.95f, 11.08f, 1.91f, 10.46f,
                1.93f, 9.84f, 2.01f, 9.23f, 2.19f, 8.63f, 2.43f, 8.07f, 2.74f, 7.53f, 3.09f, 7.02f,
                3.49f, 6.54f, 3.92f, 6.09f, 4.37f, 5.67f, 4.86f, 5.29f, 5.38f, 4.95f, 5.94f, 4.68f,
                6.53f, 4.51f, 7.15f, 4.43f, 7.76f, 4.40f, 8.38f, 4.41f, 9.00f, 4.45f, 9.62f, 4.52f,
                10.23f, 4.62f, 10.85f, 4.70f, 11.46f, 4.75f, 12.08f, 4.74f, 12.70f, 4.65f, 12.91f, 4.24f,
                12.94f, 3.76f, 13.53f, 3.59f, 14.15f, 3.49f, 14.76f, 3.41f, 15.38f, 3.34f,
            ),
            floatArrayOf(
                16.12f, 7.79f, 16.63f, 8.12f, 16.86f, 8.68f, 16.58f, 9.21f, 16.03f, 9.49f, 15.43f, 9.61f,
                14.83f, 9.78f, 14.34f, 10.15f, 13.94f, 10.62f, 13.67f, 11.18f, 13.57f, 11.79f, 13.62f, 12.41f,
                13.85f, 12.98f, 14.27f, 13.43f, 14.81f, 13.74f, 15.40f, 13.92f, 16.02f, 13.96f, 16.63f, 13.88f,
                17.22f, 13.68f, 17.75f, 13.37f, 18.21f, 12.95f, 18.65f, 12.52f, 19.14f, 12.13f, 19.66f, 11.81f,
                20.23f, 11.55f, 20.82f, 11.37f, 21.44f, 11.31f, 21.66f, 11.70f, 21.24f, 12.16f, 20.80f, 12.60f,
                20.37f, 13.05f, 19.98f, 13.53f, 19.62f, 14.04f, 19.27f, 14.54f, 18.84f, 15.00f, 18.37f, 15.39f,
                17.84f, 15.72f, 17.27f, 15.95f, 16.65f, 16.03f, 16.04f, 16.00f, 15.42f, 15.91f, 14.82f, 15.75f,
                14.24f, 15.53f, 13.69f, 15.26f, 13.17f, 14.93f, 12.69f, 14.53f, 12.26f, 14.08f, 11.92f, 13.57f,
                11.69f, 12.99f, 11.59f, 12.38f, 11.57f, 11.76f, 11.63f, 11.14f, 11.77f, 10.54f, 12.02f, 9.97f,
                12.34f, 9.44f, 12.71f, 8.95f, 13.15f, 8.51f, 13.65f, 8.15f, 14.21f, 7.88f, 14.81f, 7.71f,
                15.42f, 7.66f,
            ),
        )

    /**
     * 软件更新通知的识别：包名优先，其次看 channel/tag/category 里的关键词。
     *
     * 各机型 OTA 的包名与 channel 都不一样（ColorOS 是 com.oplus.ota，
     * 升级包又可能走 romupdate / cota），只按包名写死一定漏。
     */
    private fun isSoftwareUpdate(
        pkg: String?,
        category: String?,
        tag: String?,
        channel: String?,
    ): Boolean {
        if (pkg != null && pkg in SOFTWARE_UPDATE_PACKAGES) return true
        val haystack = ((tag ?: "") + " " + (channel ?: "") + " " + (category ?: "")).lowercase()
        return haystack.contains("software_update") ||
            haystack.contains("softwareupdate") ||
            haystack.contains("ota_update") ||
            haystack.contains("rom_update")
    }

    /**
     * 软件更新：直接画「17」两个数字。
     *
     * 原图标是「彩底 + 软件包图形」，自动取图在不同机型上结果差别很大：
     * 有的能把图案抠出来，有的只剩一团杂边，用户根本认不出是更新通知。
     * 这里不再尝试抠图，按通知本身的含义画版本数字，小尺寸下也一眼能读。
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
     * 应用商店：照原图标画的手提袋 —— 上窄下宽的包身 + 细而宽的提手 + 四个应用格。
     *
     * 原图标是"绿底 + 拱形提手 + 2×2 四个圆角块"，整体读起来是个手提包。
     * 通知图标走自动抠图只剩一圈碎边，所以这里把整只袋子重画一遍：
     * 包身按实测比例（上沿 6.0–18.0、下沿 4.8–19.2、圆角 2.4），提手粗 0.96、跨 9.2，
     * 四个应用格用挖空表达（缩到 20px 会自然糊掉，不影响袋子轮廓）。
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
     * Scene：半个安卓机器人脑袋 + 上方齿轮。
     *
     * 原图标是「蓝圆底 + 黄齿轮」压在机器人头上；单色下不留圆底（会变成一块实心牌），
     * 齿轮单独画，天线按原图收在身体两侧、接近竖直（外撇只有 1.5 单位）。
     * 头部宽 10.4、高 5.2，眼睛 0.92，比例全部取自原图标（432px 底图除以 18）。
     */
    private fun scene(): Path {
        scenePath?.let { return it }
        val path = head()
        path.op(gear(12f, 11.2f, 1.45f, 1.95f, 6, 0.8f, 0.58f), Path.Op.UNION)
        scenePath = path
        return path
    }

    /** 机器人脑袋：半圆穹顶（下沿 20.1、半径 5.2）+ 天线 + 两个眼睛挖空。 */
    private fun head(): Path {
        val path = Path()
        // 圆心放在下沿 20.1：裁掉下半后留下的是「顶部拱起」的那半个 —— 圆心写 14.9 会反过来。
        path.addCircle(12f, 20.1f, 5.2f, Path.Direction.CW)
        val clip = Path()
        clip.addRect(RectF(6.8f, 14.9f, 17.2f, 20.1f), Path.Direction.CW)
        path.op(clip, Path.Op.INTERSECT)
        // 天线：从穹顶左上/右上斜出，外撇 1.5、长 3.0，粗 0.5。
        for (sign in floatArrayOf(-1f, 1f)) {
            val x0 = 12f + sign * 2.55f
            val y0 = 16.45f
            val x1 = x0 + sign * 1.5f
            val y1 = y0 - 3.0f
            val antenna = archBand(x0, y0, (x0 + x1) / 2f, (y0 + y1) / 2f, x1, y1, 0.25f)
            path.op(antenna, Path.Op.UNION)
        }
        val eyes = Path()
        eyes.addCircle(9.09f, 17.72f, 0.46f, Path.Direction.CW)
        eyes.addCircle(14.92f, 17.72f, 0.46f, Path.Direction.CW)
        path.op(eyes, Path.Op.DIFFERENCE)
        return path
    }

    /** 齿轮：环身 + [teeth] 颗齿（顶端在 [rTip]），中心挖 [rHole]。 */
    private fun gear(
        cx: Float,
        cy: Float,
        rBody: Float,
        rTip: Float,
        teeth: Int,
        toothW: Float,
        rHole: Float,
    ): Path {
        val path = Path()
        path.addCircle(cx, cy, rBody, Path.Direction.CW)
        val tooth = Path()
        tooth.addRect(
            RectF(cx - toothW / 2f, cy - rTip, cx + toothW / 2f, cy - rBody + 0.12f),
            Path.Direction.CW,
        )
        val matrix = android.graphics.Matrix()
        for (i in 0 until teeth) {
            matrix.setRotate(360f / teeth * i, cx, cy)
            val rotated = Path()
            rotated.set(tooth)
            rotated.transform(matrix)
            path.op(rotated, Path.Op.UNION)
        }
        val hole = Path()
        hole.addCircle(cx, cy, rHole, Path.Direction.CW)
        path.op(hole, Path.Op.DIFFERENCE)
        return path
    }

    /**
     * 把一条二次曲线描成等厚、圆头端点的填充带。
     *
     * Android 的 Path 只能填充、不能描边，所以沿曲线采样后按法线向两侧各偏 [half]，
     * 拼成闭合多边形，两端补圆。N 取 24：24 网格下弦高误差远小于 0.1 单位，看不出来。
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
