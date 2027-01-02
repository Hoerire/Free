package io.github.hoerire.free.ui.component

import io.github.hoerire.free.logic.theme.SystemStyleRules
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.theme.IconPath

/**
 * 自研图标集（统一扁平风）。
 *
 * 统一按 24×24 网格绘制：坐标规整对齐、主体留 2~3 单位边距；实心块面只用圆角矩形/圆/
 * 平滑贝塞尔轮廓，线形图标统一 2.0~2.6 单位圆头圆角线宽；不使用渐变、纹理、半透明叠加、
 * 细碎拼片或小于 1.2 单位的缝隙。曲线统一走单条 Path（三次贝塞尔）并让同色形状自然并合，
 * 避免碎片拼接接缝与低密度描边毛刺，保证 24dp 与各屏幕密度下清晰锐利。
 *
 * 行首图标由 PreferenceIcon 按语义色相 tint 为高饱和鲜艳彩色（禁用态灰化）；GitHub 保持黑白
 * Octocat 剪影（透明底、无白色圆底/描边）。官方应用/系统图标使用官方资源（ColorOS 设置/SystemUI/
 * framework 矢量或随包内置 PNG），官方自带固定语义色的直接保留原色，不在此绘制。
 */
internal object FreeIcons {
    /** 主页：实心圆角屋顶（三角包边）+ 门楣与两侧墙柱，中间留出清晰贯通门洞 */
    val Home = FreeIconSpec {
        shape(filled = true, width = 1.8f) {
            moveTo(12.0f, 3.0f)
            lineTo(21.2f, 11.2f)
            lineTo(2.8f, 11.2f)
            close()
        }
        roundRect(5.0f, 11.0f, 19.0f, 15.0f, 1.6f, filled = true)
        roundRect(5.0f, 11.0f, 8.8f, 21.2f, 1.6f, filled = true)
        roundRect(15.2f, 11.0f, 19.0f, 21.2f, 1.6f, filled = true)
    }

    /**
     * 返回：与 ColorOS 系统设置 coui_back_arrow_normal 完全一致的 24 格细线圆头左箭头。
     * 路径取自 Settings.apk（M10.1,4.4 L2.5,12 M2.5,12 L10.1,19.6 M2.5,12 L21.5,12.001），
     * 线宽 1.4、圆头圆角，箭头带完整箭杆；系统原色 couiColorPrimaryNeutral。
     */
    val ArrowBack = FreeIconSpec {
        shape(filled = false, width = SystemStyleRules.Metric.TOP_BAR_BACK_ARROW_STROKE) {
            moveTo(10.1f, 4.4f)
            lineTo(2.5f, 12f)
            moveTo(2.5f, 12f)
            lineTo(10.1f, 19.6f)
            moveTo(2.5f, 12f)
            lineTo(21.5f, 12.001f)
        }
    }

    /** 右箭头：圆头细线条 chevron（>），无圆形底与多余装饰 */
    val ChevronRight = FreeIconSpec {
        shape(filled = false, width = 2.2f) {
            moveTo(8.8f, 5.4f)
            lineTo(15.4f, 12.0f)
            lineTo(8.8f, 18.6f)
        }
    }

    /** 加号：两段圆角实心粗块十字交叉 */
    val Add = FreeIconSpec {
        roundRect(3.8f, 10.2f, 20.2f, 13.8f, 1.8f, filled = true)
        roundRect(10.2f, 3.8f, 13.8f, 20.2f, 1.8f, filled = true)
    }

    /** 减号：一段圆角实心粗块 */
    val Remove = FreeIconSpec {
        roundRect(3.8f, 10.2f, 20.2f, 13.8f, 1.8f, filled = true)
    }

    /** 对勾：圆头折线，折角与两端都由圆头收边 */
    val Check = FreeIconSpec {
        shape(filled = false, width = 2.6f) {
            moveTo(4.8f, 12.4f)
            lineTo(9.6f, 17.2f)
            lineTo(19.2f, 6.8f)
        }
    }

    /** 搜索：均匀厚圆环 + 圆头手柄 */
    val Search = FreeIconSpec {
        circle(10.4f, 10.4f, 6.6f, filled = false, width = 2.4f)
        line(15.8f, 15.8f, 20.4f, 20.4f, width = 2.6f)
    }

    /** 通知：实心铃铛（圆顶 + 外扩钟沿）+ 底部圆铃舌，中间留白 */
    val Notifications = FreeIconSpec {
        shape(filled = true, width = 0.8f) {
            moveTo(12.0f, 3.4f)
            cubicTo(8.7f, 3.4f, 6.2f, 5.9f, 6.2f, 9.2f)
            lineTo(6.2f, 11.4f)
            cubicTo(6.2f, 13.2f, 5.2f, 14.6f, 3.8f, 15.2f)
            cubicTo(3.2f, 15.6f, 3.5f, 16.2f, 4.4f, 16.2f)
            lineTo(19.6f, 16.2f)
            cubicTo(20.5f, 16.2f, 20.8f, 15.6f, 20.2f, 15.2f)
            cubicTo(18.8f, 14.6f, 17.8f, 13.2f, 17.8f, 11.4f)
            lineTo(17.8f, 9.2f)
            cubicTo(17.8f, 5.9f, 15.3f, 3.4f, 12.0f, 3.4f)
            close()
        }
        circle(12.0f, 19.4f, 1.6f, filled = true)
    }

    /** 禁止：均匀圆环 + 45° 圆头斜杠 */
    val Block = FreeIconSpec {
        circle(12.0f, 12.0f, 8.2f, filled = false, width = 2.6f)
        line(6.2f, 6.2f, 17.8f, 17.8f, width = 2.6f)
    }

    /** 免打扰：均匀圆环 + 居中圆头横杠 */
    val DoNotDisturbOn = FreeIconSpec {
        circle(12.0f, 12.0f, 8.2f, filled = false, width = 2.6f)
        line(7.6f, 12.0f, 16.4f, 12.0f, width = 2.6f)
    }

    /** 信息：均匀圆环 + 圆点与圆角竖块组成 i */
    val Info = FreeIconSpec {
        circle(12.0f, 12.0f, 8.2f, filled = false, width = 2.4f)
        circle(12.0f, 7.8f, 1.3f, filled = true)
        roundRect(10.8f, 10.4f, 13.2f, 16.8f, 1.2f, filled = true)
    }

    /** 电源：顶部开口圆环 + 穿过缺口的圆头竖线 */
    val PowerSettingsNew = FreeIconSpec {
        arc(cx = 12.0f, cy = 13.0f, r = 7.8f, startAngle = 300f, sweepAngle = 300f, width = 3.0f)
        line(12.0f, 3.6f, 12.0f, 11.8f, width = 3.2f)
    }

