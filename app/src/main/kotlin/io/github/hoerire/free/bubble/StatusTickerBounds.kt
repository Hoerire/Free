package io.github.hoerire.free.bubble

/** 屏幕中点到状态栏宿主的坐标换算，不依赖摄像头挖孔或左侧图标组宽度。 */
internal object StatusTickerBounds {
    fun rightBoundary(screenLeft: Int, screenWidth: Int, hostLeft: Int): Int =
        Math.max(0, screenLeft + Math.max(0, screenWidth) / 2 - hostLeft)
}
