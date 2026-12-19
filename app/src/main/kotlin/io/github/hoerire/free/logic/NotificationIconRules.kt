// 通知图标：覆盖字形数据与规则、描摹数据、包名与作用域规则。

package io.github.hoerire.free.logic

/**
 * 通知图标描摹字形与手写轮廓的数据表：只含坐标数据，不含绘制对象。
 *
 * 描摹字形的轮廓数据串按包名登记（[TRACED_GLYPHS]），手写轮廓（CC 加速器、淘宝）单独成表。
 * 构造 Path 由 hook/NotificationIconOverrides 与 hook/NotificationIconOverrideGlyphPaths 完成；
 * 数据与 Android 无关，JVM 单测可以直接校验。
 */
internal object NotificationIconOverrideGlyphData {
    /**
     * 描摹字形：包名 → 轮廓数据串。
     *
     * 数据格式：每个环写作 `x,y x,y …`，环之间用 `|` 分隔；第一个环是外轮廓，其余是挖空。
     * 坐标是描摹时的源图像素或换算后的 24 网格值，绘制时按包围盒缩放到状态栏尺寸，
     * 不要求归一到 24 网格。解析规则见 [NotificationIconOverrideTracedData.loops]。
     *
     * 只登记「主体抠得干净」的图标。照片式人脸这类复杂图标不在此表逐个适配：
     * 自动链路失败后由 hook/NotificationIconMonoBitmaps 把原图标转成黑白灰。
     *
     * 多行数据串的每一段末尾保留空格。字符串直接拼接时末尾空格一旦丢失，相邻坐标会粘成一个
     * token（如 `16.62,14.6616.52`），解析出的包围盒畸形。环之间必须有 `|` 分隔，`|` 两侧有无空格均可。
     *
     * 条目的包名与 [NotificationIconPackages.TRACED_PACKAGES] 一致，增删条目时两处同步修改。
     */
    val TRACED_GLYPHS: Map<String, String> =
        mapOf(
            // 京东：各版本推送带的 smallIcon 不统一（狗头或「JD」字），统一用 Joy 狗字形。
            // 轮廓内填实，原因是细线稿在 44px 下过淡；眼睛 / 嘴巴 / 鼻子从实心剪影里挖空，
            // 放大后五官仍然清楚。
            NotificationIconPackages.JD_PACKAGE to
                "116,49 114,49 114,50 113,50 113,51 112,51 112,52 111,52 111,53 109,53 109,54 108,54 108,55 106,55 106,56 105,56 105,57 103,57 103,58 101,58 101,59 99,59 99,60 96,60 96,61 93,61 93,58 90,58 90,59 89,59 89,62 92,62 92,61 93,61 93,91 92,91 92,92 86,92 86,90 85,90 85,85 84,85 84,82 83,82 83,81 82,81 82,83 81,83 81,86 80,86 80,89 79,89 79,91 78,91 78,92 73,92 73,91 72,91 72,84 71,84 71,85 70,85 70,86 69,86 69,87 68,87 68,88 67,88 67,89 66,89 66,90 65,90 65,91 64,91 64,92 59,92 59,88 60,88 60,86 61,86 61,84 62,84 62,83 63,83 63,81 64,81 64,79 63,79 63,78 62,78 62,77 61,77 61,76 60,76 60,70 61,70 61,68 64,68 64,70 65,70 65,72 66,72 66,73 69,73 69,71 70,71 70,69 71,69 71,68 72,68 72,66 73,66 73,64 74,64 74,63 75,63 75,62 73,62 73,61 69,61 69,60 66,60 66,59 63,59 63,58 60,58 60,57 58,57 58,56 56,56 56,55 54,55 54,54 52,54 52,53 50,53 50,52 49,52 49,51 47,51 47,50 46,50 46,49 44,49 44,48 43,48 43,47 42,47 42,46 40,46 40,45 39,45 39,44 38,44 38,43 37,43 37,42 36,42 36,40 35,40 35,42 34,42 34,45 33,45 33,46 32,46 32,48 31,48 31,49 30,49 30,50 29,50 29,51 28,51 28,52 26,52 26,53 24,53 24,54 21,54 21,55 14,55 14,54 13,54 13,53 12,53 12,52 11,52 11,51 10,51 10,44 11,44 11,41 12,41 12,39 13,39 13,37 14,37 14,36 15,36 15,34 16,34 16,31 17,31 17,28 18,28 18,24 19,24 19,21 20,21 20,20 21,20 21,19 22,19 22,18 28,18 28,19 30,19 30,20 32,20 32,21 34,21 34,22 35,22 35,21 36,21 36,20 37,20 37,19 38,19 38,18 39,18 39,17 40,17 40,16 42,16 42,15 43,15 43,14 45,14 45,13 47,13 47,12 48,12 48,11 50,11 50,10 52,10 52,9 54,9 54,8 57,8 57,7 59,7 59,6 62,6 62,5 65,5 65,4 68,4 68,3 72,3 72,2 77,2 77,1 83,1 83,0 111,0 111,1 117,1 117,2 120,2 120,3 122,3 122,4 124,4 124,5 125,5 125,6 127,6 127,7 128,7 128,9 129,9 129,11 130,11 130,25 129,25 129,28 128,28 128,31 127,31 127,34 126,34 126,36 125,36 125,37 124,37 124,35 125,35 125,30 122,30 122,31 121,31 121,32 119,32 119,33 116,33 116,34 113,34 113,35 108,35 108,36 97,36 97,35 92,35 92,34 89,34 89,33 86,33 86,32 84,32 84,31 83,31 83,30 82,30 82,29 80,29 80,28 79,28 79,26 78,26 78,25 77,25 77,24 72,24 72,29 73,29 73,31 74,31 74,32 75,32 75,33 76,33 76,34 77,34 77,35 79,35 79,36 80,36 80,37 82,37 82,38 84,38 84,39 87,39 87,40 90,40 90,41 97,41 97,42 108,42 108,41 115,41 115,43 116,43 116,44 114,44 114,47 117,47 117,44 118,44 118,45 119,45 119,46 118,46 118,47 117,47 117,48 116,48 | 106,3 106,4 104,4 104,5 102,5 102,10 103,10 103,11 104,11 104,12 107,12 107,13 119,13 119,12 122,12 122,11 123,11 123,10 124,10 124,6 123,6 123,5 121,5 121,4 118,4 118,3 | 78,20 78,19 79,19 79,18 80,18 80,13 79,13 79,12 78,12 78,11 73,11 73,12 72,12 72,13 71,13 71,18 72,18 72,19 73,19 73,20 | 122,40 122,38 123,38 123,37 124,37 124,39 123,39 123,40 | 74,58 74,61 75,61 75,62 76,62 76,63 79,63 79,59 77,59 77,58",
            NotificationIconPackages.MEITUAN_TAKEOUT_PACKAGE to
                "M37.11,27.33L39.78,27.33L43.33,28.67L46.44,32.22L49.56,47.78L50.89,47.78L51.78,46.44L54.00,32.67L56.67,29.11L60.67,27.33L65.11,27.78L67.33,29.11L70.00,32.67L70.44,37.56L66.44,51.78L70.44,54.44L74.00,58.00L76.22,61.56L77.11,65.11L76.67,69.11L74.89,72.67L72.22,75.78L68.67,78.44L63.33,81.11L58.44,82.44L58.00,85.56L36.67,85.56L36.67,68.67L35.78,61.56L29.56,36.67L30.00,33.56L31.33,30.89L33.56,28.67L36.67,27.78Z M49.56,57.11L50.89,57.11L52.67,58.89L53.11,60.67L53.11,62.89L51.33,66.00L49.56,66.00L47.78,63.78L47.78,59.78L49.11,57.56Z M50.89,71.78L51.78,71.78L54.89,74.89L56.22,75.33L60.22,74.89L60.22,76.22L58.44,76.67L54.89,76.22L53.11,75.33L50.44,72.22Z",
            // 支付宝：描图标前景层里的「支」（含下方飘带），图标底部的「AI」不列入。
            NotificationIconPackages.ALIPAY_PACKAGE to
                "110,0 124,0 124,30 186,30 186,40 183,45 125,45 124,65 167,65 169,67 165,99 158,118 149,133 177,144 221,151 220,173 218,179 210,188 193,189 178,185 154,173 131,157 112,172 94,181 62,189 44,189 28,185 15,177 5,165 0,150 2,131 11,116 29,104 50,100 67,101 98,109 116,118 120,117 126,101 129,81 49,81 47,79 51,65 92,65 92,45 30,44 31,34 34,30 92,30 94,7 101,2 110,0" +
                    "|103,141 100,137 79,127 62,122 43,121 23,128 15,138 14,149 17,156 24,163 37,168 52,169 64,167 81,160 94,151 103,141",
            // 中国电信（天翼标志）：从 base.apk 144px 应用图标（R43.png）上半部的蓝色天翼标志描摹。
            // 取法：蓝墨 alpha 由红通道对白底反解（基准蓝 #2081FF），并按蓝色主色与 y<102 剔除白底、
            // 底部促销条和左下角彩色纸屑；沿 0.5 等值线做 marching squares 取单条闭合外轮廓，
            // RDP(0.4px) 抽稀成 79 点，源像素 / 6 换算到 24 网格（bbox 4.73..19.08 × 2.28..16.22，宽高比 1.03）。
            // 标志本体是单个连通部件、没有闭合孔洞：左弧与中柱、中柱与右下钩之间的白色缺口都朝外敞开，
            // 属于外轮廓的深凹口，描摹时保留，否则左弧与右下钩失去分界。
            // EVEN_ODD、单环、透明底、随 tint 上色。
            NotificationIconPackages.CHINA_TELECOM_PACKAGE to
                "4.73,7.5 4.78,7 4.98,6.5 5.28,6 6.07,5.17 7.5,4.12 8.83,3.45 9.33,3.31 9.44,3.83 8.33,4.43 " +
                    "7.67,4.92 7.11,5.5 6.8,6.17 6.94,6.83 7.33,7.22 8.17,7.56 8.84,7.67 8.99,7.5 9.47,5.33 9.95,4.17 " +
                    "10.83,2.98 11.33,2.62 11.83,2.44 12.5,2.48 13.33,2.94 14.06,3.83 14.32,4.5 13.83,4.62 13.5,4.43 13.17,4.39 " +
                    "12.66,4.67 12.32,5.17 11.94,6.17 11.73,7.33 11.83,7.45 13.33,7.06 14.5,6.55 15.62,5.83 16.4,5 16.59,4.5 " +
                    "16.55,4 16,3.41 15.09,3 14.95,2.5 15,2.28 16.33,2.45 17.83,2.98 18.54,3.5 19.05,4.33 19.08,5.17 " +
                    "18.87,5.83 18.17,6.82 17.17,7.71 15.83,8.53 14.67,9.06 11.59,10 11.94,12.5 12.44,13.67 12.83,13.95 13.17,13.92 " +
                    "13.56,13.5 13.9,12.67 14.18,11.33 15.17,11.01 15.23,11.17 14.7,13.5 14.07,14.83 13.17,15.87 12.33,16.22 11.83,16.22 " +
                    "11.05,15.83 10.5,15.29 9.97,14.5 9.27,12.67 8.91,10.17 6.67,9.7 5.67,9.2 5,8.5 4.77,8",
            // FinShell 钱包：按白底参考图（圆角外框 + 钱包主体 + 上方卡片线条 + 右侧搭扣 / 卡槽）
            // 描摹为 7 条闭合环（外轮廓与内部镂空），EVEN_ODD 填充，透明底、单色可 tint。
            NotificationIconPackages.FINSHELL_WALLET_PACKAGE to
                "6.38,4.78 17.63,4.78 18.47,5.16 18.94,5.63 19.41,6.75 19.41,17.25 19.03,18.28 18.47,18.84 17.72,19.22 6.28,19.22 5.53,18.84 5.06,18.38 4.69,17.63 4.69,6.47 5.16,5.53 5.72,5.06|6.94,4.97 6.09,5.16 5.63,5.44 5.16,6.00 4.88,6.84 4.88,17.16 5.25,18.19 5.72,18.66 6.66,19.03 17.25,19.03 18.28,18.66 18.84,18.09 19.13,17.34 19.13,6.66 18.75,5.81 18.28,5.34 17.16,4.97|16.13,6.19 16.41,6.19 16.69,6.47 17.25,8.81 17.72,8.91 18.00,9.28 18.00,11.81 18.28,11.91 18.28,13.97 18.00,14.16 18.00,16.59 17.81,16.97 17.53,17.16 6.19,17.06 6.00,16.78 6.09,8.63|15.94,6.66 7.22,8.72 7.03,8.91 9.38,8.72 15.66,7.13 16.03,7.22 16.41,8.81 16.78,8.91 16.88,8.72 16.69,8.44 16.31,6.66|14.81,7.69 10.41,8.72 10.22,8.91 16.13,8.81 15.94,8.25 15.38,8.16 15.09,7.69|6.56,9.19 6.38,9.28 6.47,9.56 17.53,9.47 17.44,9.19|13.69,11.91 12.75,12.19 12.38,12.66 12.38,13.50 12.75,13.88 13.22,14.06 17.91,14.06 17.91,13.78 13.88,13.78 13.59,13.69 13.22,13.22 13.22,12.75 13.59,12.28 17.91,12.28 17.91,11.91",
            // 拼多多：按包名固定字形，不随应用更新或图标变化。
            // 来源：ColorOS 对拼多多 8.36.0 渲染的单色 UX 图标
            // （/data/oplus/uxicons/com.xunmeng.pinduoduo/monochrome.png，240px）中「拼多多」四字标志的
            // alpha 掩码，0.5 等值线 marching squares → RDP(1.4px) 抽稀 → 源像素 / 10 换算到 24 网格
            // （bbox 5.93..17.96 × 6.65..17.18，宽高比 1.14）；37 段轮廓、EVEN_ODD 挖空，其中 4 段只有 2 个点，
            // 解析时不足 3 个点的环被丢弃，实际绘制 33 环；与源掩码 IoU ≈ 0.88。只保留品牌字样主体，不含促销横幅与底板；透明底、随 tint 上色。
            NotificationIconPackages.PINDUODUO_PACKAGE to
                "5.99,8.5 8.7,6.65 8.72,10.5|8.94,6.7 11.77,8.6 9,10.55|12.08,8.6 14.97,6.7 " +
                    "14.9,10.54|15.15,6.7 17.91,8.6 15.2,10.55|15.67,7.7 16.07,7.9|15.53,8.6 15.81,8.1 " +
                    "16.45,7.8 16.22,8 16.74,8.6 16.5,9.11 15.8,9.14|7.23,9 7.53,7.9 8,7.84 8.31,9.1 " +
                    "7.6,9.23|9.24,8.1 9.7,7.88 10.6,8.04 10.44,9.1 9.5,9.15|13.57,8.2 13.7,7.83 " +
                    "14.4,7.83 14.53,8.2 14,8.83|5.93,9 8.64,10.8 6,12.75|15.25,10.8 17.9,8.85 " +
                    "17.96,12.7|13.85,9.1 14.27,9.1|10.57,11 10.94,10.8 10.6,10.1 11.1,9.47 11.7,10.16 " +
                    "11.93,10.1 11.8,9.44 12.3,9.65 12.3,10.15 12.9,9.43 13.25,9.8 12.9,10.1 13.3,10.14 " +
                    "13.41,10.4 13.05,10.9 13.53,11.3 13.1,11.43 12.8,12.27 12.53,11.4 12.3,11.36 " +
                    "12.06,12.1 11.8,12.28 12.25,11.5 11.4,11.15 11.1,12.28 10.7,12 10.97,11.8 " +
                    "10.93,11.4 10.7,11.41|6.33,10.9 6.7,10.28 7.09,10.3 6.75,10.2 7.1,10.15 7.51,10.6 " +
                    "7.57,11.2 6.5,11.34|16.13,10.8 17,10.17 17.4,10.66 17.79,10.6 17.7,11.1 17.4,10.94 " +
                    "17,11.44|11.32,10.8 11.5,10.36 11.87,10.9 11.6,11.02|12.27,10.9 12.33,10.6 " +
                    "12.6,10.54 12.63,10.9|5.95,13 8.7,11.08 8.7,14.93|8.94,11.2 9,11.07 11.64,13 " +
                    "9,14.96|12.25,13 14.9,11.05 14.97,14.9|15.15,11.2 15.2,11.05 17.93,13 " +
                    "15.2,14.97|16.05,12.2 16.1,12.42|16.45,12.3 16.5,12.17|13.8,12.4 13.9,12.24 " +
                    "14.31,12.4|7.12,13.4 7.76,13.1 8.2,12.35 8.4,12.42 8.3,13.55 8.2,12.9 " +
                    "7.8,13.54|9.24,12.7 9.7,12.36 10.6,12.55 10.65,13.4 9.3,13.49|13.6,13 13.7,12.7 " +
                    "14.1,12.53 14.5,13 14,13.43|15.55,12.6 16.6,12.53 16.96,13.2 16.6,13.63 " +
                    "15.6,13.61|9.58,13 9.9,12.65 10.27,13 9.9,13.35|9.72,13 10,12.78 10.14,13.1 " +
                    "9.9,13.23|16.68,13 16.85,13 16.8,13.19|9.06,15.2 11.8,13.26 11.8,17.18|12.04,13.4 " +
                    "12.1,13.25 14.82,15.2 12.1,17.17|13.81,13.6 14.29,13.6 14.2,13.74|10.14,15 " +
                    "10.9,14.38 11.45,14.7 11.64,15.1 11,15.12 10.94,15.8 10.7,15.92 10.46,15.6 " +
                    "10.75,15.7 10.8,15.16|12.57,14.7 13,14.36 13.43,14.7|12.53,15 13.4,14.86 13.44,15.7 " +
                    "12.6,15.75 ",
            // 闲鱼：只描摹单色通知图标下半部分的鱼形（吉祥物本体），上方的「闲鱼」两个字不列入。
            // 源图里字（y 66..112）与鱼（y 104..239）是两个互不连通的墨迹块（y=102..103 是整条空行），
            // 按连通块只取鱼，字与鱼不会相连。
            // 来源：/data/oplus/uxicons/com.taobao.idlefish/monochrome.png（240×240 调色板 PNG）。
            // 鱼身是 40% 灰（alpha 102），背鳍 / 尾巴 / 眼球是纯黑（alpha 255）；alpha/102 归一化后
            // 取 0.5 等值线（marching squares）→ RDP(0.9 px) 抽稀 → 缩放到 24 网格
            // （bbox 1.50..22.50 × 1.80..22.20，宽高比 1.03，比横排两字的 1.98 更接近方形）。
            // 3 条闭合环、95 点，EVEN_ODD 挖空：两个眼睛是通到背景的开口，两颗眼球单独成环，
            // 背鳍的尖角缝和尾巴的缝隙靠奇偶规则留白，不会被填死。
            // 源图里吉祥物被图标底边裁切（鱼身一直画到 y=239），字形下沿因此是一条直线，属于原图形态。
            // 透明底、随 tint 上色。
            NotificationIconPackages.IDLEFISH_PACKAGE to
                    "3.08,22.15 17.06,22.20 17.21,22.15 17.23,22.12 17.51,20.88 19.11,20.77 19.31,19.53 21.87,19.49 " +
                    "22.17,19.32 22.50,14.91 22.08,14.15 21.07,13.85 21.48,12.20 20.89,11.45 21.33,10.25 20.97,9.72 " +
                    "20.32,9.34 20.84,8.44 20.83,7.84 20.52,7.50 19.35,7.09 19.79,5.89 19.16,5.27 18.09,5.13 18.17,4.23 " +
                    "17.81,3.71 16.91,3.42 15.86,3.62 15.79,3.48 15.75,3.33 15.73,3.18 15.86,3.11 17.51,3.10 18.41,2.74 " +
                    "18.64,2.43 18.41,1.91 16.31,2.20 13.90,1.80 13,1.91 12.05,2.43 12.10,2.94 12.62,3.18 11.80,3.97 " +
                    "8.34,4.82 6.88,5.74 8.19,5.66 8.92,5.89 9.69,6.57 9.99,7.34 11.20,6.59 12.25,6.37 13.30,6.43 14.43,7.09 " +
                    "15.16,8.59 15.01,10.09 14.44,11.15 13.15,12.10 12.25,12.40 11.04,12.40 9.93,11.90 9.09,10.75 7.89,11.50 " +
                    "6.99,11.66 6.23,11.50 5.03,10.76 4.43,9.33 3.98,9.96 3.38,9.46 2.78,9.28 2.17,9.46 1.66,9.94 1.50,10.55 " +
                    "1.85,11.30 3.30,12.80 3.30,20.77|7.59,10.69 8.10,10.55 8.40,9.94 8.56,8.89 8.19,8.40 7.74,8.40 " +
                    "7.25,9.04 7.07,10.25|10.67,10.70 10.89,11.04 12.55,11.77 12.87,11.60 12.92,11.45 12.92,11.30 " +
                    "12.17,10.70 13,10.29 13.21,9.94 13,9.61 12.55,9.60 11.04,10.20  ",
            // Nano：logo 里的粗体「R」，中间的斜切口原样保留。
            // 来源：Nano 应用 logo（/data/local/tmp/ln.png，1254×1254，紫渐层底 + 近白 R）。
            // 提取：软阈值判「近白」，即 green 通道亮度 × exp(-|(r-g)-0.22(b-g)|/8)。logo 的白偏蓝
            // （r-g 只有 b-g 的 0.22 倍），背景里偏粉的亮旋涡色相偏离这条白线，被这一项压掉；
            // 取 R 所在的连通块 → r=11 开运算去掉图标外发光与背景亮带被误判出的细边；R 的下半截半透明
            // （背景亮旋涡透出，白度降到 0.30..0.50），在左柱范围内（x 303..530）用 0.30 的低阈值补回
            // → 填掉半透明区的针孔 → 0.5 等值线 marching squares → RDP(1.2px) 抽稀 → 居中缩放到 24 网格
            // （bbox 1.79..22.21 × 1.00..23.00，20.42 × 22.00 格，宽高比 0.928，最长边 22 格；
            // 与源掩码 IoU ≈ 0.99）。
            // 1 条闭合环、109 点。R 的「孔」（上半圈内部的叶形区域）不是独立闭环：logo 的斜切口从左上
            // 切穿左柱、通到该叶形区域，因此它属于外轮廓上的深凹口，依靠轮廓本身留白，
            // EVEN_ODD 没有第二个环可挖。斜切口两端的尖角原样保留，补成完整字母会失去标志的识别特征。
            // 透明底、随 tint 上色。
            NotificationIconPackages.NANO_PACKAGE to
                "22.16,22.88 21.98,22.94 15.32,22.94 15.08,22.87 14.83,22.66 14.65,22.15 13.28,17.28 13.26,16.62 " +
                    "12.90,16.59 12.48,16.19 11.82,15.86 10.95,15.62 10.09,15.56 8.71,15.59 8.41,15.65 8.34,15.72 8.37,22.48 " +
                    "8.21,22.84 7.93,22.97 5.33,23.00 2.25,22.97 2.08,22.90 1.94,22.78 1.85,22.57 1.85,19.85 1.79,19.61 " +
                    "1.85,18.20 1.85,12.37 1.91,11.83 2.10,11.18 2.28,10.79 2.90,9.95 3.48,9.50 4.02,9.23 4.50,9.07 " +
                    "5.06,8.98 7.55,8.98 7.80,9.11 7.80,9.74 7.12,10.76 7.13,11.03 9.52,10.92 9.64,10.86 10.33,9.92 " +
                    "12.15,9.85 13.58,9.61 14.42,9.36 15.11,9.09 15.89,8.64 16.45,8.17 16.71,7.80 16.67,7.53 16.22,7.05 " +
                    "15.56,6.57 15.02,6.30 14.06,5.97 13.05,5.75 11.67,5.63 10.36,5.62 9.61,4.65 7.64,4.50 7.16,4.51 " +
                    "7.15,4.75 7.85,5.83 7.86,6.48 7.67,6.58 4.77,6.62 4.20,6.52 3.60,6.31 3.05,6.01 2.54,5.56 2.16,4.99 " +
                    "1.89,4.30 1.86,3.23 2.13,2.54 2.51,2.00 2.97,1.60 3.63,1.25 4.71,1.00 15.20,1.00 16.57,1.21 17.65,1.58 " +
                    "18.91,2.26 19.79,3.02 20.34,3.66 20.71,4.21 21.12,5.05 21.30,5.56 21.55,6.81 21.55,7.95 21.43,8.64 " +
                    "21.18,9.44 20.83,10.22 20.49,10.77 20.00,11.39 19.38,11.97 18.76,12.44 17.86,12.92 17.55,12.94 " +
                    "17.52,13.18 17.56,13.25 18.52,13.74 19.07,14.17 19.77,14.93 20.32,15.84 20.71,16.92 22.14,21.94 " +
                    "22.21,22.24 22.18,22.87 "
        )