    /** 扩展：单轮廓拼图块（顶部、右侧圆凸起，左侧半圆缺口），圆角统一 */
    val Extension = FreeIconSpec {
        shape(filled = true, width = 1.2f) {
            moveTo(6.0f, 7.4f)
            lineTo(9.3f, 7.4f)
            cubicTo(9.3f, 3.2f, 13.5f, 3.2f, 13.5f, 7.4f)
            lineTo(17.0f, 7.4f)
            cubicTo(18.0f, 7.4f, 18.8f, 8.2f, 18.8f, 9.2f)
            lineTo(18.8f, 12.0f)
            cubicTo(22.4f, 12.0f, 22.4f, 16.0f, 18.8f, 16.0f)
            lineTo(18.8f, 19.4f)
            cubicTo(18.8f, 20.4f, 18.0f, 21.2f, 17.0f, 21.2f)
            lineTo(6.0f, 21.2f)
            cubicTo(5.0f, 21.2f, 4.2f, 20.4f, 4.2f, 19.4f)
            lineTo(4.2f, 16.2f)
            cubicTo(8.2f, 16.2f, 8.2f, 11.8f, 4.2f, 11.8f)
            lineTo(4.2f, 9.2f)
            cubicTo(4.2f, 8.2f, 5.0f, 7.4f, 6.0f, 7.4f)
            close()
        }
    }

    /** 作用域：树状层级，顶部根节点 + 横梁 + 两个子节点 */
    val AccountTree = FreeIconSpec {
        circle(12.0f, 4.2f, 2.6f, filled = true)
        roundRect(10.2f, 4.2f, 13.8f, 13.4f, 1.8f, filled = true)
        roundRect(4.0f, 11.2f, 20.0f, 14.0f, 1.4f, filled = true)
        roundRect(4.0f, 13.4f, 7.6f, 17.6f, 1.8f, filled = true)
        roundRect(16.4f, 13.4f, 20.0f, 17.6f, 1.8f, filled = true)
        circle(5.8f, 19.2f, 2.8f, filled = true)
        circle(18.2f, 19.2f, 2.8f, filled = true)
    }

    /** 调节：两条圆角实心横杆 + 两个实心圆钮 */
    val Tune = FreeIconSpec {
        roundRect(2.8f, 6.4f, 21.2f, 9.6f, 1.6f, filled = true)
        circle(8.0f, 8.0f, 3.4f, filled = true)
        roundRect(2.8f, 14.4f, 21.2f, 17.6f, 1.6f, filled = true)
        circle(16.0f, 16.0f, 3.4f, filled = true)
    }

    /** 计时：均匀表圈 + 顶部表冠 + 圆头指针 */
    val Timer = FreeIconSpec {
        circle(12.0f, 13.4f, 8.0f, filled = false, width = 2.4f)
        roundRect(10.0f, 2.8f, 14.0f, 5.0f, 1.0f, filled = true)
        line(12.0f, 13.4f, 12.0f, 9.4f, width = 2.2f)
        line(12.0f, 13.4f, 15.8f, 13.4f, width = 2.2f)
    }

    /** 速度：均匀速度表弧 + 圆头指针 + 圆心轴 */
    val Speed = FreeIconSpec {
        arc(cx = 12.0f, cy = 13.8f, r = 8.4f, startAngle = 150f, sweepAngle = 240f, width = 2.4f)
        line(12.0f, 13.8f, 16.6f, 9.0f, width = 2.4f)
        circle(12.0f, 13.8f, 2.2f, filled = true)
    }

    /** 小组件：四个实心圆角块按网格排布 */
    val Widgets = FreeIconSpec {
        roundRect(3.2f, 3.2f, 10.6f, 10.6f, 2.2f, filled = true)
        roundRect(13.4f, 3.2f, 20.8f, 10.6f, 2.2f, filled = true)
        roundRect(3.2f, 13.4f, 10.6f, 20.8f, 2.2f, filled = true)
        roundRect(13.4f, 13.4f, 20.8f, 20.8f, 2.2f, filled = true)
    }

    /** 应用：九宫格实心圆点 */
    val Apps = FreeIconSpec {
        circle(5.6f, 5.6f, 2.2f, filled = true)
        circle(12.0f, 5.6f, 2.2f, filled = true)
        circle(18.4f, 5.6f, 2.2f, filled = true)
        circle(5.6f, 12.0f, 2.2f, filled = true)
        circle(12.0f, 12.0f, 2.2f, filled = true)
        circle(18.4f, 12.0f, 2.2f, filled = true)
        circle(5.6f, 18.4f, 2.2f, filled = true)
        circle(12.0f, 18.4f, 2.2f, filled = true)
        circle(18.4f, 18.4f, 2.2f, filled = true)
    }

    /** 图层：顶部实心菱形 + 下方两道圆头折带，层间留白 */
    val Layers = FreeIconSpec {
        shape(filled = true, width = 1.2f) {
            moveTo(12.0f, 2.8f)
            lineTo(21.2f, 7.8f)
            lineTo(12.0f, 12.8f)
            lineTo(2.8f, 7.8f)
            close()
        }
        shape(filled = false, width = 2.8f) {
            moveTo(3.8f, 12.2f)
            lineTo(12.0f, 16.4f)
            lineTo(20.2f, 12.2f)
            moveTo(3.8f, 16.6f)
            lineTo(12.0f, 20.8f)
            lineTo(20.2f, 16.6f)
        }
    }

    /** 复制：右下实心圆角页 + 左上 L 形页边，靠留白分出前后两页 */
    val ContentCopy = FreeIconSpec {
        roundRect(8.4f, 8.4f, 20.8f, 20.8f, 2.4f, filled = true)
        roundRect(3.2f, 3.2f, 16.4f, 6.2f, 1.4f, filled = true)
        roundRect(3.2f, 3.2f, 6.2f, 16.4f, 1.4f, filled = true)
    }

    /** 粘贴：圆角外框夹板 + 顶部实心夹子 + 两条内容行 */
    val ContentPaste = FreeIconSpec {
        roundRect(4.2f, 5.0f, 19.8f, 20.8f, 2.2f, filled = false, width = 2.0f)
        roundRect(8.4f, 2.8f, 15.6f, 7.0f, 1.8f, filled = true)
        roundRect(9.2f, 10.4f, 15.2f, 12.4f, 1.0f, filled = true)
        roundRect(9.2f, 13.8f, 15.2f, 15.8f, 1.0f, filled = true)
    }

    /** 诊断模式：圆头心电折线，语义是「检测 / 诊断」 */
    val Diagnostics = FreeIconSpec {
        shape(filled = false, width = 2.4f) {
            moveTo(2.8f, 12.0f)
            lineTo(7.2f, 12.0f)
            lineTo(9.4f, 6.0f)
            lineTo(12.6f, 18.0f)
            lineTo(14.8f, 12.0f)
            lineTo(21.2f, 12.0f)
        }
    }

    /** 分享日志：三个节点 + 两条连线（经典分享图形） */
    val Share = FreeIconSpec {
        line(9.2f, 10.8f, 14.8f, 7.0f, width = 2.2f)
        line(9.2f, 13.2f, 14.8f, 17.0f, width = 2.2f)
        circle(17.4f, 5.8f, 2.8f, filled = true)
        circle(6.4f, 12.0f, 2.8f, filled = true)
        circle(17.4f, 18.2f, 2.8f, filled = true)
    }

    /** 更新记录：左侧三个时间点 + 三条记录行（行宽递减） */
    val Changelog = FreeIconSpec {
        circle(5.4f, 6.8f, 1.8f, filled = true)
        circle(5.4f, 12.0f, 1.8f, filled = true)
        circle(5.4f, 17.2f, 1.8f, filled = true)
        roundRect(9.0f, 5.4f, 19.8f, 8.2f, 1.4f, filled = true)
        roundRect(9.0f, 10.6f, 19.8f, 13.4f, 1.4f, filled = true)
        roundRect(9.0f, 15.8f, 16.8f, 18.6f, 1.4f, filled = true)
    }

