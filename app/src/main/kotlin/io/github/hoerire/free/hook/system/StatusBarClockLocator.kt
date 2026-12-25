package io.github.hoerire.free.hook.system

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.logic.ticker.StatusBarClockRules

/**
 * 状态栏时钟的统一查找器（流体云布局/尺寸/占位与滚动通知共用）。
 *
 * 顺序：按 [StatusBarClockRules.ids] 的资源 id 逐个找 TextView → 类名兜底（Clock 结尾 /
 * ClockController）→ 资源条目名含 clock 的 TextView 兜底。后两步只接受 TextView，与原先
 * 滚动通知的查找结果一致；资源 id 先命中非 TextView 时会继续尝试后续 id（原先尺寸/布局/占位
 * 逐个 id 循环，滚动通知只取第一个非零 id；统一为逐个尝试，不改变本机 StatClock 的命中结果）。
 */
internal object StatusBarClockLocator {
    fun find(
        root: View,
        priority: StatusBarClockRules.Priority = StatusBarClockRules.Priority.ANDROID_STATUS_BAR_CLOCK_FIRST,
    ): TextView? {
        val resources = root.resources
        for ((name, packageName) in StatusBarClockRules.ids(priority)) {
            val id = resources.getIdentifier(name, "id", packageName)
            if (id == 0) continue
            val match = root.findViewById<View>(id)
            if (match is TextView) return match
        }
        findByClassName(root)?.let { return it }
        return findByResourceName(root)
    }

    private fun findByClassName(view: View): TextView? {
        if (view is TextView && StatusBarClockRules.clockClassMatches(view.javaClass.name)) {
            return view
        }
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) {
            findByClassName(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun findByResourceName(view: View): TextView? {
        runCatching {
            if (view is TextView && view.id != View.NO_ID) {
                val name = view.resources.getResourceEntryName(view.id)
                if (StatusBarClockRules.clockResourceNameMatches(name)) return view
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findByResourceName(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
