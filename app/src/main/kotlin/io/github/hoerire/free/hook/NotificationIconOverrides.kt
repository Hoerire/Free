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
 * - 豆包：通知小图标是「浅蓝圆底 + 女孩头像」，抠图只剩实心圆，改描头像剪影；
 * - 京东：推送小图标各版本不统一，统一用 Joy 狗 +「京东」的线稿字形（描摹）。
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

    /**
     * 时钟：ColorOS 是 com.coloros.alarmclock（Clock.apk），AOSP / 一加各留一个包名。
     *
     * 原图标是白底表盘 + 60 个刻钟 + 12/3/6/9 数字 + 蓝针；单色下只保留表圈、刻钟和指针。
     */
    private val CLOCK_PACKAGES: Set<String> =
        setOf(
            "com.coloros.alarmclock",
            "com.oplus.alarmclock",
            "com.android.deskclock",
            "com.google.android.deskclock",
        )

    /** 天气：原图标是蓝底 + 云 + 后面的太阳。 */
    private val WEATHER_PACKAGES: Set<String> =
        setOf(
            "com.coloros.weather2",
            "com.coloros.weather",
            "com.oplus.weather",
        )

    /**
     * 难对付的图标：按包名写死「按原图标描出来的矢量字形」。
     *
     * 数据格式：每个环 `x,y x,y …`，环之间用 `|` 分隔；第一个环是外轮廓，其余是挖空。
     * 坐标就是描摹时的源图像素，[render] 会按包围盒缩放到状态栏尺寸，不需要归一到 24 网格。
     *
     * 只登记「主体抠得干净」的图标；照片式人脸这类复杂图标**不要**在这里一条条适配，
     * 自动链路失败后由 [NotificationIconMonoHook.grayscale] 把原图标转成黑白灰。
     *
     * - 支付宝：直接描图标前景层里的那枚「支」（含下方飘带），图标底部的「AI」已剔除。
     * - CF / 王者荣耀：照片式 launcher 图，走黑白灰兜底，不在此表。
     */
    /**
     * 豆包：通知小图标是「浅蓝圆底 + 女孩头像」。
     *
     * 直接取 alpha 会得到整块圆底，自动链路只剩一个实心圆；这里描的是头像剪影
     * （圆框 + 头发 + 五官挖空），44px 下仍像「一个人像」，与它默认推送的图标一致。
     */
    private val DOUBAO_PACKAGES: Set<String> = setOf("com.larus.nova")

    /**
     * 京东：各版本推送带的 smallIcon 不统一（有的是狗头、有的是「JD」字），
     * 统一用 Joy 狗字形：轮廓内填实（原来是细线稿，44px 下太淡），
     * 眼睛 / 嘴巴 / 鼻子从实心剪影里挖空，放大后五官仍然清楚。
     */
    private val JD_PACKAGES: Set<String> = setOf("com.jingdong.app.mall")

    private val TRACED_GLYPHS: Map<String, String> =
        mapOf(
            "com.larus.nova" to
                "93,109 93,108 87,108 87,107 86,107 86,108 87,108 87,116 86,116 86,118 85,118 85,119 83,119 83,120 80,120 80,121 70,121 70,120 67,120 67,119 64,119 64,118 63,118 63,117 62,117 62,116 61,116 61,115 60,115 60,114 59,114 59,112 58,112 58,110 57,110 57,108 55,108 55,109 54,109 54,110 52,110 52,111 50,111 50,112 48,112 48,113 46,113 46,114 44,114 44,115 42,115 42,116 41,116 41,117 42,117 42,118 44,118 44,119 45,119 45,120 47,120 47,121 49,121 49,122 51,122 51,123 54,123 54,124 57,124 57,125 61,125 61,126 68,126 68,127 75,127 75,124 76,124 76,123 78,123 78,124 79,124 79,126 84,126 84,125 88,125 88,124 91,124 91,123 93,123 93,122 96,122 96,121 98,121 98,120 99,120 99,119 101,119 101,118 103,118 103,117 104,117 104,116 105,116 105,115 106,115 106,114 105,114 105,113 104,113 104,112 103,112 103,111 102,111 102,110 100,110 100,109 | 87,36 88,36 88,37 90,37 90,38 91,38 91,39 92,39 92,40 94,40 94,41 95,41 95,42 96,42 96,43 97,43 97,44 98,44 98,45 99,45 99,47 100,47 100,48 101,48 101,49 102,49 102,51 103,51 103,53 104,53 104,55 105,55 105,58 106,58 106,65 107,65 107,62 108,62 108,58 109,58 109,49 108,49 108,44 107,44 107,41 106,41 106,39 105,39 105,32 104,32 104,30 103,30 103,28 102,28 102,27 101,27 101,26 100,26 100,25 99,25 99,24 98,24 98,23 96,23 96,22 95,22 95,21 93,21 93,20 91,20 91,19 90,19 90,18 89,18 89,17 87,17 87,18 86,18 86,19 85,19 85,18 83,18 83,17 82,17 82,16 81,16 81,15 79,15 79,14 76,14 76,13 65,13 65,14 61,14 61,15 59,15 59,16 57,16 57,17 55,17 55,18 54,18 54,19 53,19 53,20 52,20 52,21 51,21 51,22 53,22 53,23 52,23 52,24 51,24 51,25 50,25 50,26 49,26 49,27 48,27 48,28 47,28 47,29 46,29 46,31 45,31 45,33 44,33 44,36 43,36 43,38 42,38 42,41 41,41 41,44 40,44 40,46 39,46 39,49 38,49 38,53 37,53 37,58 36,58 36,78 37,78 37,91 38,91 38,92 40,92 40,93 45,93 45,94 51,94 51,93 64,93 64,92 63,92 63,91 62,91 62,90 60,90 60,89 58,89 58,88 57,88 57,87 56,87 56,86 55,86 55,85 54,85 54,84 53,84 53,82 52,82 52,79 53,79 53,77 52,77 52,62 54,62 54,64 55,64 55,63 56,63 56,61 58,61 58,62 57,62 57,67 58,67 58,69 59,69 59,70 64,70 64,69 66,69 66,67 67,67 67,62 66,62 66,61 67,61 67,62 69,62 69,61 68,61 68,60 66,60 66,59 64,59 64,58 55,58 55,55 56,55 56,53 59,53 59,52 66,52 66,53 69,53 69,54 71,54 71,53 70,53 70,52 69,52 69,51 66,51 66,50 59,50 59,47 60,47 60,46 61,46 61,44 62,44 62,43 63,43 63,42 64,42 64,41 66,41 66,40 67,40 67,39 68,39 68,38 70,38 70,37 72,37 72,36 74,36 74,35 77,35 77,34 85,34 85,35 87,35 | 6,76 5,76 5,69 6,69 6,60 7,60 7,56 8,56 8,52 9,52 9,49 10,49 10,47 11,47 11,44 12,44 12,42 13,42 13,40 14,40 14,39 15,39 15,37 16,37 16,35 17,35 17,34 18,34 18,33 19,33 19,31 20,31 20,30 21,30 21,29 22,29 22,28 23,28 23,27 24,27 24,25 25,25 25,24 27,24 27,23 28,23 28,22 29,22 29,21 30,21 30,20 31,20 31,19 33,19 33,18 34,18 34,17 35,17 35,16 37,16 37,15 39,15 39,14 40,14 40,13 42,13 42,12 44,12 44,11 47,11 47,10 49,10 49,9 52,9 52,8 55,8 55,7 60,7 60,6 69,6 69,5 75,5 75,6 84,6 84,7 89,7 89,8 92,8 92,9 95,9 95,10 97,10 97,11 100,11 100,12 102,12 102,13 104,13 104,14 105,14 105,15 107,15 107,16 109,16 109,17 110,17 110,18 111,18 111,19 113,19 113,20 114,20 114,21 115,21 115,22 116,22 116,23 117,23 117,24 119,24 119,25 120,25 120,27 121,27 121,28 122,28 122,29 123,29 123,30 124,30 124,31 125,31 125,33 126,33 126,34 127,34 127,35 128,35 128,37 129,37 129,38 130,38 130,40 131,40 131,42 132,42 132,44 133,44 133,46 134,46 134,49 135,49 135,52 136,52 136,55 137,55 137,60 138,60 138,68 139,68 139,76 138,76 138,84 137,84 137,88 136,88 136,92 135,92 135,95 134,95 134,97 133,97 133,99 132,99 132,102 131,102 131,103 130,103 130,105 129,105 129,107 128,107 128,108 127,108 127,110 126,110 126,111 125,111 125,113 124,113 124,114 123,114 123,115 122,115 122,116 121,116 121,117 120,117 120,118 119,118 119,119 118,119 118,120 117,120 117,121 116,121 116,122 115,122 115,123 114,123 114,124 113,124 113,125 111,125 111,126 110,126 110,127 108,127 108,128 107,128 107,129 105,129 105,130 103,130 103,131 101,131 101,132 99,132 99,133 97,133 97,134 94,134 94,135 91,135 91,136 88,136 88,137 83,137 83,138 61,138 61,137 56,137 56,136 53,136 53,135 50,135 50,134 47,134 47,133 45,133 45,132 43,132 43,131 41,131 41,130 39,130 39,129 37,129 37,128 36,128 36,127 34,127 34,126 33,126 33,125 31,125 31,124 30,124 30,123 29,123 29,122 28,122 28,121 27,121 27,120 26,120 26,119 25,119 25,118 24,118 24,117 23,117 23,116 22,116 22,115 21,115 21,114 20,114 20,113 19,113 19,111 18,111 18,110 17,110 17,108 16,108 16,107 15,107 15,105 14,105 14,104 13,104 13,102 12,102 12,100 11,100 11,97 10,97 10,95 9,95 9,92 8,92 8,89 7,89 7,84 6,84 | 100,96 100,83 101,83 101,81 100,81 100,82 99,82 99,83 98,83 98,84 97,84 97,85 96,85 96,86 95,86 95,87 94,87 94,88 93,88 93,89 91,89 91,90 90,90 90,91 88,91 88,92 86,92 86,93 84,93 84,94 82,94 82,95 88,95 88,96 | 87,63 87,69 88,69 88,71 90,71 90,72 94,72 94,71 95,71 95,69 96,69 96,64 95,64 95,62 97,62 97,63 98,63 98,65 99,65 99,66 100,66 100,64 102,64 102,63 100,63 100,62 99,62 99,61 96,61 96,60 92,60 92,61 90,61 90,62 88,62 88,63 | 100,55 100,54 99,54 99,53 94,53 94,52 91,52 91,53 89,53 89,54 88,54 88,55 91,55 91,54 97,54 97,55 | 102,56 102,55 100,55 100,56 | 91,67 89,67 89,65 91,65 | 60,65 59,65 59,63 60,63",
            "com.jingdong.app.mall" to
                "116,49 114,49 114,50 113,50 113,51 112,51 112,52 111,52 111,53 109,53 109,54 108,54 108,55 106,55 106,56 105,56 105,57 103,57 103,58 101,58 101,59 99,59 99,60 96,60 96,61 93,61 93,58 90,58 90,59 89,59 89,62 92,62 92,61 93,61 93,91 92,91 92,92 86,92 86,90 85,90 85,85 84,85 84,82 83,82 83,81 82,81 82,83 81,83 81,86 80,86 80,89 79,89 79,91 78,91 78,92 73,92 73,91 72,91 72,84 71,84 71,85 70,85 70,86 69,86 69,87 68,87 68,88 67,88 67,89 66,89 66,90 65,90 65,91 64,91 64,92 59,92 59,88 60,88 60,86 61,86 61,84 62,84 62,83 63,83 63,81 64,81 64,79 63,79 63,78 62,78 62,77 61,77 61,76 60,76 60,70 61,70 61,68 64,68 64,70 65,70 65,72 66,72 66,73 69,73 69,71 70,71 70,69 71,69 71,68 72,68 72,66 73,66 73,64 74,64 74,63 75,63 75,62 73,62 73,61 69,61 69,60 66,60 66,59 63,59 63,58 60,58 60,57 58,57 58,56 56,56 56,55 54,55 54,54 52,54 52,53 50,53 50,52 49,52 49,51 47,51 47,50 46,50 46,49 44,49 44,48 43,48 43,47 42,47 42,46 40,46 40,45 39,45 39,44 38,44 38,43 37,43 37,42 36,42 36,40 35,40 35,42 34,42 34,45 33,45 33,46 32,46 32,48 31,48 31,49 30,49 30,50 29,50 29,51 28,51 28,52 26,52 26,53 24,53 24,54 21,54 21,55 14,55 14,54 13,54 13,53 12,53 12,52 11,52 11,51 10,51 10,44 11,44 11,41 12,41 12,39 13,39 13,37 14,37 14,36 15,36 15,34 16,34 16,31 17,31 17,28 18,28 18,24 19,24 19,21 20,21 20,20 21,20 21,19 22,19 22,18 28,18 28,19 30,19 30,20 32,20 32,21 34,21 34,22 35,22 35,21 36,21 36,20 37,20 37,19 38,19 38,18 39,18 39,17 40,17 40,16 42,16 42,15 43,15 43,14 45,14 45,13 47,13 47,12 48,12 48,11 50,11 50,10 52,10 52,9 54,9 54,8 57,8 57,7 59,7 59,6 62,6 62,5 65,5 65,4 68,4 68,3 72,3 72,2 77,2 77,1 83,1 83,0 111,0 111,1 117,1 117,2 120,2 120,3 122,3 122,4 124,4 124,5 125,5 125,6 127,6 127,7 128,7 128,9 129,9 129,11 130,11 130,25 129,25 129,28 128,28 128,31 127,31 127,34 126,34 126,36 125,36 125,37 124,37 124,35 125,35 125,30 122,30 122,31 121,31 121,32 119,32 119,33 116,33 116,34 113,34 113,35 108,35 108,36 97,36 97,35 92,35 92,34 89,34 89,33 86,33 86,32 84,32 84,31 83,31 83,30 82,30 82,29 80,29 80,28 79,28 79,26 78,26 78,25 77,25 77,24 72,24 72,29 73,29 73,31 74,31 74,32 75,32 75,33 76,33 76,34 77,34 77,35 79,35 79,36 80,36 80,37 82,37 82,38 84,38 84,39 87,39 87,40 90,40 90,41 97,41 97,42 108,42 108,41 115,41 115,43 116,43 116,44 114,44 114,47 117,47 117,44 118,44 118,45 119,45 119,46 118,46 118,47 117,47 117,48 116,48 | 106,3 106,4 104,4 104,5 102,5 102,10 103,10 103,11 104,11 104,12 107,12 107,13 119,13 119,12 122,12 122,11 123,11 123,10 124,10 124,6 123,6 123,5 121,5 121,4 118,4 118,3 | 78,20 78,19 79,19 79,18 80,18 80,13 79,13 79,12 78,12 78,11 73,11 73,12 72,12 72,13 71,13 71,18 72,18 72,19 73,19 73,20 | 122,40 122,38 123,38 123,37 124,37 124,39 123,39 123,40 | 74,58 74,61 75,61 75,62 76,62 76,63 79,63 79,59 77,59 77,58",
            "com.sankuai.meituan.takeoutnew" to
                "M37.11,27.33L39.78,27.33L43.33,28.67L46.44,32.22L49.56,47.78L50.89,47.78L51.78,46.44L54.00,32.67L56.67,29.11L60.67,27.33L65.11,27.78L67.33,29.11L70.00,32.67L70.44,37.56L66.44,51.78L70.44,54.44L74.00,58.00L76.22,61.56L77.11,65.11L76.67,69.11L74.89,72.67L72.22,75.78L68.67,78.44L63.33,81.11L58.44,82.44L58.00,85.56L36.67,85.56L36.67,68.67L35.78,61.56L29.56,36.67L30.00,33.56L31.33,30.89L33.56,28.67L36.67,27.78Z M49.56,57.11L50.89,57.11L52.67,58.89L53.11,60.67L53.11,62.89L51.33,66.00L49.56,66.00L47.78,63.78L47.78,59.78L49.11,57.56Z M50.89,71.78L51.78,71.78L54.89,74.89L56.22,75.33L60.22,74.89L60.22,76.22L58.44,76.67L54.89,76.22L53.11,75.33L50.44,72.22Z",
            "com.eg.android.AlipayGphone" to
                "110,0 124,0 124,30 186,30 186,40 183,45 125,45 124,65 167,65 169,67 165,99 158,118 149,133 177,144 221,151 220,173 218,179 210,188 193,189 178,185 154,173 131,157 112,172 94,181 62,189 44,189 28,185 15,177 5,165 0,150 2,131 11,116 29,104 50,100 67,101 98,109 116,118 120,117 126,101 129,81 49,81 47,79 51,65 92,65 92,45 30,44 31,34 34,30 92,30 94,7 101,2 110,0" +
                    "|103,141 100,137 79,127 62,122 43,121 23,128 15,138 14,149 17,156 24,163 37,168 52,169 64,167 81,160 94,151 103,141",
        )

    /** 淘宝：原图标是橙底白「淘」+ 左上黄点，通知里解析不出来，直接描字形。 */
    private val TAOBAO_PACKAGES: Set<String> = setOf("com.taobao.taobao")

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
    private var clockPath: Path? = null
    private var taobaoPath: Path? = null
    private var weatherPath: Path? = null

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
            CLOCK_PACKAGES to ::clock,
            TAOBAO_PACKAGES to ::taobao,
            WEATHER_PACKAGES to ::weather,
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
            TRACED_GLYPHS[pkg]?.let { return traced(it) }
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
     * 文字转字形：用系统最重的无衬线字重取轮廓，交给 [render] 统一缩放上色。
     *
     * 只用于「原图标里本来就有字样」的游戏图标（CF / 王者荣耀）；字重取
     * sans-serif-black，24 网格下两字符仍然清楚。
     */
    private fun traced(data: String): Path? {
        val path = Path()
        path.fillType = Path.FillType.EVEN_ODD
        var any = false
        // 数据里环的分隔既可能是 '|'（支付宝那类手写数据），也可能是 ' M'（描摹工具直接输出），
        // 统一按 '|' 归一，否则整串会被当成一个环解析。
        for (loop in data.replace(" M", "|M").split('|')) {
            // 两种数据格式都吃：'x,y x,y …'（手写）和 'M x,y L x,y … Z'（描摹工具输出）。
            val points =
                Regex("-?\\d+(?:\\.\\d+)?,-?\\d+(?:\\.\\d+)?")
                    .findAll(loop)
                    .mapNotNull { match ->
                        val (xs, ys) = match.value.split(',')
                        val x = xs.toFloatOrNull() ?: return@mapNotNull null
                        val y = ys.toFloatOrNull() ?: return@mapNotNull null
                        x to y
                    }
                    .toList()
            if (points.size < 3) continue
            path.moveTo(points.first().first, points.first().second)
            for (i in 1 until points.size) path.lineTo(points[i].first, points[i].second)
            path.close()
            any = true
        }
        return if (any) path else null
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
     * 天气：云 + 后面的太阳。
     *
     * 参照原图标：太阳圆盘在云的右上角后面，只露出上半；云由三团 + 圆角底座并成。
     * 两者同色会糊成一团，所以**先把云外扩 0.65 再从太阳里扣掉**，留一条缝当"云在太阳前面"。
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
     * 淘宝：「淘」字（原图标 144px 的白色字形 + 左上黄点，描摹得到轮廓）。
     *
     * 字形细节多，24px 下会糊，但和原图标同形；数据由 tmpp 下的描摹脚本生成，
     * 要重描改 [TAOBAO_CONTOURS] 即可。
     */
    private fun taobao(): Path {
        taobaoPath?.let { return it }
        val path = Path()
        for (contour in TAOBAO_CONTOURS) {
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

    private val TAOBAO_CONTOURS: Array<FloatArray> =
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

    /**
     * 时钟：表圈 + 12 个刻钟 + 时针/分针 + 中心点。
     *
     * 参照原图标（Clock.apk 的 ic_launcher_clock.png）：60 个分钟刻度在 24px 下会糊成一片，
     * 这里保留 12 个刻钟，其中 3/6/9/12 四个正点刻度更长更粗；指针角度也照原图——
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