    /** 文档：圆角外框 + 三条实心文本行 */
    val Description = FreeIconSpec {
        roundRect(4.4f, 3.6f, 19.6f, 20.4f, 2.2f, filled = false, width = 2.0f)
        roundRect(8.6f, 8.2f, 15.4f, 10.2f, 1.0f, filled = true)
        roundRect(8.6f, 11.6f, 15.4f, 13.6f, 1.0f, filled = true)
        roundRect(8.6f, 15.0f, 13.0f, 17.0f, 1.0f, filled = true)
    }

    /** 锁定：圆润实心锁体 + 均匀圆头闭锁 shackle */
    val Lock = FreeIconSpec {
        roundRect(4.8f, 10.6f, 19.2f, 20.8f, 3.0f, filled = true)
        arc(cx = 12.0f, cy = 9.4f, r = 4.0f, startAngle = 180f, sweepAngle = 180f, width = 2.6f)
        line(8.0f, 9.4f, 8.0f, 12.2f, width = 2.6f)
        line(16.0f, 9.4f, 16.0f, 12.2f, width = 2.6f)
    }

    /** 解锁：同款圆润实心锁体 + 右侧连接的开口 shackle（左端抬起，明确解锁） */
    val LockOpen = FreeIconSpec {
        roundRect(3.6f, 11.0f, 20.4f, 21.2f, 3.4f, filled = true)
        arc(cx = 12.0f, cy = 8.2f, r = 4.6f, startAngle = 180f, sweepAngle = 180f, width = 3.0f)
        line(16.6f, 8.2f, 16.6f, 13.0f, width = 3.0f)
    }

    /** 隐藏：圆头眼形线框 + 瞳孔 + 斜向圆头斜杠 */
    val VisibilityOff = FreeIconSpec {
        shape(filled = false, width = 2.2f) {
            moveTo(2.8f, 12.0f)
            cubicTo(6.4f, 5.9f, 17.6f, 5.9f, 21.2f, 12.0f)
            cubicTo(17.6f, 18.1f, 6.4f, 18.1f, 2.8f, 12.0f)
            close()
        }
        circle(12.0f, 12.0f, 2.4f, filled = true)
        line(4.6f, 19.4f, 19.4f, 4.6f, width = 2.4f)
    }

    /** 灯泡：实心圆顶灯泡 + 收窄灯颈 + 两道圆头灯座，段间留白 */
    val Lightbulb = FreeIconSpec {
        circle(12.0f, 9.2f, 5.2f, filled = true)
        roundRect(9.4f, 12.2f, 14.6f, 16.0f, 2.0f, filled = true)
        roundRect(9.2f, 17.2f, 14.8f, 18.9f, 0.85f, filled = true)
        roundRect(10.4f, 20.1f, 13.6f, 21.6f, 0.75f, filled = true)
    }

    /** 浅色模式：实心太阳 + 八条等长圆头光芒 */
    val LightMode = FreeIconSpec {
        circle(12.0f, 12.0f, 4.0f, filled = true)
        line(18.6f, 12.0f, 20.5f, 12.0f, width = 2.4f)
        line(16.7f, 16.7f, 18.0f, 18.0f, width = 2.4f)
        line(12.0f, 18.6f, 12.0f, 20.5f, width = 2.4f)
        line(7.3f, 16.7f, 6.0f, 18.0f, width = 2.4f)
        line(5.4f, 12.0f, 3.5f, 12.0f, width = 2.4f)
        line(7.3f, 7.3f, 6.0f, 6.0f, width = 2.4f)
        line(12.0f, 5.4f, 12.0f, 3.5f, width = 2.4f)
        line(16.7f, 7.3f, 18.0f, 6.0f, width = 2.4f)
    }

    /** 智能：四角星，四边内凹弧线，单轮廓平滑无毛刺 */
    val AutoAwesome = FreeIconSpec {
        shape(filled = true, width = 1.2f) {
            moveTo(12.0f, 2.8f)
            cubicTo(12.8f, 7.4f, 16.6f, 11.2f, 21.2f, 12.0f)
            cubicTo(16.6f, 12.8f, 12.8f, 16.6f, 12.0f, 21.2f)
            cubicTo(11.2f, 16.6f, 7.4f, 12.8f, 2.8f, 12.0f)
            cubicTo(7.4f, 11.2f, 11.2f, 7.4f, 12.0f, 2.8f)
            close()
        }
    }

    /** 光晕：实心圆 + 上下左右四条圆角光芒 */
    val Flare = FreeIconSpec {
        circle(12.0f, 12.0f, 4.4f, filled = true)
        roundRect(18.2f, 10.4f, 21.0f, 13.6f, 1.6f, filled = true)
        roundRect(3.0f, 10.4f, 5.8f, 13.6f, 1.6f, filled = true)
        roundRect(10.4f, 18.2f, 13.6f, 21.0f, 1.6f, filled = true)
        roundRect(10.4f, 3.0f, 13.6f, 5.8f, 1.6f, filled = true)
    }

    /** 模糊：中心实心圆 + 环形排布的八个实心圆点 */
    val BlurCircular = FreeIconSpec {
        circle(12.0f, 12.0f, 3.4f, filled = true)
        circle(19.6f, 12.0f, 1.5f, filled = true)
        circle(17.37f, 17.37f, 1.5f, filled = true)
        circle(12.0f, 19.6f, 1.5f, filled = true)
        circle(6.63f, 17.37f, 1.5f, filled = true)
        circle(4.4f, 12.0f, 1.5f, filled = true)
        circle(6.63f, 6.63f, 1.5f, filled = true)
        circle(12.0f, 4.4f, 1.5f, filled = true)
        circle(17.37f, 6.63f, 1.5f, filled = true)
    }

    /** 对比度：均匀圆环 + 左半实心半圆 */
    val Contrast = FreeIconSpec {
        circle(12.0f, 12.0f, 8.2f, filled = false, width = 2.4f)
        shape(filled = true) {
            moveTo(12.0f, 3.8f)
            cubicTo(7.47f, 3.8f, 3.8f, 7.47f, 3.8f, 12.0f)
            cubicTo(3.8f, 16.53f, 7.47f, 20.2f, 12.0f, 20.2f)
            close()
        }
    }

    /** 不透明度：平滑实心水滴，顶部收尖、底部圆鼓 */
    val Opacity = FreeIconSpec {
        shape(filled = true, width = 1.0f) {
            moveTo(12.0f, 3.2f)
            cubicTo(12.0f, 3.2f, 5.8f, 11.0f, 5.8f, 14.8f)
            cubicTo(5.8f, 18.2f, 8.6f, 21.0f, 12.0f, 21.0f)
            cubicTo(15.4f, 21.0f, 18.2f, 18.2f, 18.2f, 14.8f)
            cubicTo(18.2f, 11.0f, 12.0f, 3.2f, 12.0f, 3.2f)
            close()
        }
    }

