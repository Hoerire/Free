package io.github.hoerire.free.logic.bubble

// 即时建议的锁屏规则：常驻建议在锁屏或息屏期间只隐藏不清除，亮屏并解锁后恢复；以及它们的暂存区。

/**
 * 常驻即时建议在「锁屏息屏」免打扰期间的处置规则。
 *
 * 即时建议分两类：
 * - **一次性建议**（应用安装、复制内容、保存文件、耳机音乐、保持常亮）：提示的是一个刚发生的时机，
 *   停留时间一到自行消失。免打扰期间到达的照旧丢弃，息屏时照旧从队列清除，与它有时效相称。
 * - **常驻建议**（手电筒）：提示的是一个仍然有效的状态，只在场景结束时由场景撤回。
 *   把它清除之后场景不会再次提出同一条建议：手电还亮着，「关闭手电筒」入口却再也不出现。
 *   因此这类建议在锁屏或息屏期间只隐藏不清除，亮屏并解锁后再放回去。
 *
 * 通话气泡不属于即时建议，也不在这套规则里：「锁屏息屏」免打扰对它本来就不生效，
 * 息屏时由气泡队列按「保留通话」把它留在原位。
 *
 * 这里只做判定，不接触队列与窗口；被隐藏的建议放在 [SuggestionLockParking]。
 */
internal object SuggestionLockRules {
    /** 免打扰原因码：锁屏或息屏。与协调器的环境判定对建议返回的原因码相同。 */
    const val SUPPRESSION_LOCKED = "LOCKED"

    /** 息屏时队列里一条条目的去向。 */
    enum class ScreenOff {
        /** 留在队列与屏幕原位：「锁屏息屏」免打扰已关闭，或者该条目不受这项免打扰约束（通话气泡）。 */
        KEEP,

        /** 留存但不在锁屏上显示，亮屏并解锁后恢复：常驻建议。 */
        PARK,

        /** 从队列移除：普通通知与一次性建议。 */
        DISMISS,
    }

    /**
     * 息屏时队列里的一条条目如何处置。
     *
     * @param skipLocked 「锁屏息屏」免打扰是否开启；关闭时所有条目留在原位，点亮屏幕即可看到。
     * @param isCall 是否为通话气泡；响铃中的来电不能清除，这项免打扰对它不生效。
     * @param keepsUntilDismissed 是否为常驻建议：不按「气泡停留」计时，只在场景结束时收回。
     */
    fun onScreenOff(skipLocked: Boolean, isCall: Boolean, keepsUntilDismissed: Boolean): ScreenOff =
        when {
            !skipLocked -> ScreenOff.KEEP
            isCall -> ScreenOff.KEEP
            keepsUntilDismissed -> ScreenOff.PARK
            else -> ScreenOff.DISMISS
        }

    /** 免打扰命中时，一条刚到达的建议的处置。 */
    enum class Arrival {
        /** 照常展示：没有命中免打扰。 */
        SHOW,

        /** 暂存到亮屏并解锁之后：锁屏或息屏期间到达的常驻建议。 */
        PARK,

        /** 丢弃：一次性建议，或者命中「游戏」免打扰的建议。 */
        DROP,
    }

    /**
     * 免打扰命中时，一条刚到达的建议如何处置。
     *
     * 只有「锁屏息屏」对常驻建议改为暂存：这期间不显示，亮屏并解锁后恢复，建议表示的状态那时仍然有效。
     * 「游戏」免打扰保持丢弃：被它拦下的建议不会在游戏结束后补弹。
     *
     * @param suppressionReason 免打扰的原因码：[SUPPRESSION_LOCKED] 或「游戏」；没有命中时为 null。
     * @param keepsUntilDismissed 该建议是否常驻到场景结束。
     */
    fun onArrival(suppressionReason: String?, keepsUntilDismissed: Boolean): Arrival =
        when {
            suppressionReason == null -> Arrival.SHOW
            keepsUntilDismissed && suppressionReason == SUPPRESSION_LOCKED -> Arrival.PARK
            else -> Arrival.DROP
        }

    /** 亮屏、解锁之后，暂存中的建议的处置。 */
    enum class ScreenOn {
        /** 放回队列并展示。 */
        RESTORE,