    /**
     * CC 加速器标记的两条轮廓：「左 C + 飘带」与「右 C + 尾巴」，坐标已换算到 24 网格。
     *
     * 来源为 mipmap-xxhdpi/ic_launcher.png（144px）的青色标记：1px 闭运算接上飘带渐变处的细缝 →
     * Moore 轮廓跟踪 → RDP 抽稀 → 三点平滑三轮 → 按弧长重采样，再整体除以 6 换算到 24 网格。
     * 重新描摹时用描摹脚本的输出覆盖本表，构造 Path 的代码不变。
     */
    val CC_CONTOURS: Array<FloatArray> =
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
     * 淘宝「淘」字的四条轮廓，坐标已换算到 24 网格。
     *
     * 来源是原图标 144px 的白色字形与左上黄点。字形细节多，24px 下会模糊，但与原图标同形；
     * 数据由 tmpp 下的描摹脚本生成，重新描摹时覆盖本表。
     */
    val TAOBAO_CONTOURS: Array<FloatArray> =
        arrayOf(
            floatArrayOf(
                9.50f, 4.93f, 10.05f, 5.00f, 10.59f, 5.11f, 10.92f, 5.46f, 10.77f, 5.98f, 11.20f, 6.23f,
                11.74f, 6.15f, 12.26f, 5.99f, 12.80f, 5.86f, 13.33f, 5.74f, 13.87f, 5.63f, 14.42f, 5.60f,
                14.97f, 5.57f, 15.52f, 5.59f, 16.07f, 5.63f, 16.61f, 5.70f, 17.16f, 5.78f, 17.69f, 5.91f,
                18.21f, 6.10f, 18.70f, 6.34f, 19.17f, 6.62f, 19.60f, 6.97f, 19.95f, 7.39f, 20.23f, 7.86f,
                20.47f, 8.36f, 20.66f, 8.87f, 20.80f, 9.41f, 20.92f, 9.94f, 20.99f, 10.49f, 21.02f, 11.04f,
                21.03f, 11.59f, 21.04f, 12.13f, 21.03f, 12.68f, 21.02f, 13.23f, 20.99f, 13.78f, 20.93f, 14.33f,
                20.86f, 14.88f, 20.76f, 15.42f, 20.63f, 15.95f, 20.46f, 16.47f, 20.24f, 16.98f, 19.97f, 17.46f,
                19.65f, 17.90f, 19.26f, 18.28f, 18.77f, 18.54f, 18.26f, 18.74f, 17.73f, 18.89f, 17.19f, 18.99f,
                16.65f, 19.03f, 16.10f, 19.02f, 15.55f, 18.98f, 15.00f, 18.91f, 14.47f, 18.78f, 14.13f, 18.40f,
                14.46f, 17.99f, 15.00f, 17.94f, 15.55f, 17.95f, 16.10f, 17.94f, 16.62f, 17.80f, 17.13f, 17.58f,
                17.57f, 17.26f, 17.88f, 16.81f, 18.10f, 16.30f, 18.26f, 15.78f, 18.41f, 15.25f, 18.55f, 14.72f,
                18.64f, 14.17f, 18.70f, 13.63f, 18.73f, 13.08f, 18.76f, 12.53f, 18.76f, 11.98f, 18.75f, 11.43f,
                18.72f, 10.88f, 18.68f, 10.33f, 18.61f, 9.79f, 18.51f, 9.25f, 18.31f, 8.73f, 17.99f, 8.29f,
                17.61f, 7.90f, 17.18f, 7.56f, 16.68f, 7.33f, 16.13f, 7.25f, 15.59f, 7.22f, 15.04f, 7.19f,
                14.49f, 7.19f, 13.94f, 7.19f, 13.39f, 7.22f, 12.84f, 7.26f, 12.30f, 7.36f, 11.76f, 7.49f,
                11.23f, 7.61f, 10.69f, 7.74f, 10.18f, 7.94f, 9.71f, 8.22f, 9.22f, 8.48f, 8.72f, 8.71f,
                8.24f, 8.98f, 7.75f, 9.21f, 7.32f, 8.99f, 7.31f, 8.45f, 7.53f, 7.95f, 7.81f, 7.48f,
                8.03f, 6.98f, 8.24f, 6.47f, 8.42f, 5.95f, 8.59f, 5.42f, 8.88f, 4.98f,
            ),
            floatArrayOf(
                5.61f, 5.64f, 6.08f, 5.92f, 6.41f, 6.36f, 6.53f, 6.89f, 6.46f, 7.43f, 6.19f, 7.90f,
                5.76f, 8.24f, 5.24f, 8.35f, 4.70f, 8.26f, 4.22f, 8.00f, 3.89f, 7.57f, 3.74f, 7.05f,
                3.83f, 6.51f, 4.09f, 6.03f, 4.53f, 5.71f, 5.06f, 5.55f,
            ),
            floatArrayOf(
                10.91f, 8.45f, 11.42f, 8.63f, 11.74f, 9.06f, 12.26f, 9.20f, 12.81f, 9.23f, 13.36f, 9.22f,
                13.91f, 9.21f, 14.46f, 9.19f, 15.01f, 9.18f, 15.56f, 9.16f, 16.10f, 9.16f, 16.65f, 9.17f,
                17.13f, 9.35f, 16.99f, 9.86f, 16.55f, 10.17f, 16.01f, 10.29f, 15.47f, 10.34f, 14.93f, 10.43f,
                14.54f, 10.76f, 14.67f, 11.25f, 15.13f, 11.52f, 15.66f, 11.66f, 16.20f, 11.73f, 16.75f, 11.77f,
                17.29f, 11.86f, 17.61f, 12.20f, 17.23f, 12.59f, 16.73f, 12.80f, 16.22f, 13.00f, 15.72f, 13.23f,
                15.28f, 13.56f, 14.92f, 13.96f, 14.68f, 14.44f, 14.91f, 14.85f, 15.44f, 14.80f, 15.94f, 14.57f,
                16.41f, 14.29f, 16.90f, 14.27f, 17.10f, 14.78f, 17.15f, 15.32f, 17.13f, 15.87f, 16.95f, 16.38f,
                16.47f, 16.62f, 15.99f, 16.45f, 15.79f, 15.96f, 15.29f, 16.04f, 14.79f, 16.28f, 14.28f, 16.49f,
                13.77f, 16.70f, 13.26f, 16.90f, 12.74f, 17.07f, 12.21f, 17.21f, 11.67f, 17.29f, 11.12f, 17.33f,
                10.57f, 17.33f, 10.02f, 17.30f, 9.48f, 17.19f, 8.98f, 16.98f, 8.59f, 16.59f, 8.45f, 16.07f,
                8.41f, 15.52f, 8.42f, 14.97f, 8.51f, 14.43f, 8.87f, 14.10f, 9.42f, 14.13f, 9.96f, 14.24f,
                10.31f, 14.61f, 10.47f, 15.14f, 10.80f, 15.56f, 11.30f, 15.58f, 11.56f, 15.14f, 11.61f, 14.61f,
                11.52f, 14.07f, 11.22f, 13.62f, 10.83f, 13.25f, 10.32f, 13.06f, 9.79f, 12.89f, 9.27f, 12.71f,
                8.83f, 12.40f, 9.05f, 12.01f, 9.57f, 11.84f, 10.09f, 11.66f, 10.59f, 11.42f, 10.91f, 11.01f,
                10.58f, 10.66f, 10.03f, 10.63f, 9.51f, 10.79f, 8.97f, 10.84f, 8.76f, 10.42f, 8.96f, 9.91f,
                9.28f, 9.46f, 9.62f, 9.03f, 9.99f, 8.62f,
            ),
            floatArrayOf(
                5.21f, 10.01f, 5.70f, 10.27f, 6.16f, 10.58f, 6.58f, 10.92f, 6.96f, 11.32f, 7.26f, 11.78f,
                7.37f, 12.32f, 7.32f, 12.86f, 7.22f, 13.40f, 7.06f, 13.93f, 6.85f, 14.44f, 6.66f, 14.95f,
                6.47f, 15.47f, 6.27f, 15.98f, 6.07f, 16.49f, 5.85f, 17.00f, 5.62f, 17.50f, 5.39f, 18.00f,
                5.05f, 18.42f, 4.51f, 18.47f, 4.00f, 18.27f, 3.52f, 18.01f, 3.07f, 17.70f, 2.93f, 17.22f,
                3.24f, 16.77f, 3.62f, 16.37f, 3.94f, 15.92f, 4.29f, 15.49f, 4.62f, 15.06f, 4.95f, 14.62f,
                5.28f, 14.18f, 5.60f, 13.73f, 5.86f, 13.25f, 6.00f, 12.72f, 5.80f, 12.22f, 5.40f, 11.86f,
                4.92f, 11.59f, 4.43f, 11.34f, 3.96f, 11.07f, 3.83f, 10.58f, 4.11f, 10.11f, 4.55f, 9.84f,
            ),
        )
}

