package io.github.hoerire.free.bubble

import java.util.Locale
import io.github.hoerire.free.config.KnownPackages

/**
 * 流体云候选视图的纯判定规则（不依赖 Android View，可在 JVM 单测里直接验证）。
 *
 * ColorOS 状态栏里除了真正显示出来的流体云胶囊，还存在常驻的布局容器，例如
 * `com.oplus.systemui.statusbar.seeding.CapsulePluginContainer`
 * （tag=`status_bar_capsule_container`，match_parent 铺满整条状态栏）。
 * 如果只按类名/资源名/标签里有没有 capsule/fluid/seedling 来判断，这些容器会被
 * 误当成流体云，盖住整个状态栏，导致所有短消息都被强制滚动。
 *
 * 因此这里把「容器类视图」和「铺满整个窗口宽度的视图」从候选中排除，只把
 * 真正紧凑的胶囊/实时活动视图当作流体云；容器本身仍会在检测器里继续向下遍历，
 * 以便找到它内部真正显示出来的胶囊子视图。
 */
internal object FluidCloudRules {
    private val CLOUD_KEYWORDS = listOf("capsule", "fluid", "seedling")

    /** 这些名字代表承载流体云的布局容器/占位，不是胶囊本体。 */
    private val CONTAINER_KEYWORDS = listOf("container", "fake", "stub")

    private const val OWN_PACKAGE = KnownPackages.MODULE

    /** 与检测器里“忽略几乎透明视图”的阈值保持一致。 */
    const val MIN_VISIBLE_ALPHA = 0.05f

    /**
     * 视图是否真的在屏幕上可显示：已挂到窗口、自身及祖先可见、所在窗口可见、
     * alpha 足够且尺寸有效。隐藏/动画外/其它不可见图层不得当成流体云。
     */
    fun isActuallyDisplayed(
        attachedToWindow: Boolean,
        shown: Boolean,
        windowVisible: Boolean,
        viewVisible: Boolean,
        alpha: Float,
        width: Int,
        height: Int,
    ): Boolean {
        if (!attachedToWindow || !shown || !windowVisible || !viewVisible) return false
        if (alpha < MIN_VISIBLE_ALPHA) return false
        return width > 0 && height > 0
    }

    /**
     * @param identity 类名、资源 id 名、tag、contentDescription 拼成的标识（大小写不敏感）。
     * @param width 视图当前宽度（像素），必须 > 0。
     * @param height 视图当前高度（像素），必须 > 0 且不超过 [maxHeightPx]。
     * @param rootWidth 所在窗口根视图宽度；候选宽度达到整窗宽度时视为铺满窗口的容器。
     */
    fun isCapsuleCandidate(
        identity: String,
        width: Int,
        height: Int,
        maxHeightPx: Float,
        rootWidth: Int = 0,
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        if (height > maxHeightPx) return false
        val text = identity.lowercase(Locale.ROOT)
        if (text.isBlank()) return false
        // 模块自己的滚动通知/内容卡/预览视图永不参与流体云判定。
        if (text.contains(OWN_PACKAGE)) return false
        if (CONTAINER_KEYWORDS.any { text.contains(it) }) return false
        // 真正的胶囊是紧凑视图；在宽窗口里铺满整窗宽度的只能是容器或状态栏本身。
        // 独立的窄胶囊窗口（根视图本身就很窄）不适用这条，避免漏掉真实流体云。
        if (rootWidth > 0 && rootWidth > maxHeightPx * 2f && width >= rootWidth) return false
        return CLOUD_KEYWORDS.any { text.contains(it) }
    }
}
