package io.github.hoerire.free.ui.component

/**
 * 自研图标集（扁平实心风格）。
 *
 * 统一按 24x24 网格绘制：主体一律用 filled 的 path / roundRect / circle 组成实心块面，
 * 细节靠块面之间的留白（负空间）表达，不再使用 2 单位细描边。
 * 所有形状至少留 1.6 单位边距；圆角矩形取 0.4~3.2 的圆角，手绘多边形用 0.5~1 单位切角收圆，
 * 每个图标的实心面积刻意接近，保证并排出现时视觉重量一致。
 */
internal object FreeIcons {
    /** 首页：实心屋顶折带 + 两侧墙柱，中间靠留白让出屋门 */
    val Home = FreeIconSpec {
        path(
            listOf(
                3f to 11.1f, 3.5f to 10f, 11.5f to 3.3f, 12.5f to 3.3f,
                20.5f to 10f, 21f to 11.1f, 21f to 12.2f, 20.5f to 12.5f,
                12.5f to 6f, 11.5f to 6f, 3.5f to 12.5f, 3f to 12.2f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(4.6f, 11.6f, 9.3f, 20.8f, 2f, filled = true)
        roundRect(14.7f, 11.6f, 19.4f, 20.8f, 2f, filled = true)
        roundRect(4.6f, 11.6f, 19.4f, 15.2f, 2f, filled = true)
    }

    /** 返回：实心三角箭头 + 粗圆角箭杆 */
    val ArrowBack = FreeIconSpec {
        roundRect(7.4f, 10.1f, 20.6f, 13.9f, 1.9f, filled = true)
        path(
            listOf(
                9.8f to 5.8f, 9f to 5.5f, 4f to 11.1f, 4f to 12.9f,
                9f to 18.5f, 9.8f to 18.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 右折角：实心折带，折角处留出圆角 */
    val ChevronRight = FreeIconSpec {
        path(
            listOf(
                7.2f to 4.8f, 8f to 4.8f, 15.5f to 11.6f, 15.5f to 12.4f,
                8f to 19.2f, 7.2f to 19.2f, 5.4f to 17.6f, 5.5f to 16.8f,
                10.7f to 12.4f, 10.7f to 11.6f, 5.5f to 7.2f, 5.4f to 6.4f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 加号：两段实心圆角粗块交叉 */
    val Add = FreeIconSpec {
        roundRect(4.6f, 10.1f, 19.4f, 13.9f, 1.9f, filled = true)
        roundRect(10.1f, 4.6f, 13.9f, 19.4f, 1.9f, filled = true)
    }

    /** 减号：一段实心圆角粗块 */
    val Remove = FreeIconSpec {
        roundRect(4.6f, 10.1f, 19.4f, 13.9f, 1.9f, filled = true)
    }

    /** 对勾：实心折带，两端与折角都是圆头 */
    val Check = FreeIconSpec {
        path(
            listOf(
                3.4f to 13.4f, 8.2f to 18f, 9f to 18.5f, 9.9f to 18.4f,
                10.7f to 17.9f, 20.9f to 6.7f, 21.2f to 5.1f, 20f to 3.9f,
                18.3f to 4.5f, 8.1f to 15.7f, 8.9f to 15.2f, 9.8f to 15.1f,
                10.6f to 15.6f, 5.8f to 11f, 4.1f to 10.6f, 2.9f to 11.8f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 搜索：厚圆环（实心环带）+ 粗圆头手柄，手柄与环留出空隙 */
    val Search = FreeIconSpec {
        path(
            listOf(
                17.2f to 10.4f, 17.1f to 11.8f, 16.6f to 13.2f, 15.9f to 14.4f,
                15f to 15.5f, 13.8f to 16.3f, 12.5f to 16.9f, 11.1f to 17.2f,
                9.7f to 17.2f, 8.3f to 16.9f, 7f to 16.3f, 5.8f to 15.5f,
                4.9f to 14.4f, 4.2f to 13.2f, 3.7f to 11.8f, 3.6f to 10.4f,
                3.7f to 9f, 4.2f to 7.6f, 4.9f to 6.4f, 5.8f to 5.3f,
                7f to 4.5f, 8.3f to 3.9f, 9.7f to 3.6f, 11.1f to 3.6f,
                12.5f to 3.9f, 13.8f to 4.5f, 15f to 5.3f, 15.9f to 6.4f,
                16.6f to 7.6f, 17.1f to 9f, 17.2f to 10.4f, 14.4f to 10.4f,
                14.3f to 9.6f, 14.1f to 8.8f, 13.6f to 8f, 13.1f to 7.4f,
                12.4f to 6.9f, 11.6f to 6.6f, 10.8f to 6.4f, 10f to 6.4f,
                9.2f to 6.6f, 8.4f to 6.9f, 7.7f to 7.4f, 7.2f to 8f,
                6.7f to 8.8f, 6.5f to 9.6f, 6.4f to 10.4f, 6.5f to 11.2f,
                6.7f to 12f, 7.2f to 12.8f, 7.7f to 13.4f, 8.4f to 13.9f,
                9.2f to 14.2f, 10f to 14.4f, 10.8f to 14.4f, 11.6f to 14.2f,
                12.4f to 13.9f, 13.1f to 13.4f, 13.6f to 12.8f, 14.1f to 12f,
                14.3f to 11.2f, 14.4f to 10.4f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                13.8f to 16f, 18.6f to 20.8f, 20.1f to 21.1f, 21.1f to 20.1f,
                20.8f to 18.6f, 16f to 13.8f, 14.5f to 13.5f, 13.5f to 14.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 通知：实心铃铛（半椭圆罩 + 加宽下沿）+ 底部短圆角条 */
    val Notifications = FreeIconSpec {
        path(
            listOf(
                5f to 15.2f, 5.1f to 13f, 5.5f to 10.9f, 6.2f to 9f,
                7.1f to 7.3f, 8.1f to 5.9f, 9.3f to 4.9f, 10.6f to 4.2f,
                12f to 4f, 13.4f to 4.2f, 14.7f to 4.9f, 15.9f to 5.9f,
                16.9f to 7.3f, 17.8f to 9f, 18.5f to 10.9f, 18.9f to 13f,
                19f to 15.2f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(3.6f, 14.4f, 20.4f, 17.2f, 1.4f, filled = true)
        roundRect(10.4f, 18.6f, 13.6f, 20.2f, 0.8f, filled = true)
    }

    /** 禁止：实心圆被一条斜向留白切成两块，不用描边圆 + 斜杠 */
    val Block = FreeIconSpec {
        path(
            listOf(
                20.6f to 12f, 20.5f to 13.3f, 20.2f to 14.7f, 19.7f to 15.9f,
                19f to 17.1f, 18.1f to 18.1f, 17.1f to 19f, 15.9f to 19.7f,
                14.7f to 20.2f, 13.3f to 20.5f, 12f to 20.6f, 10.7f to 20.5f,
                9.3f to 20.2f, 8.1f to 19.7f, 6.9f to 19f, 6.9f to 18.9f,
                18.9f to 6.9f, 19f to 6.9f, 19.7f to 8.1f, 20.2f to 9.3f,
                20.5f to 10.7f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                5.1f to 17.1f, 5f to 17.1f, 4.3f to 15.9f, 3.8f to 14.7f,
                3.5f to 13.3f, 3.4f to 12f, 3.5f to 10.7f, 3.8f to 9.3f,
                4.3f to 8.1f, 5f to 6.9f, 5.9f to 5.9f, 6.9f to 5f,
                8.1f to 4.3f, 9.3f to 3.8f, 10.7f to 3.5f, 12f to 3.4f,
                13.3f to 3.5f, 14.7f to 3.8f, 15.9f to 4.3f, 17.1f to 5f,
                17.1f to 5.1f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 免打扰：实心圆被一条横向留白切上下两块，留白即“减号” */
    val DoNotDisturbOn = FreeIconSpec {
        path(
            listOf(
                20.5f to 13.3f, 20.5f to 13.3f, 20.2f to 14.7f, 19.7f to 15.9f,
                19f to 17.1f, 18.1f to 18.1f, 17.1f to 19f, 15.9f to 19.7f,
                14.7f to 20.2f, 13.3f to 20.5f, 12f to 20.6f, 10.7f to 20.5f,
                9.3f to 20.2f, 8.1f to 19.7f, 6.9f to 19f, 5.9f to 18.1f,
                5f to 17.1f, 4.3f to 15.9f, 3.8f to 14.7f, 3.5f to 13.3f,
                3.5f to 13.3f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                3.5f to 10.7f, 3.5f to 10.7f, 3.8f to 9.3f, 4.3f to 8.1f,
                5f to 6.9f, 5.9f to 5.9f, 6.9f to 5f, 8.1f to 4.3f,
                9.3f to 3.8f, 10.7f to 3.5f, 12f to 3.4f, 13.3f to 3.5f,
                14.7f to 3.8f, 15.9f to 4.3f, 17.1f to 5f, 18.1f to 5.9f,
                19f to 6.9f, 19.7f to 8.1f, 20.2f to 9.3f, 20.5f to 10.7f,
                20.5f to 10.7f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 信息：厚圆环 + 实心圆点与竖块组成 i */
    val Info = FreeIconSpec {
        path(
            listOf(
                20.6f to 12f, 20.4f to 13.8f, 19.9f to 15.5f, 19f to 17.1f,
                17.8f to 18.4f, 16.3f to 19.4f, 14.7f to 20.2f, 12.9f to 20.6f,
                11.1f to 20.6f, 9.3f to 20.2f, 7.7f to 19.4f, 6.2f to 18.4f,
                5f to 17.1f, 4.1f to 15.5f, 3.6f to 13.8f, 3.4f to 12f,
                3.6f to 10.2f, 4.1f to 8.5f, 5f to 6.9f, 6.2f to 5.6f,
                7.7f to 4.6f, 9.3f to 3.8f, 11.1f to 3.4f, 12.9f to 3.4f,
                14.7f to 3.8f, 16.3f to 4.6f, 17.8f to 5.6f, 19f to 6.9f,
                19.9f to 8.5f, 20.4f to 10.2f, 20.6f to 12f, 17.8f to 12f,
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
        roundRect(10.7f, 10.3f, 13.3f, 16.6f, 1.2f, filled = true)
    }

    /** 电源：厚圆弧（顶部留缺口）+ 实心竖块穿过缺口 */
    val PowerSettingsNew = FreeIconSpec {
        path(
            listOf(
                16.5f to 4.2f, 18f to 5.3f, 19.3f to 6.7f, 20.2f to 8.3f,
                20.8f to 10.1f, 21f to 12f, 20.8f to 13.9f, 20.2f to 15.7f,
                19.3f to 17.3f, 18f to 18.7f, 16.5f to 19.8f, 14.8f to 20.6f,
                12.9f to 21f, 11.1f to 21f, 9.2f to 20.6f, 7.5f to 19.8f,
                6f to 18.7f, 4.7f to 17.3f, 3.8f to 15.7f, 3.2f to 13.9f,
                3f to 12f, 3.2f to 10.1f, 3.8f to 8.3f, 4.7f to 6.7f,
                6f to 5.3f, 7.5f to 4.2f, 8.9f to 6.6f, 7.9f to 7.4f,
                7f to 8.4f, 6.3f to 9.5f, 5.9f to 10.7f, 5.8f to 12f,
                5.9f to 13.3f, 6.3f to 14.5f, 7f to 15.6f, 7.9f to 16.6f,
                8.9f to 17.4f, 10.1f to 17.9f, 11.4f to 18.2f, 12.6f to 18.2f,
                13.9f to 17.9f, 15.1f to 17.4f, 16.1f to 16.6f, 17f to 15.6f,
                17.7f to 14.5f, 18.1f to 13.3f, 18.2f to 12f, 18.1f to 10.7f,
                17.7f to 9.5f, 17f to 8.4f, 16.1f to 7.4f, 15.1f to 6.6f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(10.8f, 3.2f, 13.2f, 12.2f, 1.2f, filled = true)
    }

    /** 扩展：实心拼图块，左侧与上方各一个圆凸起，靠凸起区分于锁 */
    val Extension = FreeIconSpec {
        path(
            listOf(
                4.9f to 9.4f, 4.9f to 9f, 5f to 8.7f, 5.2f to 8.4f,
                5.4f to 8.1f, 5.7f to 7.9f, 6f to 7.7f, 6.3f to 7.6f,
                6.7f to 7.6f, 9.4f to 7.6f, 9.4f to 7.6f, 9.6f to 6.5f,
                10.3f to 5.5f, 11.3f to 4.8f, 12.4f to 4.6f, 13.5f to 4.8f,
                14.5f to 5.5f, 15.2f to 6.5f, 15.4f to 7.6f, 18.1f to 7.6f,
                18.1f to 7.6f, 18.5f to 7.6f, 18.8f to 7.7f, 19.1f to 7.9f,
                19.4f to 8.1f, 19.6f to 8.4f, 19.8f to 8.7f, 19.9f to 9f,
                19.9f to 9.4f, 19.9f to 11f, 19.9f to 11f, 18.8f to 11.2f,
                17.8f to 11.8f, 17.2f to 12.8f, 17f to 13.9f, 17.2f to 15f,
                17.8f to 16f, 18.8f to 16.6f, 19.9f to 16.8f, 19.9f to 18.4f,
                19.9f to 18.4f, 19.9f to 18.8f, 19.8f to 19.1f, 19.6f to 19.4f,
                19.4f to 19.7f, 19.1f to 19.9f, 18.8f to 20.1f, 18.5f to 20.2f,
                18.1f to 20.2f, 6.7f to 20.2f, 6.7f to 20.2f, 6.3f to 20.2f,
                6f to 20.1f, 5.7f to 19.9f, 5.4f to 19.7f, 5.2f to 19.4f,
                5f to 19.1f, 4.9f to 18.8f, 4.9f to 18.4f, 4.9f to 16.9f,
                4.9f to 16.9f, 3.8f to 16.7f, 2.8f to 16f, 2.1f to 15f,
                1.9f to 13.9f, 2.1f to 12.8f, 2.8f to 11.8f, 3.8f to 11.1f,
                4.9f to 10.9f, 4.9f to 9.4f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 账号树：实心主干、横梁、分支梁 + 两个实心节点 */
    val AccountTree = FreeIconSpec {
        roundRect(4.9f, 3.6f, 7.1f, 16.4f, 1.1f, filled = true)
        roundRect(4.9f, 4.6f, 17.8f, 6.8f, 1.1f, filled = true)
        roundRect(15.6f, 4.6f, 17.8f, 16.4f, 1.1f, filled = true)
        circle(6f, 18.4f, 2f, filled = true)
        circle(16.7f, 18.4f, 2f, filled = true)
    }

    /** 调节：两条实心圆角横杆 + 两个实心圆点卡在杆上 */
    val Tune = FreeIconSpec {
        roundRect(3.6f, 7.9f, 20.4f, 10.1f, 1.1f, filled = true)
        circle(8.8f, 9f, 2.9f, filled = true)
        roundRect(3.6f, 14.8f, 20.4f, 17f, 1.1f, filled = true)
        circle(15.2f, 15.9f, 2.9f, filled = true)
    }

    /** 计时：厚表圈 + 顶部表冠 + 实心指针 */
    val Timer = FreeIconSpec {
        path(
            listOf(
                20.3f to 13.4f, 20.1f to 15.1f, 19.6f to 16.8f, 18.7f to 18.3f,
                17.6f to 19.6f, 16.2f to 20.6f, 14.6f to 21.3f, 12.9f to 21.7f,
                11.1f to 21.7f, 9.4f to 21.3f, 7.9f to 20.6f, 6.4f to 19.6f,
                5.3f to 18.3f, 4.4f to 16.8f, 3.9f to 15.1f, 3.7f to 13.4f,
                3.9f to 11.7f, 4.4f to 10f, 5.3f to 8.5f, 6.4f to 7.2f,
                7.8f to 6.2f, 9.4f to 5.5f, 11.1f to 5.1f, 12.9f to 5.1f,
                14.6f to 5.5f, 16.2f to 6.2f, 17.6f to 7.2f, 18.7f to 8.5f,
                19.6f to 10f, 20.1f to 11.7f, 20.3f to 13.4f, 17.7f to 13.4f,
                17.6f to 12.2f, 17.2f to 11.1f, 16.6f to 10f, 15.8f to 9.2f,
                14.9f to 8.5f, 13.8f to 8f, 12.6f to 7.7f, 11.4f to 7.7f,
                10.2f to 8f, 9.1f to 8.5f, 8.2f to 9.2f, 7.4f to 10f,
                6.8f to 11.1f, 6.4f to 12.2f, 6.3f to 13.4f, 6.4f to 14.6f,
                6.8f to 15.7f, 7.4f to 16.8f, 8.2f to 17.6f, 9.2f to 18.3f,
                10.2f to 18.8f, 11.4f to 19.1f, 12.6f to 19.1f, 13.8f to 18.8f,
                14.9f to 18.3f, 15.8f to 17.6f, 16.6f to 16.8f, 17.2f to 15.7f,
                17.6f to 14.6f, 17.7f to 13.4f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(10f, 3f, 14f, 5.2f, 1.1f, filled = true)
        roundRect(11.1f, 4.9f, 12.9f, 7.2f, 0.9f, filled = true)
        roundRect(11f, 9.2f, 13f, 14.6f, 1f, filled = true)
        roundRect(12.2f, 12.6f, 16.2f, 14.6f, 1f, filled = true)
    }

    /** 速度：下半开口的厚圆弧 + 从圆心斜出的实心指针 */
    val Speed = FreeIconSpec {
        path(
            listOf(
                2.8f to 15f, 3f to 13.1f, 3.6f to 11.3f, 4.6f to 9.6f,
                5.8f to 8.2f, 7.4f to 7f, 9.2f to 6.3f, 11f to 5.9f,
                13f to 5.9f, 14.8f to 6.3f, 16.6f to 7f, 18.2f to 8.2f,
                19.4f to 9.6f, 20.4f to 11.3f, 21f to 13.1f, 21.2f to 15f,
                18.4f to 15f, 18.3f to 13.7f, 17.8f to 12.4f, 17.2f to 11.2f,
                16.3f to 10.2f, 15.2f to 9.5f, 14f to 8.9f, 12.7f to 8.6f,
                11.3f to 8.6f, 10f to 8.9f, 8.8f to 9.5f, 7.7f to 10.2f,
                6.8f to 11.2f, 6.2f to 12.4f, 5.7f to 13.7f, 5.6f to 15f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                13f to 15.8f, 17.9f to 10f, 18.1f to 8.8f, 17.1f to 7.9f,
                15.9f to 8.4f, 11f to 14.2f, 10.8f to 15.4f, 11.8f to 16.3f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 小组件：四个实心圆角块按网格排布 */
    val Widgets = FreeIconSpec {
        roundRect(3.8f, 3.8f, 10.6f, 10.6f, 2.4f, filled = true)
        roundRect(13.4f, 3.8f, 20.2f, 10.6f, 2.4f, filled = true)
        roundRect(3.8f, 13.4f, 10.6f, 20.2f, 2.4f, filled = true)
        roundRect(13.4f, 13.4f, 20.2f, 20.2f, 2.4f, filled = true)
    }

    /** 应用：九宫格实心圆点 */
    val Apps = FreeIconSpec {
        circle(6f, 6f, 2f, filled = true)
        circle(12f, 6f, 2f, filled = true)
        circle(18f, 6f, 2f, filled = true)
        circle(6f, 12f, 2f, filled = true)
        circle(12f, 12f, 2f, filled = true)
        circle(18f, 12f, 2f, filled = true)
        circle(6f, 18f, 2f, filled = true)
        circle(12f, 18f, 2f, filled = true)
        circle(18f, 18f, 2f, filled = true)
    }

    /** 图层：顶部实心菱形 + 下方折带，层与层之间留白 */
    val Layers = FreeIconSpec {
        path(
            listOf(
                11.5f to 3.1f, 12.5f to 3.1f, 20.5f to 6.9f, 20.5f to 7.5f,
                12.5f to 11.3f, 11.5f to 11.3f, 3.5f to 7.5f, 3.5f to 6.9f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                3f to 12.9f, 3.4f to 12.6f, 11.6f to 16.6f, 12.4f to 16.6f,
                20.6f to 12.6f, 21f to 12.9f, 21f to 13.9f, 20.6f to 14.6f,
                12.4f to 18.6f, 11.6f to 18.6f, 3.4f to 14.6f, 3f to 13.9f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 复制：右下实心块 + 左上 L 形页边，靠留白分出前后两页 */
    val ContentCopy = FreeIconSpec {
        roundRect(8.2f, 8.2f, 20.4f, 20.4f, 2.4f, filled = true)
        path(
            listOf(
                4.2f to 10.4f, 3.6f to 9.8f, 3.6f to 4.2f, 4.2f to 3.6f,
                16f to 3.6f, 16.6f to 4.2f, 16.6f to 6f, 16f to 6.6f,
                7.2f to 6.6f, 6.6f to 7.2f, 6.6f to 9.8f, 6f to 10.4f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 粘贴：实心板 + 顶部实心夹子 */
    val ContentPaste = FreeIconSpec {
        roundRect(4.8f, 4.6f, 19.2f, 20.6f, 2.6f, filled = true)
        roundRect(8.6f, 2.6f, 15.4f, 6.8f, 1.6f, filled = true)
    }

    /** 文档：实心外框 + 三条实心文本行，行与框之间留白 */
    val Description = FreeIconSpec {
        roundRect(4.8f, 3.4f, 19.2f, 5.6f, 0.6f, filled = true)
        roundRect(4.8f, 18.6f, 19.2f, 20.8f, 0.6f, filled = true)
        roundRect(4.8f, 3.4f, 7f, 20.8f, 0.6f, filled = true)
        roundRect(17f, 3.4f, 19.2f, 20.8f, 0.6f, filled = true)
        roundRect(8.6f, 7.2f, 15.6f, 9.4f, 0.9f, filled = true)
        roundRect(8.6f, 11f, 15.6f, 13.2f, 0.9f, filled = true)
        roundRect(8.6f, 14.8f, 13f, 17f, 0.9f, filled = true)
    }

    /** 锁定：实心锁体 + 厚半圆锁梁（梁两端落在锁体上） */
    val Lock = FreeIconSpec {
        roundRect(5f, 10.6f, 19f, 20.6f, 2.6f, filled = true)
        path(
            listOf(
                5.5f to 10.6f, 5.6f to 9.2f, 6.1f to 8f, 6.7f to 6.8f,
                7.7f to 5.8f, 8.7f to 5f, 10f to 4.4f, 11.3f to 4.1f,
                12.7f to 4.1f, 14f to 4.4f, 15.3f to 5f, 16.3f to 5.8f,
                17.3f to 6.8f, 17.9f to 8f, 18.4f to 9.2f, 18.5f to 10.6f,
                15.9f to 10.6f, 15.8f to 9.8f, 15.6f to 9f, 15.2f to 8.3f,
                14.6f to 7.7f, 14f to 7.2f, 13.2f to 6.9f, 12.4f to 6.7f,
                11.6f to 6.7f, 10.8f to 6.9f, 10f to 7.2f, 9.4f to 7.7f,
                8.8f to 8.3f, 8.4f to 9f, 8.2f to 9.8f, 8.1f to 10.6f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 解锁：实心锁体 + 右移上抬的锁梁，左侧留下一道开口 */
    val LockOpen = FreeIconSpec {
        roundRect(5f, 11.4f, 19.4f, 21f, 2.4f, filled = true)
        path(
            listOf(
                10f to 10.6f, 10.1f to 9.5f, 10.5f to 8.4f, 11f to 7.4f,
                11.8f to 6.6f, 12.7f to 5.9f, 13.7f to 5.5f, 14.8f to 5.2f,
                16f to 5.2f, 17.1f to 5.5f, 18.1f to 5.9f, 19f to 6.6f,
                19.8f to 7.4f, 20.3f to 8.4f, 20.7f to 9.5f, 20.8f to 10.6f,
                18.4f to 10.6f, 18.3f to 10f, 18.1f to 9.4f, 17.8f to 8.8f,
                17.4f to 8.4f, 16.9f to 8f, 16.3f to 7.7f, 15.7f to 7.6f,
                15.1f to 7.6f, 14.5f to 7.7f, 13.9f to 8f, 13.4f to 8.4f,
                13f to 8.8f, 12.7f to 9.4f, 12.5f to 10f, 12.4f to 10.6f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(18.4f, 9.4f, 20.8f, 12.8f, 1.1f, filled = true)
    }

    /** 隐藏：实心眼形被斜向留白切成两块 */
    val VisibilityOff = FreeIconSpec {
        path(
            listOf(
                16.8f to 9.1f, 17.1f to 9.3f, 18.4f to 10.2f, 19.7f to 11.2f,
                21f to 12.2f, 19.7f to 13.2f, 18.4f to 14.2f, 17.1f to 15.1f,
                15.9f to 15.9f, 14.6f to 16.4f, 13.3f to 16.8f, 12f to 16.9f,
                10.7f to 16.8f, 9.5f to 16.4f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                3f to 12.2f, 4.3f to 11.2f, 5.6f to 10.2f, 6.9f to 9.3f,
                8.1f to 8.5f, 9.4f to 8f, 10.7f to 7.6f, 12f to 7.5f,
                13.3f to 7.6f, 14.5f to 8f, 7.2f to 15.3f, 6.9f to 15.1f,
                5.6f to 14.2f, 4.3f to 13.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 灯泡：实心灯泡 + 灯颈 + 底座，三段之间留白 */
    val Lightbulb = FreeIconSpec {
        circle(12f, 9.6f, 5.6f, filled = true)
        roundRect(8.8f, 13.6f, 15.2f, 16.4f, 1.4f, filled = true)
        roundRect(10.2f, 17.6f, 13.8f, 20.6f, 1.6f, filled = true)
    }

    /** 浅色模式：实心太阳 + 八条短实心光芒 */
    val LightMode = FreeIconSpec {
        circle(12f, 12f, 4.6f, filled = true)
        path(
            listOf(
                19f to 13.2f, 20.9f to 13.2f, 21.9f to 12.6f, 21.9f to 11.4f,
                20.9f to 10.8f, 19f to 10.8f, 18f to 11.4f, 18f to 12.6f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                16.1f to 17.8f, 17.4f to 19.1f, 18.6f to 19.5f, 19.5f to 18.6f,
                19.1f to 17.4f, 17.8f to 16.1f, 16.6f to 15.8f, 15.8f to 16.6f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                10.8f to 19f, 10.8f to 20.9f, 11.4f to 21.9f, 12.6f to 21.9f,
                13.2f to 20.9f, 13.2f to 19f, 12.6f to 18f, 11.4f to 18f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                6.2f to 16.1f, 4.9f to 17.4f, 4.5f to 18.6f, 5.4f to 19.5f,
                6.6f to 19.1f, 7.9f to 17.8f, 8.2f to 16.6f, 7.4f to 15.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                5f to 10.8f, 3.1f to 10.8f, 2.1f to 11.4f, 2.1f to 12.6f,
                3.1f to 13.2f, 5f to 13.2f, 6f to 12.6f, 6f to 11.4f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                7.9f to 6.2f, 6.6f to 4.9f, 5.4f to 4.5f, 4.5f to 5.4f,
                4.9f to 6.6f, 6.2f to 7.9f, 7.4f to 8.2f, 8.2f to 7.4f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                13.2f to 5f, 13.2f to 3.1f, 12.6f to 2.1f, 11.4f to 2.1f,
                10.8f to 3.1f, 10.8f to 5f, 11.4f to 6f, 12.6f to 6f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                17.8f to 7.9f, 19.1f to 6.6f, 19.5f to 5.4f, 18.6f to 4.5f,
                17.4f to 4.9f, 16.1f to 6.2f, 15.8f to 7.4f, 16.6f to 8.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 智能：实心四角星，星角用折角收圆 */
    val AutoAwesome = FreeIconSpec {
        path(
            listOf(
                11.8f to 3.1f, 12.2f to 3.1f, 14.8f to 8.5f, 15.5f to 9.2f,
                20.9f to 11.8f, 20.9f to 12.2f, 15.5f to 14.8f, 14.8f to 15.5f,
                12.2f to 20.9f, 11.8f to 20.9f, 9.2f to 15.5f, 8.5f to 14.8f,
                3.1f to 12.2f, 3.1f to 11.8f, 8.5f to 9.2f, 9.2f to 8.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 光晕：实心圆 + 上下左右四条实心光芒 */
    val Flare = FreeIconSpec {
        circle(12f, 12f, 4.4f, filled = true)
        path(
            listOf(
                18.9f to 13.3f, 20.8f to 13.3f, 21.9f to 12.7f, 21.9f to 11.4f,
                20.8f to 10.7f, 18.9f to 10.7f, 17.8f to 11.4f, 17.8f to 12.7f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                10.7f to 18.9f, 10.7f to 20.8f, 11.4f to 21.9f, 12.7f to 21.9f,
                13.3f to 20.8f, 13.3f to 18.9f, 12.7f to 17.8f, 11.4f to 17.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                5.1f to 10.7f, 3.2f to 10.7f, 2.1f to 11.4f, 2.1f to 12.7f,
                3.2f to 13.3f, 5.1f to 13.3f, 6.2f to 12.6f, 6.2f to 11.4f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                13.3f to 5.1f, 13.3f to 3.2f, 12.6f to 2.1f, 11.3f to 2.1f,
                10.7f to 3.2f, 10.7f to 5.1f, 11.3f to 6.2f, 12.6f to 6.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 模糊：中心实心圆 + 环形排布的实心小点 */
    val BlurCircular = FreeIconSpec {
        circle(12f, 12f, 3.8f, filled = true)
        circle(20.4f, 12f, 1.6f, filled = true)
        circle(17.9f, 17.9f, 1.6f, filled = true)
        circle(12f, 20.4f, 1.6f, filled = true)
        circle(6.1f, 17.9f, 1.6f, filled = true)
        circle(3.6f, 12f, 1.6f, filled = true)
        circle(6.1f, 6.1f, 1.6f, filled = true)
        circle(12f, 3.6f, 1.6f, filled = true)
        circle(17.9f, 6.1f, 1.6f, filled = true)
    }

    /** 对比度：左半实心 + 厚圆环，右半只留环 */
    val Contrast = FreeIconSpec {
        path(
            listOf(
                12f to 12f, 12f to 20.6f, 9.8f to 20.3f, 7.7f to 19.4f,
                5.9f to 18.1f, 4.6f to 16.3f, 3.7f to 14.2f, 3.4f to 12f,
                3.7f to 9.8f, 4.6f to 7.7f, 5.9f to 5.9f, 7.7f to 4.6f,
                9.8f to 3.7f, 12f to 3.4f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                20.7f to 12f, 20.5f to 13.8f, 19.9f to 15.5f, 19f to 17.1f,
                17.8f to 18.5f, 16.4f to 19.5f, 14.7f to 20.3f, 12.9f to 20.7f,
                11.1f to 20.7f, 9.3f to 20.3f, 7.7f to 19.5f, 6.2f to 18.5f,
                5f to 17.1f, 4.1f to 15.5f, 3.5f to 13.8f, 3.3f to 12f,
                3.5f to 10.2f, 4.1f to 8.5f, 5f to 6.9f, 6.2f to 5.5f,
                7.6f to 4.5f, 9.3f to 3.7f, 11.1f to 3.3f, 12.9f to 3.3f,
                14.7f to 3.7f, 16.4f to 4.5f, 17.8f to 5.5f, 19f to 6.9f,
                19.9f to 8.5f, 20.5f to 10.2f, 20.7f to 12f, 18.1f to 12f,
                18f to 10.7f, 17.6f to 9.5f, 16.9f to 8.4f, 16.1f to 7.5f,
                15.1f to 6.7f, 13.9f to 6.2f, 12.6f to 5.9f, 11.4f to 5.9f,
                10.1f to 6.2f, 8.9f to 6.7f, 7.9f to 7.5f, 7.1f to 8.4f,
                6.4f to 9.5f, 6f to 10.7f, 5.9f to 12f, 6f to 13.3f,
                6.4f to 14.5f, 7.1f to 15.6f, 7.9f to 16.5f, 9f to 17.3f,
                10.1f to 17.8f, 11.4f to 18.1f, 12.6f to 18.1f, 13.9f to 17.8f,
                15.1f to 17.3f, 16.1f to 16.5f, 16.9f to 15.6f, 17.6f to 14.5f,
                18f to 13.3f, 18.1f to 12f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 不透明度：实心水滴，顶部收尖、底部圆鼓 */
    val Opacity = FreeIconSpec {
        path(
            listOf(
                12f to 2.8f, 17.1f to 12.2f, 17.5f to 13.1f, 17.7f to 14f,
                17.8f to 14.9f, 17.7f to 15.8f, 17.5f to 16.7f, 17.2f to 17.6f,
                16.7f to 18.4f, 16.1f to 19.1f, 15.4f to 19.7f, 14.7f to 20.2f,
                13.8f to 20.5f, 12.9f to 20.7f, 12f to 20.8f, 11.1f to 20.7f,
                10.2f to 20.5f, 9.3f to 20.2f, 8.6f to 19.7f, 7.9f to 19.1f,
                7.3f to 18.4f, 6.8f to 17.6f, 6.5f to 16.7f, 6.3f to 15.8f,
                6.2f to 14.9f, 6.3f to 14f, 6.5f to 13.1f, 6.9f to 12.2f,
                6.9f to 12.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 拉直：横向实心外框 + 从内框垂下的长短刻度块 */
    val Straighten = FreeIconSpec {
        roundRect(2.8f, 8.6f, 21.2f, 10.8f, 0.7f, filled = true)
        roundRect(2.8f, 15.2f, 21.2f, 17.4f, 0.7f, filled = true)
        roundRect(2.8f, 8.6f, 5f, 17.4f, 0.7f, filled = true)
        roundRect(19f, 8.6f, 21.2f, 17.4f, 0.7f, filled = true)
        roundRect(6.4f, 10.8f, 7.6f, 14.4f, 0.4f, filled = true)
        roundRect(10.2f, 10.8f, 11.4f, 13f, 0.4f, filled = true)
        roundRect(14f, 10.8f, 15.2f, 14.4f, 0.4f, filled = true)
        roundRect(17.4f, 10.8f, 18.4f, 13f, 0.4f, filled = true)
    }

    /** 竖屏裁切：实心竖版卡片，圆角收得更大以区别于文档 */
    val CropPortrait = FreeIconSpec {
        roundRect(6.6f, 2.8f, 17.4f, 21.2f, 3.2f, filled = true)
    }

    /** 屏幕旋转：实心屏幕 + 带箭头的旋转厚圆弧 */
    val ScreenRotation = FreeIconSpec {
        roundRect(7.4f, 7.2f, 15.8f, 16.8f, 2f, filled = true)
        path(
            listOf(
                7.7f to 21.1f, 6f to 20f, 4.5f to 18.7f, 3.3f to 17.1f,
                2.4f to 15.3f, 2f to 13.3f, 1.9f to 11.3f, 2.3f to 9.3f,
                3f to 7.5f, 4.1f to 5.8f, 5.5f to 4.3f, 7.1f to 3.2f,
                9f to 2.4f, 10.9f to 2f, 12.9f to 2.1f, 14.9f to 2.5f,
                16.7f to 3.3f, 18.4f to 4.4f, 19.8f to 5.8f, 20.8f to 7.5f,
                21.6f to 9.4f, 19.4f to 10f, 18.9f to 8.5f, 18f to 7.2f,
                17f to 6.1f, 15.7f to 5.2f, 14.2f to 4.6f, 12.7f to 4.2f,
                11.2f to 4.2f, 9.6f to 4.5f, 8.2f to 5.1f, 6.9f to 6f,
                5.8f to 7.1f, 5f to 8.5f, 4.4f to 9.9f, 4.1f to 11.5f,
                4.2f to 13f, 4.5f to 14.5f, 5.2f to 16f, 6.1f to 17.2f,
                7.3f to 18.3f, 8.6f to 19.1f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                17.8f to 7.8f, 17.9f to 7.4f, 21.6f to 6.4f, 21.8f to 6.7f,
                20.3f to 9.4f, 19.8f to 9.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 画中画：实心外框 + 右下实心小窗，两者之间用留白分开 */
    val PictureInPicture = FreeIconSpec {
        roundRect(3.4f, 4.6f, 20.6f, 7.2f, 1.2f, filled = true)
        roundRect(3.4f, 17f, 20.6f, 19.6f, 1.2f, filled = true)
        roundRect(3.4f, 4.6f, 6f, 19.6f, 1.2f, filled = true)
        roundRect(18f, 4.6f, 20.6f, 19.6f, 1.2f, filled = true)
        roundRect(10.2f, 10.2f, 17f, 16f, 1.2f, filled = true)
    }

    /** 全屏展开：右上与左下两个实心箭头，箭杆斜向中心 */
    val OpenInFull = FreeIconSpec {
        path(
            listOf(
                20.6f to 2.8f, 21.2f to 3.4f, 21.2f to 8.8f, 20.8f to 9f,
                15f to 3.2f, 15.2f to 2.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                13.9f to 12.3f, 20.7f to 5.5f, 21f to 4f, 20f to 3f,
                18.5f to 3.3f, 11.7f to 10.1f, 11.4f to 11.6f, 12.4f to 12.6f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                3.4f to 21.2f, 2.8f to 20.6f, 2.8f to 15.2f, 3.2f to 15f,
                9f to 20.8f, 8.8f to 21.2f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                10.1f to 11.7f, 3.3f to 18.5f, 3f to 20f, 4f to 21f,
                5.5f to 20.7f, 12.3f to 13.9f, 12.6f to 12.4f, 11.6f to 11.4f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 铺满：四角实心 L 形角块，向外指向 */
    val ZoomOutMap = FreeIconSpec {
        path(
            listOf(
                3.8f to 9.8f, 3.4f to 9.4f, 3.4f to 3.8f, 3.8f to 3.4f,
                9.4f to 3.4f, 9.8f to 3.8f, 9.8f to 5.6f, 9.4f to 6f,
                6.4f to 6f, 6f to 6.4f, 6f to 9.4f, 5.6f to 9.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                14.2f to 3.8f, 14.6f to 3.4f, 20.2f to 3.4f, 20.6f to 3.8f,
                20.6f to 9.4f, 20.2f to 9.8f, 18.4f to 9.8f, 18f to 9.4f,
                18f to 6.4f, 17.6f to 6f, 14.6f to 6f, 14.2f to 5.6f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                3.4f to 14.6f, 3.8f to 14.2f, 5.6f to 14.2f, 6f to 14.6f,
                6f to 17.6f, 6.4f to 18f, 9.4f to 18f, 9.8f to 18.4f,
                9.8f to 20.2f, 9.4f to 20.6f, 3.8f to 20.6f, 3.4f to 20.2f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                20.2f to 14.2f, 20.6f to 14.6f, 20.6f to 20.2f, 20.2f to 20.6f,
                14.6f to 20.6f, 14.2f to 20.2f, 14.2f to 18.4f, 14.6f to 18f,
                17.6f to 18f, 18f to 17.6f, 18f to 14.6f, 18.4f to 14.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 放大：厚圆环 + 环内实心加号 + 粗手柄 */
    val ZoomIn = FreeIconSpec {
        path(
            listOf(
                17.2f to 10.4f, 17.1f to 11.8f, 16.6f to 13.2f, 15.9f to 14.4f,
                15f to 15.5f, 13.8f to 16.3f, 12.5f to 16.9f, 11.1f to 17.2f,
                9.7f to 17.2f, 8.3f to 16.9f, 7f to 16.3f, 5.8f to 15.5f,
                4.9f to 14.4f, 4.2f to 13.2f, 3.7f to 11.8f, 3.6f to 10.4f,
                3.7f to 9f, 4.2f to 7.6f, 4.9f to 6.4f, 5.8f to 5.3f,
                7f to 4.5f, 8.3f to 3.9f, 9.7f to 3.6f, 11.1f to 3.6f,
                12.5f to 3.9f, 13.8f to 4.5f, 15f to 5.3f, 15.9f to 6.4f,
                16.6f to 7.6f, 17.1f to 9f, 17.2f to 10.4f, 14.6f to 10.4f,
                14.5f to 9.5f, 14.2f to 8.7f, 13.8f to 7.9f, 13.2f to 7.3f,
                12.5f to 6.8f, 11.7f to 6.4f, 10.8f to 6.2f, 10f to 6.2f,
                9.1f to 6.4f, 8.3f to 6.8f, 7.6f to 7.3f, 7f to 7.9f,
                6.6f to 8.7f, 6.3f to 9.5f, 6.2f to 10.4f, 6.3f to 11.3f,
                6.6f to 12.1f, 7f to 12.9f, 7.6f to 13.5f, 8.3f to 14f,
                9.1f to 14.4f, 10f to 14.6f, 10.8f to 14.6f, 11.7f to 14.4f,
                12.5f to 14f, 13.2f to 13.5f, 13.8f to 12.9f, 14.2f to 12.1f,
                14.5f to 11.3f, 14.6f to 10.4f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(9.4f, 7.2f, 11.4f, 13.6f, 0.9f, filled = true)
        roundRect(7.2f, 9.4f, 13.6f, 11.4f, 0.9f, filled = true)
        path(
            listOf(
                13.8f to 16f, 18.6f to 20.8f, 20.1f to 21.1f, 21.1f to 20.1f,
                20.8f to 18.6f, 16f to 13.8f, 14.5f to 13.5f, 13.5f to 14.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 新窗口打开：L 形实心框 + 右上实心外跳箭头 */
    val OpenInNew = FreeIconSpec {
        path(
            listOf(
                3.4f to 7.3f, 3.9f to 6.8f, 5.7f to 6.8f, 6.2f to 7.3f,
                6.2f to 17.1f, 6.7f to 17.6f, 16.9f to 17.6f, 17.4f to 18.1f,
                17.4f to 19.9f, 16.9f to 20.4f, 3.9f to 20.4f, 3.4f to 19.9f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                12f to 14f, 19.6f to 6.4f, 20f to 5f, 19f to 4f,
                17.6f to 4.4f, 10f to 12f, 9.6f to 13.4f, 10.6f to 14.4f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                20.3f to 3.2f, 20.8f to 3.7f, 20.8f to 9.1f, 20.4f to 9.2f,
                14.8f to 3.6f, 14.9f to 3.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 展开更多：上下两块实心三角，中间留白 */
    val UnfoldMore = FreeIconSpec {
        path(
            listOf(
                11.5f to 3.9f, 12.5f to 3.9f, 18.1f to 9.5f, 17.9f to 10f,
                6.1f to 10f, 5.9f to 9.5f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                12.5f to 20.1f, 11.5f to 20.1f, 5.9f to 14.5f, 6.1f to 14f,
                17.9f to 14f, 18.1f to 14.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 收起：两块实心三角尖端相对，中间留白 */
    val UnfoldLess = FreeIconSpec {
        path(
            listOf(
                5.9f to 4.5f, 6.1f to 4f, 17.9f to 4f, 18.1f to 4.5f,
                12.5f to 9.9f, 11.5f to 9.9f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                5.9f to 19.5f, 6.1f to 20f, 17.9f to 20f, 18.1f to 19.5f,
                12.5f to 14.1f, 11.5f to 14.1f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 上下互换：两段实心箭杆 + 实心三角头 */
    val SwapVert = FreeIconSpec {
        roundRect(6.9f, 4.8f, 9.1f, 17.2f, 1.1f, filled = true)
        path(
            listOf(
                7.6f to 3.3f, 8.4f to 3.3f, 12f to 7.7f, 11.8f to 8.2f,
                4.2f to 8.2f, 4f to 7.7f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(14.9f, 6.8f, 17.1f, 19.2f, 1.1f, filled = true)
        path(
            listOf(
                16.4f to 20.7f, 15.6f to 20.7f, 12f to 16.3f, 12.2f to 15.8f,
                19.8f to 15.8f, 20f to 16.3f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 上滑：实心箭杆 + 实心三角头 */
    val SwipeUp = FreeIconSpec {
        roundRect(10.3f, 8.4f, 13.7f, 19.6f, 1.7f, filled = true)
        path(
            listOf(
                11.6f to 3.9f, 12.4f to 3.9f, 17.2f to 9.5f, 17f to 10f,
                7f to 10f, 6.8f to 9.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 下滑：实心箭杆 + 实心三角头 */
    val SwipeDown = FreeIconSpec {
        roundRect(10.3f, 4.4f, 13.7f, 15.6f, 1.7f, filled = true)
        path(
            listOf(
                11.6f to 20.1f, 12.4f to 20.1f, 17.2f to 14.5f, 17f to 14f,
                7f to 14f, 6.8f to 14.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 右滑：实心箭杆 + 实心三角头 */
    val SwipeRight = FreeIconSpec {
        roundRect(4.4f, 10.3f, 15.6f, 13.7f, 1.7f, filled = true)
        path(
            listOf(
                20.1f to 11.6f, 20.1f to 12.4f, 14.5f to 17.2f, 14f to 17f,
                14f to 7f, 14.5f to 6.8f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 手势：实心手掌，四指靠指缝留白分开，掌侧再补一道拇指凸起 */
    val Gesture = FreeIconSpec {
        roundRect(7.9f, 13f, 18.9f, 21f, 2.8f, filled = true)
        roundRect(7.9f, 5.2f, 9.9f, 14f, 1f, filled = true)
        roundRect(10.9f, 3.4f, 12.9f, 14f, 1f, filled = true)
        roundRect(13.9f, 4.6f, 15.9f, 14f, 1f, filled = true)
        roundRect(16.9f, 7f, 18.9f, 14f, 1f, filled = true)
        circle(6.9f, 14.2f, 2.9f, filled = true)
    }

    /** 点击：单根实心手指 + 掌部 + 掌侧拇指凸起 */
    val TouchApp = FreeIconSpec {
        roundRect(9.8f, 4f, 13.8f, 15f, 2f, filled = true)
        roundRect(7f, 12.6f, 16.4f, 21f, 2.8f, filled = true)
        circle(6.8f, 15.6f, 2.7f, filled = true)
    }

    /** 波浪：三条实心波浪带，圆头收尾 */
    val Waves = FreeIconSpec {
        path(
            listOf(
                3.7f to 7.8f, 5.9f to 6.8f, 5.8f to 6.8f, 5.7f to 6.9f,
                5.6f to 6.9f, 7.8f to 6.5f, 7.7f to 6.5f, 7.5f to 6.5f,
                7.4f to 6.5f, 9.6f to 6.9f, 9.5f to 6.9f, 9.4f to 6.8f,
                9.3f to 6.8f, 11.5f to 7.8f, 11.5f to 7.8f, 11.5f to 7.8f,
                11.5f to 7.8f, 13.7f to 8.8f, 13.8f to 8.8f, 13.9f to 8.8f,
                14f to 8.9f, 16.2f to 9.3f, 16.3f to 9.3f, 16.5f to 9.3f,
                16.6f to 9.3f, 18.8f to 8.9f, 18.9f to 8.8f, 19f to 8.8f,
                19.1f to 8.8f, 21.3f to 7.8f, 22.1f to 6.7f, 21.6f to 5.5f,
                20.3f to 5.4f, 18.1f to 6.4f, 18.2f to 6.4f, 18.3f to 6.3f,
                18.4f to 6.3f, 16.2f to 6.7f, 16.3f to 6.7f, 16.5f to 6.7f,
                16.6f to 6.7f, 14.4f to 6.3f, 14.5f to 6.3f, 14.6f to 6.4f,
                14.7f to 6.4f, 12.5f to 5.4f, 12.5f to 5.4f, 12.5f to 5.4f,
                12.5f to 5.4f, 10.3f to 4.4f, 10.2f to 4.4f, 10.1f to 4.4f,
                10f to 4.3f, 7.8f to 3.9f, 7.7f to 3.9f, 7.5f to 3.9f,
                7.4f to 3.9f, 5.2f to 4.3f, 5.1f to 4.4f, 5f to 4.4f,
                4.9f to 4.4f, 2.7f to 5.4f, 1.9f to 6.5f, 2.4f to 7.7f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                3.7f to 13.2f, 5.9f to 12.2f, 5.8f to 12.2f, 5.7f to 12.3f,
                5.6f to 12.3f, 7.8f to 11.9f, 7.7f to 11.9f, 7.5f to 11.9f,
                7.4f to 11.9f, 9.6f to 12.3f, 9.5f to 12.3f, 9.4f to 12.2f,
                9.3f to 12.2f, 11.5f to 13.2f, 11.5f to 13.2f, 11.5f to 13.2f,
                11.5f to 13.2f, 13.7f to 14.2f, 13.8f to 14.2f, 13.9f to 14.2f,
                14f to 14.3f, 16.2f to 14.7f, 16.3f to 14.7f, 16.5f to 14.7f,
                16.6f to 14.7f, 18.8f to 14.3f, 18.9f to 14.2f, 19f to 14.2f,
                19.1f to 14.2f, 21.3f to 13.2f, 22.1f to 12.1f, 21.6f to 10.9f,
                20.3f to 10.8f, 18.1f to 11.8f, 18.2f to 11.8f, 18.3f to 11.7f,
                18.4f to 11.7f, 16.2f to 12.1f, 16.3f to 12.1f, 16.5f to 12.1f,
                16.6f to 12.1f, 14.4f to 11.7f, 14.5f to 11.7f, 14.6f to 11.8f,
                14.7f to 11.8f, 12.5f to 10.8f, 12.5f to 10.8f, 12.5f to 10.8f,
                12.5f to 10.8f, 10.3f to 9.8f, 10.2f to 9.8f, 10.1f to 9.8f,
                10f to 9.7f, 7.8f to 9.3f, 7.7f to 9.3f, 7.5f to 9.3f,
                7.4f to 9.3f, 5.2f to 9.7f, 5.1f to 9.8f, 5f to 9.8f,
                4.9f to 9.8f, 2.7f to 10.8f, 1.9f to 11.9f, 2.4f to 13.1f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                3.7f to 18.6f, 5.9f to 17.6f, 5.8f to 17.6f, 5.7f to 17.7f,
                5.6f to 17.7f, 7.8f to 17.3f, 7.7f to 17.3f, 7.5f to 17.3f,
                7.4f to 17.3f, 9.6f to 17.7f, 9.5f to 17.7f, 9.4f to 17.6f,
                9.3f to 17.6f, 11.5f to 18.6f, 11.5f to 18.6f, 11.5f to 18.6f,
                11.5f to 18.6f, 13.7f to 19.6f, 13.8f to 19.6f, 13.9f to 19.6f,
                14f to 19.7f, 16.2f to 20.1f, 16.3f to 20.1f, 16.5f to 20.1f,
                16.6f to 20.1f, 18.8f to 19.7f, 18.9f to 19.6f, 19f to 19.6f,
                19.1f to 19.6f, 21.3f to 18.6f, 22.1f to 17.5f, 21.6f to 16.3f,
                20.3f to 16.2f, 18.1f to 17.2f, 18.2f to 17.2f, 18.3f to 17.1f,
                18.4f to 17.1f, 16.2f to 17.5f, 16.3f to 17.5f, 16.5f to 17.5f,
                16.6f to 17.5f, 14.4f to 17.1f, 14.5f to 17.1f, 14.6f to 17.2f,
                14.7f to 17.2f, 12.5f to 16.2f, 12.5f to 16.2f, 12.5f to 16.2f,
                12.5f to 16.2f, 10.3f to 15.2f, 10.2f to 15.2f, 10.1f to 15.2f,
                10f to 15.1f, 7.8f to 14.7f, 7.7f to 14.7f, 7.5f to 14.7f,
                7.4f to 14.7f, 5.2f to 15.1f, 5.1f to 15.2f, 5f to 15.2f,
                4.9f to 15.2f, 2.7f to 16.2f, 1.9f to 17.3f, 2.4f to 18.5f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 供电：实心闪电折块，折角收圆 */
    val ElectricalServices = FreeIconSpec {
        path(
            listOf(
                13.7f to 3.5f, 13.4f to 3.4f, 6f to 13f, 6.3f to 13.6f,
                10.5f to 13.6f, 11.1f to 14.3f, 10.3f to 20.5f, 10.6f to 20.6f,
                18f to 11f, 17.7f to 10.4f, 13.5f to 10.4f, 12.9f to 9.7f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 信号：三根高度递增的实心圆角柱 */
    val SignalCellularAlt = FreeIconSpec {
        roundRect(4.2f, 14.6f, 7.8f, 20.6f, 1.6f, filled = true)
        roundRect(10f, 10.4f, 13.6f, 20.6f, 1.6f, filled = true)
        roundRect(15.8f, 6.2f, 19.4f, 20.6f, 1.6f, filled = true)
    }

    /** 刷新：厚圆弧 + 末端实心箭头 */
    val Refresh = FreeIconSpec {
        path(
            listOf(
                20f to 15.7f, 19f to 17.3f, 17.8f to 18.6f, 16.3f to 19.7f,
                14.6f to 20.4f, 12.8f to 20.8f, 11f to 20.7f, 9.2f to 20.3f,
                7.5f to 19.6f, 6f to 18.5f, 4.8f to 17.1f, 3.9f to 15.5f,
                3.4f to 13.8f, 3.2f to 11.9f, 3.4f to 10.1f, 4f to 8.4f,
                4.9f to 6.8f, 6.1f to 5.4f, 7.6f to 4.4f, 9.3f to 3.6f,
                11.1f to 3.2f, 12.9f to 3.2f, 14.7f to 3.6f, 16.4f to 4.4f,
                15f to 6.8f, 13.9f to 6.3f, 12.6f to 6f, 11.4f to 6f,
                10.2f to 6.3f, 9f to 6.8f, 8f to 7.5f, 7.2f to 8.4f,
                6.5f to 9.5f, 6.1f to 10.7f, 6f to 12f, 6.1f to 13.2f,
                6.5f to 14.4f, 7.1f to 15.5f, 7.9f to 16.4f, 8.9f to 17.2f,
                10.1f to 17.7f, 11.3f to 18f, 12.5f to 18f, 13.8f to 17.7f,
                14.9f to 17.2f, 15.9f to 16.5f, 16.8f to 15.6f, 17.4f to 14.5f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                16.9f to 8.8f, 17.3f to 8.8f, 19.3f to 5.4f, 19.1f to 5.1f,
                16f to 5.7f, 15.8f to 6.1f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 系统更新：实心下箭头 + U 形实心托盘 */
    val SystemUpdate = FreeIconSpec {
        roundRect(10.6f, 3.4f, 13.4f, 13.8f, 1.4f, filled = true)
        path(
            listOf(
                11.6f to 16.5f, 12.4f to 16.5f, 16.8f to 11.1f, 16.6f to 10.6f,
                7.4f to 10.6f, 7.2f to 11.1f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                3.6f to 14.3f, 4.1f to 13.8f, 5.9f to 13.8f, 6.4f to 14.3f,
                6.4f to 17.3f, 6.9f to 17.8f, 17.1f to 17.8f, 17.6f to 17.3f,
                17.6f to 14.3f, 18.1f to 13.8f, 19.9f to 13.8f, 20.4f to 14.3f,
                20.4f to 20.3f, 19.9f to 20.8f, 4.1f to 20.8f, 3.6f to 20.3f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 空格键：一枚实心圆角键帽 */
    val SpaceBar = FreeIconSpec {
        roundRect(3f, 8.6f, 21f, 16f, 3.2f, filled = true)
    }

    /** 键盘：上下两排实心键块 + 底部一条实心空格键 */
    val Keyboard = FreeIconSpec {
        roundRect(4.3f, 6.6f, 7.2f, 9.8f, 0.8f, filled = true)
        roundRect(8.6f, 6.6f, 11.5f, 9.8f, 0.8f, filled = true)
        roundRect(12.9f, 6.6f, 15.8f, 9.8f, 0.8f, filled = true)
        roundRect(17.2f, 6.6f, 20f, 9.8f, 0.8f, filled = true)
        roundRect(4.3f, 11.2f, 7.2f, 14.4f, 0.8f, filled = true)
        roundRect(8.6f, 11.2f, 11.5f, 14.4f, 0.8f, filled = true)
        roundRect(12.9f, 11.2f, 15.8f, 14.4f, 0.8f, filled = true)
        roundRect(17.2f, 11.2f, 20f, 14.4f, 0.8f, filled = true)
        roundRect(4.3f, 15.8f, 19.8f, 19f, 1.4f, filled = true)
    }

    /** 图钉：实心圆头 + 实心肩块 + 实心针 */
    val PushPin = FreeIconSpec {
        circle(12f, 8f, 4.8f, filled = true)
        roundRect(7.4f, 11f, 16.6f, 13.4f, 1.2f, filled = true)
        path(
            listOf(
                10.8f to 12.6f, 10.8f to 21f, 11.4f to 22f, 12.6f to 22f,
                13.2f to 21f, 13.2f to 12.6f, 12.6f to 11.6f, 11.4f to 11.6f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 调节环：厚圆环 + 实心圆心 */
    val Adjust = FreeIconSpec {
        path(
            listOf(
                20.6f to 12f, 20.4f to 13.8f, 19.9f to 15.5f, 19f to 17.1f,
                17.8f to 18.4f, 16.3f to 19.4f, 14.7f to 20.2f, 12.9f to 20.6f,
                11.1f to 20.6f, 9.3f to 20.2f, 7.7f to 19.4f, 6.2f to 18.4f,
                5f to 17.1f, 4.1f to 15.5f, 3.6f to 13.8f, 3.4f to 12f,
                3.6f to 10.2f, 4.1f to 8.5f, 5f to 6.9f, 6.2f to 5.6f,
                7.7f to 4.6f, 9.3f to 3.8f, 11.1f to 3.4f, 12.9f to 3.4f,
                14.7f to 3.8f, 16.3f to 4.6f, 17.8f to 5.6f, 19f to 6.9f,
                19.9f to 8.5f, 20.4f to 10.2f, 20.6f to 12f, 17.8f to 12f,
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
        circle(12f, 12f, 3.4f, filled = true)
    }

    /** 居中聚焦：四角短角块 + 实心圆心 */
    val CenterFocusStrong = FreeIconSpec {
        path(
            listOf(
                3.2f to 7.6f, 2.8f to 7.2f, 2.8f to 3.2f, 3.2f to 2.8f,
                7.2f to 2.8f, 7.6f to 3.2f, 7.6f to 5f, 7.2f to 5.4f,
                5.8f to 5.4f, 5.4f to 5.8f, 5.4f to 7.2f, 5f to 7.6f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                16.4f to 3.2f, 16.8f to 2.8f, 20.8f to 2.8f, 21.2f to 3.2f,
                21.2f to 7.2f, 20.8f to 7.6f, 19f to 7.6f, 18.6f to 7.2f,
                18.6f to 5.8f, 18.2f to 5.4f, 16.8f to 5.4f, 16.4f to 5f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                2.8f to 16.8f, 3.2f to 16.4f, 5f to 16.4f, 5.4f to 16.8f,
                5.4f to 18.2f, 5.8f to 18.6f, 7.2f to 18.6f, 7.6f to 19f,
                7.6f to 20.8f, 7.2f to 21.2f, 3.2f to 21.2f, 2.8f to 20.8f,
            ),
            closed = true,
            filled = true,
        )
        path(
            listOf(
                20.8f to 16.4f, 21.2f to 16.8f, 21.2f to 20.8f, 20.8f to 21.2f,
                16.8f to 21.2f, 16.4f to 20.8f, 16.4f to 19f, 16.8f to 18.6f,
                18.2f to 18.6f, 18.6f to 18.2f, 18.6f to 16.8f, 19f to 16.4f,
            ),
            closed = true,
            filled = true,
        )
        circle(12f, 12f, 3.6f, filled = true)
    }

    /** 图片：实心外框 + 实心太阳点 + 底部实心山形，三者之间留白 */
    val Image = FreeIconSpec {
        roundRect(3.4f, 4.4f, 20.6f, 6.8f, 0.8f, filled = true)
        roundRect(3.4f, 17.2f, 20.6f, 19.6f, 0.8f, filled = true)
        roundRect(3.4f, 4.4f, 6f, 19.6f, 0.8f, filled = true)
        roundRect(18f, 4.4f, 20.6f, 19.6f, 0.8f, filled = true)
        circle(15.4f, 9.4f, 1.7f, filled = true)
        path(
            listOf(
                7f to 17.2f, 6.8f to 16.9f, 10.8f to 11.1f, 11.2f to 11.1f,
                14f to 14.7f, 14.5f to 14.7f, 15.5f to 13.5f, 16f to 13.6f,
                17.4f to 16.8f, 17.2f to 17.2f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 游戏：街机摇杆（底座 + 摇杆 + 球头 + 按键） */
    val SportsEsports = FreeIconSpec {
        roundRect(3.4f, 14.2f, 20.6f, 20f, 2.6f, filled = true)
        roundRect(11.3f, 7.4f, 12.7f, 15.4f, 0.7f, filled = true)
        circle(12f, 6f, 2.9f, filled = true)
        circle(17.2f, 11.4f, 1.8f, filled = true)
    }

    /** 清理：实心桶盖 + 提手 + 梯形实心桶身 */
    val DeleteSweep = FreeIconSpec {
        roundRect(3.6f, 5.6f, 20.4f, 8.2f, 1.2f, filled = true)
        roundRect(9f, 2.8f, 15f, 5f, 1.2f, filled = true)
        path(
            listOf(
                6.1f to 10.4f, 7f to 9.4f, 17f to 9.4f, 17.9f to 10.4f,
                16.9f to 19.8f, 15.8f to 20.8f, 8.2f to 20.8f, 7.1f to 19.8f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 论坛：两块实心气泡，左上带尾巴，右下略小 */
    val Forum = FreeIconSpec {
        roundRect(2.8f, 3.2f, 13.6f, 10.6f, 2.4f, filled = true)
        path(
            listOf(
                5.3f to 10.1f, 4.8f to 10.5f, 4.8f to 14.3f, 5.2f to 14.4f,
                8.6f to 11f, 8.5f to 10.5f,
            ),
            closed = true,
            filled = true,
        )
        roundRect(9.6f, 12.8f, 21f, 20.6f, 2.4f, filled = true)
        path(
            listOf(
                18.2f to 20f, 17.8f to 20.4f, 17.8f to 21.6f, 18.1f to 21.8f,
                20.1f to 20.2f, 20f to 20f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 库存：实心盖条 + 下方实心箱体，中间留白 */
    val Inventory2 = FreeIconSpec {
        roundRect(3.4f, 4.8f, 20.6f, 9.2f, 2.2f, filled = true)
        path(
            listOf(
                4.4f to 11.6f, 5.4f to 10.6f, 18.6f to 10.6f, 19.6f to 11.6f,
                19.6f to 16.8f, 18.9f to 18.5f, 17.5f to 20.1f, 15.8f to 20.8f,
                8.2f to 20.8f, 6.5f to 20.1f, 5.1f to 18.5f, 4.4f to 16.8f,
            ),
            closed = true,
            filled = true,
        )
    }

    /** 手机：三段实心块（额头 / 屏幕 / 下巴），块间留白 */
    val PhoneAndroid = FreeIconSpec {
        roundRect(6.8f, 2.8f, 17.2f, 6.6f, 2.2f, filled = true)
        roundRect(6.8f, 8f, 17.2f, 16.4f, 1.2f, filled = true)
        roundRect(6.8f, 17.8f, 17.2f, 21.2f, 2.2f, filled = true)
    }

    /** 内存：实心芯片方块 + 四边各三根实心圆角引脚 */
    val Memory = FreeIconSpec {
        roundRect(6.4f, 6.4f, 17.6f, 17.6f, 2.4f, filled = true)
        roundRect(7.4f, 3.4f, 9.4f, 6.8f, 0.8f, filled = true)
        roundRect(7.4f, 17.2f, 9.4f, 20.6f, 0.8f, filled = true)
        roundRect(3.4f, 7.4f, 6.8f, 9.4f, 0.8f, filled = true)
        roundRect(17.2f, 7.4f, 20.6f, 9.4f, 0.8f, filled = true)
        roundRect(10.9f, 3.4f, 12.9f, 6.8f, 0.8f, filled = true)
        roundRect(10.9f, 17.2f, 12.9f, 20.6f, 0.8f, filled = true)
        roundRect(3.4f, 10.9f, 6.8f, 12.9f, 0.8f, filled = true)
        roundRect(17.2f, 10.9f, 20.6f, 12.9f, 0.8f, filled = true)
        roundRect(14.4f, 3.4f, 16.4f, 6.8f, 0.8f, filled = true)
        roundRect(14.4f, 17.2f, 16.4f, 20.6f, 0.8f, filled = true)
        roundRect(3.4f, 14.4f, 6.8f, 16.4f, 0.8f, filled = true)
        roundRect(17.2f, 14.4f, 20.6f, 16.4f, 0.8f, filled = true)
    }
}
