package io.github.hoerire.free.platform.coloros

import android.os.Handler
import android.os.IBinder
import android.os.Messenger
import io.github.hoerire.free.logic.AllAppsEndpointPhase
import io.github.hoerire.free.window.AllAppsActionHandoff

/**
 * 更多面板的一次会话：从 PREPARE 被接受到终结之间，端点读写的全部状态。
 *
 * 只在主线程读写。会话里的延时动作与死亡通知都先确认「本会话仍是当前会话」才生效，
 * 迟到的看门狗或死亡通知因此不会中止之后的新会话。
 *
 * @param id 请求 id，回复时原样带回。
 * @param deadline 会话的期限（uptime 毫秒）；OPEN 时改为 OPEN 请求给出的期限。
 * @param reply 调用方的回复通道。
 * @param main 侧边栏进程的主线程 Handler；调用方的死亡通知在 Binder 线程到达，经它投递到主线程。
 * @param onAbandoned 本会话仍是当前会话时中止它；看门狗超时与调用方进程死亡时调用。
 * @param onBindRetry 为本会话再轮询一次已挂载的适配器。
 */
internal class ColorOsAllAppsEndpointSession(
    val id: String,
    var deadline: Long,
    val reply: Messenger,
    main: Handler,
    onAbandoned: (ColorOsAllAppsEndpointSession) -> Unit,
    onBindRetry: (ColorOsAllAppsEndpointSession) -> Unit,
) {
    var phase = AllAppsEndpointPhase.Loading
    var exitStarted = false

    /** 等面板背景收掉之后才执行的动作。 */
    var deferredTool: (() -> Unit)? = null

    /** 等待面板背景收掉的超时看门狗。 */
    val toolWatchdog = Runnable { onAbandoned(this) }

    /** 面板里的一次选择只允许执行一次的状态机。 */
    val handoff = AllAppsActionHandoff()

    var content: ColorOsAllAppsContent? = null

    /** 已绑定到内容页的宿主适配器。 */
    var boundAdapter: Any? = null

    var window: ColorOsAllAppsWindow? = null

    /** 已挂上调用方的死亡通知；终结时需要成对解除。 */
    var deathHooked = false

    /** 已安排的适配器补绑轮询次数。 */
    var bindAttempt = 0

    /** 是否已输出过等待视觉目标的日志；每次会话只输出一条。 */
    var waitedTargetLogged = false

    /** 上次记录的主面板状态名；状态变化时才输出日志。 */
    var lastSidebarState: String? = null

    val bindRetry = Runnable { onBindRetry(this) }

    /** 调用方进程的死亡通知；经主线程 Handler 投递后再中止会话。 */
    val death = IBinder.DeathRecipient { main.post { onAbandoned(this) } }
}
