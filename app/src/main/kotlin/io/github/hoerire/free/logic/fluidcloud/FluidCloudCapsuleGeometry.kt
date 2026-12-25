package io.github.hoerire.free.logic.fluidcloud

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 灵动通知胶囊内容的几何规则：内容连成一行并整体居中，在摄像头挖孔处「跳过去」。
 *
 * 规则只做算术与视图树判定，不依赖 android.*，可在 JVM 单测中直接验证。单位都是像素。
 *
 * 胶囊被系统居中在摄像头挖孔上。本模块发布的胶囊把内容（图标 + 文字）连成一行：
 * - 内容本身是一段连续的行（图标紧贴文字），宽度是 [rowWidth]；
 * - 胶囊宽度 = 两侧留白 + 行宽 + 挖孔宽度：挖孔在行里「不占位置」，只占屏幕上的宽度；
 * - 行摆放在胶囊里，让挖孔左缘正好落在行的中点附近：挖孔左侧显示行的前一段，
 *   右侧紧挨着显示后一段（绘制时后一段向右挪一个挖孔宽度，见 [drawPasses]），整行看起来以摄像头为中心；
 * - 挖孔左缘不能落在图标中间（图标不能被切成两半）：这时整行在胶囊里左右挪动少许，
 *   让分段线落在图标与文字之间或文字里（[rowStart]）；
 * - 内容超过胶囊的最大宽度时只挤窄文字，超出的部分交给跑马灯滚动。
 */
internal object FluidCloudCapsuleGeometry {
    /** 连续的一行里图标组与文字组各占多少（不含挖孔）。 */
    data class Row(val iconWidth: Int, val textWidth: Int)

    /**
     * 连续的一行在可用宽度为 [available] 时两组各占多少。
     *
     * 放得下时两组都保持自然宽度。放不下时图标组保持自然宽度，放不下的部分从文字组里扣掉；
     * 图标组自己就占了可用宽度的一半以上时只留一半，其余全部留给文字组，保证文字可见。
     * [available] 为 null 表示不限宽度。负数按 0 处理。
     *
     * 挖孔要占掉屏幕上的一个挖孔宽度，所以调用方传入的可用宽度应当是「胶囊内容区宽度 − 挖孔宽度」。
     */
    fun row(iconWidth: Int, textWidth: Int, available: Int?): Row {
        val icon = iconWidth.coerceAtLeast(0)
        val text = textWidth.coerceAtLeast(0)
        if (available == null) return Row(iconWidth = icon, textWidth = text)
        val room = available.coerceAtLeast(0)
        if (icon + text <= room) return Row(iconWidth = icon, textWidth = text)
        val keptIcon = min(icon, room)
        // 没有文字，或者图标组不到一半：图标组保持（或占满）原宽度，其余留给文字组。
        if (text <= 0 || keptIcon <= room / 2) return Row(iconWidth = keptIcon, textWidth = room - keptIcon)
        val limitedIcon = min(icon, room / 2)
        return Row(iconWidth = limitedIcon, textWidth = room - limitedIcon)
    }

    /**
     * 胶囊内容区（连同留白与挖孔）的宽度。
     *
     * 内容不到最小宽度时取最小宽度；内容超过上限时取上限；[available] 为 null 表示没有上限。
     * 负数按 0 处理。
     */
    fun measuredSize(contentWidth: Int, minimumWidth: Int, available: Int?): Int {
        val wanted = max(contentWidth.coerceAtLeast(0), minimumWidth.coerceAtLeast(0))
        return if (available == null) wanted else min(wanted, available.coerceAtLeast(0))
    }

    /** 这一行里的一段内容在行内的横向范围 [start, end)；[text] 为 true 表示这一段是文字，可以从中间分开。 */
    data class Leaf(val start: Int, val end: Int, val text: Boolean)