    /** 标尺：圆角外框 + 内侧三条长短刻度 */
    val Straighten = FreeIconSpec {
        roundRect(3.4f, 7.2f, 20.6f, 16.8f, 2.6f, filled = false, width = 2.8f)
        roundRect(7.0f, 8.0f, 9.4f, 13.0f, 1.2f, filled = true)
        roundRect(10.8f, 8.0f, 13.2f, 11.6f, 1.2f, filled = true)
        roundRect(14.6f, 8.0f, 17.0f, 13.0f, 1.2f, filled = true)
    }

    /** 贴边白条：竖向圆头实心条（贴边白条外观与透明度） */
    val CropPortrait = FreeIconSpec {
        roundRect(7.2f, 2.4f, 16.8f, 21.6f, 4.8f, filled = true)
    }

    /** 屏幕旋转：居中手机 + 顺时针旋转圆弧与圆角箭头 */
    val ScreenRotation = FreeIconSpec {
        roundRect(8.8f, 8.6f, 15.2f, 15.4f, 1.8f, filled = true)
        arc(cx = 12.0f, cy = 12.0f, r = 7.8f, startAngle = 120f, sweepAngle = 260f, width = 2.2f)
        shape(filled = true, width = 0.6f) {
            moveTo(18.3f, 17.5f)
            lineTo(21.3f, 15.2f)
            lineTo(17.5f, 13.8f)
            close()
        }
    }

    /** 画中画/小窗：圆角屏幕外框 + 右下角实心小窗（自由浮窗/小窗入口） */
    val PictureInPicture = FreeIconSpec {
        roundRect(2.8f, 4.0f, 21.2f, 20.0f, 2.8f, filled = false, width = 2.2f)
        roundRect(10.8f, 11.0f, 18.6f, 16.8f, 1.8f, filled = true)
    }

    /** 全屏展开：右上与左下两组圆头对角箭头 */
    val OpenInFull = FreeIconSpec {
        shape(filled = false, width = 2.2f) {
            moveTo(13.8f, 10.2f)
            lineTo(20.0f, 4.0f)
            moveTo(14.6f, 4.0f)
            lineTo(20.0f, 4.0f)
            lineTo(20.0f, 9.4f)
            moveTo(10.2f, 13.8f)
            lineTo(4.0f, 20.0f)
            moveTo(9.4f, 20.0f)
            lineTo(4.0f, 20.0f)
            lineTo(4.0f, 14.6f)
        }
    }

    /** 铺满/尺寸：四角圆头 L 形角块，向外指向 */
    val ZoomOutMap = FreeIconSpec {
        shape(filled = false, width = 3.0f) {
            moveTo(3.8f, 9.2f)
            lineTo(3.8f, 3.8f)
            lineTo(9.2f, 3.8f)
            moveTo(14.8f, 3.8f)
            lineTo(20.2f, 3.8f)
            lineTo(20.2f, 9.2f)
            moveTo(20.2f, 14.8f)
            lineTo(20.2f, 20.2f)
            lineTo(14.8f, 20.2f)
            moveTo(9.2f, 20.2f)
            lineTo(3.8f, 20.2f)
            lineTo(3.8f, 14.8f)
        }
    }

    /** 放大：均匀圆环 + 环内圆角加号 + 圆头手柄 */
    val ZoomIn = FreeIconSpec {
        circle(10.4f, 10.4f, 6.6f, filled = false, width = 2.4f)
        line(7.8f, 10.4f, 13.0f, 10.4f, width = 2.2f)
        line(10.4f, 7.8f, 10.4f, 13.0f, width = 2.2f)
        line(15.8f, 15.8f, 20.4f, 20.4f, width = 2.6f)
    }

    /** 新窗口打开：圆角外框（右上开口）+ 右上圆头外跳箭头 */
    val OpenInNew = FreeIconSpec {
        shape(filled = false, width = 2.2f) {
            moveTo(19.0f, 13.4f)
            lineTo(19.0f, 19.0f)
            lineTo(5.0f, 19.0f)
            lineTo(5.0f, 5.0f)
            lineTo(10.4f, 5.0f)
            moveTo(11.4f, 12.6f)
            lineTo(19.2f, 4.8f)
            moveTo(13.6f, 4.8f)
            lineTo(19.2f, 4.8f)
            lineTo(19.2f, 10.0f)
        }
    }

    /** 展开更多：上下两个圆头 chevron，分别向上/向下 */
    val UnfoldMore = FreeIconSpec {
        shape(filled = false, width = 2.4f) {
            moveTo(5.4f, 9.4f)
            lineTo(12.0f, 4.2f)
            lineTo(18.6f, 9.4f)
            moveTo(5.4f, 14.6f)
            lineTo(12.0f, 19.8f)
            lineTo(18.6f, 14.6f)
        }
    }

    /** 收起：上下两个向内圆头 chevron，中间留白清晰 */
    val UnfoldLess = FreeIconSpec {
        shape(filled = false, width = 2.4f) {
            moveTo(5.4f, 4.2f)
            lineTo(12.0f, 9.6f)
            lineTo(18.6f, 4.2f)
            moveTo(5.4f, 19.8f)
            lineTo(12.0f, 14.4f)
            lineTo(18.6f, 19.8f)
        }
    }

    /** 上下互换：左箭头上行、右箭头下行，圆头线与箭头 */
    val SwapVert = FreeIconSpec {
        shape(filled = false, width = 2.4f) {
            moveTo(8.0f, 20.0f)
            lineTo(8.0f, 5.0f)
            moveTo(4.2f, 8.8f)
            lineTo(8.0f, 5.0f)
            lineTo(11.8f, 8.8f)
            moveTo(16.0f, 4.0f)
            lineTo(16.0f, 19.0f)
            moveTo(12.2f, 15.2f)
            lineTo(16.0f, 19.0f)
            lineTo(19.8f, 15.2f)
        }
    }

    /** 上滑：底部起点圆点 + 向上圆头箭头 */
    val SwipeUp = FreeIconSpec {
        circle(12.0f, 20.2f, 1.8f, filled = true)
        shape(filled = false, width = 3.0f) {
            moveTo(12.0f, 4.8f)
            lineTo(12.0f, 15.4f)
            moveTo(5.8f, 10.6f)
            lineTo(12.0f, 4.4f)
            lineTo(18.2f, 10.6f)
        }
    }

    /** 下滑：顶部起点圆点 + 向下圆头箭头 */
    val SwipeDown = FreeIconSpec {
        circle(12.0f, 3.8f, 1.8f, filled = true)
        shape(filled = false, width = 3.0f) {
            moveTo(12.0f, 18.6f)
            lineTo(12.0f, 8.6f)
            moveTo(5.8f, 13.4f)
            lineTo(12.0f, 19.6f)
            lineTo(18.2f, 13.4f)
        }
    }

    /** 右滑：左侧起点圆点 + 向右圆头箭头 */
    val SwipeRight = FreeIconSpec {
        circle(3.8f, 12.0f, 1.8f, filled = true)
        shape(filled = false, width = 3.0f) {
            moveTo(18.6f, 12.0f)
            lineTo(8.6f, 12.0f)
            moveTo(13.4f, 5.8f)
            lineTo(19.6f, 12.0f)
            lineTo(13.4f, 18.2f)
        }
    }

