package io.github.hoerire.free.ui.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.apps.SelectableEntry
import io.github.hoerire.free.ui.theme.FreeUI

/**
 * 应用行的统一外观：图标 + 名称 + 包名，尾部由调用方决定（已添加勾 / 移除横杠）。
 *
 * 「排除列表」「禁用浮窗」「自动贴边」「状态滚动过滤」「气泡通知」「小窗场景排除」
 * 这些页面的应用列表都走这一套，避免每处各画一种图标尺寸或标记样式。
 */
@Composable
internal fun AppEntryRow(
    title: String,
    packageName: String,
    entry: SelectableEntry? = null,
    /** 没有 SelectableEntry 时（例如分身）直接给图标。 */
    icon: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    added: Boolean = false,
    /** 已选中时的尾部标记：默认一个蓝色对勾；选中列表里要显示"移除"时传 false 并给 [trailing]。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    BasicComponent(
        title = title,
        summary = packageName,
        startAction = icon ?: { AppEntryIcon(entry) },
        endActions =
            when {
                trailing != null -> {
                    { trailing() }
                }
                added -> {
                    { AppEntryAddedMark() }
                }
                else -> null
            },
        onClick = onClick,
        enabled = enabled,
    )
}

/**
 * 应用/工具图标统一圆角：按边长 22% 取圆角，与系统图标观感一致。
 *
 * 侧栏工具（小布识屏、截屏、屏幕录制等）的原始位图是满幅正方形，
 * 列表与菜单都用这套圆角裁切，避免出现直角方块。
 */
internal val AppEntryIconShape = RoundedCornerShape(percent = 22)

/** 应用图标：列表里统一 32dp，右侧留 6dp 与文字隔开。 */
@Composable
internal fun AppEntryIcon(entry: SelectableEntry?) {
    if (entry == null) return
    Image(
        bitmap = entry.glyph.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp).size(32.dp).clip(AppEntryIconShape),
    )
}

/** 位图图标（分身等场景）：与 [AppEntryIcon] 同一尺寸、留白与圆角。 */
@Composable
internal fun AppEntryBitmapIcon(bitmap: android.graphics.Bitmap?) {
    if (bitmap == null) return
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        modifier = Modifier.padding(end = 6.dp).size(32.dp).clip(AppEntryIconShape),
    )
}

/** 已经加入名单的标记：蓝色对勾，所有选择列表共用。 */
@Composable
internal fun AppEntryAddedMark() {
    FreeIcon(
        spec = FreeIcons.Check,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = FreeUI.colors.primary,
    )
}

/**
 * 名单里的「移除」按钮：统一为 32dp 点击区 + 20dp 灰色横杠，不再用红底圆钮。
 *
 * 排除列表、状态滚动过滤、气泡通知、底角应用这批页面的移除按钮全部走这一处。
 */
@Composable
internal fun AppEntryRemoveButton(
    contentDescription: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(32.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) {
        FreeIcon(
            spec = FreeIcons.Remove,
            contentDescription = contentDescription,
            modifier = Modifier.size(20.dp),
            tint = FreeUI.colors.labelSecondary,
        )
    }
}
