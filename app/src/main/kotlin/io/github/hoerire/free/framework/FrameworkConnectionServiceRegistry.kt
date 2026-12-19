package io.github.hoerire.free.framework

import android.content.SharedPreferences
import java.util.Collections
import java.util.IdentityHashMap

/** 身份语义的集合：服务句柄只能按引用比较，不能走 equals。 */
private fun <T : Any> identitySet(): MutableSet<T> =
    Collections.newSetFromMap(IdentityHashMap<T, Boolean>())

/** 一次成功探测后的连接句柄。 */
internal data class FrameworkConnectionServiceLink<S : Any>(
    val binder: S,
    val remotePrefs: SharedPreferences,
    val confirmed: FrameworkConnectionState,
)

/** 探测结果：link 非空即可用；state 是这次要发布出去的快照。 */
internal class FrameworkConnectionProbeOutcome<S : Any>(
    val link: FrameworkConnectionServiceLink<S>?,
    val state: FrameworkConnectionState,
)

/**
 * 已绑定服务的登记表：记录在线、待探测与已判定不可用的服务，并维护当前生效的连接句柄。
 *
 * 两条约束决定了这里的写法：
 * - 登记表只在仓库的串行队列线程上被调用，自身不加锁；
 * - 服务句柄按引用识别，避免两个不同连接被 equals 当成同一个。
 *
 * @param S 框架服务句柄的类型。
 * @param probe 探测一个已绑定的服务；成功时给出连接句柄，失败时给出要发布的失败快照。
 * @param systemSupported 当前系统是否受支持；组装快照时按需读取。
 * @param publish 发布一份快照。
 */
internal class FrameworkConnectionServiceRegistry<S : Any>(
    private val probe: (S) -> FrameworkConnectionProbeOutcome<S>,
    private val systemSupported: () -> Boolean,
    private val publish: (FrameworkConnectionState) -> Unit,
) {
    /** 回调过 bind、尚未 died 的服务。 */
    private val attachedServices = identitySet<S>()

    /** 先收到 died 再收到 bind 的服务：迟到的那次 bind 直接丢掉。 */
    private val goneBeforeAttach = identitySet<S>()

    /** 已 bind 但还没探测过的服务。 */
    private val awaitingProbe = identitySet<S>()

    /** 探测或写入失败的服务及其失败态；同一服务重连时直接复用。 */
    private val rejectedServices = IdentityHashMap<S, FrameworkConnectionState>()
    private var liveLink: FrameworkConnectionServiceLink<S>? = null

    /** 当前生效的连接句柄；没有可用服务时为 null。 */
    val currentLink: FrameworkConnectionServiceLink<S>? get() = liveLink

    /** 服务回调 bind：首次登记该服务时安排探测。 */
    fun takeOver(service: S) {
        if (goneBeforeAttach.remove(service)) return
        if (!attachedServices.add(service)) return
        awaitingProbe.add(service)
        settle()
    }

    /** 服务回调 died：撤销它的登记；尚未登记过的服务记下来，迟到的 bind 直接丢弃。 */
    fun release(service: S) {
        if (!attachedServices.remove(service)) {
            goneBeforeAttach.add(service)
            return
        }
        awaitingProbe.remove(service)
        rejectedServices.remove(service)
        if (liveLink?.binder === service) liveLink = null
        settle()
    }

    /**
     * 把连接句柄的已确认快照换成 [confirmed] 并发布。
     *
     * 作用域申请与设置写入共用：同一份快照既发布给界面，也记在句柄上，
     * 服务重新对账时才能原样发布，不必重新探测。
     */
    fun confirm(link: FrameworkConnectionServiceLink<S>, confirmed: FrameworkConnectionState) {
        liveLink = link.copy(confirmed = confirmed)
        publish(confirmed)
    }

    /** 作用域申请获批：同一个服务重新探测一次，以框架回报的最新作用域为准。 */
    fun probeAgain(link: FrameworkConnectionServiceLink<S>) {
        if (liveLink?.binder !== link.binder) return
        awaitingProbe.add(link.binder)
        liveLink = null
        settle()
    }

    /** 作用域申请失败：回到申请前的快照并标记失败原因；连接句柄已换到别的服务时忽略这次回复。 */
    fun failScopeRequest(link: FrameworkConnectionServiceLink<S>) {
        if (liveLink?.binder !== link.binder) return
        val broken = link.confirmed.copy(isRequestingScope = false, issue = FrameworkConnectionIssue.ScopeRequestFailed)
        liveLink = link.copy(confirmed = broken)
        publish(if (attachedServices.size > 1) multipleBinderState() else broken)
    }

    /** 写入失败：断开这个句柄，并把失败态记在该服务名下；重新对账时直接发布失败态，不再探测。 */
    fun dropLink(link: FrameworkConnectionServiceLink<S>, base: FrameworkConnectionState) {
        liveLink = null
        val broken = trimmedFailure(base, FrameworkConnectionIssue.WriteFailed)
        rejectedServices[link.binder] = broken
        publish(broken)
    }

    /** 重新对账：多服务 → 无服务 → 单服务三种局面各自发布对应快照。 */
    private fun settle() {
        when {
            attachedServices.size > 1 -> publish(multipleBinderState())
            attachedServices.isEmpty() -> {
                liveLink = null
                publish(FrameworkConnectionState())
            }
            else -> resolve(attachedServices.first())
        }
    }

    private fun resolve(service: S) {
        val link = liveLink
        if (link != null && link.binder === service) {
            publish(link.confirmed)
            return
        }
        val rejected = rejectedServices[service]
        if (rejected != null) {
            publish(rejected)
            return
        }
        if (awaitingProbe.remove(service)) {
            inspect(service)
            return
        }
        publish(
            FrameworkConnectionServiceProber.stateFrom(
                FrameworkConnectionProbeMeta(),
                FrameworkConnectionStatus.Error,
                FrameworkConnectionIssue.ConnectionFailed,
                systemSupported = systemSupported(),
            ),
        )
    }

    private fun inspect(service: S) {
        val outcome = probe(service)
        val link = outcome.link
        if (link == null) {
            liveLink = null
            rejectedServices[service] = outcome.state
        } else {
            rejectedServices.remove(service)
            liveLink = link
        }
        publish(outcome.state)
    }

    private fun trimmedFailure(
        base: FrameworkConnectionState,
        issue: FrameworkConnectionIssue,
    ): FrameworkConnectionState {
        val idle = base.copy(isUpdating = false, isRequestingScope = false)
        return idle.copy(status = FrameworkConnectionStatus.Error, issue = issue)
    }

    private fun multipleBinderState() =
        FrameworkConnectionServiceProber.stateFrom(
            FrameworkConnectionProbeMeta(),
            FrameworkConnectionStatus.Incompatible,
            FrameworkConnectionIssue.MultipleServices,
            systemSupported = systemSupported(),
        )
}