    /** 手势：实心手掌，四指以 1.4 单位指缝留白分开，左侧拇指凸起 */
    val Gesture = FreeIconSpec {
        roundRect(7.2f, 11.8f, 19.6f, 20.8f, 3.2f, filled = true)
        roundRect(7.4f, 5.4f, 9.4f, 13.2f, 1.0f, filled = true)
        roundRect(10.8f, 3.4f, 12.8f, 13.2f, 1.0f, filled = true)
        roundRect(14.2f, 4.6f, 16.2f, 13.2f, 1.0f, filled = true)
        roundRect(17.6f, 7.2f, 19.6f, 13.2f, 1.0f, filled = true)
        roundRect(3.4f, 12.8f, 9.2f, 15.2f, 1.2f, filled = true)
    }

    /** 点击：中心圆点 + 两层同心圆环（清晰可辨的触控/点击符号） */
    val TouchApp = FreeIconSpec {
        circle(12.0f, 12.0f, 2.2f, filled = true)
        circle(12.0f, 12.0f, 5.8f, filled = false, width = 2.0f)
        circle(12.0f, 12.0f, 9.0f, filled = false, width = 2.0f)
    }

    /** 启动/电源按钮：与 PowerSettingsNew 同一开口圆环 + 竖线几何，统一识别 */
    val PowerButton = FreeIconSpec {
        arc(cx = 12.0f, cy = 13.0f, r = 7.8f, startAngle = 300f, sweepAngle = 300f, width = 3.0f)
        line(12.0f, 3.6f, 12.0f, 11.8f, width = 3.2f)
    }

    /** 闪电：单轮廓实心闪电折块，圆角包边 */
    val ElectricalServices = FreeIconSpec {
        shape(filled = true, width = 1.4f) {
            moveTo(13.6f, 2.8f)
            lineTo(6.4f, 13.2f)
            lineTo(11.2f, 13.2f)
            lineTo(10.4f, 21.2f)
            lineTo(17.6f, 10.8f)
            lineTo(12.8f, 10.8f)
            close()
        }
    }

    /** 信号：三根高度递增的实心圆角柱 */
    val SignalCellularAlt = FreeIconSpec {
        roundRect(4.2f, 14.4f, 7.8f, 20.8f, 1.5f, filled = true)
        roundRect(10.2f, 10.0f, 13.8f, 20.8f, 1.5f, filled = true)
        roundRect(16.2f, 5.6f, 19.8f, 20.8f, 1.5f, filled = true)
    }

    /** 刷新：顺时针圆弧 + 右上圆角箭头 */
    val Refresh = FreeIconSpec {
        arc(cx = 12.0f, cy = 12.0f, r = 8.0f, startAngle = 40f, sweepAngle = 280f, width = 2.4f)
        shape(filled = true, width = 0.6f) {
            moveTo(20.1f, 9.2f)
            lineTo(19.7f, 5.3f)
            lineTo(16.3f, 8.1f)
            close()
        }
    }

    /** 系统更新：向下圆头箭头 + U 形圆角托盘 */
    val SystemUpdate = FreeIconSpec {
        shape(filled = false, width = 2.2f) {
            moveTo(12.0f, 3.8f)
            lineTo(12.0f, 13.8f)
            moveTo(7.4f, 9.8f)
            lineTo(12.0f, 14.4f)
            lineTo(16.6f, 9.8f)
            moveTo(4.6f, 15.6f)
            lineTo(4.6f, 20.0f)
            lineTo(19.4f, 20.0f)
            lineTo(19.4f, 15.6f)
        }
    }

    /** 空格键：一枚实心圆角键帽 */
    val SpaceBar = FreeIconSpec {
        roundRect(2.4f, 8.0f, 21.6f, 16.0f, 4.0f, filled = true)
    }

    /** 键盘：两排实心键块 + 底部一条实心空格键 */
    val Keyboard = FreeIconSpec {
        roundRect(4.2f, 5.4f, 7.0f, 8.2f, 0.8f, filled = true)
        roundRect(8.4f, 5.4f, 11.2f, 8.2f, 0.8f, filled = true)
        roundRect(12.6f, 5.4f, 15.4f, 8.2f, 0.8f, filled = true)
        roundRect(16.8f, 5.4f, 19.6f, 8.2f, 0.8f, filled = true)
        roundRect(4.2f, 10.0f, 7.0f, 12.8f, 0.8f, filled = true)
        roundRect(8.4f, 10.0f, 11.2f, 12.8f, 0.8f, filled = true)
        roundRect(12.6f, 10.0f, 15.4f, 12.8f, 0.8f, filled = true)
        roundRect(16.8f, 10.0f, 19.6f, 12.8f, 0.8f, filled = true)
        roundRect(4.2f, 14.6f, 19.6f, 17.8f, 1.5f, filled = true)
    }

    /** 图钉/钉子：宽圆帽 + 收窄钉身 + 圆角托盘 + 尖针，清晰钉住形状 */
    val PushPin = FreeIconSpec {
        roundRect(6.8f, 3.4f, 17.2f, 7.6f, 2.2f, filled = true)
        shape(filled = true, width = 0.8f) {
            moveTo(9.4f, 6.6f)
            lineTo(14.6f, 6.6f)
            lineTo(13.6f, 12.8f)
            lineTo(10.4f, 12.8f)
            close()
        }
        roundRect(7.4f, 12.0f, 16.6f, 15.2f, 1.6f, filled = true)
        shape(filled = true, width = 1.0f) {
            moveTo(11.0f, 14.2f)
            lineTo(13.0f, 14.2f)
            lineTo(12.4f, 21.8f)
            lineTo(11.6f, 21.8f)
            close()
        }
    }

    /** 调节环：均匀圆环 + 实心圆心 */
    val Adjust = FreeIconSpec {
        circle(12.0f, 12.0f, 8.6f, filled = false, width = 3.0f)
        circle(12.0f, 12.0f, 3.2f, filled = true)
    }

    /** 居中聚焦：四角圆头 L 形角块 + 实心圆心 */
    val CenterFocusStrong = FreeIconSpec {
        shape(filled = false, width = 3.0f) {
            moveTo(3.8f, 9.2f)
            lineTo(3.8f, 3.8f)
            lineTo(9.2f, 3.8f)
            moveTo(14.8f, 3.8f)
            lineTo(20.2f, 3.8f)
            lineTo(20.2f, 9.2f)
            moveTo(20.2f, 14.8f)
            lineTo(20.2f, 20.2f)
            lineTo(14.8f, 20.2f)
            moveTo(9.2f, 20.2f)
            lineTo(3.8f, 20.2f)
            lineTo(3.8f, 14.8f)
        }
        circle(12.0f, 12.0f, 3.2f, filled = true)
    }

    /** 图片：圆角外框 + 太阳点 + 底部山形，三者之间留白 */
    val Image = FreeIconSpec {
        roundRect(3.4f, 4.2f, 20.6f, 19.8f, 2.4f, filled = false, width = 2.0f)
        circle(15.8f, 9.2f, 1.7f, filled = true)
        shape(filled = true, width = 0.9f) {
            moveTo(7.2f, 19.0f)
            lineTo(10.5f, 12.2f)
            lineTo(13.4f, 15.2f)
            lineTo(15.4f, 13.0f)
            lineTo(17.6f, 19.0f)
            close()
        }
    }

