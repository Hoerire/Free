package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages

/** 气泡通知对一条新到通知的接管结论。 */
internal sealed class BubblePostVerdict {
    /**
     * 不接管。
     *
     * 气泡通知、滚动通知与「来电通知」接管都没有开启，通知形态不允许生成气泡，
     * 或者气泡通知与滚动通知都不接纳这条通知时得出该结论。
     */
    object Drop : BubblePostVerdict()

    /** 免打扰拦截；[reason] 为原因码，与 BUBBLE_SKIP_ 及包名拼成日志码。 */
    data class Suppressed(val reason: String) : BubblePostVerdict()

    /**
     * 接管这条通知。
     *
     * @property wantsBubble 以气泡呈现。
     * @property wantsTicker 以滚动通知呈现；滚动通知与气泡通知各自独立，可以只开启其一。
     */
    data class Handle(val wantsBubble: Boolean, val wantsTicker: Boolean) : BubblePostVerdict()
}

/**
 * 气泡通知的弹出条件：一条新到的通知是否接管，以及接管哪些通道。
 *
 * 判定只使用调用方传入的事实。需要读取宿主的判断（来电接管是否适用、免打扰）以 lambda 传入，
 * 轮到该判断时才执行：
 * - 来电接管是否适用，只在「来电通知」接管且本条是通话通知时读取；
 * - 免打扰，只在不是来电接管时读取；来电接管是独立选项，前台应用、游戏与免打扰都不能拦截它，
 *   否则全屏通知已被拦下，屏幕上只剩响铃。
 */
internal object BubblePostRules {
    /** ColorOS 上 SystemUI 的包名变体。 */
    private const val OPLUS_SYSTEM_UI = "com.oplus.systemui"

    /**
     * 来源包是否一律不接管。
     *
     * android 包、SystemUI（含 ColorOS 变体）与模块自身进程产生的通知不属于第三方应用的通知，
     * 气泡通知与滚动通知都不接管。
     *
     * @param hostPackage 被注入进程自己的包名。
     */
    fun isIgnoredSource(packageName: String, hostPackage: String): Boolean =
        packageName == KnownPackages.ANDROID ||
            packageName == KnownPackages.SYSTEM_UI ||
            packageName == OPLUS_SYSTEM_UI ||
            packageName == hostPackage

    /**
     * 通知形态是否允许生成气泡。
     *
     * - 通话通知只在「来电通知」开启时放行。关闭时通话通知保持系统默认外观（系统自己的接听界面），
     *   不生成气泡也不参与滚动通知。开启后全屏通知权限已被 system_server 侧置为忽略，不再弹出
     *   全屏通话页，气泡是唯一入口，点气泡走通知自己的 contentIntent 进入通话界面。
     * - 分组汇总通知不生成气泡。
     * - 常驻（ONGOING）通知不生成气泡。通话通知通常也是 ONGOING，来电放行时不按这一条排除。
     */
    fun isBubbleEligible(
        isCall: Boolean,
        takeoverFullscreen: Boolean,
        isGroupSummary: Boolean,
        isOngoing: Boolean,
    ): Boolean {
        if (isCall && !takeoverFullscreen) return false
        if (isGroupSummary) return false
        if (!isCall && isOngoing) return false
        return true
    }

    /**
     * 一条通知到达后的接管结论。
     *
     * 气泡通知关闭、只剩滚动通知或只接管来电时同样接收通知。「接管全屏」不受「应用范围」名单约束：
     * 被拦下的全屏通知（来电、邀请等）一律以气泡呈现，否则未进入名单的应用只剩响铃，屏幕上没有任何提示。
     *
     * @param bubbleActive 气泡通知是否开启。
     * @param tickerActive 滚动通知是否开启。
     * @param callTakeover 「来电通知」接管开启，且本条是通话通知。
     * @param eligible 通知形态允许生成气泡，见 [isBubbleEligible]。
     * @param takeoverApplies 模块是否接管该来源应用的来电（只接管第三方应用）；只在 [callTakeover] 为真时读取。
     * @param acceptsBubble 该来源应用在「应用范围」名单内；只在 [bubbleActive] 为真时读取。
     * @param suppressionReason 免打扰的原因码，未拦截时为 null；只在 [callTakeover] 为假时读取。
     */
    fun decide(
        bubbleActive: Boolean,
        tickerActive: Boolean,
        callTakeover: Boolean,
        eligible: Boolean,
        takeoverApplies: () -> Boolean,
        acceptsBubble: () -> Boolean,
        suppressionReason: () -> String?,
    ): BubblePostVerdict {
        if (!bubbleActive && !tickerActive && !callTakeover) return BubblePostVerdict.Drop
        if (!eligible) return BubblePostVerdict.Drop
        val fullscreenTakeover = callTakeover && takeoverApplies()
        val wantsBubble = (bubbleActive && acceptsBubble()) || fullscreenTakeover
        if (!wantsBubble && !tickerActive) return BubblePostVerdict.Drop
        if (!callTakeover) {
            suppressionReason()?.let { return BubblePostVerdict.Suppressed(it) }
        }
        return BubblePostVerdict.Handle(wantsBubble = wantsBubble, wantsTicker = tickerActive)
    }
}
