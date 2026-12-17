package io.github.hoerire.free.bubble

import android.app.PendingIntent
import android.graphics.drawable.Drawable

/** 一条通知在气泡里需要的全部内容；由 [BubblePayloadFactory] 一次算好。 */
internal data class BubblePayload(
    val icon: Drawable?,
    val appIcon: Drawable?,
    val appName: String,
    val title: String,
    val body: String,
    /**
     * 是否显示右下角的应用角标。
     *
     * 取到大图头像时才显示（头像 + 应用角标是消息类气泡的常规样子）；
     * 取不到头像时中心图标本身就是应用图标，再叠一个同样的角标属于重复，且会显得杂乱。
     */
    val showAppBadge: Boolean = true,
    /**
     * 中心图标是否就是「应用图标」（没取到头像）。
     *
     * 应用图标位图通常自带一圈留白/白底，直接画会显得又小又方；
     * 这类图标绘制时需要放大铺满圆形，边角由圆形裁剪切掉。
     */
    val iconIsApp: Boolean = false,
) {
    val hasContent: Boolean get() = title.isNotEmpty() || body.isNotEmpty()
}

/** 队列条目：身份 + 内容 + 打开入口。 */
internal data class BubbleItem(
    val identity: BubbleIdentity,
    val payload: BubblePayload,
    val contentIntent: PendingIntent?,
    /** 即时建议：点气泡时直接执行，不走通知/启动。 */
    val directAction: (() -> Unit)? = null,
    /** 即时建议自带的停留秒数；非空时覆盖全局气泡停留设置。 */
    val timeoutOverride: Int? = null,
    /** 建议 id（如 flashlight / clipboard:phone）；普通通知为 null。 */
    val suggestionId: String? = null,
    /**
     * 通话类通知（category=call / voip 通道）。
     *
     * 通话是特殊状态：用户没接听、或对方没挂断时，气泡与内容卡都不能自动收起/变暗，
     * 否则来电提示会在响铃中途消失。等通知被移除（接听/挂断/用户划掉）再收。
     */
    val isCall: Boolean = false,
) {
    /**
     * 是否仍允许自动展示内容卡。
     *
     * 新到达的通知为 true；一旦用户点开/展开堆叠/点击堆叠条目/打开内容卡/滑走，或该气泡
     * 只是队首离开后顶上来的旧条目，就置为 false。被消费后的气泡仍可点击、仍留在队列/堆叠里，
     * 但后续 promotion、堆叠收起、贴边补弹、设置同步都不得再自动弹出内容卡。
     */
    var previewEligible: Boolean = true

    val notificationKey: String? get() = identity.notificationKey
    val packageName: String get() = identity.packageName
    val userId: Int get() = identity.userId
}

/**
 * 通知被系统移除时，气泡要不要一起收掉。
 *
 * 只认「用户主动清除」这一类原因；应用自己 cancel 掉一条刚发出的通知（进度、临时提示）
 * 不代表用户看过了，气泡留着。这段策略是纯函数，可单测。
 */
internal object BubbleRemovalPolicy {
    fun shouldDrop(reason: Int): Boolean =
        when (reason) {
            // 用户主动清除类原因码：REASON_CLICK / CANCEL / CANCEL_ALL / USER_STOPPED / PACKAGE_BANNED /
            // 其余清除类原因码：LISTENER_CANCEL(_ALL) / GROUP_SUMMARY_CANCELED / CLEAR_DATA / CHANNEL_BANNED /
            // SNOOZED / TIMEOUT / OEM 变体
            1, 2, 3, 6, 7, 10, 11, 12, 15, 16, 18, 19, 20, 21 -> true
            // 负数来自没有 reason 的回调（原生流体云那条），按用户清除处理。
            else -> reason < 0
        }
}