    /** 游戏：圆角手柄轮廓 + 左侧十字键 + 右侧两个按键 */
    val SportsEsports = FreeIconSpec {
        roundRect(3.2f, 7.2f, 20.8f, 16.8f, 4.2f, filled = false, width = 2.0f)
        line(8.0f, 10.4f, 8.0f, 13.6f, width = 1.8f)
        line(6.4f, 12.0f, 9.6f, 12.0f, width = 1.8f)
        circle(15.0f, 10.8f, 1.15f, filled = true)
        circle(17.4f, 13.4f, 1.15f, filled = true)
    }

    /** 清理：圆角提手 + 实心桶盖 + 梯形实心桶身，盖与桶身留白 */
    val DeleteSweep = FreeIconSpec {
        arc(cx = 12.0f, cy = 5.8f, r = 2.6f, startAngle = 180f, sweepAngle = 180f, width = 2.2f)
        roundRect(3.6f, 5.8f, 20.4f, 8.4f, 1.3f, filled = true)
        shape(filled = true, width = 1.0f) {
            moveTo(7.0f, 10.2f)
            lineTo(17.0f, 10.2f)
            lineTo(16.2f, 20.6f)
            lineTo(7.8f, 20.6f)
            close()
        }
    }

    /** 论坛：两块实心圆角气泡（左上带尾巴、右下略小），中间留白 */
    val Forum = FreeIconSpec {
        roundRect(3.2f, 3.8f, 13.6f, 11.0f, 2.4f, filled = true)
        shape(filled = true, width = 0.8f) {
            moveTo(5.2f, 10.4f)
            lineTo(5.2f, 13.4f)
            lineTo(8.4f, 10.8f)
            close()
        }
        roundRect(10.0f, 12.2f, 20.8f, 19.4f, 2.4f, filled = true)
        shape(filled = true, width = 0.8f) {
            moveTo(17.2f, 18.8f)
            lineTo(17.8f, 21.2f)
            lineTo(19.6f, 19.2f)
            close()
        }
    }

    /** 软件版本：圆角版本卡片线框 + 居中 v 字版本符号（不再使用“上短条+下大块”造型） */
    val Inventory2 = FreeIconSpec {
        roundRect(3.2f, 4.4f, 20.8f, 19.8f, 4.2f, filled = false, width = 2.2f)
        shape(filled = false, width = 2.2f) {
            moveTo(8.0f, 9.2f)
            lineTo(12.0f, 14.4f)
            lineTo(16.0f, 9.2f)
        }
    }

    /**
     * 软件版本（新）：双层圆环 + 衬线小写 i（按 2048 线稿图等比重绘）。
     * 圆环 9.63 / 8.10 半径、0.8 线宽；i 以 0.72 线宽勾出轮廓，上横杠、竖干、右下短脚与图一致。
     * 颜色由调用方用 tintOverride 指定原图炭黑（FreeUI.colors.iconInk）。
     */
    val SoftwareVersion = FreeIconSpec {
        circle(12.0f, 12.0f, 9.63f, filled = false, width = 0.8f)
        circle(12.0f, 12.0f, 8.10f, filled = false, width = 0.8f)
        circle(12.0f, 7.55f, 0.92f, filled = false, width = 0.72f)
        shape(filled = false, width = 0.72f) {
            moveTo(10.0f, 10.22f)
            lineTo(12.78f, 10.22f)
            lineTo(12.78f, 16.92f)
            lineTo(15.35f, 16.92f)
            lineTo(11.44f, 16.92f)
            lineTo(11.44f, 10.22f)
            close()
        }
    }

    /**
     * 系统版本（新）：圆角方框 + 两条圆角横线（上长下短）+ 右下小圆环（原图第三个图标）。
     * 颜色由调用方用 tintOverride 指定原图炭黑（FreeUI.colors.iconInk）。
     */
    val SystemVersion = FreeIconSpec {
        roundRect(2.47f, 3.66f, 21.53f, 20.34f, 2.65f, filled = false, width = 0.94f)
        roundRect(6.01f, 7.82f, 17.17f, 8.56f, 0.37f, filled = false, width = 0.55f)
        roundRect(6.01f, 11.28f, 15.78f, 12.21f, 0.46f, filled = false, width = 0.55f)
        circle(17.47f, 16.06f, 1.09f, filled = false, width = 0.74f)
    }

    /** 手机：圆角机身线框 + 顶部听筒短条 + 底部导航指示条 */
    val PhoneAndroid = FreeIconSpec {
        roundRect(6.6f, 3.4f, 17.4f, 20.6f, 2.4f, filled = false, width = 2.2f)
        line(10.4f, 6.6f, 13.6f, 6.6f, width = 1.8f)
        line(10.2f, 17.4f, 13.8f, 17.4f, width = 1.8f)
    }

    /** 内存：实心芯片方块 + 四边各三根圆角引脚 */
    val Memory = FreeIconSpec {
        roundRect(6.6f, 6.6f, 17.4f, 17.4f, 2.4f, filled = true)
        roundRect(7.6f, 3.2f, 9.6f, 7.2f, 0.9f, filled = true)
        roundRect(11.0f, 3.2f, 13.0f, 7.2f, 0.9f, filled = true)
        roundRect(14.4f, 3.2f, 16.4f, 7.2f, 0.9f, filled = true)
        roundRect(7.6f, 16.8f, 9.6f, 20.8f, 0.9f, filled = true)
        roundRect(11.0f, 16.8f, 13.0f, 20.8f, 0.9f, filled = true)
        roundRect(14.4f, 16.8f, 16.4f, 20.8f, 0.9f, filled = true)
        roundRect(3.2f, 7.6f, 7.2f, 9.6f, 0.9f, filled = true)
        roundRect(3.2f, 11.0f, 7.2f, 13.0f, 0.9f, filled = true)
        roundRect(3.2f, 14.4f, 7.2f, 16.4f, 0.9f, filled = true)
        roundRect(16.8f, 7.6f, 20.8f, 9.6f, 0.9f, filled = true)
        roundRect(16.8f, 11.0f, 20.8f, 13.0f, 0.9f, filled = true)
        roundRect(16.8f, 14.4f, 20.8f, 16.4f, 0.9f, filled = true)
    }

    /** 返回手势·侧滑：屏幕左缘竖条 + 向左圆头返回箭头 */
    val PredictiveBack = FreeIconSpec {
        roundRect(2.6f, 3.0f, 6.2f, 21.0f, 1.6f, filled = true)
        shape(filled = false, width = 3.0f) {
            moveTo(20.6f, 12.0f)
            lineTo(9.6f, 12.0f)
            moveTo(14.0f, 7.6f)
            lineTo(9.6f, 12.0f)
            lineTo(14.0f, 16.4f)
        }
    }

    /** 手电筒：宽灯头 + 收窄灯颈 + 圆角手柄，三段之间留白 */
    val Flashlight = FreeIconSpec {
        roundRect(4.4f, 2.8f, 19.6f, 5.4f, 1.3f, filled = true)
        shape(filled = true, width = 0.8f) {
            moveTo(5.6f, 7.0f)
            lineTo(18.4f, 7.0f)
            lineTo(17.0f, 9.8f)
            lineTo(13.8f, 11.6f)
            lineTo(10.2f, 11.6f)
            lineTo(7.0f, 9.8f)
            close()
        }
        roundRect(9.4f, 13.2f, 14.6f, 21.0f, 2.6f, filled = true)
    }

