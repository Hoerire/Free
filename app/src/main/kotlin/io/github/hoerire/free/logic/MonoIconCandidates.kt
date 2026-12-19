package io.github.hoerire.free.logic

/**
 * 通知图标单色化的图标候选选择（纯逻辑，不依赖 android.*，可在 JVM 单测验证）。
 *
 * 只决定「按什么顺序尝试哪些候选」和「哪些包名走指定候选」，不产生像素；
 * 每个候选的提取、上色与适配画布由 hook 层完成。
 */
internal object MonoIconCandidates {
    /**
     * 强制走黑白灰的应用：这些图标的主体抠不干净，抠出来会丢细节（美团的袋鼠就是
     * 典型），所以不做抠图/重绘，直接用原应用图标做黑白灰。
     */
    val FORCE_GRAYSCALE_PACKAGES: Set<String> = setOf(MonoIconLogic.MEITUAN_PACKAGE)

    /**
     * 默认应用图标的候选提取顺序。
     *
     * 顺序的依据：
     * - 线稿（不透明浅色底板 + 深色线稿）最先：这类图标只有该候选能保留线稿；
     * - 负片（整块底板 + 透明挖空图案）必须排在白底分割与区域生长之前，
     *   否则整块底板会被当成图案，或由亮度映射产出反相图形；
     * - 白底 / 浅色底分割只在图标带底板（覆盖率达标）时尝试；
     * - 任意底色的底板分割排在区域生长之后：黑底白图案在这里被抽成白色图案，
     *   而不会变成「白色底板挖掉图案」；
     * - 亮度映射（照片式图标）最后兜底。
     *
     * @param coveragePercent 不透明覆盖率（百分比）。
     * @param plateInkAllowed 是否允许尝试线稿候选。
     */
    fun defaultOrder(coveragePercent: Int, plateInkAllowed: Boolean): List<MonoIconCandidate> {
        val order = ArrayList<MonoIconCandidate>(6)
        if (plateInkAllowed) order.add(MonoIconCandidate.PLATE_INK)
        order.add(MonoIconCandidate.NEGATIVE_PLATE)
        if (coveragePercent >= MonoIconLogic.GLYPH_COVERAGE_PERCENT) {
            order.add(MonoIconCandidate.FLAT_LIGHT_BASE)
        }
        order.add(MonoIconCandidate.GLYPH)
        if (coveragePercent >= MonoIconLogic.GLYPH_COVERAGE_PERCENT) {
            order.add(MonoIconCandidate.FLAT_ANY_BASE)
        }
        order.add(MonoIconCandidate.STENCIL)
        return order
    }
}

/** 通知图标可尝试的形状提取候选；每个候选都产出一张单色位图，失败时不产出。 */
internal enum class MonoIconCandidate {
    /** 不透明浅色底板 + 深色线稿，按与底色的对比度提取线稿。 */
    PLATE_INK,

    /** 主题 / 图标包的负片图标：整块不透明底板 + 透明挖空图案，取挖空部分。 */
    NEGATIVE_PLATE,

    /** 白底 / 浅色底去底：四角取底色，去掉与底色接近的像素。 */
    FLAT_LIGHT_BASE,

    /** 区域生长去底：从包围盒四边向内覆盖底板，保留被底板围住的图案。 */
    GLYPH,

    /** 任意底色的整块底板去底：与白底分割同一套取色逻辑，不限制底色亮度。 */
    FLAT_ANY_BASE,

    /** 照片式：去掉近白底板后按亮度映射 alpha。 */
    STENCIL,
}
