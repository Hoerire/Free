package io.github.hoerire.free.window

import kotlin.math.PI
import kotlin.math.exp

/**
 * 面板动画参数。
 *
 * 入场跟随系统启动动画：归一化时长 0.7 s（受系统"动画时长缩放"影响，由调用方的
 * elapsed/durationScale 体现），曲线用系统的 fast_out_slow_in（cubic-bezier(0.4, 0, 0.2, 1)）。
 *
 * 入场只有一组数值 a：底板与内容一起淡入（alpha 从 0 跟随 a），同时从 90% 轻微撑开到 100%。
 * 底板和内容共用透明度进度，避免背景先于内容出现；缩放范围限制为 90%–100%，避免窄条形入场。
 * 退场仍保留临界阻尼弹簧（与 ColorOS 原生面板退场一致）。
 */
internal object AllAppsPanelMotion {
    data class Frame(
        val alpha: Float,
        val scale: Float,
    )

    /** 入场归一化时长（秒）：进度 = 已过秒数 / 它。 */
    private const val ENTER_DURATION_SECONDS = 0.7f

    /** 入场结束阈值（毫秒）：必须与上面同口径，否则会在 450ms 处提前判定结束。 */
    const val ENTER_DURATION_MS = 700L

    /** 退场透明度周期（秒）。 */
    private const val EXIT_ALPHA_PERIOD = 0.3f

    /** 退场缩放周期（秒）与终点缩放比。 */
    private const val EXIT_SCALE_PERIOD = 0.4f
    private const val EXIT_SCALE_FLOOR = 0.3f
    private const val EXIT_SCALE_SPAN = 0.7f

    /** 入场缩放的起点与幅度：0.9 → 1.0。 */
    private const val ENTER_SCALE_FLOOR = 0.9f
    private const val ENTER_SCALE_SPAN = 0.1f

    /** 贝塞尔反解的迭代次数；8 次已足够让 1/256 的量化误差落入同一档。 */
    private const val BISECTION_PASSES = 8

    fun exit(seconds: Float): Frame {
        val fade = damped(seconds, EXIT_ALPHA_PERIOD)
        val shrink = EXIT_SCALE_FLOOR + EXIT_SCALE_SPAN * damped(seconds, EXIT_SCALE_PERIOD)
        return Frame(fade, shrink)
    }

    fun enter(seconds: Float): Frame {
        val progress = (seconds / ENTER_DURATION_SECONDS).coerceIn(0f, 1f)
        val weight = enterEase(progress)
        // 小幅缩放与透明度同步，避免背景在内容出现前形成窄条。
        return Frame(weight, ENTER_SCALE_FLOOR + ENTER_SCALE_SPAN * weight)
    }

    // cubic-bezier(0.4, 0, 0.2, 1) 自己算，不引 android.view.animation：
    // 那个类在单测环境里是桩，会直接抛异常，等于把这条曲线挡在测试之外。
    private fun enterEase(progress: Float): Float {
        var lower = 0f
        var upper = 1f
        var probe = progress
        repeat(BISECTION_PASSES) {
            if (axis(0.4f, 0.2f, probe) < progress) lower = probe else upper = probe
            probe = (lower + upper) / 2f
        }
        // 取上界而不是中点：中点会在曲线顶部留下 1/256 的抖动（alpha 会出现 4e-5 的倒退），
        // 上界随 progress 单调不减，完成判定不会再被判成"往回走"。
        return axis(0f, 1f, upper)
    }

    private fun axis(first: Float, second: Float, at: Float): Float {
        val rest = 1f - at
        return 3f * rest * rest * at * first +
            3f * rest * at * at * second +
            at * at * at
    }

    private fun damped(elapsed: Float, period: Float): Float {
        val time = elapsed.coerceAtLeast(0f)
        val wave = 2.0 * PI * time / period
        val envelope = (1.0 + wave) * exp(-wave)
        return envelope.toFloat().coerceIn(0f, 1f)
    }

    // 这里的阈值对齐原生实现里 alpha 的最小可见变化与对应位移。
    const val EXIT_ALPHA_THRESHOLD = 0.00390625f * 0.75f
    const val MAX_DURATION_MS = 1_000L
}
