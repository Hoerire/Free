package io.github.hoerire.free.ui.component

import io.github.hoerire.free.theme.FreeIconSpec

/**
 * 自研图标集（扁平实心风格）。
 *
 * 统一按 24x24 网格绘制：主体一律用 filled 的 path / roundRect / circle 组成实心块面，
 * 细节靠块面之间的留白（负空间）表达，不使用细描边。
 * 造型规则：主要块面厚度 2.4~3.8，圆头圆角收边，图形主体留 1.2~3 单位边距且不小于 2 单位，
 * 相邻块面之间保留清楚的负空间（主要间隙 1.2 单位以上），保证 20~24dp 下并排时视觉重量一致、轮廓清晰。
 * 新增图标：PredictiveBack（返回手势·侧滑，屏幕左缘 + 返回箭头）、
 * NavBarImmersive（横条沉浸，被斜向留白切开的手势指示条）。
 */
internal object FreeIcons {
    /** 首页：实心屋顶折带 + 两侧墙柱与门楣，中间留出屋门 */
    val Home = FreeIconSpec {
        path(
            listOf(
                10.9f to 3.2f, 11.4f to 2.9f, 12f to 2.8f, 12.6f to 2.9f,
                13.2f to 3.3f, 13.5f to 3.8f, 13.6f to 4.4f, 13.5f to 5f,
                13.1f to 5.6f, 5.1f to 13.2f, 4.6f to 13.5f, 4f to 13.6f,
                3.4f to 13.5f, 2.8f to 13.1f, 2.5f to 12.6f, 2.4f to 12f,
                2.5f to 11.4f, 2.9f to 10.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                21.1f to 10.8f, 21.5f to 11.4f, 21.6f to 12f, 21.5f to 12.6f,
                21.2f to 13.1f, 20.6f to 13.5f, 20f to 13.6f, 19.4f to 13.5f,
                18.9f to 13.2f, 10.9f to 5.6f, 10.5f to 5f, 10.4f to 4.4f,
                10.5f to 3.8f, 10.8f to 3.3f, 11.4f to 2.9f, 12f to 2.8f,
                12.6f to 2.9f, 13.1f to 3.2f,
            ),
            closed = true,
            filled = true,
        )
        circle(12f, 4.4f, 1.6f, filled = true)
        roundRect(4.8f, 10.8f, 9.8f, 20.8f, 1.6f, filled = true)
        roundRect(14.2f, 10.8f, 19.2f, 20.8f, 1.6f, filled = true)
        roundRect(4.8f, 10.8f, 19.2f, 15.2f, 1.6f, filled = true)
    }