        /**
         * 继续暂存：仍在锁屏、息屏或其它免打扰之中，等解锁、免打扰解除，或者亮屏期间的下一次复查
         * （解锁之后不会再有亮屏事件，调用方需要在屏幕亮着时定时再问）。
         */
        WAIT,
    }

    /**
     * 亮屏、解锁或免打扰状态变化时，暂存中的建议是否恢复显示。
     *
     * 恢复的条件与「此刻能否展示一条建议」相同：不再处于锁屏或息屏，也没有命中其它免打扰。
     * 仍被拦截时继续暂存而不是丢弃：常驻建议表示的状态还没有结束，丢弃会让入口再也回不来。
     *
     * 解锁广播（ACTION_USER_PRESENT）那一次是例外：广播的含义就是锁屏已经消失，但它到达时
     * 向系统问到的锁屏状态可能还停在「锁屏」（读数由系统另行更新，可能晚于广播）。解锁之后不会再有
     * 新的亮屏或解锁广播，这一次若按读数继续暂存，建议就再也回不来。所以这一次以解锁广播为准，
     * 不再因为 [SUPPRESSION_LOCKED] 而继续暂存；屏幕没有点亮时仍然等待（原因码 [SUPPRESSION_LOCKED]
     * 同时也表示息屏），「游戏」免打扰也照旧生效。
     *
     * @param suppressionReason 此刻免打扰的原因码；没有命中时为 null。
     * @param keyguardGone 本次检查是否由系统的解锁广播触发：锁屏此时已经消失。
     * @param screenInteractive 屏幕此刻是否点亮；没有命中任何免打扰时不参与判定。
     */
    fun onScreenOn(
        suppressionReason: String?,
        keyguardGone: Boolean = false,
        screenInteractive: Boolean = true,
    ): ScreenOn =
        when {
            suppressionReason == null -> ScreenOn.RESTORE
            keyguardGone && screenInteractive && suppressionReason == SUPPRESSION_LOCKED -> ScreenOn.RESTORE
            else -> ScreenOn.WAIT
        }

    /**
     * 还有建议在暂存时，是否需要在屏幕亮着期间定时再查一次能否恢复（见 [onScreenOn]）。
     *
     * 解锁之后不会再有亮屏事件：单凭事件到来时的那一次判定，读数滞后或广播迟到都会让建议一直藏着。
     * 只在屏幕亮着时复查；息屏时一律不查，等下一次亮屏。
     *
     * @param parked 暂存区里是否还有建议。
     * @param screenInteractive 屏幕是否点亮。
     * @param screenSuspended 协调器是否处于息屏暂停状态。
     */
    fun recheckWhileParked(parked: Boolean, screenInteractive: Boolean, screenSuspended: Boolean): Boolean =
        parked && screenInteractive && !screenSuspended
}

/**
 * 被「锁屏息屏」免打扰隐藏的常驻建议的暂存区。
 *
 * 暂存中的建议不在气泡队列里：锁屏上不会出现它们的窗口，堆叠、内容卡与队首状态机也都看不到它们。
 * 场景结束时照常按 key 撤回；设置变化时与队列里的建议按同一口径保留；亮屏并解锁后整批取回。
 *
 * @param keyOf 取条目的键：同一条建议再次到达时按键替换先前那条，没有键的条目不暂存。
 */
internal class SuggestionLockParking<T>(private val keyOf: (T) -> String?) {
    private val entries = LinkedHashMap<String, T>()

    /** 是否没有暂存的建议。 */
    val isEmpty: Boolean get() = entries.isEmpty()

    /** 暂存一条建议；同键的旧条目被替换。 */
    fun park(item: T) {
        val key = keyOf(item) ?: return
        entries[key] = item
    }

    /** 按 key 撤回一条暂存的建议（场景已经结束）；返回被撤回的条目，没有时为 null。 */
    fun retract(key: String?): T? {
        if (key == null) return null
        return entries.remove(key)
    }

    /** 取回全部暂存的建议，先暂存的在前；暂存区随之清空。没有暂存时返回空表。 */
    fun drain(): List<T> {
        val items = entries.values.toList()
        entries.clear()
        return items
    }

    /** 只保留仍满足 [keep] 的建议：设置变化后不再符合设置的建议不再恢复。 */
    fun retain(keep: (T) -> Boolean) {
        entries.values.removeAll { !keep(it) }
    }
}