/** 按包名登记的手绘字形种类；每种在 hook/NotificationIconOverrideGlyphPaths 里有一个对应的 Path 构造函数。 */
internal enum class NotificationIconOverrideGlyph {
    CHAT,
    PHONE,
    ONEPLUS_COMMUNITY,
    CC,
    SOFTWARE_UPDATE,
    APP_STORE,
    CLOCK,
    GALLERY,
    TAOBAO,
    BAIDU_NETDISK,
    WEATHER,
    SECURITY_PERMISSION,
}

/** 一条通知选中的字形来源；[NotificationIconOverrideSelection.None] 表示没有命中，由自动链路取图。 */
internal sealed class NotificationIconOverrideSelection {
    /** 手绘字形。 */
    data class HandDrawn(val glyph: NotificationIconOverrideGlyph) : NotificationIconOverrideSelection()

    /** 描摹字形的轮廓数据串，格式见 [NotificationIconOverrideGlyphData.TRACED_GLYPHS]。 */
    data class Traced(val data: String) : NotificationIconOverrideSelection()

    /** 没有命中任何字形表。 */
    object None : NotificationIconOverrideSelection()
}

/**
 * 通知图标按包名替换字形的选择规则：只做字符串与集合判断，不构造绘制对象。
 *
 * 候选顺序：未接来电（按通知元数据）→ 手绘登记表（按包名）→ 描摹数据表（按包名）→
 * 软件更新（按包名与通知元数据）。前一项命中即返回，不再看后一项。
 */