    /**
     * 视图节点是不是内容实体（图标视图或文字视图），用来在组里找出真正显示内容的那一个叶节点。
     *
     * 可见、下面没有可见子节点、而且测量宽高都大于 0 才算。模板里未使用的占位容器不是内容实体：
     * 例如图标组里的 fl_title（自身可见，唯一的子视图 GONE，测量宽高为 0，却带着 4dp 左右边距）。
     * 把它当成内容实体，图标组就会看起来有两个叶节点，整组宽度（含空占位边距）被当作图标宽度，
     * 图标与文字之间于是多出一段空白。
     *
     * @param visible 节点是否可见。
     * @param hasVisibleChildren 是否有可见子节点。
     * @param measuredWidth 测量宽度（像素）。
     * @param measuredHeight 测量高度（像素）。
     */
    fun isInkLeaf(visible: Boolean, hasVisibleChildren: Boolean, measuredWidth: Int, measuredHeight: Int): Boolean =
        visible && !hasVisibleChildren && measuredWidth > 0 && measuredHeight > 0

    /**
     * 灵动通知胶囊里的图标压到与文字差不多高时的正方形边长（像素）。
     *
     * 只压不放大：取图标原始边长与文字视图高度中的较小者；文字高度无效（不大于 0）时保持原边长；
     * 图标原始边长无效（不大于 0）时返回 0，调用方不改图标。
     */
    fun iconSidePx(originalSide: Int, textHeight: Int): Int {
        if (originalSide <= 0) return 0
        if (textHeight <= 0) return originalSide
        return min(originalSide, textHeight)
    }

    /**
     * 图标压小后胶囊内容高度的下限（像素）：图标原始高度加页面上下留白，胶囊外高保持不变。
     * 图标原始高度无效时不设下限（返回 0）。
     */
    fun preservedHeightPx(padTop: Int, padBottom: Int, iconOriginalHeight: Int): Int =
        if (iconOriginalHeight <= 0) {
            0
        } else {
            padTop.coerceAtLeast(0) + iconOriginalHeight + padBottom.coerceAtLeast(0)
        }

    /**
     * 内容实体实际可见部分的宽度（像素）：测量宽度减去自身左右内边距。
     * 文字视图传 compoundPaddingLeft / compoundPaddingRight，其它视图传 paddingLeft / paddingRight；
     * 内边距之和不小于测量宽度时按 0 处理。
     */
    fun inkWidth(measuredWidth: Int, paddingStart: Int, paddingEnd: Int): Int =
        (measuredWidth - paddingStart - paddingEnd).coerceAtLeast(0)

    /**
     * 容下一行内容所需的胶囊宽度：两侧留白 + 行宽 + 挖孔宽度。
     *
     * @param rowWidth 这一行内容的宽度（图标组 + 文字组，含它们的外边距）。
     * @param hole 挖孔宽度；内容不需要让开挖孔时为 0。
     */
    fun capsuleWidth(rowWidth: Int, hole: Int, padStart: Int, padEnd: Int): Int =
        rowWidth.coerceAtLeast(0) + hole.coerceAtLeast(0) + padStart.coerceAtLeast(0) + padEnd.coerceAtLeast(0)

