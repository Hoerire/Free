package io.github.hoerire.free.logic.theme

/** 轨道从首档开始填充，第一格内都对应最小值；剩余区间连续，提交时才取整。 */
internal object SliderRules {
    fun trackWidth(width: Float, radius: Float): Float = (width - radius * 2f).coerceAtLeast(1f)

    fun fraction(value: Float, min: Float, max: Float): Float {
        if (max <= min) return 0f
        return (value.coerceIn(min, max) - min + 1f) / (max - min + 1f)
    }

    fun valueAt(x: Float, width: Float, radius: Float, min: Float, max: Float): Float {
        if (max <= min) return min
        val position = ((x - radius) / trackWidth(width, radius)).coerceIn(0f, 1f)
        return (min - 1f + position * (max - min + 1f)).coerceIn(min, max)
    }
}
