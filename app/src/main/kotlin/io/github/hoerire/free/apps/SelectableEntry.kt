package io.github.hoerire.free.apps

import android.graphics.Bitmap
import io.github.hoerire.free.config.PinnedTarget

/** `overlay` 是一层与 `glyph` 等大的透明叠图；绘制时不会被图标轮廓裁掉。 */
internal data class SelectableEntry(
    val pinned: PinnedTarget,
    val title: String,
    val pkg: String,
    val glyph: Bitmap,
    val overlay: Bitmap? = null,
)