    /** 返回：实心三角箭头 + 粗圆角箭杆 */
    val ArrowBack = FreeIconSpec {
        roundRect(9.4f, 10.2f, 20.8f, 13.8f, 1.8f, filled = true)
        path(
            listOf(
                3.6f to 12.6f, 3.4f to 12.3f, 3.3f to 12.1f, 3.3f to 11.9f,
                3.4f to 11.7f, 3.6f to 11.4f, 9.1f to 6.3f, 9.5f to 5.9f,
                9.9f to 5.8f, 10.2f to 5.9f, 10.3f to 6.2f, 10.4f to 6.9f,
                10.4f to 17.1f, 10.3f to 17.8f, 10.2f to 18.1f, 9.9f to 18.2f,
                9.5f to 18.1f, 9.1f to 17.7f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 右折角：实心圆头折带，折角圆润 */
    val ChevronRight = FreeIconSpec {
        path(
            listOf(
                16.7f to 10.8f, 17.1f to 11.3f, 17.2f to 11.9f, 17.1f to 12.6f,
                16.8f to 13.1f, 16.3f to 13.5f, 15.7f to 13.6f, 15f to 13.5f,
                14.5f to 13.2f, 8.3f to 7.4f, 7.9f to 6.9f, 7.8f to 6.3f,
                7.9f to 5.6f, 8.2f to 5.1f, 8.7f to 4.7f, 9.3f to 4.6f,
                10f to 4.7f, 10.5f to 5f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                10.5f to 19f, 10f to 19.3f, 9.3f to 19.4f, 8.7f to 19.3f,
                8.2f to 18.9f, 7.9f to 18.4f, 7.8f to 17.7f, 7.9f to 17.1f,
                8.3f to 16.6f, 14.5f to 10.8f, 15f to 10.5f, 15.7f to 10.4f,
                16.3f to 10.5f, 16.8f to 10.9f, 17.1f to 11.4f, 17.2f to 12.1f,
                17.1f to 12.7f, 16.7f to 13.2f,
            ),
            closed = true,
            filled = true,
        )
        circle(15.6f, 12f, 1.6f, filled = true)
    }

    /** 加号：两段实心圆角粗块交叉 */
    val Add = FreeIconSpec {
        roundRect(3.6f, 10.1f, 20.4f, 13.9f, 1.9f, filled = true)
        roundRect(10.1f, 3.6f, 13.9f, 20.4f, 1.9f, filled = true)
    }

    /** 减号：一段实心圆角粗块 */
    val Remove = FreeIconSpec {
        roundRect(3.6f, 10.1f, 20.4f, 13.9f, 1.9f, filled = true)
    }

    /** 对勾：圆头折带，折角与两端都收圆 */
    val Check = FreeIconSpec {
        path(
            listOf(
                10.8f to 16.1f, 11.2f to 16.7f, 11.3f to 17.4f, 11.2f to 18.1f,
                10.8f to 18.7f, 10.2f to 19.1f, 9.5f to 19.2f, 8.8f to 19.1f,
                8.2f to 18.7f, 3.6f to 14.1f, 3.2f to 13.5f, 3.1f to 12.8f,
                3.2f to 12.1f, 3.6f to 11.5f, 4.2f to 11.1f, 4.9f to 11f,
                5.6f to 11.1f, 6.2f to 11.5f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                17.9f to 5.8f, 18.5f to 5.4f, 19.1f to 5.2f, 19.8f to 5.3f,
                20.4f to 5.7f, 20.8f to 6.3f, 21f to 6.9f, 20.9f to 7.6f,
                20.5f to 8.2f, 10.8f to 18.6f, 10.2f to 19f, 9.6f to 19.2f,
                8.9f to 19.1f, 8.3f to 18.7f, 7.9f to 18.1f, 7.7f to 17.5f,
                7.8f to 16.8f, 8.2f to 16.2f,
            ),
            closed = true,
            filled = true,
        )
        circle(9.5f, 17.4f, 1.8f, filled = true)
    }

    /** 搜索：厚圆环 + 粗圆头手柄，手柄与圆环之间留白 */
    val Search = FreeIconSpec {
        path(
            listOf(
                17f to 10f, 16.8f to 11.5f, 16.4f to 12.8f, 15.7f to 14.1f,
                14.7f to 15.2f, 13.5f to 16.1f, 12.2f to 16.7f, 10.7f to 17f,
                9.3f to 17f, 7.8f to 16.7f, 6.5f to 16.1f, 5.3f to 15.2f,
                4.3f to 14.1f, 3.6f to 12.8f, 3.2f to 11.5f, 3f to 10f,
                3.2f to 8.5f, 3.6f to 7.2f, 4.3f to 5.9f, 5.3f to 4.8f,
                6.5f to 3.9f, 7.8f to 3.3f, 9.3f to 3f, 10.7f to 3f,
                12.2f to 3.3f, 13.5f to 3.9f, 14.7f to 4.8f, 15.7f to 5.9f,
                16.4f to 7.2f, 16.8f to 8.5f, 17f to 10f, 14.2f to 10f,
                14.1f to 9.1f, 13.8f to 8.3f, 13.4f to 7.5f, 12.8f to 6.9f,
                12.1f to 6.4f, 11.3f to 6f, 10.4f to 5.8f, 9.6f to 5.8f,
                8.7f to 6f, 7.9f to 6.4f, 7.2f to 6.9f, 6.6f to 7.5f,
                6.2f to 8.3f, 5.9f to 9.1f, 5.8f to 10f, 5.9f to 10.9f,
                6.2f to 11.7f, 6.6f to 12.5f, 7.2f to 13.1f, 7.9f to 13.6f,
                8.7f to 14f, 9.6f to 14.2f, 10.4f to 14.2f, 11.3f to 14f,
                12.1f to 13.6f, 12.8f to 13.1f, 13.4f to 12.5f, 13.8f to 11.7f,
                14.1f to 10.9f, 14.2f to 10f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                20.9f to 18.9f, 21.2f to 19.4f, 21.3f to 19.9f, 21.2f to 20.4f,
                20.9f to 20.9f, 20.4f to 21.2f, 19.9f to 21.3f, 19.4f to 21.2f,
                18.9f to 20.9f, 15.9f to 17.9f, 15.6f to 17.4f, 15.5f to 16.9f,
                15.6f to 16.4f, 15.9f to 15.9f, 16.4f to 15.6f, 16.9f to 15.5f,
                17.4f to 15.6f, 17.9f to 15.9f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 通知：实心铃铛（圆顶 + 外扩钟沿）+ 底部圆头铃舌 */
    val Notifications = FreeIconSpec {
        path(
            listOf(
                7f to 9.4f, 7.1f to 8.4f, 7.4f to 7.4f, 8f to 6.5f,
                8.7f to 5.7f, 9.5f to 5.1f, 10.5f to 4.6f, 11.5f to 4.4f,
                12.5f to 4.4f, 13.5f to 4.6f, 14.5f to 5.1f, 15.3f to 5.7f,
                16f to 6.5f, 16.6f to 7.4f, 16.9f to 8.4f, 17f to 9.4f,
                17.1f to 10.6f, 17.4f to 11.6f, 17.8f to 12.5f, 18.3f to 13.4f,
                18.9f to 14.2f, 19.4f to 14.8f, 19.4f to 16.4f, 4.6f to 16.4f,
                4.6f to 14.8f, 5.1f to 14.2f, 5.7f to 13.4f, 6.2f to 12.6f,
                6.6f to 11.6f, 6.9f to 10.6f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(3.2f, 14.8f, 20.8f, 17.6f, 1.4f, filled = true)
        roundRect(10.2f, 18.6f, 13.8f, 20.8f, 1.1f, filled = true)
    }

    /** 禁止：实心圆被一条斜向留白切成两块 */
    val Block = FreeIconSpec {
        path(
            listOf(
                4.8f to 17f, 4.4f to 16.4f, 3.7f to 15f, 3.3f to 13.5f,
                3.2f to 12f, 3.3f to 10.5f, 3.7f to 9f, 4.4f to 7.6f,
                5.3f to 6.3f, 6.3f to 5.3f, 7.6f to 4.4f, 9f to 3.7f,
                10.5f to 3.3f, 12f to 3.2f, 13.5f to 3.3f, 15f to 3.7f,
                16.4f to 4.4f, 17f to 4.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                20.8f to 12f, 20.7f to 13.5f, 20.3f to 15f, 19.6f to 16.4f,
                18.7f to 17.7f, 17.7f to 18.7f, 16.4f to 19.6f, 15f to 20.3f,
                13.5f to 20.7f, 12f to 20.8f, 10.5f to 20.7f, 9f to 20.3f,
                7.6f to 19.6f, 7f to 19.2f, 19.2f to 7f, 19.6f to 7.6f,
                20.3f to 9f, 20.7f to 10.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 免打扰：实心圆被一条横向留白切成上下两块，留白即减号 */
    val DoNotDisturbOn = FreeIconSpec {
        path(
            listOf(
                3.4f to 10.4f, 3.7f to 9f, 4.4f to 7.6f, 5.3f to 6.3f,
                6.3f to 5.3f, 7.6f to 4.4f, 9f to 3.7f, 10.5f to 3.3f,
                12f to 3.2f, 13.5f to 3.3f, 15f to 3.7f, 16.4f to 4.4f,
                17.7f to 5.3f, 18.7f to 6.3f, 19.6f to 7.6f, 20.3f to 9f,
                20.6f to 10.4f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                20.6f to 13.6f, 20.3f to 15f, 19.6f to 16.4f, 18.7f to 17.7f,
                17.7f to 18.7f, 16.4f to 19.6f, 15f to 20.3f, 13.5f to 20.7f,
                12f to 20.8f, 10.5f to 20.7f, 9f to 20.3f, 7.6f to 19.6f,
                6.3f to 18.7f, 5.3f to 17.7f, 4.4f to 16.4f, 3.7f to 15f,
                3.4f to 13.6f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 信息：厚圆环 + 圆点与圆角竖块组成 i */
    val Info = FreeIconSpec {
        path(
            listOf(
                20.8f to 12f, 20.6f to 13.8f, 20f to 15.6f, 19.1f to 17.2f,
                17.9f to 18.5f, 16.4f to 19.6f, 14.7f to 20.4f, 12.9f to 20.8f,
                11.1f to 20.8f, 9.3f to 20.4f, 7.6f to 19.6f, 6.1f to 18.5f,
                4.9f to 17.2f, 4f to 15.6f, 3.4f to 13.8f, 3.2f to 12f,
                3.4f to 10.2f, 4f to 8.4f, 4.9f to 6.8f, 6.1f to 5.5f,
                7.6f to 4.4f, 9.3f to 3.6f, 11.1f to 3.2f, 12.9f to 3.2f,
                14.7f to 3.6f, 16.4f to 4.4f, 17.9f to 5.5f, 19.1f to 6.8f,
                20f to 8.4f, 20.6f to 10.2f, 20.8f to 12f, 17.8f to 12f,
                17.7f to 10.8f, 17.3f to 9.6f, 16.7f to 8.6f, 15.9f to 7.7f,
                14.9f to 7f, 13.8f to 6.5f, 12.6f to 6.2f, 11.4f to 6.2f,
                10.2f to 6.5f, 9.1f to 7f, 8.1f to 7.7f, 7.3f to 8.6f,
                6.7f to 9.6f, 6.3f to 10.8f, 6.2f to 12f, 6.3f to 13.2f,
                6.7f to 14.4f, 7.3f to 15.4f, 8.1f to 16.3f, 9.1f to 17f,
                10.2f to 17.5f, 11.4f to 17.8f, 12.6f to 17.8f, 13.8f to 17.5f,
                14.9f to 17f, 15.9f to 16.3f, 16.7f to 15.4f, 17.3f to 14.4f,
                17.7f to 13.2f, 17.8f to 12f,
            ),
            closed = true,
            filled = true,
        )
        circle(12f, 7.6f, 1.5f, filled = true)
        roundRect(10.8f, 10.2f, 13.2f, 16.6f, 1.2f, filled = true)
    }

    /** 电源：顶部开口的厚圆环 + 穿过缺口的圆头竖块 */
    val PowerSettingsNew = FreeIconSpec {
        path(
            listOf(
                17.3f to 5.6f, 18.6f to 6.9f, 19.6f to 8.3f, 20.2f to 10f,
                20.6f to 11.7f, 20.5f to 13.5f, 20.1f to 15.2f, 19.4f to 16.8f,
                18.3f to 18.2f, 17f to 19.4f, 15.5f to 20.3f, 13.8f to 20.8f,
                12f to 21f, 10.2f to 20.8f, 8.5f to 20.3f, 7f to 19.4f,
                5.7f to 18.2f, 4.6f to 16.8f, 3.9f to 15.2f, 3.5f to 13.5f,
                3.4f to 11.7f, 3.8f to 10f, 4.4f to 8.3f, 5.4f to 6.9f,
                6.7f to 5.6f, 8.6f to 8f, 7.7f to 8.8f, 7.1f to 9.7f,
                6.6f to 10.8f, 6.4f to 11.9f, 6.4f to 13.1f, 6.7f to 14.2f,
                7.2f to 15.3f, 7.9f to 16.2f, 8.7f to 17f, 9.8f to 17.5f,
                10.9f to 17.9f, 12f to 18f, 13.1f to 17.9f, 14.2f to 17.5f,
                15.3f to 17f, 16.1f to 16.2f, 16.8f to 15.3f, 17.3f to 14.2f,
                17.6f to 13.1f, 17.6f to 11.9f, 17.4f to 10.8f, 16.9f to 9.7f,
                16.3f to 8.8f, 15.4f to 8f,
            ),
            closed = true,
            filled = true,
        )
        circle(16.4f, 6.8f, 1.5f, filled = true)
        circle(7.6f, 6.8f, 1.5f, filled = true)
        roundRect(10.6f, 2.6f, 13.4f, 11.8f, 1.4f, filled = true)
    }

    /** 扩展：实心拼图块，顶部与右侧各一个圆凸起，左侧半圆缺口 */
    val Extension = FreeIconSpec {
        path(
            listOf(
                5.2f to 7.8f, 16.8f to 7.8f, 17.7f to 7.9f, 18.3f to 8.3f,
                18.7f to 8.9f, 18.8f to 9.8f, 18.8f to 19f, 18.7f to 19.9f,
                18.3f to 20.5f, 17.7f to 20.9f, 16.8f to 21f, 5.2f to 21f,
                4.3f to 20.9f, 3.7f to 20.5f, 3.3f to 19.9f, 3.2f to 19f,
                3.2f to 16.2f, 3.9f to 16.1f, 4.5f to 15.8f, 5f to 15.3f,
                5.3f to 14.7f, 5.4f to 14f, 5.3f to 13.3f, 5f to 12.7f,
                4.5f to 12.2f, 3.9f to 11.9f, 3.2f to 11.8f, 3.2f to 9.8f,
                3.3f to 8.9f, 3.7f to 8.3f, 4.3f to 7.9f,
            ),
            closed = true,
            filled = true,
        )
        circle(12f, 5.8f, 2.8f, filled = true)
        circle(18.8f, 14f, 2.4f, filled = true)
    }

    /** 作用域：树状层级，顶部根节点 + 横梁 + 两个子节点 */
    val AccountTree = FreeIconSpec {
        circle(12f, 4.8f, 2.2f, filled = true)
        roundRect(10.8f, 4.8f, 13.2f, 13f, 1.2f, filled = true)
        roundRect(5f, 11.2f, 19f, 13.2f, 1f, filled = true)
        roundRect(4.8f, 12f, 7.2f, 16.2f, 1.2f, filled = true)
        roundRect(16.8f, 12f, 19.2f, 16.2f, 1.2f, filled = true)
        circle(6f, 18.2f, 2.2f, filled = true)
        circle(18f, 18.2f, 2.2f, filled = true)
    }

    /** 调节：两条实心圆角横杆 + 两个实心圆点卡在杆上 */
    val Tune = FreeIconSpec {
        roundRect(3.4f, 7f, 20.6f, 9.4f, 1.2f, filled = true)
        circle(8.6f, 8.2f, 3f, filled = true)
        roundRect(3.4f, 14.6f, 20.6f, 17f, 1.2f, filled = true)
        circle(15.4f, 15.8f, 3f, filled = true)
    }

    /** 计时：厚表圈 + 顶部表冠 + 圆头指针 */
    val Timer = FreeIconSpec {
        path(
            listOf(
                20.4f to 12.8f, 20.2f to 14.5f, 19.7f to 16.2f, 18.8f to 17.7f,
                17.6f to 19f, 16.2f to 20.1f, 14.6f to 20.8f, 12.9f to 21.2f,
                11.1f to 21.2f, 9.4f to 20.8f, 7.8f to 20.1f, 6.4f to 19f,
                5.2f to 17.7f, 4.3f to 16.2f, 3.8f to 14.5f, 3.6f to 12.8f,
                3.8f to 11.1f, 4.3f to 9.4f, 5.2f to 7.9f, 6.4f to 6.6f,
                7.8f to 5.5f, 9.4f to 4.8f, 11.1f to 4.4f, 12.9f to 4.4f,
                14.6f to 4.8f, 16.2f to 5.5f, 17.6f to 6.6f, 18.8f to 7.9f,
                19.7f to 9.4f, 20.2f to 11.1f, 20.4f to 12.8f, 17.4f to 12.8f,
                17.3f to 11.7f, 16.9f to 10.6f, 16.4f to 9.6f, 15.6f to 8.8f,
                14.7f to 8.1f, 13.7f to 7.7f, 12.6f to 7.4f, 11.4f to 7.4f,
                10.3f to 7.7f, 9.3f to 8.1f, 8.4f to 8.8f, 7.6f to 9.6f,
                7.1f to 10.6f, 6.7f to 11.7f, 6.6f to 12.8f, 6.7f to 13.9f,
                7.1f to 15f, 7.6f to 16f, 8.4f to 16.8f, 9.3f to 17.5f,
                10.3f to 17.9f, 11.4f to 18.2f, 12.6f to 18.2f, 13.7f to 17.9f,
                14.7f to 17.5f, 15.6f to 16.8f, 16.4f to 16f, 16.9f to 15f,
                17.3f to 13.9f, 17.4f to 12.8f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(9.8f, 2.6f, 14.2f, 4.8f, 1.1f, filled = true)
        roundRect(11.2f, 4.4f, 12.8f, 7.2f, 0.8f, filled = true)
        roundRect(10.8f, 8.4f, 13.2f, 14.6f, 1.2f, filled = true)
        roundRect(12f, 11.6f, 16.2f, 14f, 1.2f, filled = true)
    }

    /** 速度：上半厚圆弧表盘 + 斜出指针与圆心轴 */
    val Speed = FreeIconSpec {
        path(
            listOf(
                2.8f to 15.4f, 3f to 13.5f, 3.6f to 11.7f, 4.6f to 10f,
                5.8f to 8.6f, 7.4f to 7.4f, 9.2f to 6.7f, 11f to 6.3f,
                13f to 6.3f, 14.8f to 6.7f, 16.6f to 7.4f, 18.2f to 8.6f,
                19.4f to 10f, 20.4f to 11.7f, 21f to 13.5f, 21.2f to 15.4f,
                18.4f to 15.4f, 18.3f to 14.1f, 17.8f to 12.8f, 17.2f to 11.6f,
                16.3f to 10.6f, 15.2f to 9.9f, 14f to 9.3f, 12.7f to 9f,
                11.3f to 9f, 10f to 9.3f, 8.8f to 9.9f, 7.7f to 10.6f,
                6.8f to 11.6f, 6.2f to 12.8f, 5.7f to 14.1f, 5.6f to 15.4f,
            ),
            closed = true,
            filled = true,
        )
        circle(4.2f, 15.4f, 1.4f, filled = true)
        circle(19.8f, 15.4f, 1.4f, filled = true)
        path(
            listOf(
                14.7f to 8.5f, 15.1f to 8.1f, 15.5f to 7.9f, 16f to 7.9f,
                16.5f to 8.1f, 16.9f to 8.5f, 17.1f to 8.9f, 17.1f to 9.4f,
                16.9f to 9.9f, 13.1f to 15.7f, 12.7f to 16.1f, 12.3f to 16.3f,
                11.8f to 16.3f, 11.3f to 16.1f, 10.9f to 15.7f, 10.7f to 15.3f,
                10.7f to 14.8f, 10.9f to 14.3f,
            ),
            closed = true,
            filled = true,
        )
        circle(12f, 15.4f, 2.2f, filled = true)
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
        circle(12f, 5.6f, 2.2f, filled = true)
        circle(18.4f, 5.6f, 2.2f, filled = true)
        circle(5.6f, 12f, 2.2f, filled = true)
        circle(12f, 12f, 2.2f, filled = true)
        circle(18.4f, 12f, 2.2f, filled = true)
        circle(5.6f, 18.4f, 2.2f, filled = true)
        circle(12f, 18.4f, 2.2f, filled = true)
        circle(18.4f, 18.4f, 2.2f, filled = true)
    }

    /** 图层：顶部实心菱形 + 下方两道圆头折带，层间留白 */
    val Layers = FreeIconSpec {
        path(
            listOf(
                11.7f to 2.9f, 11.8f to 2.9f, 11.9f to 2.9f, 12.1f to 2.9f,
                12.2f to 2.9f, 12.3f to 2.9f, 20.2f to 7.1f, 20.5f to 7.3f,
                20.7f to 7.5f, 20.7f to 7.7f, 20.5f to 7.9f, 20.2f to 8.1f,
                12.3f to 12.3f, 12.2f to 12.3f, 12.1f to 12.3f, 11.9f to 12.3f,
                11.8f to 12.3f, 11.7f to 12.3f, 3.8f to 8.1f, 3.5f to 7.9f,
                3.3f to 7.7f, 3.3f to 7.5f, 3.5f to 7.3f, 3.8f to 7.1f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                12.6f to 14.6f, 13f to 14.9f, 13.2f to 15.4f, 13.3f to 15.9f,
                13.2f to 16.4f, 12.9f to 16.8f, 12.4f to 17f, 11.9f to 17.1f,
                11.4f to 17f, 3.4f to 13f, 3f to 12.7f, 2.8f to 12.2f,
                2.7f to 11.7f, 2.8f to 11.2f, 3.1f to 10.8f, 3.6f to 10.6f,
                4.1f to 10.5f, 4.6f to 10.6f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                19.4f to 10.6f, 19.9f to 10.5f, 20.4f to 10.6f, 20.9f to 10.8f,
                21.2f to 11.2f, 21.3f to 11.7f, 21.2f to 12.2f, 21f to 12.7f,
                20.6f to 13f, 12.6f to 17f, 12.1f to 17.1f, 11.6f to 17f,
                11.1f to 16.8f, 10.8f to 16.4f, 10.7f to 15.9f, 10.8f to 15.4f,
                11f to 14.9f, 11.4f to 14.6f,
            ),
            closed = true,
            filled = true,
        )
        circle(12f, 15.8f, 1.3f, filled = true)
        path(
            listOf(
                12.5f to 18.9f, 12.9f to 19.2f, 13.1f to 19.6f, 13.2f to 20.1f,
                13.1f to 20.5f, 12.8f to 20.9f, 12.4f to 21.1f, 11.9f to 21.2f,
                11.5f to 21.1f, 3.5f to 17.1f, 3.1f to 16.8f, 2.9f to 16.4f,
                2.8f to 15.9f, 2.9f to 15.5f, 3.2f to 15.1f, 3.6f to 14.9f,
                4.1f to 14.8f, 4.5f to 14.9f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                19.5f to 14.9f, 19.9f to 14.8f, 20.4f to 14.9f, 20.8f to 15.1f,
                21.1f to 15.5f, 21.2f to 15.9f, 21.1f to 16.4f, 20.9f to 16.8f,
                20.5f to 17.1f, 12.5f to 21.1f, 12.1f to 21.2f, 11.6f to 21.1f,
                11.2f to 20.9f, 10.9f to 20.5f, 10.8f to 20.1f, 10.9f to 19.6f,
                11.1f to 19.2f, 11.5f to 18.9f,
            ),
            closed = true,
            filled = true,
        )
        circle(12f, 20f, 1.2f, filled = true)
    }

    /** 复制：右下实心圆角页 + 左上 L 形页边，靠留白分出前后两页 */
    val ContentCopy = FreeIconSpec {
        roundRect(8.4f, 8.4f, 20.8f, 20.8f, 2.4f, filled = true)
        roundRect(3.2f, 3.2f, 16.4f, 6.2f, 1.4f, filled = true)
        roundRect(3.2f, 3.2f, 6.2f, 16.4f, 1.4f, filled = true)
    }

    /** 粘贴：圆角外框夹板 + 顶部实心夹子 + 两条内容行 */
    val ContentPaste = FreeIconSpec {
        roundRect(4.4f, 4.8f, 19.6f, 7.2f, 1.2f, filled = true)
        roundRect(4.4f, 18.4f, 19.6f, 20.8f, 1.2f, filled = true)
        roundRect(4.4f, 4.8f, 6.8f, 20.8f, 1.2f, filled = true)
        roundRect(17.2f, 4.8f, 19.6f, 20.8f, 1.2f, filled = true)
        roundRect(8.4f, 2.6f, 15.6f, 6.8f, 2f, filled = true)
        roundRect(8.8f, 10.3f, 15.2f, 12.5f, 1.1f, filled = true)
        roundRect(8.8f, 13.7f, 15.2f, 15.9f, 1.1f, filled = true)
    }

    /** 诊断模式：一条心电折线，语义是「检测 / 诊断」 */
    val Diagnostics = FreeIconSpec {
        path(
            listOf(
                2.8f to 12f, 7f to 12f, 9f to 6.4f, 12.2f to 17.6f, 14.6f to 12f, 21.2f to 12f,
            ),
            width = 2.2f,
        )
    }

    /** 分享日志：三个节点 + 两条连线（经典分享图形） */
    val Share = FreeIconSpec {
        path(listOf(9.2f to 10.6f, 15.2f to 7f), width = 2.2f)
        path(listOf(9.2f to 13.4f, 15.2f to 17f), width = 2.2f)
        circle(17.4f, 5.6f, 3f, filled = true)
        circle(6.4f, 12f, 3f, filled = true)
        circle(17.4f, 18.4f, 3f, filled = true)
    }

    /** 更新记录：左侧三个时间点 + 三条记录行（行宽递减），语义是「按时间排列的记录」 */
    val Changelog = FreeIconSpec {
        circle(5.2f, 6.8f, 1.4f, filled = true)
        circle(5.2f, 12f, 1.4f, filled = true)
        circle(5.2f, 17.2f, 1.4f, filled = true)
        roundRect(8.6f, 5.9f, 19.6f, 7.7f, 0.9f, filled = true)
        roundRect(8.6f, 11.1f, 19.6f, 12.9f, 0.9f, filled = true)
        roundRect(8.6f, 16.3f, 16.4f, 18.1f, 0.9f, filled = true)
    }

    /** 文档：实心外框 + 三条实心文本行，行与框之间留白 */
    val Description = FreeIconSpec {
        roundRect(4.6f, 3.2f, 19.4f, 5.6f, 1.2f, filled = true)
        roundRect(4.6f, 18.4f, 19.4f, 20.8f, 1.2f, filled = true)
        roundRect(4.6f, 3.2f, 7f, 20.8f, 1.2f, filled = true)
        roundRect(17f, 3.2f, 19.4f, 20.8f, 1.2f, filled = true)
        roundRect(9f, 7.5f, 15.4f, 9.7f, 1.1f, filled = true)
        roundRect(9f, 10.9f, 15.4f, 13.1f, 1.1f, filled = true)
        roundRect(9f, 14.3f, 13f, 16.5f, 1.1f, filled = true)
    }

    /** 锁定：实心锁体 + 厚半圆锁梁，梁两端落在锁体上 */
    val Lock = FreeIconSpec {
        roundRect(4.8f, 10.6f, 19.2f, 20.8f, 2.8f, filled = true)
        path(
            listOf(
                6.6f to 10.6f, 6.7f to 9.7f, 6.9f to 8.8f, 7.3f to 7.9f,
                7.9f to 7.1f, 8.5f to 6.5f, 9.3f to 5.9f, 10.2f to 5.5f,
                11.1f to 5.3f, 12f to 5.2f, 12.9f to 5.3f, 13.8f to 5.5f,
                14.7f to 5.9f, 15.5f to 6.5f, 16.1f to 7.1f, 16.7f to 7.9f,
                17.1f to 8.8f, 17.3f to 9.7f, 17.4f to 10.6f, 14.8f to 10.6f,
                14.8f to 10.1f, 14.6f to 9.6f, 14.4f to 9.2f, 14.1f to 8.8f,
                13.8f to 8.5f, 13.4f to 8.2f, 13f to 8f, 12.5f to 7.8f,
                12f to 7.8f, 11.5f to 7.8f, 11f to 8f, 10.6f to 8.2f,
                10.2f to 8.5f, 9.9f to 8.8f, 9.6f to 9.2f, 9.4f to 9.6f,
                9.2f to 10.1f, 9.2f to 10.6f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 解锁：实心锁体 + 右移上抬的锁梁，左侧留出开口 */
    val LockOpen = FreeIconSpec {
        roundRect(4.8f, 11.4f, 19.6f, 21f, 2.6f, filled = true)
        path(
            listOf(
                9f to 9.6f, 9.1f to 8.7f, 9.3f to 7.8f, 9.7f to 7f,
                10.2f to 6.3f, 10.9f to 5.6f, 11.6f to 5.1f, 12.4f to 4.7f,
                13.3f to 4.5f, 14.2f to 4.4f, 15.1f to 4.5f, 16f to 4.7f,
                16.8f to 5.1f, 17.5f to 5.6f, 18.2f to 6.3f, 18.7f to 7f,
                19.1f to 7.8f, 19.3f to 8.7f, 19.4f to 9.6f, 16.8f to 9.6f,
                16.8f to 9.1f, 16.6f to 8.7f, 16.5f to 8.3f, 16.2f to 7.9f,
                15.9f to 7.6f, 15.5f to 7.3f, 15.1f to 7.2f, 14.7f to 7f,
                14.2f to 7f, 13.7f to 7f, 13.3f to 7.2f, 12.9f to 7.3f,
                12.5f to 7.6f, 12.2f to 7.9f, 11.9f to 8.3f, 11.8f to 8.7f,
                11.6f to 9.1f, 11.6f to 9.6f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(16.8f, 9.4f, 19.4f, 12.4f, 1.3f, filled = true)
    }

    /** 隐藏：眼形厚边 + 瞳孔，被一条斜向留白切开 */
    val VisibilityOff = FreeIconSpec {
        path(
            listOf(
                2.8f to 12f, 3.6f to 10.9f, 4.5f to 9.9f, 5.3f to 9f,
                6.1f to 8.2f, 7f to 7.5f, 7.8f to 6.9f, 8.7f to 6.4f,
                9.5f to 6.1f, 10.3f to 5.8f, 11.2f to 5.7f, 12f to 5.6f,
                12.8f to 5.7f, 13.7f to 5.8f, 14.5f to 6.1f, 15.3f to 6.4f,
                15.6f to 6.6f, 14f to 8.1f, 13.7f to 8f, 12.8f to 7.9f,
                12f to 7.9f, 11.2f to 7.9f, 10.3f to 8f, 9.5f to 8.2f,
                8.7f to 8.4f, 7.8f to 8.7f, 7f to 9.1f, 6.1f to 9.6f,
                5.3f to 10.1f, 4.5f to 10.6f, 3.6f to 11.3f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                17.7f to 8.1f, 17.9f to 8.2f, 18.7f to 9f, 19.5f to 9.9f,
                20.4f to 10.9f, 21.2f to 12f, 20.4f to 11.3f, 19.5f to 10.6f,
                18.7f to 10.1f, 17.9f to 9.6f, 17f to 9.1f, 16.8f to 9f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                2.8f to 12f, 3.6f to 13.1f, 4.5f to 14.1f, 5.3f to 15f,
                6.1f to 15.8f, 6.3f to 15.9f, 7.2f to 15f, 7f to 14.9f,
                6.1f to 14.4f, 5.3f to 13.9f, 4.5f to 13.4f, 3.6f to 12.7f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                8.4f to 17.4f, 8.7f to 17.6f, 9.5f to 17.9f, 10.3f to 18.2f,
                11.2f to 18.3f, 12f to 18.4f, 12.8f to 18.3f, 13.7f to 18.2f,
                14.5f to 17.9f, 15.3f to 17.6f, 16.2f to 17.1f, 17f to 16.5f,
                17.9f to 15.8f, 18.7f to 15f, 19.5f to 14.1f, 20.4f to 13.1f,
                21.2f to 12f, 20.4f to 12.7f, 19.5f to 13.4f, 18.7f to 13.9f,
                17.9f to 14.4f, 17f to 14.9f, 16.2f to 15.3f, 15.3f to 15.6f,
                14.5f to 15.8f, 13.7f to 16f, 12.8f to 16.1f, 12f to 16.1f,
                11.2f to 16.1f, 10.3f to 16f, 10f to 15.9f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                9.5f to 12.7f, 9.4f to 12.5f, 9.4f to 12f, 9.4f to 11.5f,
                9.6f to 11.1f, 9.7f to 10.7f, 10f to 10.3f, 10.3f to 10f,
                10.7f to 9.7f, 11.1f to 9.6f, 11.5f to 9.4f, 12f to 9.4f,
                12.5f to 9.4f, 12.7f to 9.5f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                14.6f to 12f, 14.6f to 12.5f, 14.4f to 12.9f, 14.3f to 13.3f,
                14f to 13.7f, 13.7f to 14f, 13.3f to 14.3f, 12.9f to 14.4f,
                12.5f to 14.6f, 12f to 14.6f, 11.5f to 14.6f, 11.3f to 14.5f,
                14.5f to 11.3f, 14.6f to 11.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 灯泡：实心圆顶灯泡 + 收窄灯颈 + 两道圆头灯座，之间留白 */
    val Lightbulb = FreeIconSpec {
        circle(12f, 9.2f, 5.4f, filled = true)
        roundRect(9.4f, 11.8f, 14.6f, 16.4f, 2.2f, filled = true)
        roundRect(9.2f, 17.4f, 14.8f, 19.2f, 0.9f, filled = true)
        roundRect(10.4f, 19.9f, 13.6f, 21.2f, 0.7f, filled = true)
    }

    /** 浅色模式：实心太阳 + 八条圆头光芒 */
    val LightMode = FreeIconSpec {
        circle(12f, 12f, 3.9f, filled = true)
        roundRect(18.5f, 10.8f, 20f, 13.2f, 1.2f, filled = true)
        path(
            listOf(
                18.4f to 16.9f, 18.7f to 17.2f, 18.8f to 17.7f, 18.7f to 18.1f,
                18.4f to 18.4f, 18.1f to 18.7f, 17.7f to 18.8f, 17.2f to 18.7f,
                16.9f to 18.4f, 15.8f to 17.4f, 15.6f to 17f, 15.5f to 16.6f,
                15.6f to 16.2f, 15.8f to 15.8f, 16.2f to 15.6f, 16.6f to 15.5f,
                17f to 15.6f, 17.4f to 15.8f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(10.8f, 18.5f, 13.2f, 20f, 1.2f, filled = true)
        path(
            listOf(
                7.1f to 18.4f, 6.8f to 18.7f, 6.3f to 18.8f, 5.9f to 18.7f,
                5.6f to 18.4f, 5.3f to 18.1f, 5.2f to 17.7f, 5.3f to 17.2f,
                5.6f to 16.9f, 6.6f to 15.8f, 7f to 15.6f, 7.4f to 15.5f,
                7.8f to 15.6f, 8.2f to 15.8f, 8.4f to 16.2f, 8.5f to 16.6f,
                8.4f to 17f, 8.2f to 17.4f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(4f, 10.8f, 5.5f, 13.2f, 1.2f, filled = true)
        path(
            listOf(
                5.6f to 7.1f, 5.3f to 6.8f, 5.2f to 6.3f, 5.3f to 5.9f,
                5.6f to 5.6f, 5.9f to 5.3f, 6.3f to 5.2f, 6.8f to 5.3f,
                7.1f to 5.6f, 8.2f to 6.6f, 8.4f to 7f, 8.5f to 7.4f,
                8.4f to 7.8f, 8.2f to 8.2f, 7.8f to 8.4f, 7.4f to 8.5f,
                7f to 8.4f, 6.6f to 8.2f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(10.8f, 4f, 13.2f, 5.5f, 1.2f, filled = true)
        path(
            listOf(
                16.9f to 5.6f, 17.2f to 5.3f, 17.7f to 5.2f, 18.1f to 5.3f,
                18.4f to 5.6f, 18.7f to 5.9f, 18.8f to 6.3f, 18.7f to 6.8f,
                18.4f to 7.1f, 17.4f to 8.2f, 17f to 8.4f, 16.6f to 8.5f,
                16.2f to 8.4f, 15.8f to 8.2f, 15.6f to 7.8f, 15.5f to 7.4f,
                15.6f to 7f, 15.8f to 6.6f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 智能：实心四角星，角尖略作圆角 */
    val AutoAwesome = FreeIconSpec {
        path(
            listOf(
                11.7f to 3.5f, 11.8f to 3.3f, 11.9f to 3.2f, 12.1f to 3.2f,
                12.2f to 3.3f, 12.3f to 3.5f, 14.8f to 9f, 14.9f to 9f,
                14.9f to 9.1f, 15f to 9.1f, 15f to 9.2f, 20.5f to 11.7f,
                20.7f to 11.8f, 20.8f to 11.9f, 20.8f to 12.1f, 20.7f to 12.2f,
                20.5f to 12.3f, 15f to 14.8f, 15f to 14.9f, 14.9f to 14.9f,
                14.9f to 15f, 14.8f to 15f, 12.3f to 20.5f, 12.2f to 20.7f,
                12.1f to 20.8f, 11.9f to 20.8f, 11.8f to 20.7f, 11.7f to 20.5f,
                9.2f to 15f, 9.1f to 15f, 9.1f to 14.9f, 9f to 14.9f,
                9f to 14.8f, 3.5f to 12.3f, 3.3f to 12.2f, 3.2f to 12.1f,
                3.2f to 11.9f, 3.3f to 11.8f, 3.5f to 11.7f, 9f to 9.2f,
                9f to 9.1f, 9.1f to 9.1f, 9.1f to 9f, 9.2f to 9f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 光晕：实心圆 + 上下左右四条圆头光芒 */
    val Flare = FreeIconSpec {
        circle(12f, 12f, 4f, filled = true)
        roundRect(18.3f, 10.7f, 19.9f, 13.3f, 1.3f, filled = true)
        roundRect(4.1f, 10.7f, 5.7f, 13.3f, 1.3f, filled = true)
        roundRect(10.7f, 18.3f, 13.3f, 19.9f, 1.3f, filled = true)
        roundRect(10.7f, 4.1f, 13.3f, 5.7f, 1.3f, filled = true)
    }

    /** 模糊：中心实心圆 + 环形排布的实心小点 */
    val BlurCircular = FreeIconSpec {
        circle(12f, 12f, 3.6f, filled = true)
        circle(19.7f, 12f, 1.5f, filled = true)
        circle(17.4f, 17.4f, 1.5f, filled = true)
        circle(12f, 19.7f, 1.5f, filled = true)
        circle(6.6f, 17.4f, 1.5f, filled = true)
        circle(4.3f, 12f, 1.5f, filled = true)
        circle(6.6f, 6.6f, 1.5f, filled = true)
        circle(12f, 4.3f, 1.5f, filled = true)
        circle(17.4f, 6.6f, 1.5f, filled = true)
    }

    /** 对比度：左半实心 + 右半厚圆环 */
    val Contrast = FreeIconSpec {
        path(
            listOf(
                12f to 20.8f, 10.5f to 20.7f, 9f to 20.3f, 7.6f to 19.6f,
                6.3f to 18.7f, 5.3f to 17.7f, 4.4f to 16.4f, 3.7f to 15f,
                3.3f to 13.5f, 3.2f to 12f, 3.3f to 10.5f, 3.7f to 9f,
                4.4f to 7.6f, 5.3f to 6.3f, 6.3f to 5.3f, 7.6f to 4.4f,
                9f to 3.7f, 10.5f to 3.3f, 12f to 3.2f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                12f to 3.2f, 13.5f to 3.3f, 15f to 3.7f, 16.4f to 4.4f,
                17.7f to 5.3f, 18.7f to 6.3f, 19.6f to 7.6f, 20.3f to 9f,
                20.7f to 10.5f, 20.8f to 12f, 20.7f to 13.5f, 20.3f to 15f,
                19.6f to 16.4f, 18.7f to 17.7f, 17.7f to 18.7f, 16.4f to 19.6f,
                15f to 20.3f, 13.5f to 20.7f, 12f to 20.8f, 12f to 17.8f,
                13f to 17.7f, 14f to 17.5f, 14.9f to 17f, 15.7f to 16.4f,
                16.4f to 15.7f, 17f to 14.9f, 17.5f to 14f, 17.7f to 13f,
                17.8f to 12f, 17.7f to 11f, 17.5f to 10f, 17f to 9.1f,
                16.4f to 8.3f, 15.7f to 7.6f, 14.9f to 7f, 14f to 6.5f,
                13f to 6.3f, 12f to 6.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 不透明度：实心水滴，顶部收尖、底部圆鼓 */
    val Opacity = FreeIconSpec {
        path(
            listOf(
                12f to 2.8f, 12.3f to 4.1f, 12.8f to 5.3f, 13.4f to 6.5f,
                14.1f to 7.6f, 14.8f to 8.7f, 15.6f to 9.8f, 16.3f to 10.8f,
                17f to 11.9f, 17.5f to 12.8f, 17.7f to 13.8f, 17.8f to 14.8f,
                17.7f to 15.8f, 17.5f to 16.8f, 17f to 17.7f, 16.4f to 18.5f,
                15.7f to 19.2f, 14.9f to 19.8f, 14f to 20.3f, 13f to 20.5f,
                12f to 20.6f, 11f to 20.5f, 10f to 20.3f, 9.1f to 19.8f,
                8.3f to 19.2f, 7.6f to 18.5f, 7f to 17.7f, 6.5f to 16.8f,
                6.3f to 15.8f, 6.2f to 14.8f, 6.3f to 13.8f, 6.5f to 12.8f,
                7f to 11.9f, 7.7f to 10.8f, 8.4f to 9.8f, 9.2f to 8.7f,
                9.9f to 7.6f, 10.6f to 6.5f, 11.2f to 5.3f, 11.7f to 4.1f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 标尺：横向实心外框 + 内框顶部垂下的长短刻度 */
    val Straighten = FreeIconSpec {
        roundRect(2.8f, 7.8f, 21.2f, 10f, 1.2f, filled = true)
        roundRect(2.8f, 14f, 21.2f, 16.2f, 1.2f, filled = true)
        roundRect(2.8f, 7.8f, 5f, 16.2f, 1.2f, filled = true)
        roundRect(19f, 7.8f, 21.2f, 16.2f, 1.2f, filled = true)
        roundRect(6.4f, 10f, 7.8f, 13.6f, 0.5f, filled = true)
        roundRect(9.9f, 10f, 11.3f, 12.2f, 0.5f, filled = true)
        roundRect(13.4f, 10f, 14.8f, 13.6f, 0.5f, filled = true)
        roundRect(16.9f, 10f, 18.3f, 12.2f, 0.5f, filled = true)
    }

    /** 贴边白条：竖向圆头实心条（用于贴边白条外观与透明度） */
    val CropPortrait = FreeIconSpec {
        roundRect(8.2f, 2.8f, 15.8f, 21.2f, 3.8f, filled = true)
    }

    /** 屏幕旋转：实心手机 + 绕顶部的旋转箭头 */
    val ScreenRotation = FreeIconSpec {
        roundRect(8.8f, 8.6f, 15.2f, 15.4f, 1.8f, filled = true)
        path(
            listOf(
                2.8f to 11.7f, 3.1f to 9.8f, 3.7f to 8f, 4.7f to 6.4f,
                6f to 5f, 7.6f to 3.9f, 9.3f to 3.2f, 11.2f to 2.8f,
                13f to 2.9f, 14.9f to 3.3f, 16.6f to 4f, 18.2f to 5.2f,
                16.4f to 7.1f, 15.3f to 6.3f, 14.1f to 5.7f, 12.8f to 5.4f,
                11.4f to 5.4f, 10.1f to 5.7f, 8.8f to 6.2f, 7.7f to 7f,
                6.8f to 8f, 6f to 9.1f, 5.6f to 10.4f, 5.4f to 11.8f,
            ),
            closed = true,
            filled = true,
        )
        circle(4.1f, 11.7f, 1.3f, filled = true)
        path(
            listOf(
                16.4f to 7.2f, 16.3f to 7.3f, 16.2f to 7.5f, 16.2f to 7.6f,
                16.3f to 7.7f, 16.4f to 7.9f, 18.7f to 9.7f, 19.1f to 10f,
                19.3f to 10.1f, 19.5f to 10f, 19.6f to 9.7f, 19.5f to 9.2f,
                18.8f to 5.7f, 18.7f to 5.4f, 18.5f to 5.2f, 18.4f to 5.1f,
                18.1f to 5.2f, 17.9f to 5.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 画中画：实心外框 + 右下实心小窗，两者之间用留白分开 */
    val PictureInPicture = FreeIconSpec {
        roundRect(3.2f, 4f, 20.8f, 6.4f, 1.2f, filled = true)
        roundRect(3.2f, 17.6f, 20.8f, 20f, 1.2f, filled = true)
        roundRect(3.2f, 4f, 5.6f, 20f, 1.2f, filled = true)
        roundRect(18.4f, 4f, 20.8f, 20f, 1.2f, filled = true)
        roundRect(10.6f, 10.8f, 17.6f, 16.8f, 1.4f, filled = true)
    }

    /** 全屏展开：右上与左下两个圆角箭头，斜向中心相连 */
    val OpenInFull = FreeIconSpec {
        path(
            listOf(
                14.2f to 7.8f, 14.7f to 7.5f, 15.2f to 7.4f, 15.7f to 7.5f,
                16.2f to 7.8f, 16.5f to 8.3f, 16.6f to 8.8f, 16.5f to 9.3f,
                16.2f to 9.8f, 8.2f to 17.8f, 7.7f to 18.1f, 7.2f to 18.2f,
                6.7f to 18.1f, 6.2f to 17.8f, 5.9f to 17.3f, 5.8f to 16.8f,
                5.9f to 16.3f, 6.2f to 15.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                19.8f to 3.5f, 20.2f to 3.3f, 20.5f to 3.4f, 20.6f to 3.5f,
                20.7f to 3.8f, 20.5f to 4.2f, 19.2f to 8f, 19f to 8.3f,
                18.9f to 8.4f, 18.7f to 8.5f, 18.4f to 8.4f, 18.2f to 8.2f,
                15.8f to 5.8f, 15.6f to 5.6f, 15.5f to 5.3f, 15.6f to 5.1f,
                15.7f to 5f, 16f to 4.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                4.2f to 20.5f, 3.8f to 20.7f, 3.5f to 20.6f, 3.4f to 20.5f,
                3.3f to 20.2f, 3.5f to 19.8f, 4.8f to 16f, 5f to 15.7f,
                5.1f to 15.6f, 5.3f to 15.5f, 5.6f to 15.6f, 5.8f to 15.8f,
                8.2f to 18.2f, 8.4f to 18.4f, 8.5f to 18.7f, 8.4f to 18.9f,
                8.3f to 19f, 8f to 19.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 铺满：四角实心 L 形角块，向外指向 */
    val ZoomOutMap = FreeIconSpec {
        roundRect(3f, 3f, 9.2f, 5.4f, 1.2f, filled = true)
        roundRect(3f, 3f, 5.4f, 9.2f, 1.2f, filled = true)
        roundRect(14.8f, 3f, 21f, 5.4f, 1.2f, filled = true)
        roundRect(18.6f, 3f, 21f, 9.2f, 1.2f, filled = true)
        roundRect(3f, 18.6f, 9.2f, 21f, 1.2f, filled = true)
        roundRect(3f, 14.8f, 5.4f, 21f, 1.2f, filled = true)
        roundRect(14.8f, 18.6f, 21f, 21f, 1.2f, filled = true)
        roundRect(18.6f, 14.8f, 21f, 21f, 1.2f, filled = true)
    }

    /** 放大：厚圆环 + 环内实心加号 + 粗圆头手柄 */
    val ZoomIn = FreeIconSpec {
        path(
            listOf(
                17f to 10f, 16.8f to 11.5f, 16.4f to 12.8f, 15.7f to 14.1f,
                14.7f to 15.2f, 13.5f to 16.1f, 12.2f to 16.7f, 10.7f to 17f,
                9.3f to 17f, 7.8f to 16.7f, 6.5f to 16.1f, 5.3f to 15.2f,
                4.3f to 14.1f, 3.6f to 12.8f, 3.2f to 11.5f, 3f to 10f,
                3.2f to 8.5f, 3.6f to 7.2f, 4.3f to 5.9f, 5.3f to 4.8f,
                6.5f to 3.9f, 7.8f to 3.3f, 9.3f to 3f, 10.7f to 3f,
                12.2f to 3.3f, 13.5f to 3.9f, 14.7f to 4.8f, 15.7f to 5.9f,
                16.4f to 7.2f, 16.8f to 8.5f, 17f to 10f, 14.2f to 10f,
                14.1f to 9.1f, 13.8f to 8.3f, 13.4f to 7.5f, 12.8f to 6.9f,
                12.1f to 6.4f, 11.3f to 6f, 10.4f to 5.8f, 9.6f to 5.8f,
                8.7f to 6f, 7.9f to 6.4f, 7.2f to 6.9f, 6.6f to 7.5f,
                6.2f to 8.3f, 5.9f to 9.1f, 5.8f to 10f, 5.9f to 10.9f,
                6.2f to 11.7f, 6.6f to 12.5f, 7.2f to 13.1f, 7.9f to 13.6f,
                8.7f to 14f, 9.6f to 14.2f, 10.4f to 14.2f, 11.3f to 14f,
                12.1f to 13.6f, 12.8f to 13.1f, 13.4f to 12.5f, 13.8f to 11.7f,
                14.1f to 10.9f, 14.2f to 10f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(7.6f, 9f, 12.4f, 11f, 1f, filled = true)
        roundRect(9f, 7.6f, 11f, 12.4f, 1f, filled = true)
        path(
            listOf(
                20.9f to 18.9f, 21.2f to 19.4f, 21.3f to 19.9f, 21.2f to 20.4f,
                20.9f to 20.9f, 20.4f to 21.2f, 19.9f to 21.3f, 19.4f to 21.2f,
                18.9f to 20.9f, 15.9f to 17.9f, 15.6f to 17.4f, 15.5f to 16.9f,
                15.6f to 16.4f, 15.9f to 15.9f, 16.4f to 15.6f, 16.9f to 15.5f,
                17.4f to 15.6f, 17.9f to 15.9f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 新窗口打开：右下 L 形外框 + 右上外跳箭头 */
    val OpenInNew = FreeIconSpec {
        roundRect(3.4f, 4f, 6.2f, 20.8f, 1.2f, filled = true)
        roundRect(3.4f, 18f, 20.8f, 20.8f, 1.2f, filled = true)
        roundRect(3.4f, 4f, 9.8f, 6.8f, 1.2f, filled = true)
        roundRect(18f, 13.4f, 20.8f, 20.8f, 1.2f, filled = true)
        roundRect(13.4f, 3.2f, 21f, 6f, 1.4f, filled = true)
        roundRect(18.2f, 3.2f, 21f, 10.8f, 1.4f, filled = true)
        path(
            listOf(
                16.6f to 5.6f, 17.1f to 5.3f, 17.6f to 5.2f, 18.1f to 5.3f,
                18.6f to 5.6f, 18.9f to 6.1f, 19f to 6.6f, 18.9f to 7.1f,
                18.6f to 7.6f, 12.6f to 13.6f, 12.1f to 13.9f, 11.6f to 14f,
                11.1f to 13.9f, 10.6f to 13.6f, 10.3f to 13.1f, 10.2f to 12.6f,
                10.3f to 12.1f, 10.6f to 11.6f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 展开更多：上下两块圆角实心三角，中间留白 */
    val UnfoldMore = FreeIconSpec {
        path(
            listOf(
                11.4f to 3.7f, 11.7f to 3.6f, 11.9f to 3.5f, 12.1f to 3.5f,
                12.3f to 3.6f, 12.6f to 3.7f, 18.2f to 9.2f, 18.6f to 9.7f,
                18.8f to 10.1f, 18.7f to 10.4f, 18.3f to 10.5f, 17.6f to 10.6f,
                6.4f to 10.6f, 5.7f to 10.5f, 5.3f to 10.4f, 5.2f to 10.1f,
                5.4f to 9.7f, 5.8f to 9.2f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                12.6f to 20.3f, 12.3f to 20.4f, 12.1f to 20.5f, 11.9f to 20.5f,
                11.7f to 20.4f, 11.4f to 20.3f, 5.8f to 14.8f, 5.4f to 14.3f,
                5.2f to 13.9f, 5.3f to 13.6f, 5.7f to 13.5f, 6.4f to 13.4f,
                17.6f to 13.4f, 18.3f to 13.5f, 18.7f to 13.6f, 18.8f to 13.9f,
                18.6f to 14.3f, 18.2f to 14.8f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 收起：上下两块圆角实心三角尖端相对，中间留白 */
    val UnfoldLess = FreeIconSpec {
        path(
            listOf(
                6.5f to 5.6f, 6f to 5.1f, 5.9f to 4.7f, 6f to 4.4f,
                6.3f to 4.3f, 7f to 4.2f, 17f to 4.2f, 17.7f to 4.3f,
                18f to 4.4f, 18.1f to 4.7f, 18f to 5.1f, 17.5f to 5.6f,
                12.5f to 10.3f, 12.3f to 10.4f, 12.1f to 10.5f, 11.9f to 10.5f,
                11.7f to 10.4f, 11.5f to 10.3f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                6.5f to 18.4f, 6f to 18.9f, 5.9f to 19.3f, 6f to 19.6f,
                6.3f to 19.7f, 7f to 19.8f, 17f to 19.8f, 17.7f to 19.7f,
                18f to 19.6f, 18.1f to 19.3f, 18f to 18.9f, 17.5f to 18.4f,
                12.5f to 13.7f, 12.3f to 13.6f, 12.1f to 13.5f, 11.9f to 13.5f,
                11.7f to 13.6f, 11.5f to 13.7f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 上下互换：左箭头上行、右箭头下行，均为圆头箭杆 + 圆角三角头 */
    val SwapVert = FreeIconSpec {
        roundRect(6.4f, 8.4f, 9.2f, 19.6f, 1.4f, filled = true)
        path(
            listOf(
                7.2f to 3.7f, 7.5f to 3.4f, 7.7f to 3.3f, 7.9f to 3.3f,
                8.1f to 3.4f, 8.4f to 3.7f, 11.1f to 7.7f, 11.3f to 8.1f,
                11.3f to 8.4f, 11.2f to 8.6f, 10.9f to 8.8f, 10.5f to 8.8f,
                5.1f to 8.8f, 4.7f to 8.8f, 4.4f to 8.6f, 4.3f to 8.4f,
                4.3f to 8.1f, 4.5f to 7.7f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(14.8f, 4.4f, 17.6f, 15.6f, 1.4f, filled = true)
        path(
            listOf(
                16.8f to 20.3f, 16.5f to 20.6f, 16.3f to 20.7f, 16.1f to 20.7f,
                15.9f to 20.6f, 15.6f to 20.3f, 12.9f to 16.3f, 12.7f to 15.9f,
                12.7f to 15.6f, 12.8f to 15.4f, 13.1f to 15.2f, 13.5f to 15.2f,
                18.9f to 15.2f, 19.3f to 15.2f, 19.6f to 15.4f, 19.7f to 15.6f,
                19.7f to 15.9f, 19.5f to 16.3f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 上滑：底部起点圆点 + 向上圆头箭头 */
    val SwipeUp = FreeIconSpec {
        circle(12f, 19.2f, 1.7f, filled = true)
        roundRect(10.5f, 7.4f, 13.5f, 15f, 1.5f, filled = true)
        path(
            listOf(
                11.4f to 3.7f, 11.6f to 3.5f, 11.9f to 3.4f, 12.1f to 3.4f,
                12.4f to 3.5f, 12.6f to 3.7f, 16.5f to 8.3f, 16.8f to 8.8f,
                16.9f to 9.1f, 16.8f to 9.4f, 16.4f to 9.5f, 15.9f to 9.6f,
                8.1f to 9.6f, 7.6f to 9.5f, 7.2f to 9.4f, 7.1f to 9.1f,
                7.2f to 8.8f, 7.5f to 8.3f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 下滑：顶部起点圆点 + 向下圆头箭头 */
    val SwipeDown = FreeIconSpec {
        circle(12f, 4.8f, 1.7f, filled = true)
        roundRect(10.5f, 9f, 13.5f, 16.6f, 1.5f, filled = true)
        path(
            listOf(
                12.6f to 20.3f, 12.4f to 20.5f, 12.1f to 20.6f, 11.9f to 20.6f,
                11.6f to 20.5f, 11.4f to 20.3f, 7.5f to 15.7f, 7.2f to 15.2f,
                7.1f to 14.9f, 7.2f to 14.6f, 7.6f to 14.5f, 8.1f to 14.4f,
                15.9f to 14.4f, 16.4f to 14.5f, 16.8f to 14.6f, 16.9f to 14.9f,
                16.8f to 15.2f, 16.5f to 15.7f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 右滑：左侧起点圆点 + 向右圆头箭头 */
    val SwipeRight = FreeIconSpec {
        circle(4.8f, 12f, 1.7f, filled = true)
        roundRect(8.8f, 10.5f, 15f, 13.5f, 1.5f, filled = true)
        path(
            listOf(
                20.3f to 12.6f, 20.5f to 12.4f, 20.6f to 12.1f, 20.6f to 11.9f,
                20.5f to 11.6f, 20.3f to 11.4f, 15.7f to 7.5f, 15.2f to 7.2f,
                14.9f to 7.1f, 14.6f to 7.2f, 14.5f to 7.6f, 14.4f to 8.1f,
                14.4f to 15.9f, 14.5f to 16.4f, 14.6f to 16.8f, 14.9f to 16.9f,
                15.2f to 16.8f, 15.7f to 16.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 手势：实心手掌，四指以指缝留白分开，左侧拇指凸起 */
    val Gesture = FreeIconSpec {
        roundRect(7.8f, 12.4f, 19.4f, 21f, 2.8f, filled = true)
        roundRect(8f, 5.6f, 10.4f, 14.2f, 1.2f, filled = true)
        roundRect(11.1f, 3.6f, 13.5f, 14.2f, 1.2f, filled = true)
        roundRect(14.2f, 4.8f, 16.6f, 14.2f, 1.2f, filled = true)
        roundRect(17.3f, 7.2f, 19.4f, 14.2f, 1.1f, filled = true)
        path(
            listOf(
                9.4f to 14.8f, 9.9f to 15.2f, 10.1f to 15.7f, 10.1f to 16.3f,
                9.8f to 16.8f, 9.4f to 17.3f, 8.9f to 17.5f, 8.3f to 17.5f,
                7.8f to 17.2f, 4.6f to 15f, 4.1f to 14.6f, 3.9f to 14.1f,
                3.9f to 13.5f, 4.2f to 13f, 4.6f to 12.5f, 5.1f to 12.3f,
                5.7f to 12.3f, 6.2f to 12.6f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 点击：伸出的食指 + 掌部 + 指尖两侧的点击波纹 */
    val TouchApp = FreeIconSpec {
        roundRect(9.3f, 5.2f, 12.5f, 15f, 1.6f, filled = true)
        roundRect(7.6f, 13.6f, 17.4f, 21f, 2.8f, filled = true)
        roundRect(13.4f, 12.4f, 16f, 16f, 1.3f, filled = true)
        path(
            listOf(
                6.3f to 4.6f, 6.7f to 4f, 7.1f to 3.5f, 7.6f to 3f,
                8.1f to 2.6f, 8.5f to 3.2f, 8f to 3.5f, 7.6f to 3.9f,
                7.2f to 4.4f, 6.9f to 4.9f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                13.7f to 2.6f, 14.2f to 3f, 14.7f to 3.5f, 15.1f to 4f,
                15.5f to 4.6f, 14.9f to 4.9f, 14.6f to 4.4f, 14.2f to 3.9f,
                13.8f to 3.5f, 13.3f to 3.2f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                7.1f to 6.2f, 7.2f to 5.8f, 7.4f to 5.3f, 7.6f to 4.9f,
                7.8f to 4.6f, 8.1f to 4.2f, 8.6f to 4.7f, 8.4f to 5f,
                8.2f to 5.3f, 8f to 5.6f, 7.9f to 6f, 7.8f to 6.3f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                13.7f to 4.2f, 14f to 4.6f, 14.2f to 4.9f, 14.4f to 5.3f,
                14.6f to 5.8f, 14.7f to 6.2f, 14f to 6.3f, 13.9f to 6f,
                13.8f to 5.6f, 13.6f to 5.3f, 13.4f to 5f, 13.2f to 4.7f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 闪电：圆角实心闪电折块 */
    val ElectricalServices = FreeIconSpec {
        path(
            listOf(
                13.4f to 4.5f, 13.4f to 3.9f, 13.4f to 3.6f, 13.2f to 3.5f,
                12.9f to 3.7f, 12.5f to 4.1f, 5.7f to 12.6f, 5.5f to 12.9f,
                5.4f to 13.1f, 5.5f to 13.3f, 5.7f to 13.4f, 6f to 13.4f,
                10.6f to 13.4f, 10.8f to 13.4f, 11f to 13.5f, 11.1f to 13.6f,
                11.1f to 13.8f, 11.1f to 14f, 10.4f to 19.5f, 10.4f to 20.1f,
                10.5f to 20.4f, 10.6f to 20.5f, 10.9f to 20.3f, 11.3f to 19.9f,
                18.3f to 11.4f, 18.5f to 11.1f, 18.6f to 10.9f, 18.5f to 10.7f,
                18.3f to 10.6f, 17.9f to 10.6f, 13.4f to 10.6f, 13.2f to 10.6f,
                13f to 10.5f, 12.9f to 10.4f, 12.9f to 10.2f, 12.9f to 10f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 信号：三根高度递增的实心圆角柱 */
    val SignalCellularAlt = FreeIconSpec {
        roundRect(4f, 14.4f, 7.8f, 20.8f, 1.5f, filled = true)
        roundRect(10.1f, 10f, 13.9f, 20.8f, 1.5f, filled = true)
        roundRect(16.2f, 5.6f, 20f, 20.8f, 1.5f, filled = true)
    }

    /** 刷新：顶部开口的厚圆弧 + 末端实心箭头 */
    val Refresh = FreeIconSpec {
        path(
            listOf(
                19.6f to 16.4f, 18.6f to 17.9f, 17.3f to 19.1f, 15.7f to 20f,
                14f to 20.6f, 12.3f to 20.8f, 10.5f to 20.7f, 8.8f to 20.2f,
                7.2f to 19.4f, 5.8f to 18.2f, 4.6f to 16.8f, 3.8f to 15.2f,
                3.3f to 13.5f, 3.2f to 11.7f, 3.4f to 10f, 4f to 8.3f,
                4.9f to 6.7f, 6.1f to 5.4f, 7.6f to 4.4f, 9.2f to 3.6f,
                11f to 3.3f, 12.8f to 3.2f, 14.5f to 3.6f, 16.2f to 4.3f,
                17.7f to 5.3f, 15.9f to 7.4f, 14.8f to 6.7f, 13.7f to 6.3f,
                12.5f to 6f, 11.3f to 6f, 10.1f to 6.3f, 9f to 6.8f,
                8f to 7.5f, 7.2f to 8.4f, 6.6f to 9.5f, 6.2f to 10.6f,
                6f to 11.8f, 6.1f to 13f, 6.4f to 14.2f, 7f to 15.3f,
                7.8f to 16.2f, 8.7f to 17f, 9.8f to 17.6f, 11f to 17.9f,
                12.2f to 18f, 13.4f to 17.8f, 14.5f to 17.4f, 15.6f to 16.8f,
                16.5f to 16f, 17.2f to 15f,
            ),
            closed = true,
            filled = true,
        )
        circle(18.4f, 15.7f, 1.4f, filled = true)
        path(
            listOf(
                15.6f to 7.7f, 15.5f to 7.8f, 15.5f to 8f, 15.5f to 8.1f,
                15.6f to 8.3f, 15.7f to 8.4f, 18.3f to 10.1f, 18.7f to 10.3f,
                18.9f to 10.3f, 19.1f to 10.2f, 19.1f to 10f, 19.1f to 9.6f,
                18.4f to 5.6f, 18.3f to 5.3f, 18.2f to 5.1f, 18f to 5f,
                17.8f to 5.1f, 17.5f to 5.4f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 系统更新：向下圆头箭头 + U 形实心托盘 */
    val SystemUpdate = FreeIconSpec {
        roundRect(10.6f, 3.4f, 13.4f, 11.6f, 1.4f, filled = true)
        path(
            listOf(
                12.6f to 16.8f, 12.4f to 17f, 12.1f to 17.1f, 11.9f to 17.1f,
                11.6f to 17f, 11.4f to 16.8f, 7.7f to 12.7f, 7.3f to 12.3f,
                7.1f to 11.9f, 7.3f to 11.6f, 7.6f to 11.5f, 8.2f to 11.4f,
                15.8f to 11.4f, 16.4f to 11.5f, 16.7f to 11.6f, 16.9f to 11.9f,
                16.7f to 12.3f, 16.3f to 12.7f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(3.6f, 14.2f, 6.4f, 20.8f, 1.2f, filled = true)
        roundRect(3.6f, 18f, 20.4f, 20.8f, 1.2f, filled = true)
        roundRect(17.6f, 14.2f, 20.4f, 20.8f, 1.2f, filled = true)
    }

    /** 空格键：一枚实心圆角键帽 */
    val SpaceBar = FreeIconSpec {
        roundRect(2.8f, 8.8f, 21.2f, 15.2f, 3.2f, filled = true)
    }

    /** 键盘：两排实心键块 + 底部一条实心空格键 */
    val Keyboard = FreeIconSpec {
        roundRect(4f, 5.6f, 6.9f, 8.6f, 0.8f, filled = true)
        roundRect(4f, 10.4f, 6.9f, 13.4f, 0.8f, filled = true)
        roundRect(8.3f, 5.6f, 11.2f, 8.6f, 0.8f, filled = true)
        roundRect(8.3f, 10.4f, 11.2f, 13.4f, 0.8f, filled = true)
        roundRect(12.6f, 5.6f, 15.5f, 8.6f, 0.8f, filled = true)
        roundRect(12.6f, 10.4f, 15.5f, 13.4f, 0.8f, filled = true)
        roundRect(16.9f, 5.6f, 20f, 8.6f, 0.8f, filled = true)
        roundRect(16.9f, 10.4f, 20f, 13.4f, 0.8f, filled = true)
        roundRect(4f, 15.2f, 20f, 18.4f, 1.4f, filled = true)
    }

    /** 图钉：圆头帽 + 横向托肩 + 收尖针脚，三段之间留白 */
    val PushPin = FreeIconSpec {
        circle(12f, 7f, 4.2f, filled = true)
        roundRect(7.2f, 12.2f, 16.8f, 14.6f, 1.2f, filled = true)
        path(
            listOf(
                11.4f to 14.8f, 11.2f to 14.8f, 11f to 14.9f, 10.9f to 15f,
                10.9f to 15.2f, 10.9f to 15.4f, 11.5f to 18.7f, 11.7f to 19.6f,
                11.9f to 20f, 12.1f to 20f, 12.3f to 19.6f, 12.5f to 18.7f,
                13.1f to 15.4f, 13.1f to 15.2f, 13.1f to 15f, 13f to 14.9f,
                12.8f to 14.8f, 12.6f to 14.8f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 调节环：厚圆环 + 实心圆心 */
    val Adjust = FreeIconSpec {
        path(
            listOf(
                20.8f to 12f, 20.6f to 13.8f, 20f to 15.6f, 19.1f to 17.2f,
                17.9f to 18.5f, 16.4f to 19.6f, 14.7f to 20.4f, 12.9f to 20.8f,
                11.1f to 20.8f, 9.3f to 20.4f, 7.6f to 19.6f, 6.1f to 18.5f,
                4.9f to 17.2f, 4f to 15.6f, 3.4f to 13.8f, 3.2f to 12f,
                3.4f to 10.2f, 4f to 8.4f, 4.9f to 6.8f, 6.1f to 5.5f,
                7.6f to 4.4f, 9.3f to 3.6f, 11.1f to 3.2f, 12.9f to 3.2f,
                14.7f to 3.6f, 16.4f to 4.4f, 17.9f to 5.5f, 19.1f to 6.8f,
                20f to 8.4f, 20.6f to 10.2f, 20.8f to 12f, 17.8f to 12f,
                17.7f to 10.8f, 17.3f to 9.6f, 16.7f to 8.6f, 15.9f to 7.7f,
                14.9f to 7f, 13.8f to 6.5f, 12.6f to 6.2f, 11.4f to 6.2f,
                10.2f to 6.5f, 9.1f to 7f, 8.1f to 7.7f, 7.3f to 8.6f,
                6.7f to 9.6f, 6.3f to 10.8f, 6.2f to 12f, 6.3f to 13.2f,
                6.7f to 14.4f, 7.3f to 15.4f, 8.1f to 16.3f, 9.1f to 17f,
                10.2f to 17.5f, 11.4f to 17.8f, 12.6f to 17.8f, 13.8f to 17.5f,
                14.9f to 17f, 15.9f to 16.3f, 16.7f to 15.4f, 17.3f to 14.4f,
                17.7f to 13.2f, 17.8f to 12f,
            ),
            closed = true,
            filled = true,
        )
        circle(12f, 12f, 2.6f, filled = true)
    }

    /** 居中聚焦：四角圆头 L 形角块 + 实心圆心 */
    val CenterFocusStrong = FreeIconSpec {
        roundRect(3f, 3f, 9f, 5.4f, 1.2f, filled = true)
        roundRect(3f, 3f, 5.4f, 9f, 1.2f, filled = true)
        roundRect(15f, 3f, 21f, 5.4f, 1.2f, filled = true)
        roundRect(18.6f, 3f, 21f, 9f, 1.2f, filled = true)
        roundRect(3f, 18.6f, 9f, 21f, 1.2f, filled = true)
        roundRect(3f, 15f, 5.4f, 21f, 1.2f, filled = true)
        roundRect(15f, 18.6f, 21f, 21f, 1.2f, filled = true)
        roundRect(18.6f, 15f, 21f, 21f, 1.2f, filled = true)
        circle(12f, 12f, 3.2f, filled = true)
    }

    /** 图片：实心外框 + 实心太阳点 + 底部山形，三者之间留白 */
    val Image = FreeIconSpec {
        roundRect(3.4f, 4.2f, 20.6f, 6.6f, 1.2f, filled = true)
        roundRect(3.4f, 17.4f, 20.6f, 19.8f, 1.2f, filled = true)
        roundRect(3.4f, 4.2f, 5.8f, 19.8f, 1.2f, filled = true)
        roundRect(18.2f, 4.2f, 20.6f, 19.8f, 1.2f, filled = true)
        circle(15.4f, 9.4f, 1.7f, filled = true)
        path(
            listOf(
                7.1f to 17.4f, 6.9f to 17.4f, 6.7f to 17.3f, 6.7f to 17.2f,
                6.7f to 17f, 6.8f to 16.8f, 10.1f to 11.5f, 10.2f to 11.3f,
                10.3f to 11.2f, 10.5f to 11.2f, 10.6f to 11.3f, 10.8f to 11.4f,
                13.1f to 14.4f, 13.2f to 14.5f, 13.3f to 14.6f, 13.5f to 14.6f,
                13.6f to 14.6f, 13.7f to 14.5f, 15f to 13f, 15.2f to 12.9f,
                15.3f to 12.8f, 15.4f to 12.8f, 15.6f to 12.9f, 15.7f to 13.1f,
                17.7f to 16.8f, 17.8f to 17f, 17.8f to 17.2f, 17.7f to 17.3f,
                17.6f to 17.4f, 17.3f to 17.4f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 游戏：街机摇杆（底座 + 摇杆 + 球头 + 按键） */
    val SportsEsports = FreeIconSpec {
        roundRect(3.2f, 15.2f, 20.8f, 20.8f, 2.8f, filled = true)
        roundRect(10.8f, 7.6f, 13.2f, 15.6f, 1.2f, filled = true)
        circle(12f, 6.2f, 3f, filled = true)
        circle(17.2f, 14.6f, 2f, filled = true)
    }

    /** 清理：实心桶盖 + 提手 + 梯形实心桶身，盖与桶身留白 */
    val DeleteSweep = FreeIconSpec {
        roundRect(3.2f, 5.4f, 20.8f, 8.2f, 1.4f, filled = true)
        roundRect(9f, 2.8f, 15f, 5.2f, 1.2f, filled = true)
        path(
            listOf(
                6.2f to 10.9f, 6.2f to 10.5f, 6.3f to 10.1f, 6.5f to 9.8f,
                6.9f to 9.7f, 7.4f to 9.6f, 16.6f to 9.6f, 17.1f to 9.7f,
                17.5f to 9.8f, 17.7f to 10.1f, 17.8f to 10.5f, 17.8f to 10.9f,
                16.7f to 19.7f, 16.6f to 20.1f, 16.5f to 20.4f, 16.2f to 20.6f,
                15.9f to 20.8f, 15.5f to 20.8f, 8.5f to 20.8f, 8.1f to 20.8f,
                7.8f to 20.6f, 7.5f to 20.4f, 7.4f to 20.1f, 7.3f to 19.7f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 论坛：两块实心气泡，左上带尾巴，右下略小 */
    val Forum = FreeIconSpec {
        roundRect(2.8f, 3.2f, 13.8f, 10.8f, 2.6f, filled = true)
        path(
            listOf(
                5.3f to 10f, 5.1f to 10f, 5f to 10.1f, 4.9f to 10.2f,
                4.8f to 10.3f, 4.8f to 10.5f, 4.8f to 13.6f, 4.8f to 14f,
                4.9f to 14.2f, 5.1f to 14.3f, 5.3f to 14.2f, 5.7f to 13.9f,
                8.7f to 10.9f, 9f to 10.5f, 9.1f to 10.3f, 9f to 10.1f,
                8.8f to 10f, 8.4f to 10f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(9.8f, 12.8f, 21.2f, 20.4f, 2.6f, filled = true)
        path(
            listOf(
                18.5f to 19.8f, 18.3f to 19.8f, 18.2f to 19.9f, 18.1f to 20f,
                18f to 20.1f, 18f to 20.3f, 18f to 20.8f, 18f to 21.2f,
                18.1f to 21.4f, 18.3f to 21.4f, 18.5f to 21.4f, 18.8f to 21.2f,
                19.7f to 20.6f, 20f to 20.3f, 20.2f to 20.1f, 20.1f to 19.9f,
                19.9f to 19.8f, 19.5f to 19.8f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 库存：实心盖条 + 下方实心圆角箱体，中间留白 */
    val Inventory2 = FreeIconSpec {
        roundRect(3.2f, 4.8f, 20.8f, 9.2f, 2.2f, filled = true)
        roundRect(4.6f, 10.6f, 19.4f, 20.8f, 2.6f, filled = true)
    }

    /** 手机：竖版实心外框 + 听筒短条 + 底部导航指示条 */
    val PhoneAndroid = FreeIconSpec {
        roundRect(6.2f, 2.8f, 17.8f, 5.2f, 2f, filled = true)
        roundRect(6.2f, 18.8f, 17.8f, 21.2f, 2f, filled = true)
        roundRect(6.2f, 2.8f, 8.6f, 21.2f, 2f, filled = true)
        roundRect(15.4f, 2.8f, 17.8f, 21.2f, 2f, filled = true)
        roundRect(9.9f, 5.9f, 14.1f, 7.1f, 0.6f, filled = true)
        roundRect(10f, 16.7f, 14f, 18.1f, 0.7f, filled = true)
    }

    /** 内存：实心芯片方块 + 四边各三根实心圆角引脚 */
    val Memory = FreeIconSpec {
        roundRect(6.4f, 6.4f, 17.6f, 17.6f, 2.4f, filled = true)
        roundRect(7f, 3.2f, 9f, 6.8f, 0.6f, filled = true)
        roundRect(7f, 17.2f, 9f, 20.8f, 0.6f, filled = true)
        roundRect(3.2f, 7f, 6.8f, 9f, 0.6f, filled = true)
        roundRect(17.2f, 7f, 20.8f, 9f, 0.6f, filled = true)
        roundRect(11f, 3.2f, 13f, 6.8f, 0.6f, filled = true)
        roundRect(11f, 17.2f, 13f, 20.8f, 0.6f, filled = true)
        roundRect(3.2f, 11f, 6.8f, 13f, 0.6f, filled = true)
        roundRect(17.2f, 11f, 20.8f, 13f, 0.6f, filled = true)
        roundRect(15f, 3.2f, 17f, 6.8f, 0.6f, filled = true)
        roundRect(15f, 17.2f, 17f, 20.8f, 0.6f, filled = true)
        roundRect(3.2f, 15f, 6.8f, 17f, 0.6f, filled = true)
        roundRect(17.2f, 15f, 20.8f, 17f, 0.6f, filled = true)
    }

    /** 返回手势·侧滑：屏幕左缘竖条 + 向左返回箭头（区别于普通返回键与手掌手势） */
    val PredictiveBack = FreeIconSpec {
        roundRect(3f, 3.4f, 5.6f, 20.6f, 1.3f, filled = true)
        path(
            listOf(
                8.4f to 12.6f, 8.2f to 12.3f, 8.1f to 12.1f, 8.1f to 11.9f,
                8.2f to 11.7f, 8.4f to 11.4f, 12.2f to 7.6f, 12.7f to 7.2f,
                13.1f to 7f, 13.4f to 7.1f, 13.5f to 7.5f, 13.6f to 8.1f,
                13.6f to 15.9f, 13.5f to 16.5f, 13.4f to 16.9f, 13.1f to 17f,
                12.7f to 16.8f, 12.2f to 16.4f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(12.2f, 10.2f, 20.8f, 13.8f, 1.8f, filled = true)
    }

    /** 手电筒：宽灯头 + 灯颈 + 圆头手柄，三段之间留白 */
    val Flashlight = FreeIconSpec {
        roundRect(4.6f, 2.4f, 19.4f, 5.2f, 1.4f, filled = true)
        path(
            listOf(
                5.2f to 6.4f, 18.8f to 6.4f, 17.2f to 9.2f, 13.7f to 11.6f,
                10.3f to 11.6f, 6.8f to 9.2f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(9.0f, 12.9f, 15.0f, 20.8f, 3.0f, filled = true)
    }

    /** 横条沉浸：手势指示条（横向细长圆条）被斜向留白切开，表示隐藏指示条 */
    val NavBarImmersive = FreeIconSpec {
        path(
            listOf(
                8.2f to 14f, 4.8f to 14f, 4.4f to 14f, 4f to 13.8f,
                3.7f to 13.7f, 3.4f to 13.4f, 3.1f to 13.1f, 3f to 12.8f,
                2.8f to 12.4f, 2.8f to 12f, 2.8f to 11.6f, 3f to 11.2f,
                3.1f to 10.9f, 3.4f to 10.6f, 3.7f to 10.3f, 4f to 10.2f,
                4.4f to 10f, 4.8f to 10f, 12.2f to 10f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                19.2f to 10f, 19.6f to 10f, 20f to 10.2f, 20.3f to 10.3f,
                20.6f to 10.6f, 20.9f to 10.9f, 21f to 11.2f, 21.2f to 11.6f,
                21.2f to 12f, 21.2f to 12.4f, 21f to 12.8f, 20.9f to 13.1f,
                20.6f to 13.4f, 20.3f to 13.7f, 20f to 13.8f, 19.6f to 14f,
                19.2f to 14f, 11.8f to 14f, 15.8f to 10f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 横幅通知：圆角横幅外框 + 两道圆头文本条，条与框之间留白 */
    val Banner = FreeIconSpec {
        roundRect(2.8f, 5.2f, 21.2f, 7.6f, 1.2f, filled = true)
        roundRect(2.8f, 16.4f, 21.2f, 18.8f, 1.2f, filled = true)
        roundRect(2.8f, 5.2f, 5.2f, 18.8f, 1.2f, filled = true)
        roundRect(18.8f, 5.2f, 21.2f, 18.8f, 1.2f, filled = true)
        roundRect(7.2f, 8.6f, 16.8f, 10.8f, 1.1f, filled = true)
        roundRect(7.2f, 13.2f, 14f, 15.4f, 1.1f, filled = true)
    }

    /** 电话：斜置实心听筒（上下圆角盖 + 中间弯柄），与未接来电通知同形 */
    val Phone = FreeIconSpec {
        path(
            listOf(
                7.0f to 12.2f, 6.2f to 10.9f, 5.8f to 9.5f, 5.6f to 8.3f,
                5.8f to 7.1f, 6.2f to 6.2f, 6.7f to 5.7f, 7.3f to 5.4f,
                7.9f to 5.3f, 8.6f to 5.4f, 9.2f to 5.6f, 10.8f to 6.3f,
                11.3f to 6.6f, 11.6f to 7.0f, 11.8f to 7.6f, 11.9f to 8.1f,
                11.7f to 8.7f, 11.1f to 10.3f, 11.0f to 10.5f, 11.0f to 10.8f,
                11.0f to 11.1f, 11.2f to 11.3f, 11.4f to 11.5f, 11.9f to 12.0f,
                12.4f to 12.4f, 12.9f to 12.8f, 13.5f to 13.2f, 14.1f to 13.5f,
                14.4f to 13.6f, 14.7f to 13.6f, 15.0f to 13.6f, 15.3f to 13.5f,
                15.6f to 13.3f, 17.2f to 12.2f, 17.7f to 11.9f, 18.2f to 11.9f,
                18.8f to 11.9f, 19.3f to 12.2f, 19.7f to 12.6f, 20.6f to 13.7f,
                20.9f to 14.3f, 21.0f to 14.9f, 21.0f to 15.4f, 20.7f to 16.0f,
                20.3f to 16.4f, 19.5f to 16.9f, 18.7f to 17.3f, 17.9f to 17.5f,
                17.0f to 17.6f, 16.0f to 17.6f, 14.0f to 17.2f, 12.0f to 16.4f,
                10.2f to 15.3f, 8.5f to 13.9f,
            ),
            closed = true,
            filled = true,
        )
    }
}