internal object NotificationIconOverrideRules {
    private val SMS_PACKAGES: Set<String> = NotificationIconPackages.SMS_PACKAGES

    /** 一加社区：旧版本包名为 com.oneplus.community，一并覆盖。 */
    private val ONEPLUS_COMMUNITY_PACKAGES: Set<String> =
        NotificationIconPackages.ONEPLUS_COMMUNITY_PACKAGES

    /** CC 加速器。 */
    private val CC_PACKAGES: Set<String> = setOf(NotificationIconPackages.CC_SPEED_PACKAGE)

    /**
     * 应用商店：ColorOS 是 com.heytap.market（可可商店），老 OPPO 机型是 com.oppo.market。
     *
     * 原图标是渐变底上的购物袋，抠图后只剩一圈碎边，认不出是商店。
     */
    private val APP_STORE_PACKAGES: Set<String> = NotificationIconPackages.APP_STORE_PACKAGES

    /**
     * 时钟：ColorOS 是 com.coloros.alarmclock（Clock.apk），AOSP / 一加各留一个包名。
     *
     * 原图标是白底表盘 + 60 个刻钟 + 12/3/6/9 数字 + 蓝针；单色下只保留表圈、刻钟和指针。
     */
    private val CLOCK_PACKAGES: Set<String> = NotificationIconPackages.CLOCK_PACKAGES

