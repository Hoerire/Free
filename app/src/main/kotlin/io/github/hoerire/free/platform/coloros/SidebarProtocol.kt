package io.github.hoerire.free.platform.coloros

import android.os.Bundle
import android.os.Message
import android.os.Messenger
import java.util.UUID

/**
 * 模块与侧边栏进程之间的消息协议。
 *
 * 只允许出现框架类型（字符串/数字/Bundle）：系统视图、配置快照、应用列表一律不进协议。
 * 交易码与 Bundle 键是跨进程契约，数值写死，改动等于不兼容。
 */
internal object SidebarProtocol {
    const val VERSION: Int = 1
    const val DESCRIPTOR: String = "android.os.IMessenger"

    /** 模块 → 侧边栏：准备、打开、确认、取消。 */
    const val PREPARE: Int = 1
    const val OPEN: Int = 2
    const val CONFIRM: Int = 3
    const val CANCEL: Int = 4

    /** 侧边栏 → 模块：就绪、已显示、已提交、已清理、已中止、退场开始、隐藏背景、背景已隐藏。 */
    const val READY: Int = 10
    const val SHOWN: Int = 11
    const val COMMITTED: Int = 12
    const val CLEANED: Int = 13
    const val ABORTED: Int = 14
    const val EXIT_STARTED: Int = 15
    const val HIDE_BACKDROP: Int = 16
    const val BACKDROP_HIDDEN: Int = 17

    /** Bundle 键：请求 id、截止时刻（uptime 毫秒）、目标进程 uid。 */
    const val REQUEST_ID: String = "request_id"
    const val DEADLINE: String = "deadline_uptime"
    const val TARGET_UID: String = "target_uid"

    // 原生常驻端自己允许绑定等待 5 秒，这里再加框架加载与桥接握手的余量。
    const val PREPARE_TIMEOUT_MS: Long = 7_000L
    const val OPEN_TIMEOUT_MS: Long = 3_000L
    const val CLEANUP_TIMEOUT_MS: Long = 1_500L

    const val ACTION_USER_SWITCHED: String = "android.intent.action.USER_SWITCHED"

    /** UUID 的规范写法固定 36 位。 */
    private const val REQUEST_ID_LENGTH = 36

    /** 只认目标 uid 发来的、版本匹配的消息；负的期望 uid 表示还没拿到目标进程。 */
    fun isTrustedPeer(sendingUid: Int, expectedUid: Int, version: Int): Boolean {
        if (expectedUid < 0) return false
        if (sendingUid != expectedUid) return false
        return version == VERSION
    }

    /** UUID 必须是规范写法；非规范拼接、大小写变体、长度不对的一律拒绝。 */
    fun isValidRequestId(id: String): Boolean {
        if (id.length != REQUEST_ID_LENGTH) return false
        val parsed =
            try {
                UUID.fromString(id)
            } catch (malformed: IllegalArgumentException) {
                return false
            }
        return parsed.toString() == id
    }

    /** 截止时刻必须是未来、且离当前不超过 [maximumLifetime]；clock 无效时一律不认。 */
    fun isValidDeadline(deadline: Long, now: Long, maximumLifetime: Long): Boolean {
        if (now < 0) return false
        if (deadline <= now) return false
        return deadline - now <= maximumLifetime
    }

    fun message(
        what: Int,
        id: String,
        deadline: Long,
        targetUid: Int,
        replyTo: Messenger? = null,
    ): Message {
        val envelope = Bundle(3)
        envelope.putString(REQUEST_ID, id)
        envelope.putLong(DEADLINE, deadline)
        envelope.putInt(TARGET_UID, targetUid)
        val outbound = Message.obtain()
        outbound.what = what
        outbound.arg1 = VERSION
        outbound.replyTo = replyTo
        outbound.data = envelope
        return outbound
    }
}