    /** 沉浸：手势指示条被一条斜向留白切开，表示隐藏指示条 */
    val NavBarImmersive = FreeIconSpec {
        shape(filled = true, width = 0.8f) {
            moveTo(11.4f, 10.0f)
            lineTo(4.8f, 10.0f)
            cubicTo(3.68f, 10.0f, 2.8f, 10.9f, 2.8f, 12.0f)
            cubicTo(2.8f, 13.1f, 3.68f, 14.0f, 4.8f, 14.0f)
            lineTo(9.0f, 14.0f)
            close()
        }
        shape(filled = true, width = 0.8f) {
            moveTo(13.8f, 10.0f)
            lineTo(19.2f, 10.0f)
            cubicTo(20.32f, 10.0f, 21.2f, 10.9f, 21.2f, 12.0f)
            cubicTo(21.2f, 13.1f, 20.32f, 14.0f, 19.2f, 14.0f)
            lineTo(11.4f, 14.0f)
            close()
        }
    }

    /** 横幅通知：圆角横幅外框 + 两道文本条 */
    val Banner = FreeIconSpec {
        roundRect(3.2f, 4.8f, 20.8f, 19.2f, 3.0f, filled = false, width = 2.8f)
        roundRect(7.6f, 8.6f, 16.4f, 11.2f, 1.3f, filled = true)
        roundRect(7.6f, 13.2f, 14.2f, 15.8f, 1.3f, filled = true)
    }

    /**
     * 灵动通知（流体云）：顶部收尖的水滴轮廓 + 下半部起伏液面波，2.2 圆头描边、无填充块。
     * 语义是「流体/液态」，与聊天/论坛类图标区分。
     */
    val FluidNotification = FreeIconSpec {
        shape(filled = false, width = 2.2f) {
            moveTo(12.0f, 3.4f)
            cubicTo(9.2f, 7.4f, 6.0f, 10.6f, 6.0f, 14.2f)
            cubicTo(6.0f, 17.6f, 8.7f, 20.2f, 12.0f, 20.2f)
            cubicTo(15.3f, 20.2f, 18.0f, 17.6f, 18.0f, 14.2f)
            cubicTo(18.0f, 10.6f, 14.8f, 7.4f, 12.0f, 3.4f)
            close()
        }
        // 液面：一条 S 形起伏波（圆头线），读作液体表面而不是文字气泡。
        shape(filled = false, width = 2.0f) {
            moveTo(8.0f, 14.8f)
            cubicTo(9.2f, 13.4f, 10.4f, 16.2f, 12.0f, 14.8f)
            cubicTo(13.6f, 13.4f, 14.8f, 16.2f, 16.0f, 14.8f)
        }
    }

    /**
     * 气泡通知：两个大小不同的圆气泡（一大一小、右下偏移），2.2 圆头描边、无填充块。
     * 与「滚动通知」的横幅图标区分，语义是悬浮气泡本身。
     */
    val Bubble = FreeIconSpec {
        circle(10.0f, 10.4f, 6.4f, filled = false, width = 2.2f)
        circle(17.4f, 17.6f, 3.6f, filled = false, width = 2.2f)
    }

    /** 电话：平滑实心听筒剪影（与未接来电通知同形） */
    val Phone = FreeIconSpec {
        shape(filled = true) {
            moveTo(6.62f, 10.79f)
            cubicTo(8.06f, 13.62f, 10.38f, 15.93f, 13.21f, 17.38f)
            lineTo(15.41f, 15.18f)
            cubicTo(15.68f, 14.91f, 16.08f, 14.82f, 16.43f, 14.94f)
            cubicTo(17.55f, 15.31f, 18.76f, 15.51f, 20.0f, 15.51f)
            cubicTo(20.55f, 15.51f, 21.0f, 15.96f, 21.0f, 16.51f)
            lineTo(21.0f, 20.0f)
            cubicTo(21.0f, 20.55f, 20.55f, 21.0f, 20.0f, 21.0f)
            cubicTo(10.61f, 21.0f, 3.0f, 13.39f, 3.0f, 4.0f)
            cubicTo(3.0f, 3.45f, 3.45f, 3.0f, 4.0f, 3.0f)
            lineTo(7.5f, 3.0f)
            cubicTo(8.05f, 3.0f, 8.5f, 3.45f, 8.5f, 4.0f)
            cubicTo(8.5f, 5.25f, 8.7f, 6.45f, 9.07f, 7.57f)
            cubicTo(9.18f, 7.92f, 9.1f, 8.31f, 8.82f, 8.59f)
            lineTo(6.62f, 10.79f)
            close()
        }
    }

    /** GitHub：透明底黑白 Octocat 猫剪影（浅色黑 / 深色白，彩色方案下仍保持黑白剪影），无白色圆底/描边 */
    val GitHub = FreeIconSpec {
        shape(filled = true) {
            moveTo(12f, 2.17f)
            cubicTo(6.43f, 2.17f, 1.92f, 6.68f, 1.92f, 12.25f)
            cubicTo(1.92f, 16.7f, 4.81f, 20.48f, 8.81f, 21.81f)
            cubicTo(9.32f, 21.91f, 9.5f, 21.6f, 9.5f, 21.33f)
            cubicTo(9.5f, 21.09f, 9.49f, 20.45f, 9.49f, 19.61f)
            cubicTo(6.68f, 20.22f, 6.09f, 18.26f, 6.09f, 18.26f)
            cubicTo(5.63f, 17.1f, 4.97f, 16.79f, 4.97f, 16.79f)
            cubicTo(4.06f, 16.16f, 5.04f, 16.18f, 5.04f, 16.18f)
            cubicTo(6.05f, 16.25f, 6.59f, 17.21f, 6.59f, 17.21f)
            cubicTo(7.49f, 18.76f, 8.95f, 18.31f, 9.52f, 18.05f)
            cubicTo(9.61f, 17.4f, 9.87f, 16.96f, 10.16f, 16.7f)
            cubicTo(7.92f, 16.45f, 5.57f, 15.59f, 5.57f, 11.72f)
            cubicTo(5.57f, 10.62f, 5.96f, 9.72f, 6.61f, 9.02f)
            cubicTo(6.49f, 8.76f, 6.15f, 7.74f, 6.69f, 6.35f)
            cubicTo(6.69f, 6.35f, 7.54f, 6.08f, 9.47f, 7.38f)
            cubicTo(10.27f, 7.16f, 11.13f, 7.05f, 11.99f, 7.04f)
            cubicTo(12.84f, 7.05f, 13.7f, 7.16f, 14.51f, 7.38f)
            cubicTo(16.42f, 6.08f, 17.27f, 6.35f, 17.27f, 6.35f)
            cubicTo(17.81f, 7.74f, 17.47f, 8.76f, 17.37f, 9.02f)
            cubicTo(18.01f, 9.72f, 18.4f, 10.62f, 18.4f, 11.72f)
            cubicTo(18.4f, 15.6f, 16.04f, 16.45f, 13.8f, 16.7f)
            cubicTo(14.15f, 17f, 14.48f, 17.62f, 14.48f, 18.56f)
            cubicTo(14.48f, 19.91f, 14.47f, 20.99f, 14.47f, 21.32f)
            cubicTo(14.47f, 21.59f, 14.65f, 21.9f, 15.16f, 21.8f)
            cubicTo(19.19f, 20.48f, 22.08f, 16.7f, 22.08f, 12.25f)
            cubicTo(22.08f, 6.68f, 17.57f, 2.17f, 12f, 2.17f)
        }
    }

