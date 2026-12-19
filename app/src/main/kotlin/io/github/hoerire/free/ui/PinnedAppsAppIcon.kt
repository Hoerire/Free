package io.github.hoerire.free.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.theme.AppEntryIconShape

/**
 * 「底角应用」页的条目图标：已添加列表的行与「添加应用」弹层共用同一外观。
 *
 * 图标裁成统一轮廓；角标（例如分身应用的标识）画在一层等大的透明叠图上，不随轮廓裁切，
 * 否则位于边缘的角标会被切掉一部分。
 */
@Composable
internal fun AppIcon(app: SelectableEntry) {
    Box(modifier = Modifier.size(44.dp)) {
        Image(
            bitmap = app.glyph.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.matchParentSize().clip(AppEntryIconShape),
        )
        app.overlay?.let { badge ->
            Image(
                bitmap = badge.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}