    /**
     * 这一行内容在胶囊里的横坐标（行的左端）。
     *
     * 行以挖孔为中心摆放：挖孔左缘 [holeLeft] 到行左端的距离，等于行宽的一半，
     * 这样挖孔左侧与右侧显示的内容一样多。没有挖孔（[hole] 为 0）时行在两侧留白之间居中。
     *
     * 挖孔左缘同时是绘制时的分段线：落在它上面的内容会被分开。图标不能被切开，
     * 所以分段线落在某个不能分开的内容段（[Leaf.text] 为 false）里时，行在胶囊里挪到离居中位置最近、
     * 并且分段线避开了这些内容段的位置：图标整个留在挖孔左侧，或者整个挪到挖孔右侧。
     * 胶囊里没有这样的位置时（内容段比可挪动的范围还宽）保持居中位置。
     *
     * @param capsuleWidth 胶囊宽度。
     * @param holeLeft 挖孔左缘在胶囊里的横坐标。
     * @param hole 挖孔宽度；为 0 时内容不分段，行在两侧留白之间居中。
     * @param rowWidth 行宽。
     * @param leaves 行里的各段内容在行内的横向范围，按 [Leaf.start] 从小到大排列。
     */
    fun rowStart(
        capsuleWidth: Int,
        holeLeft: Int,
        hole: Int,
        padStart: Int,
        padEnd: Int,
        rowWidth: Int,
        leaves: List<Leaf>,
    ): Int {
        val minStart = padStart.coerceAtLeast(0)
        val contentRight = capsuleWidth.coerceAtLeast(0) - padEnd.coerceAtLeast(0)
        val maxStart = max(minStart, contentRight - rowWidth.coerceAtLeast(0))
        val gap = hole.coerceAtLeast(0)
        val row = rowWidth.coerceAtLeast(0)
        val center = if (gap > 0) holeLeft + gap / 2 else (minStart + contentRight) / 2
        val centered = (center - (row + gap) / 2).coerceIn(minStart, maxStart)
        if (gap <= 0 || leaves.isEmpty() || avoidsSolid(centered, holeLeft, leaves)) return centered

        var best = centered
        var bestDistance = -1
        fun consider(start: Int) {
            if (start < minStart || start > maxStart || !avoidsSolid(start, holeLeft, leaves)) return
            val distance = abs(start - centered)
            if (bestDistance < 0 || distance < bestDistance) {
                bestDistance = distance
                best = start
            }
        }
        consider(minStart)
        consider(maxStart)
        for (leaf in leaves) {
            if (leaf.text) continue
            // 内容段整个留在挖孔左侧：它的右缘正好落在分段线上。
            consider(holeLeft - leaf.end)
            // 内容段整个挪到挖孔右侧：它的左缘正好落在分段线上。
            consider(holeLeft - leaf.start)
        }
        return best
    }

    /** 行放在 [start] 时，分段线 [split] 是否避开了所有不能从中间分开的内容段（可以落在它们的边缘上）。 */
    private fun avoidsSolid(start: Int, split: Int, leaves: List<Leaf>): Boolean =
        leaves.none { !it.text && start + it.start < split && split < start + it.end }

    /** 图标与文字之间的间距（dp）。 */
    const val ICON_TEXT_GAP_DP = 4

    /** 文字里的某个位置能不能落分段线。 */
    enum class BreakKind { NONE, WEAK, STRONG }

    /** 文字里可以落分段线的一个位置：在行内的横坐标，以及它是不是词与词之间的分隔处（[strong]）。 */
    data class Break(val x: Int, val strong: Boolean)

    /**
     * [text] 的第 [index] 个字符之前能不能落分段线。
     *
     * 可以落的位置：头尾；汉字等表意文字的前后；空白、标点、符号等分隔符的前后。
     * 不能落的位置：一个字（代理对、组合符号、emoji 序列）的中间，以及字母、数字连写的词的中间，
     * 词内的连接符（don't、well-known、3.14、example.com）也算词的中间。
     * 两个表意文字之间是 [BreakKind.WEAK]：可以分开，但优先选别的分隔处。
     */
    fun breakBefore(text: CharSequence, index: Int): BreakKind {
        if (index <= 0 || index >= text.length) return BreakKind.STRONG
        val previous = text[index - 1]
        val next = text[index]
        if (Character.isHighSurrogate(previous)) return BreakKind.NONE
        if (bindsToLeft(next) || previous == '\u200D') return BreakKind.NONE
        if (Character.isLowSurrogate(previous) && Character.isHighSurrogate(next)) return BreakKind.STRONG
        val previousIdeograph = isIdeograph(previous)
        val nextIdeograph = isIdeograph(next)
        if (previousIdeograph || nextIdeograph) {
            return if (previousIdeograph && nextIdeograph) BreakKind.WEAK else BreakKind.STRONG
        }
        if (isBlank(previous) || isBlank(next)) return BreakKind.STRONG
        val previousSeparator = isSeparator(previous)
        val nextSeparator = isSeparator(next)
        if (!previousSeparator && !nextSeparator) return BreakKind.NONE
        val mark = if (previousSeparator) previous else next
        if (WORD_JOINERS.indexOf(mark) >= 0) {
            // 词内的连接符：两边都是字母或数字时不算分隔处。
            val before = if (previousSeparator) charAtOrNull(text, index - 2) else previous
            val after = if (previousSeparator) next else charAtOrNull(text, index + 1)
            if (before != null && after != null && isWordCharacter(before) && isWordCharacter(after)) {
                return BreakKind.NONE
            }
        }
        return BreakKind.STRONG
    }

