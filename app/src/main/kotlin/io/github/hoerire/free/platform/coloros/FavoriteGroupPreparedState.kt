package io.github.hoerire.free.platform.coloros

/**
 * 后台预计算结果的共享状态：预计算队列写入，列表改写读取；冷启动时也由落盘还原结果填充。
 *
 * 三个字段分别被后台线程与主线程读写，因此都是 volatile。
 */
internal class FavoriteGroupPreparedState {
    /** 后台预计算结果：主线程只做「把这份列表原地写进去」，不查 XML 与 UsageStats。 */
    @Volatile
    var rows: List<Any?>? = null

    /** 预计算结果的生成时间（毫秒），用于 TTL 判断。 */
    @Volatile
    var at = 0L

    /** 是否有一次预计算正在后台执行；同一时刻只允许一次。 */
    @Volatile
    var running = false
}
