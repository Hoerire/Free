package io.github.hoerire.free.logic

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