    /** 天气：原图标是蓝底 + 云 + 后面的太阳。 */
    private val WEATHER_PACKAGES: Set<String> = NotificationIconPackages.WEATHER_PACKAGES

    /**
     * 安全隐私（权限管理）：原图标是蓝底 + 细线白盾牌 + 钥匙孔。
     * 自动抠图只剩 1px 细线，状态栏尺寸下几乎看不见，因此按原图标加粗重画。
     */
    private val SECURITY_PERMISSION_PACKAGES: Set<String> =
        NotificationIconPackages.SECURITY_PERMISSION_PACKAGES

    /** 相册：系统通知的图标经状态栏包装后提取失败，直接画相册相框 + 山 + 太阳。 */
    private val GALLERY_PACKAGES: Set<String> = setOf(NotificationIconPackages.GALLERY_PACKAGE)

    /** 淘宝：原图标是橙底白「淘」+ 左上黄点，通知里解析不出来，直接描字形。 */
    private val TAOBAO_PACKAGES: Set<String> = setOf(NotificationIconPackages.TAOBAO_PACKAGE)

    private val BAIDU_NETDISK_PACKAGES: Set<String> =
        setOf(NotificationIconPackages.BAIDU_NETDISK_PACKAGE)

    /**
     * 软件更新 / 系统升级：不同机型包名不同，三个均覆盖。
     * channel / tag 中带 OTA 关键词的通知另由 [isSoftwareUpdate] 识别。
     */
    private val SOFTWARE_UPDATE_PACKAGES: Set<String> =
        NotificationIconPackages.SOFTWARE_UPDATE_PACKAGES

