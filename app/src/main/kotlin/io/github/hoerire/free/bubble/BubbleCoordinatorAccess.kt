package io.github.hoerire.free.bubble

import android.graphics.drawable.Drawable
import android.os.Handler
import io.github.hoerire.free.logic.BubbleTimeoutPlan

/**
 * 协作类访问协调器的唯一入口：共享状态与队首动作。
 *
 * [BubbleCoordinator] 的各协作类之间不互相引用，需要其它部分的状态或动作时一律经本接口回到协调器，
 * 由协调器转交给对应的协作类。阶段位、退场中的窗口与正在展示的条目只在队首状态机
 * （[BubbleCoordinatorHead]）内改动：其它协作类只能读取结论（[isDismissing]、[isTransitioning]），
 * 或者通过动作触发状态转移。
 */
internal interface BubbleCoordinatorAccess {
    /** 主线程 Handler；协作类的延迟任务都经它投递。 */
    val handler: Handler

    /** 协调器的设置快照；每次读取都取最新值。 */
    val currentSettings: BubbleSettings

    val queue: BubbleQueue

    val windows: BubbleWindowHost

    val environment: BubbleEnvironmentGate

    val payloads: BubblePayloadFactory

    val placement: BubblePlacementStore

    /** 滚动通知的控制器；尚未安装时为 null。 */
    val statusTicker: StatusTickerController?

    /** 即时建议的控制器；尚未启动时为 null。 */
    val suggestionController: ImmediateSuggestionController?

    /** 屏幕是否处于息屏暂停状态。 */
    val isScreenSuspended: Boolean

    /** 屏幕是否处于可交互状态。 */
    val isScreenInteractive: Boolean

    /** 队首状态机是否处于退场阶段：退场期间不展示内容卡，也不更新气泡内容。 */
    val isDismissing: Boolean

    /** 是否有气泡窗口正在退场。 */
    val isTransitioning: Boolean

    fun log(code: String, throwable: Throwable?)

    /** 用 [next] 替换设置快照，返回替换前的设置。 */
    fun replaceSettings(next: BubbleSettings): BubbleSettings

    /** 设备是否处于锁屏状态。 */
    fun deviceLocked(): Boolean

    /** 「只通知」是否作用于该条目。 */
    fun noticeOnlyFor(item: BubbleItem?): Boolean

    /** 条目的停留参数。 */
    fun timeoutFor(item: BubbleItem?): BubbleTimeoutPlan

    /** 条目的应用角标；中心图标已经是应用图标时为 null。 */
    fun payloadBadge(item: BubbleItem): Drawable?

    /** 打开条目：即时建议直接执行动作，通知条目经启动器拉起应用。 */
    fun runItemAction(item: BubbleItem)

    // ---- 队首气泡 -------------------------------------------------------------------------

    /** 条目入队后的展示：没有气泡窗口时新建，已有气泡窗口时原地更新内容。 */
    fun showOrUpdate(item: BubbleItem)

    /** 队首已经被移除：按新队首同步气泡窗口。 */
    fun showNextHead()

    /** 队首离开后由下一条顶替：在当前气泡上原地更换内容。 */
    fun promoteInPlace(bubble: BubbleSurfaceView, next: BubbleItem)

    /** 点开队首。 */
    fun activateHead(burst: Boolean)

    /** 用户下甩划掉队首。 */
    fun dismissHeadBySwipe()

    /** 下甩到底：清空队列。 */
    fun dismissForBottomDrop()

    /** 视图开始自发收起。 */
    fun onBubbleDismissing(bubble: BubbleSurfaceView)

    /** 视图收起完成。 */
    fun onBubbleDismissed(bubble: BubbleSurfaceView)

    /** 收回全部气泡；[keepCalls] 为真时保留通话气泡。 */
    fun dismissAll(keepCalls: Boolean)

    /** 即时建议被控制器收回：按 key 移除条目。 */
    fun dismissSuggestionKey(key: String)

    /** 挂断：移除队列里的全部通话条目。 */
    fun endCallBubbles(reason: String)

    /** 队列已经为空：清掉正在展示的条目。 */
    fun clearShownItem()

    /** 记录气泡当前的浮动位置，作为下一条气泡的落点。 */
    fun rememberPosition(bubble: BubbleSurfaceView)

    /** 屏幕方向切换后旧方向的运行位置作废。 */
    fun forgetRuntimePosition()

    /** 设置变更后队首已经不是正在展示的条目时收起当前气泡；返回是否进入退场。 */
    fun retireShownHeadIfReplaced(): Boolean

    /** 设置变更后队首没有变化：当前气泡按新设置刷新。 */
    fun refreshShownHeadForSettings(previous: BubbleSettings, updated: BubbleSettings)

    // ---- 堆叠、内容卡与轮询 ---------------------------------------------------------------

    /** 堆叠里的气泡数量超过一个时，在气泡上显示堆叠计数。 */
    fun updateChildren()

    /** 展开堆叠。 */
    fun expandStack()

    /** 模块侧主动收起堆叠。 */
    fun dismissStack()

    /** 展示内容卡。 */
    fun showPreview()

    /** 收回内容卡。 */
    fun dismissPreview(animated: Boolean)

    /** 按队列里是否有通知气泡启动或停止前台轮询。 */
    fun syncForegroundPolling()
}
