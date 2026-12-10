package io.github.hoerire.free.hook

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * 少数几个"看原图标认不出来"的通知，用手绘字形顶上（24×24 网格，纯几何图元 + 贝塞尔）。
 *
 * - 短信：ColorOS 给的图标是"绿底板 + 两个浅色气泡"，抠掉底板只剩前气泡，画个标准气泡更清楚；
 * - 未接来电：这个通知的图标是**电话本应用的图标**（com.android.contacts），剪影出来是个"人像"，
 *   跟电话没关系，所以按通知的 category/tag/channel 识别后换成听筒；
 * - 美团外卖：原生图标是"黄底 + 袋鼠头"，像素抠图把整块黄底留下、耳朵糊成一团"鱼形"，
 *   直接按原图标手绘袋鼠头（两只长耳 + 眼睛/鼻头/嘴的负空间）；
 * - 一加社区：原生图标是"红底 + 白色数字 1"，抠图后只剩一个数字，认不出是哪个应用，
 *   改画 OnePlus 的「1+」标记。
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

    /** 美团外卖：主应用与外卖独立安装都用同一套图标。 */
    private val MEITUAN_PACKAGES: Set<String> =
        setOf(
            "com.sankuai.meituan",
            "com.sankuai.meituan.takeoutnew",
        )

    /** 一加社区：老版本包名是 com.oneplus.community，一并兜住。 */
    private val ONEPLUS_COMMUNITY_PACKAGES: Set<String> =
        setOf(
            "com.oneplus.member",
            "com.oneplus.community",
        )

    private var chatPath: Path? = null
    private var phonePath: Path? = null
    private var meituanPath: Path? = null
    private var oneplusCommunityPath: Path? = null

    /**
     * @param category 通知 category（未接来电 = missed_call）
     * @param tag     通知 tag（ColorOS 是 MissedCallNotifierImplExt）
     * @param channel 通知 channel id（ColorOS 是 contacts_missed_call_notification_channel_id）
     */
    fun pathFor(pkg: String?, category: String?, tag: String?, channel: String?): Path? {
        if (isMissedCall(category, tag, channel)) return phone()
        if (pkg != null && pkg in SMS_PACKAGES) return chat()
        if (pkg != null && pkg in MEITUAN_PACKAGES) return meituan()
        if (pkg != null && pkg in ONEPLUS_COMMUNITY_PACKAGES) return oneplusCommunity()
        return null
    }

    private fun isMissedCall(category: String?, tag: String?, channel: String?): Boolean {
        if (category == "missed_call") return true
        val haystack =
            ((tag ?: "") + " " + (channel ?: "")).lowercase()
        return haystack.contains("missedcall") || haystack.contains("missed_call")
    }

    /**
     * 把字形画进画布：按**图形自身包围盒**缩放到画布的 92%，和自动取图那条链路的
     * 视觉尺寸对齐（否则手绘图形会明显偏小，见 r90 的实测）。
     */
    fun render(path: Path, color: Int, canvas: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(canvas, canvas, Bitmap.Config.ARGB_8888)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (bounds.width() <= 0f || bounds.height() <= 0f) return bitmap
        val target = Canvas(bitmap)
        val scale = canvas * 0.92f / maxOf(bounds.width(), bounds.height())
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
     * 美团外卖：袋鼠头。两只长耳（各向外倾一点）+ 圆角脸 + 右侧口鼻的鼓包，
     * 眼睛、鼻头、嘴角用 [Path.Op.DIFFERENCE] 抠成负空间。
     *
     * 耳朵用圆角矩形旋转得到：直接画贝塞尔轮廓在 24 网格上很容易把两只耳朵
     * 画成一坨，旋转后的胶囊既能控制倾角，也保证圆头不糊。
     */
    private fun meituan(): Path {
        meituanPath?.let { return it }
        val path = Path()
        path.addPath(capsule(RectF(3.4f, 1.4f, 8.7f, 15.8f), 2.65f, -9f, 6.0f, 13.6f))
        path.addPath(capsule(RectF(11.0f, 1.7f, 17.9f, 16.8f), 3.45f, 8f, 14.6f, 14.2f))
        val head = Path()
        head.addRoundRect(RectF(2.0f, 12.0f, 23.2f, 24.0f), 7.6f, 6.8f, Path.Direction.CW)
        path.op(head, Path.Op.UNION)
        // 右侧口鼻的鼓包：袋鼠脸不是个方盒子，右边要圆出来一块。
        val muzzle = Path()
        muzzle.addOval(RectF(16.4f, 10.8f, 23.4f, 21.0f), Path.Direction.CW)
        path.op(muzzle, Path.Op.UNION)

        val eye = Path()
        eye.addOval(RectF(8.6f, 13.0f, 11.8f, 17.1f), Path.Direction.CW)
        eye.transform(Matrix().apply { setRotate(-6f, 10.2f, 15.0f) })
        val nose = Path()
        nose.addOval(RectF(17.5f, 14.5f, 22.5f, 20.5f), Path.Direction.CW)
        nose.transform(Matrix().apply { setRotate(-12f, 20.0f, 17.5f) })
        val smile = Path()
        smile.moveTo(10.3f, 18.5f)
        smile.cubicTo(11.5f, 19.9f, 13.9f, 19.8f, 15.0f, 18.3f)
        smile.lineTo(14.4f, 17.9f)
        smile.cubicTo(13.4f, 18.9f, 11.8f, 19.0f, 10.9f, 18.0f)
        smile.close()
        val holes = Path()
        holes.addPath(eye)
        holes.addPath(nose)
        holes.addPath(smile)
        path.op(holes, Path.Op.DIFFERENCE)
        meituanPath = path
        return path
    }

    /**
     * 一加社区：OnePlus 的「1+」标记。
     *
     * 原生图标是红底 + 白色 1，抠图只剩一个数字，和系统里的"数字角标"分不开；
     * 画成 1 与加号的组合，既保留原图标里的 1，又带上品牌识别。
     */
    private fun oneplusCommunity(): Path {
        oneplusCommunityPath?.let { return it }
        val path = Path()
        path.moveTo(5.6f, 8.4f)
        path.lineTo(8.4f, 6.0f)
        path.lineTo(11.0f, 6.0f)
        path.lineTo(11.0f, 20.0f)
        path.lineTo(8.0f, 20.0f)
        path.lineTo(8.0f, 9.6f)
        path.close()
        val plus = Path()
        plus.addRect(RectF(16.9f, 9.8f, 19.5f, 16.6f), Path.Direction.CW)
        plus.addRect(RectF(15.1f, 11.9f, 21.3f, 14.5f), Path.Direction.CW)
        path.op(plus, Path.Op.UNION)
        oneplusCommunityPath = path
        return path
    }

    /** 竖直圆角胶囊，绕 [pivotX], [pivotY] 旋转 [degrees] 度。 */
    private fun capsule(
        rect: RectF,
        radius: Float,
        degrees: Float,
        pivotX: Float,
        pivotY: Float,
    ): Path {
        val path = Path()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        path.transform(Matrix().apply { setRotate(degrees, pivotX, pivotY) })
        return path
    }
}