    /**
     * 手绘字形的包名登记表：包名集合 → 字形种类，先登记的先匹配。
     *
     * 只登记自动链路认不出来的应用，不以「手绘更好看」为由登记；自动链路的多层取图见
     * hook/NotificationIconMonoViewProcessor.onView。未接来电与软件更新按通知元数据识别，
     * 不在本表，分别由 [isMissedCall] 与 [isSoftwareUpdate] 判定。
     *
     * 登记原因（自动链路认不出来的表现）：
     * - 短信：ColorOS 给的图标是「绿底板 + 两个浅色气泡」，抠掉底板只剩前一个气泡，改画标准气泡；
     * - 一加社区：原生图标是「红底 + 白色数字 1」，抠图后只剩一个数字，认不出是哪个应用，
     *   改画 OnePlus 的「1+」标记；
     * - CC 加速器：通知图标就是桌面图标（深色底 + 青色 CC 旋涡 + 发光 +「永久免费」文字），
     *   区域生长会沿发光区域覆盖主图案，仅余文字碎片，改画「CC」两个环；
     * - 应用商店、时钟、相册、淘宝、天气、安全隐私：见各自包名集合的说明。
     */
    val HAND_DRAWN_GLYPHS: List<Pair<Set<String>, NotificationIconOverrideGlyph>> =
        listOf(
            SMS_PACKAGES to NotificationIconOverrideGlyph.CHAT,
            ONEPLUS_COMMUNITY_PACKAGES to NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY,
            CC_PACKAGES to NotificationIconOverrideGlyph.CC,
            APP_STORE_PACKAGES to NotificationIconOverrideGlyph.APP_STORE,
            CLOCK_PACKAGES to NotificationIconOverrideGlyph.CLOCK,
            GALLERY_PACKAGES to NotificationIconOverrideGlyph.GALLERY,
            TAOBAO_PACKAGES to NotificationIconOverrideGlyph.TAOBAO,
            BAIDU_NETDISK_PACKAGES to NotificationIconOverrideGlyph.BAIDU_NETDISK,
            WEATHER_PACKAGES to NotificationIconOverrideGlyph.WEATHER,
            SECURITY_PERMISSION_PACKAGES to NotificationIconOverrideGlyph.SECURITY_PERMISSION,
        )

    /**
     * 按通知与包名选出一个字形来源。
     *
     * 未接来电、软件更新用通知元数据识别；调用方没有通知元数据时各参数传 null，
     * 此时只按 pkg 匹配包名表。
     *
     * @param pkg      通知所属应用包名
     * @param category 通知 category（未接来电 = missed_call）
     * @param tag      通知 tag（ColorOS 是 MissedCallNotifierImplExt）
     * @param channel  通知 channel id（ColorOS 是 contacts_missed_call_notification_channel_id）
     */
    fun select(
        pkg: String?,
        category: String?,
        tag: String?,
        channel: String?,
    ): NotificationIconOverrideSelection {
        if (isMissedCall(category, tag, channel)) {
            return NotificationIconOverrideSelection.HandDrawn(NotificationIconOverrideGlyph.PHONE)
        }
        if (pkg != null) {
            HAND_DRAWN_GLYPHS.firstOrNull { pkg in it.first }?.let {
                return NotificationIconOverrideSelection.HandDrawn(it.second)
            }
            NotificationIconOverrideGlyphData.TRACED_GLYPHS[pkg]?.let {
                return NotificationIconOverrideSelection.Traced(it)
            }
        }
        if (isSoftwareUpdate(pkg, category, tag, channel)) {
            return NotificationIconOverrideSelection.HandDrawn(NotificationIconOverrideGlyph.SOFTWARE_UPDATE)
        }
        return NotificationIconOverrideSelection.None
    }

    /** 该包名是否在描摹数据表里（这类字形用 EVEN_ODD 挖空）。 */
    fun isTracedGlyph(pkg: String?): Boolean =
        pkg != null && pkg in NotificationIconOverrideGlyphData.TRACED_GLYPHS

    /**
     * 该包名是否在按包名登记的手绘 / 描摹 / 软件更新字形表里。
     *
     * 只查字符串集合，也不看通知的 category / tag / channel。
     */
    fun hasPackageOverride(pkg: String?): Boolean =
        pkg != null &&
            (HAND_DRAWN_GLYPHS.any { pkg in it.first } ||
                pkg in NotificationIconOverrideGlyphData.TRACED_GLYPHS ||
                pkg in SOFTWARE_UPDATE_PACKAGES)

