package io.github.hoerire.free.logic

/**
 * 菜单遮罩的浓度曲线：三次平滑，两端平缓。
 *
 * 遮罩与展开、收回共用同一条进度，淡入铺满展开、淡出铺满收回（时长取设置里的「展开时长」与「收回时长」），
 * 不引入第三套时间轴。遮罩不能乘图标那条淡入曲线：那条曲线在进度的前 1/6 就拉满（图标飞行途中必须实心，
 * 否则叠出残影），乘上去遮罩会在几十毫秒内全暗，观感是瞬间闪屏。
 */
internal object RadialBackdropCurve {
    /**
     * 遮罩浓度的默认值：只留极淡一层。
     *
     * 压暗主要由窗口的背景模糊负责，这一层只用于把菜单和模糊后的背景拉开层次。
     */
    const val BACKDROP_ALPHA = 0.06f

    /** 三次平滑：输入钳在 0..1，输出在两端的变化率为 0。 */
    fun smoothStep(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 某个展开进度下的遮罩浓度：设置注入的浓度乘以淡入曲线。 */
    fun concentration(setting: Float, entryProgress: Float): Float = setting * smoothStep(entryProgress)
}
