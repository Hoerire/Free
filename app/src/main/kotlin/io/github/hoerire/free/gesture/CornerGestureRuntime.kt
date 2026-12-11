package io.github.hoerire.free.gesture

/**
 * 底角手势是否**正在进行**（跨进程可见的运行时状态）。
 *
 * system_server 里有两处「吞事件」的旁路需要跟它对齐：
 * - [io.github.hoerire.free.hook.SystemGestureSuppressor]：WMS 的指针监听；
 * - 它们原先按「落点是否在角区」判定，等于把**下角这一整片**的普通点击也当成角区流，
 *   在「系统隐藏手势指示条」的机型上会吞掉系统用来唤出横条的那次点击（应用收不到）。
 *
 * 现在改成只看这个标志：只有扇形真的被激活、手势在进行中，旁路才吞事件；
 * 普通点按一律放行。
 */
internal object CornerGestureRuntime {
    @Volatile
    var active: Boolean = false
}