    /**
     * 未接来电识别：category 精确匹配 missed_call，或 tag / channel 含 missedcall / missed_call。
     *
     * ColorOS 的未接来电通知沿用联系人应用图标，需要靠这些字段换成听筒。
     */
    fun isMissedCall(category: String?, tag: String?, channel: String?): Boolean {
        if (category == "missed_call") return true
        val haystack =
            ((tag ?: "") + " " + (channel ?: "")).lowercase()
        return haystack.contains("missedcall") || haystack.contains("missed_call")
    }

    /**
     * 软件更新通知的识别：包名优先，其次看 channel / tag / category 里的关键词。
     *
     * 各机型 OTA 的包名与 channel 都不一样（ColorOS 是 com.oplus.ota，
     * 升级包又可能走 romupdate / cota），只按包名匹配会漏掉其余机型。
     */
    fun isSoftwareUpdate(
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
}

/**
 * 通知图标描摹数据串的解析：把轮廓数据串拆成环，每环是一串坐标点。
 *
 * 解析只依赖字符串，不构造 Path，JVM 单测可以直接验证登记的数据是否成环。
 */
internal object NotificationIconOverrideTracedData {
    /** 单个坐标点 `x,y`：整数或小数，允许负号。 */
    private val COORDINATE: Regex = Regex("-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?")

    /**
     * 把数据串解析成环；不足 3 个坐标点的环丢弃。
     *
     * 环的分隔既可能是 `|`（手写数据），也可能是 ` M`（描摹工具输出），统一按 `|` 归一，
     * 否则整串会被当成一个环解析。
     */
    fun loops(data: String): List<List<Pair<Float, Float>>> {
        val loops = ArrayList<List<Pair<Float, Float>>>()
        for (loop in data.replace(" M", "|M").split('|')) {
            // 两种数据格式都支持：'x,y x,y …'（手写）和 'M x,y L x,y … Z'（描摹工具输出）。
            val points =
                COORDINATE.findAll(loop)
                    .mapNotNull { match ->
                        val (xs, ys) = match.value.split(',')
                        val x = xs.toFloatOrNull() ?: return@mapNotNull null
                        val y = ys.toFloatOrNull() ?: return@mapNotNull null
                        x to y
                    }
                    .toList()
            if (points.size < 3) continue
            loops.add(points)
        }
        return loops
    }
}

/**
 * 按包名适配单色通知图标的包名总表（纯 JVM，单一来源）。
 *
 * - 手绘 / 系统更新 / 描摹字形的包名由 logic/NotificationIconOverrideRules（登记表）
 *   使用，字形数据本身仍维护在该对象的 GLYPHS / TRACED_GLYPHS 中；
 * - [HAND_DRAWN_PACKAGES] 供 [MonoIconLogic.HAND_DRAWN_PACKAGES] 与核对/单测使用；
 * - 新增按包名适配的应用时只改这一张表，并同步在 NotificationIconOverrideRules 的登记表与 NotificationIconOverrideGlyphData 的数据表中添加字形。
 */
internal object NotificationIconPackages {
    /** 短信。 */
    val SMS_PACKAGES: Set<String> =
        setOf(
            "com.android.mms",
            "com.android.messaging",
            "com.google.android.apps.messaging",
        )

    /** 一加社区（老版本包名为 com.oneplus.community，一并涵盖）。 */
    val ONEPLUS_COMMUNITY_PACKAGES: Set<String> =
        setOf(
            "com.oneplus.member",
            "com.oneplus.community",
        )

    /** CC 加速器。 */
    const val CC_SPEED_PACKAGE = "cn.ccspeed.hw"

    /** 应用商店：ColorOS（可可商店）与老 OPPO 机型。 */
    val APP_STORE_PACKAGES: Set<String> =
        setOf(
            "com.heytap.market",
            "com.oppo.market",
        )

    /** 时钟：ColorOS / OPLUS / AOSP / Google。 */
    val CLOCK_PACKAGES: Set<String> =
        setOf(
            "com.coloros.alarmclock",
            "com.oplus.alarmclock",
            "com.android.deskclock",
            "com.google.android.deskclock",
        )

    /** 安全隐私（权限管理）：ColorOS 17 为 com.oplus.securitypermission，老版本为 com.coloros.securitypermission。 */
    val SECURITY_PERMISSION_PACKAGES: Set<String> =
        setOf(
            "com.oplus.securitypermission",
            "com.coloros.securitypermission",
        )

    /** 相册（ColorOS 相册，回收站/删除提醒等系统通知）。 */
    const val GALLERY_PACKAGE = "com.coloros.gallery3d"

    /** 淘宝。 */
    const val TAOBAO_PACKAGE = "com.taobao.taobao"

    /** 百度网盘。 */
    const val BAIDU_NETDISK_PACKAGE = "com.baidu.netdisk"

    /** 天气。 */
    val WEATHER_PACKAGES: Set<String> =
        setOf(
            "com.coloros.weather2",
            "com.coloros.weather",
            "com.oplus.weather",
        )

    /** 软件更新 / 系统升级。 */
    val SOFTWARE_UPDATE_PACKAGES: Set<String> =
        setOf(
            "com.oplus.ota",
            "com.oplus.romupdate",
            "com.oplus.cota",
        )

    /** 描摹字形：京东 / 美团外卖 / 支付宝 / FinShell 钱包 / 中国电信 / 拼多多 / 闲鱼 / Nano。 */
    const val JD_PACKAGE = "com.jingdong.app.mall"
    const val MEITUAN_TAKEOUT_PACKAGE = "com.sankuai.meituan.takeoutnew"
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
    const val FINSHELL_WALLET_PACKAGE = "com.finshell.wallet"
    const val CHINA_TELECOM_PACKAGE = "com.ct.client"

    /**
     * 拼多多：按包名写死手绘/描摹字形。
     *
     * 用户要求「无论拼多多如何更新、图标如何变化均使用该字形」：新版本启动图/应用图标/
     * 通知内容图标再怎么换，单色通知图标始终渲染这张描摹好的「拼多多」字样，
     * 不会再被应用图标更新或通知自带图标覆盖。
     */
    const val PINDUODUO_PACKAGE = "com.xunmeng.pinduoduo"

    /**
     * 闲鱼：用「闲鱼」两个中文字的字形当单色通知图标。
     *
     * 原图标是黄底 + 白色「闲鱼」字样 + 鱼头，抠图在状态栏尺寸下只剩碎块、认不出是哪个应用；
     * 直接把两个字描摹成 24 网格字形（见 NotificationIconOverrideGlyphData 的 TRACED_GLYPHS），
     * 与闲鱼怎么更新、通知自带的图标怎么变化无关，始终渲染这一张。
     */
    const val IDLEFISH_PACKAGE = "com.taobao.idlefish"