    /** 定位图钉：平滑水滴轮廓 + 实心圆心（隐藏图标·定位行专用，避免系统资源绘成黑球） */
    val Location = FreeIconSpec {
        shape(filled = false, width = 2.6f) {
            moveTo(12.0f, 21.0f)
            cubicTo(12.0f, 21.0f, 5.6f, 14.2f, 5.6f, 9.8f)
            cubicTo(5.6f, 5.8f, 8.3f, 3.2f, 12.0f, 3.2f)
            cubicTo(15.7f, 3.2f, 18.4f, 5.8f, 18.4f, 9.8f)
            cubicTo(18.4f, 14.2f, 12.0f, 21.0f, 12.0f, 21.0f)
            close()
        }
        circle(12.0f, 9.8f, 2.4f, filled = true)
    }

    /** 贴边浮标：屏幕左缘竖条 + 贴边悬浮的圆角浮标条（与贴边白条同族，位于系统总览页） */
    val FloatHandle = FreeIconSpec {
        roundRect(2.2f, 3.2f, 4.8f, 20.8f, 1.3f, filled = true)
        roundRect(7.2f, 8.2f, 21.4f, 15.8f, 3.8f, filled = true)
    }

    // ---- 隐藏图标行自绘兜底图标（系统资源缺失时的清晰语义替代） ----

    /** 状态栏：屏幕圆角外框 + 顶部实心状态栏条 */
    val StatusBar = FreeIconSpec {
        roundRect(3.2f, 4.4f, 20.8f, 19.6f, 2.8f, filled = false, width = 2.0f)
        roundRect(5.6f, 7.0f, 18.4f, 9.6f, 1.2f, filled = true)
    }

    /** 蓝牙：竖线 + 两组右侧折线组成经典蓝牙符文 */
    val Bluetooth = FreeIconSpec {
        line(12.0f, 3.2f, 12.0f, 20.8f, width = 2.2f)
        shape(filled = false, width = 2.2f) {
            moveTo(12.0f, 3.2f)
            lineTo(16.8f, 7.4f)
            lineTo(7.2f, 16.6f)
            moveTo(12.0f, 20.8f)
            lineTo(16.8f, 16.6f)
            lineTo(7.2f, 7.4f)
        }
    }

    /** 电池：圆角电池外框 + 右侧正极凸块 + 内部电量条 */
    val Battery = FreeIconSpec {
        roundRect(2.8f, 7.2f, 18.4f, 16.8f, 2.4f, filled = false, width = 2.0f)
        roundRect(19.4f, 10.2f, 21.8f, 13.8f, 1.0f, filled = true)
        roundRect(5.6f, 9.8f, 11.8f, 14.2f, 1.0f, filled = true)
    }

    /** 耳机：顶部圆头头梁 + 左右两个实心耳罩 */
    val Headset = FreeIconSpec {
        arc(cx = 12.0f, cy = 12.4f, r = 7.0f, startAngle = 180f, sweepAngle = 180f, width = 2.4f)
        roundRect(4.2f, 12.2f, 8.0f, 19.2f, 1.8f, filled = true)
        roundRect(16.0f, 12.2f, 19.8f, 19.2f, 1.8f, filled = true)
    }

    /** NFC：圆角方框 + 居中 N 字形 */
    val Nfc = FreeIconSpec {
        roundRect(4.0f, 4.0f, 20.0f, 20.0f, 3.2f, filled = false, width = 2.0f)
        shape(filled = false, width = 2.2f) {
            moveTo(8.2f, 16.0f)
            lineTo(8.2f, 8.0f)
            lineTo(15.8f, 16.0f)
            lineTo(15.8f, 8.0f)
        }
    }

    // ===== 底栏专用图标：统一 2.2 圆头圆角描边、统一光学尺寸，不使用任何实心块面/官方彩色资源 =====

    /** 底栏·主页：圆角描边房屋轮廓 + 圆头门框 */
    val TabHome = FreeIconSpec {
        shape(filled = false, width = 2.2f) {
            moveTo(4.0f, 11.0f)
            lineTo(12.0f, 3.8f)
            lineTo(20.0f, 11.0f)
            lineTo(20.0f, 19.6f)
            lineTo(4.0f, 19.6f)
            close()
        }
        shape(filled = false, width = 2.2f) {
            moveTo(10.0f, 19.6f)
            lineTo(10.0f, 14.2f)
            lineTo(14.0f, 14.2f)
            lineTo(14.0f, 19.6f)
        }
    }

    /** 底栏·底角手势：圆头描边手掌（开口掌缘 + 四指 + 拇指） */
    val TabGesture = FreeIconSpec {
        shape(filled = false, width = 2.2f) {
            moveTo(7.0f, 12.8f)
            lineTo(7.0f, 17.0f)
            cubicTo(7.0f, 18.9f, 8.5f, 20.4f, 10.4f, 20.4f)
            lineTo(15.4f, 20.4f)
            cubicTo(17.3f, 20.4f, 18.8f, 18.9f, 18.8f, 17.0f)
            lineTo(18.8f, 12.8f)
        }
        line(8.6f, 13.0f, 8.6f, 6.4f, width = 2.2f)
        line(11.8f, 13.0f, 11.8f, 4.4f, width = 2.2f)
        line(15.0f, 13.0f, 15.0f, 5.8f, width = 2.2f)
        line(17.8f, 13.0f, 17.8f, 8.2f, width = 2.2f)
        line(4.2f, 12.4f, 7.2f, 14.8f, width = 2.2f)
    }

    /** 底栏·小窗：圆角屏幕线框 + 右下角圆角小窗线框（全描边，无实心块） */
    val TabZoom = FreeIconSpec {
        roundRect(3.4f, 4.6f, 20.6f, 19.4f, 3.0f, filled = false, width = 2.2f)
        roundRect(10.6f, 10.6f, 18.0f, 16.2f, 1.8f, filled = false, width = 2.2f)
    }

    /** 底栏·系统：两条圆头滑杆 + 两个圆头描边滑钮（全描边，无实心块） */
    val TabSystem = FreeIconSpec {
        line(3.4f, 7.6f, 6.2f, 7.6f, width = 2.2f)
        circle(8.8f, 7.6f, 2.6f, filled = false, width = 2.2f)
        line(11.4f, 7.6f, 20.6f, 7.6f, width = 2.2f)
        line(3.4f, 16.4f, 13.6f, 16.4f, width = 2.2f)
        circle(16.2f, 16.4f, 2.6f, filled = false, width = 2.2f)
        line(18.8f, 16.4f, 20.6f, 16.4f, width = 2.2f)
    }

    /** 静音：实心喇叭 + 从左下到右上的圆头斜杠 */
    val VolumeOff = FreeIconSpec {
        roundRect(3.2f, 9.8f, 6.8f, 14.2f, 1.2f, filled = true)
        shape(filled = true, width = 0.8f) {
            moveTo(6.6f, 9.8f)
            lineTo(11.2f, 6.2f)
            lineTo(11.2f, 17.8f)
            lineTo(6.6f, 14.2f)
            close()
        }
        line(4.2f, 20.0f, 19.8f, 4.4f, width = 2.2f)
    }
}
