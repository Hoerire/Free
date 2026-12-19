package io.github.hoerire.free.logic

/** 宿主「该谁退出」裁决入口的方法名前缀：超限路径与统一裁决路径各一组。 */
private val VERDICT_ENTRIES = arrayOf(
    "updateTaskMaxNum",
    "handleFlexibleExChange",
    "determineFlexibleTaskToExit",
    "setLastFlexibleTaskToExit",
)

/**
 * 退场请求是否来自宿主的「该谁退出」裁决。
 *
 * 判据是调用栈：宿主的超限裁决与统一裁决固定经过 [VERDICT_ENTRIES] 中的入口；
 * 用户手动把窗口拖到边缘走的是拖拽入口，不经过这些方法。
 * 只认裁决入口，「自动收窗」才不会把用户的手动拖动改成关闭。
 */
internal object OutsideTapCloseExitVerdict {

    fun fromSystem(stackTrace: Array<StackTraceElement>): Boolean =
        stackTrace.any { frame -> VERDICT_ENTRIES.any { marker -> frame.methodName.contains(marker) } }
}
