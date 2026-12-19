package io.github.hoerire.free.hook

import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import io.github.hoerire.free.logic.MonoIconViewRules
import io.github.hoerire.free.log.ModuleLog
import java.util.Collections
import java.util.WeakHashMap

/**
 * 通知图标单色化的运行状态：两个开关、替换台账与诊断去重表。
 *
 * 只保存状态，不做判断。开关切换后的整体刷新与恢复由 [NotificationIconMonoViewProcessor]
 * 执行，视图是否属于处理范围由 [NotificationIconMonoScope] 判定，取图由
 * [NotificationIconMonoRenderer] 完成。
 *
 * 状态栏开关与息屏显示开关完全独立：状态栏可以「跟随系统」而息屏显示单独选「单色图标」，
 * 反之亦然；两者共用同一套取图实现，只是开关各走各的键。滚动通知（状态栏文字滚动）在同一个
 * SystemUI 进程里复用这套取图实现，但不依赖这两个开关。
 */
internal class NotificationIconMonoState {

    /**
     * 一次视图替换的台账：记录原图与替换后的 drawable，供开关关闭时恢复。
     */
    class Replacement(
        val source: Drawable,
        val color: Int,
        val drawable: BitmapDrawable,
        /**
         * 视图当前是否属于锁屏 / 息屏显示：两个开关各自独立恢复，不能串用；跨根迁移时随 onView 刷新。
         * 写入不经 map 锁，@Volatile 保证恢复快照读到的可见性。
         */
        @Volatile
        var keyguard: Boolean,
    )

    /** 状态栏「通知图标」开关的当前取值。 */
    @Volatile
    var enabled: Boolean = false
        internal set

    /**
     * 息屏显示是否接管。
     *
     * 与 [enabled] 完全独立：状态栏可以「跟随系统」，息屏显示仍单独选「单色图标」；反之亦然。
     * 两者共用同一套取图实现，只是开关各走各的键。
     */
    @Volatile
    var aodEnabled: Boolean = false
        internal set

    /**
     * 状态栏最近一次下发的通知图标色（StatusBarIconView.setDecorColor）。
     *
     * 滚动通知的单色图标没有自己的 ImageView，时钟又可能被藏起来 / 被 SystemUI 换掉，
     * 需要一条和状态栏图标完全同源的前景色兜底：按 uiMode 推测会得到黑图标配深色背景。
     * 只记录状态栏链路；息屏显示的 setIconColor / setStaticDrawableColor 不算。
     */
    @Volatile
    var lastStatusBarColor: Int = MonoIconViewRules.COLOR_UNSET
        internal set

    // 下面三张表会被 setColorFilter / setImageTintList / setImageDrawable 钩子在调用线程
    // 跨线程读写（调用线程不固定），统一同步包装；迭代处须持对应锁（见
    // NotificationIconMonoViewProcessor 的 refreshIcons / restoreReplacements）。
    val replacements: MutableMap<ImageView, Replacement> =
        Collections.synchronizedMap(WeakHashMap<ImageView, Replacement>())
    val lastColors: MutableMap<ImageView, Int> =
        Collections.synchronizedMap(WeakHashMap<ImageView, Int>())

    /** view → 命中时的根视图；根视图变化（如被挪进通知中心 / 展开面板）后缓存自动失效。 */
    val notificationIcons: MutableMap<ImageView, View> =
        Collections.synchronizedMap(WeakHashMap<ImageView, View>())

    /** 见过但还没 / 不需要替换的 StatusBarIconView 候选：开关打开时整体补刷，避免漏网。 */
    val candidateIcons: MutableSet<ImageView> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<ImageView, Boolean>()))

    /** StatusBarIconView.setNotification 捕获到的通知对象：packageOf 的最可靠来源。 */
    val boundNotifications: MutableMap<View, Any> =
        Collections.synchronizedMap(WeakHashMap<View, Any>())

    /** 渲染来源与息屏显示图标的诊断去重表：同一个包在状态栏和息屏显示各记一次。 */
    val diagSeen: MutableSet<String> = Collections.synchronizedSet(HashSet<String>())

    /** 按日志码去重的表：同一个日志码在进程内只输出一次。 */
    val reported: MutableSet<String> = Collections.synchronizedSet(HashSet<String>())

    /** 输出一次性的诊断日志码；同一个日志码只输出一次。 */
    fun report(code: String) {
        if (reported.add(code)) ModuleLog.debug(ModuleLog.TAG) { code }
    }
}