    /** 表意文字（汉字、假名）：每个字自成一个单位，前后都可以落分段线。 */
    private fun isIdeograph(c: Char): Boolean =
        when (Character.UnicodeScript.of(c.code)) {
            Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
            else -> false
        }

    private fun isBlank(c: Char): Boolean = Character.isWhitespace(c) || Character.isSpaceChar(c)

    /** 分隔符：空白以外，不是字母也不是数字的字符（标点、符号）。 */
    private fun isSeparator(c: Char): Boolean = !bindsToLeft(c) && !Character.isLetter(c) && !Character.isDigit(c)

    private fun isWordCharacter(c: Char): Boolean = Character.isLetterOrDigit(c)

    private fun charAtOrNull(text: CharSequence, index: Int): Char? = if (index in 0 until text.length) text[index] else null

    /** 词内的连接符。 */
    private const val WORD_JOINERS = ".-_'’"

    /** 这个字符是否必须紧跟它前面的字符（组合符号、零宽连接符、变体选择符）。 */
    private fun bindsToLeft(c: Char): Boolean {
        if (c == '\u200D' || c == '\uFE0F' || c == '\uFE0E') return true
        // 组合符号的三类 Unicode 类别：不占位的组合符、环绕符、占位的组合符。
        val type = Character.getType(c)
        return type == 6 || type == 7 || type == 8
    }

    /** 分段线对齐到字缝时的排法。 */
    data class AlignedRow(
        /** 分段线在行内的横坐标。 */
        val split: Int,
        /** 胶囊要比「行宽 + 挖孔 + 两侧留白」多出的宽度。 */
        val extraWidth: Int,
    )

    /**
     * 在 [breaks] 里选一个落分段线的位置：离行的中点最近，词与词之间的分隔处优先
     * （其它的位置按再远 [weakPenalty] 参与比较）。
     *
     * 分段线正好落在行的中点上时胶囊不用加宽；偏离多少，胶囊就多宽两倍，行挪过去之后另一侧仍留着空白。
     * 只考虑加宽不超过 [maxExtraWidth] 的位置；没有合适的位置时返回 null。
     *
     * @param rowWidth 行宽（图标 + 间距 + 文字）。
     * @param breaks 文字里可以落分段线的位置，横坐标按行内坐标计。
     * @param weakPenalty 两个表意文字之间的位置参与比较时额外计入的距离（像素）。
     * @param maxExtraWidth 胶囊最多可以加宽多少。
     */
    fun alignedRow(rowWidth: Int, breaks: List<Break>, weakPenalty: Int, maxExtraWidth: Int): AlignedRow? {
        val row = rowWidth.coerceAtLeast(0)
        var best: Break? = null
        var bestCost = Int.MAX_VALUE
        for (candidate in breaks) {
            if (candidate.x < 0 || candidate.x > row) continue
            val extra = abs(row - 2 * candidate.x)
            if (extra > maxExtraWidth.coerceAtLeast(0)) continue
            val cost = extra + if (candidate.strong) 0 else 2 * weakPenalty.coerceAtLeast(0)
            val current = best
            if (cost < bestCost || (cost == bestCost && current != null && candidate.strong && !current.strong)) {
                bestCost = cost
                best = candidate
            }
        }
        val chosen = best ?: return null
        return AlignedRow(split = chosen.x, extraWidth = abs(row - 2 * chosen.x))
    }