    /**
     * Nano：用 logo 里那个「R」当单色通知图标。
     *
     * 用户要求「就用它里面那个 R 就行了」：从 1254px 的应用 logo（紫渐层底 + 白色粗体 R）里把那个 R
     * 整块描摹成 24 网格字形（见 NotificationIconOverrideGlyphData 的 TRACED_GLYPHS），
     * 中间那道斜切口原样保留、不补成完整字母；与 Nano 自身怎么更新、通知自带图标怎么变化无关。
     */
    const val NANO_PACKAGE = "com.nanocloud"

    val TRACED_PACKAGES: Set<String> =
        setOf(
            JD_PACKAGE,
            MEITUAN_TAKEOUT_PACKAGE,
            ALIPAY_PACKAGE,
            FINSHELL_WALLET_PACKAGE,
            CHINA_TELECOM_PACKAGE,
            PINDUODUO_PACKAGE,
            IDLEFISH_PACKAGE,
            NANO_PACKAGE,
        )

    /** 所有登记了手绘 / 描摹 / 软件更新字形 override 的包名。 */
    val HAND_DRAWN_PACKAGES: Set<String> =
        buildSet {
            addAll(SMS_PACKAGES)
            addAll(ONEPLUS_COMMUNITY_PACKAGES)
            add(CC_SPEED_PACKAGE)
            addAll(APP_STORE_PACKAGES)
            addAll(CLOCK_PACKAGES)
            add(GALLERY_PACKAGE)
            add(TAOBAO_PACKAGE)
            add(BAIDU_NETDISK_PACKAGE)
            addAll(WEATHER_PACKAGES)
            addAll(SECURITY_PERMISSION_PACKAGES)
            addAll(SOFTWARE_UPDATE_PACKAGES)
            addAll(TRACED_PACKAGES)
        }
}

/**
 * 单色通知图标的作用域判定（纯 JVM，可在单测里直接覆盖）。
 *
 * 只允许主状态栏窗口（StatusBarWindowView）里、位于 notificationIcons /
 * notification_icon_area 子树内的通知小图标；通知中心 / 控制中心的
 * NotificationShade / NotificationPanel / NotificationShelfIconContainer /
 * QuickSettings 等一律排除，右侧系统图标也不在 notification_icon_area 子树里。
 *
 * 判据只依赖类名与资源 id 名，方便在单测里复现各种窗口/容器组合。
 */
internal object NotificationIconScope {
    /** 主状态栏通知图标容器：ColorOS 17 是 com.android.systemui.statusbar.phone.NotificationIconContainer。 */
    private const val MAIN_ICON_CONTAINER = "com.android.systemui.statusbar.phone.NotificationIconContainer"

    private val PANEL_MARKERS: List<String> =
        listOf(
            "NotificationShade",
            "NotificationPanel",
            "NotificationShelf",
            "ShelfIconContainer",
            "NotificationStack",
            "QuickSettings",
            "ControlCenter",
            "QsPanel",
            "OplusPanel",
            // 不能把 "HeadsUp" 当面板标记——ColorOS 17 主状态栏通知区的祖先链里
            // 有 com.oplus.systemui.statusbar.widget.StartSideExceptHeadsUpLayout
            // （status_bar_left_side），会把整个主状态栏通知图标误排除。
            "Keyguard",
            "Aod",
        )

    /** 主状态栏窗口根：StatusBarWindowView，但排除 NotificationShadeWindowView 等。 */
    fun isMainStatusBarRoot(rootClassName: String?): Boolean {
        if (rootClassName == null) return false
        return rootClassName.contains("StatusBarWindowView") &&
            !rootClassName.contains("NotificationShade")
    }

    fun isNotificationAreaId(idName: String?): Boolean =
        idName == "notificationIcons" ||
            idName == "notification_icon_area" ||
            // ColorOS 资源里还存在 notification_icons（某些布局变体/主题包裹）；
            // 面板/锁屏里的同名容器仍由根与面板类名排除规则挡住。
            idName == "notification_icons"

    /** 主状态栏通知图标容器类（含厂商子类/包装，如 OplusNotificationIconContainer）。 */
    fun isMainIconContainerClass(className: String?): Boolean {
        if (className == null) return false
        if (className == MAIN_ICON_CONTAINER) return true
        return className.endsWith("NotificationIconContainer") &&
            !className.contains("Fake") &&
            !isExcludedPanelClass(className)
    }

    fun isExcludedPanelClass(className: String?): Boolean {
        if (className == null) return false
        return PANEL_MARKERS.any { className.contains(it) }
    }

    /**
     * 非锁屏主状态栏通知图标：
     * - 根必须是 StatusBarWindowView（通知中心/控制中心的 NotificationShadeWindowView 不算）；
     * - 父链/自身不能属于通知中心、控制中心、通知架、锁屏/AOD 等面板容器；
     * - 命中任一即可：
     *   a. 是 StatusBarIconView 系图标视图且已绑定 StatusBarNotification（ColorOS 17 的
     *      StatIconView 等；不依赖具体容器 id 名，兼容新布局/换容器/深层包装）；
     *   b. 父链出现 notificationIcons / notification_icon_area / notification_icons 等通知区 id；
     *   c. 父链出现主状态栏通知图标容器类（NotificationIconContainer 及其子类）。
     */
    fun isMainStatusBarNotification(
        rootClassName: String?,
        ancestorClassNames: List<String>,
        ancestorIds: List<String?>,
        selfClassName: String? = null,
        hasNotification: Boolean = false,
        notificationIconView: Boolean = false,
    ): Boolean {
        if (!isMainStatusBarRoot(rootClassName)) return false
        if (isExcludedPanelClass(selfClassName)) return false
        if (ancestorClassNames.any { isExcludedPanelClass(it) }) return false
        if (hasNotification && notificationIconView) return true
        // 资源 id 名是首选；若个别机型上 getResourceEntryName 取不到名字，仍可用主状态栏
        // 专属容器类名兜底（通知架的 NotificationShelfIconContainer 与面板容器都已被排除）。
        return ancestorIds.any { isNotificationAreaId(it) } ||
            ancestorClassNames.any { isMainIconContainerClass(it) }
    }

    /**
     * 从 StatusBarIconView 的 mSlot 推断通知包名（通知对象取不到时的兜底）。
     *
     * 兼容两种格式：
     * - 通知 key：`0|com.tencent.mm|-746636409|null|10393` → 取其中形如包名的段；
     * - 包名前缀：`com.tencent.mm|...` 或 `android` → 取第一段。
     * 系统图标 slot（wifi / mobile / battery 等）没有包名形态，返回 null，
     * 避免把系统图标误当通知图标解析成错误包名。
     */
    fun packageFromSlot(slot: String?): String? {
        if (slot.isNullOrEmpty()) return null
        val segments = slot.split('|')
        return segments.firstOrNull { segment ->
            segment == "android" ||
                (segment.contains('.') && !segment.startsWith("g:") && !segment.contains(':'))
        }
    }

    /**
     * 锁屏/AOD 通知图标：沿用现有判定，钥匙屏根下的通知区域或 StatusBarIconView。
     * 锁屏/AOD 不走「主状态栏」的展开面板排除规则，AOD 由独立开关控制。
     */
    fun isKeyguardNotification(inArea: Boolean, selfClassName: String?): Boolean =
        inArea || selfClassName?.contains("StatusBarIconView") == true
}
