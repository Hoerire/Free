package io.github.hoerire.free.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 底栏的两类收起状态。
 *
 * 1. **滚动收起**：页面列表往上滚（看后面的内容）时，悬浮底栏会盖住列表靠近底部的那一段；
 *    此时把它收起来，往回滚（看前面的内容）或回到列表顶部时再放出来。
 * 2. **页面声明收起**：标签页内部还有自己的 pageStack（例如系统页的「状态图标」、
 *    通知页的气泡细节）。这些页面不走 [io.github.hoerire.free.ui.FreeNavHost] 的顶层栈，
 *    由对应标签页在离开根页时调用 [pushImmersive]、回到根页时调用 [popImmersive] 登记；
 *    栈里只要还有一层二级页，底栏就不出现。
 *
 * 状态由 [io.github.hoerire.free.ui.FreeNavHost] 持有、经 CompositionLocal 往下发：
 * 页面骨架只负责报告「我现在是不是二级页」，什么时候显示由外壳统一决定。
 */
internal class FreeTabBarVisibility {
    /** 滚动收起。 */
    var hidden by mutableStateOf(false)
        private set

    /** 当前组合里声明了「二级页」的层数（弹栈时逐层减）。 */
    var immersivePages by mutableIntStateOf(0)
        private set

    /** 是否有页面把自己的二级页压在了标签根页之上。 */
    val immersive: Boolean
        get() = immersivePages > 0

    fun hide() {
        hidden = true
    }

    fun show() {
        hidden = false
    }

    /** 压入一层内部二级页：底栏让位。 */
    fun pushImmersive() {
        immersivePages += 1
    }

    /** 弹出内部二级页；回到标签根页时把滚动收起也一起复位。 */
    fun popImmersive() {
        immersivePages = (immersivePages - 1).coerceAtLeast(0)
        if (immersivePages == 0) show()
    }
}

/** 页面骨架从这里拿底栏状态；没有外壳（预览、弹窗）时为 null，保持不动。 */
internal val LocalFreeTabBarVisibility =
    staticCompositionLocalOf<FreeTabBarVisibility?> { null }