    /**
     * 滚动文字时的字形边界：[text] 的第 [index] 个字符之前能不能落分段线（每个字符都完整、不被切开）。
     *
     * 头尾都是边界。字内的位置只有代理对中间、组合符号、变体选择符、零宽连接符、肤色修饰符、
     * 标签字符以及区域指示符（旗帜）一对的内部不是边界；其余每个字符的前后都是边界，包括英文单词、
     * 数字与词内连接符的内部（滚动时词可以跨挖孔，单个字符完整即可）。
     */
    fun glyphBoundary(text: CharSequence, index: Int): Boolean {
        if (index <= 0 || index >= text.length) return true
        val previous = text[index - 1]
        val next = text[index]
        if (Character.isHighSurrogate(previous)) return false
        if (bindsToLeft(next) || previous == '\u200D') return false
        // 肤色修饰符、标签字符跟在前一个字后面组成一个字，不能从它前面分开。
        if (Character.isHighSurrogate(next) && index + 1 < text.length && Character.isLowSurrogate(text[index + 1])) {
            val nextCodePoint = Character.toCodePoint(next, text[index + 1])
            if (nextCodePoint in 0x1F3FB..0x1F3FF || nextCodePoint in 0xE0020..0xE007F) return false
        }
        // 区域指示符两两组成一面旗帜：一对的内部不能分开。
        if (isRegionalIndicatorAt(text, index - 2) && isRegionalIndicatorAt(text, index)) {
            var count = 0
            var cursor = index
            while (cursor >= 2 && isRegionalIndicatorAt(text, cursor - 2)) {
                count++
                cursor -= 2
            }
            if (count % 2 == 1) return false
        }
        return true
    }

    /** [text] 从 [index] 开始的代理对是不是区域指示符（U+1F1E6..U+1F1FF）。 */
    private fun isRegionalIndicatorAt(text: CharSequence, index: Int): Boolean {
        if (index < 0 || index + 1 >= text.length) return false
        val high = text[index]
        val low = text[index + 1]
        if (!Character.isHighSurrogate(high) || !Character.isLowSurrogate(low)) return false
        return Character.toCodePoint(high, low) in 0x1F1E6..0x1F1FF
    }

    /**
     * 页面分两遍绘制的范围，都在页面根布局的坐标里。
     *
     * @property keptRight 第一遍画到分段线为止：分段线左边的内容按原位置绘制，范围是 [0, keptRight)。
     * @property movedLeft 第二遍从这里开始画：分段线右边的内容向右挪 [shift] 后，正好从这个横坐标接着显示。
     * @property movedRight 第二遍画到的右边界（页面根布局的右缘）。
     * @property shift 后一段向右挪动的距离，等于第二遍起点与第一遍终点之间的距离。
     */
    data class DrawPasses(val keptRight: Int, val movedLeft: Int, val movedRight: Int, val shift: Int)

    /**
     * 页面根布局宽 [rootWidth]、第一遍画到 [keptRight]、第二遍从 [movedLeft] 接着画时，两遍绘制各自的范围。
     * 第二遍把分段线右边的内容向右挪 [shift]（即 [movedLeft] 减 [keptRight]），正好从 [movedLeft] 接着显示，
     * 内容不丢、不重复。分段线（[keptRight]）不一定是挖孔左缘：静态排布时它对齐在挖孔左缘左边最近的字形边界上，
     * 边界到挖孔左缘的残差留在挖孔左侧的空隙里，图标与文字之间的间距不受影响。
     *
     * 范围无效（第一遍终点不在页面里，或第二遍起点不在第一遍终点右边、超出页面）时返回 null。
     */
    fun drawPasses(rootWidth: Int, keptRight: Int, movedLeft: Int): DrawPasses? {
        val width = rootWidth
        if (width <= 0) return null
        if (keptRight <= 0 || keptRight >= width) return null
        if (movedLeft <= keptRight || movedLeft > width) return null
        return DrawPasses(
            keptRight = keptRight,
            movedLeft = movedLeft,
            movedRight = width,
            shift = movedLeft - keptRight,
        )
    }
}
