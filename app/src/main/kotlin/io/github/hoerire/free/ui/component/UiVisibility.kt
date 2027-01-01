package io.github.hoerire.free.ui.component

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 当前页面是否在界面上可见（位于所在页面栈最顶层、且所属标签页已落定）。
 *
 * PageStackHost 长期保留栈内所有页面组合，HorizontalPager 也会预组合相邻标签页；
 * 仅靠组合存在与否无法判断页面是否可见，因此由导航宿主提供该可见性上下文，
 * 动态预览/连续动画/定时刷新在页面被覆盖、离开标签页或应用退到后台时据此暂停。
 */
internal val LocalPageVisible = staticCompositionLocalOf { true }

/** 生命周期是否处于 RESUMED（Activity 退后台/进入后台小窗非 RESUMED 时为 false）。 */
@Composable
internal fun rememberLifecycleResumed(): Boolean {
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) {
        mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(owner) {
        val observer =
            LifecycleEventObserver { _, _ ->
                resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
        owner.lifecycle.addObserver(observer)
        resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return resumed
}

/** 窗口当前是否可见（View 已挂载且 windowVisibility == VISIBLE；被遮挡/隐藏/销毁时为 false）。 */
@Composable
internal fun rememberWindowVisible(): Boolean {
    val view = LocalView.current
    var visible by remember(view) {
        mutableStateOf(view.isAttachedToWindow && view.windowVisibility == View.VISIBLE)
    }
    DisposableEffect(view) {
        val observer = view.viewTreeObserver
        val visibilityListener =
            ViewTreeObserver.OnWindowVisibilityChangeListener { visibility ->
                visible = view.isAttachedToWindow && visibility == View.VISIBLE
            }
        val attachListener =
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    visible = v.windowVisibility == View.VISIBLE
                }

                override fun onViewDetachedFromWindow(v: View) {
                    visible = false
                }
            }
        observer.addOnWindowVisibilityChangeListener(visibilityListener)
        view.addOnAttachStateChangeListener(attachListener)
        visible = view.isAttachedToWindow && view.windowVisibility == View.VISIBLE
        onDispose {
            runCatching { observer.removeOnWindowVisibilityChangeListener(visibilityListener) }
            view.removeOnAttachStateChangeListener(attachListener)
        }
    }
    return visible
}

/** App 整体 Ui 活跃状态（生命周期 RESUMED 且窗口可见）；由导航宿主在最外层提供一次。 */
internal val LocalAppUiActive = staticCompositionLocalOf { true }

/**
 * 计算 App 级 Ui 活跃状态（生命周期 RESUMED 且窗口可见）。
 * 只在导航宿主顶层调用一次，避免每个页面/每一行动画重复注册生命周期与窗口监听。
 */
@Composable
internal fun rememberLifecycleWindowActive(): Boolean {
    val resumed = rememberLifecycleResumed()
    val windowVisible = rememberWindowVisible()
    return resumed && windowVisible
}

/**
 * 页面动态内容（动画/帧循环/定时刷新）当前是否应活跃：
 * 页面可见（LocalPageVisible）且 App 活跃（LocalAppUiActive：生命周期 RESUMED 且窗口可见）。
 *
 * 页面不可见、弹层关闭、App 退后台或窗口隐藏时返回 false，用于暂停驱动并在重新可见时恢复。
 * 仅控制 UI 动画/刷新，不影响任何模块保活、服务或系统浮层逻辑。
 */
@Composable
internal fun rememberUiActive(): Boolean = LocalPageVisible.current && LocalAppUiActive.current
