package io.github.hoerire.free.ui.screen.system

import android.content.Context
import android.content.res.Resources
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.config.StatusIconOption
import io.github.hoerire.free.logic.icon.StatusIconRowIcons
import io.github.hoerire.free.logic.theme.IconTone
import io.github.hoerire.free.theme.FreeIconSpec
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceIcon
import kotlin.math.roundToInt

/**
 * 「隐藏图标」行首图标：优先直接读取系统状态栏/系统设置图标（矢量，清晰），
 * 读取失败时退回自绘清晰语义图标（状态栏/蓝牙/电池/耳机/NFC/静音/定位图钉等）。
 *
 * 与其它行首图标一致占 24dp，按选项语义使用高饱和鲜艳色板着色（相邻行色相错开；
 * 系统状态栏图标为单色矢量，着色后浅/深色主题均清晰），禁用态统一灰化；
 * 非正方形矢量按固有比例居中绘制，不拉伸变形。
 */
@Composable
internal fun HiddenStatusIconRowIcon(option: StatusIconOption, enabled: Boolean) {
    val context = LocalContext.current
    val colors = FreeUI.colors
    val tint = if (enabled) colors.icon(toneFor(option)) else colors.disabledNeutral
    val systemIcon =
        remember(context, option) {
            SystemStatusIconResources.load(context, option)
        }
    if (systemIcon != null) {
        val painter = remember(systemIcon, tint) { SystemDrawablePainter(systemIcon, tint) }
        Image(
            painter = painter,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
        )
    } else {
        PreferenceIcon(fallbackIcon(option), enabled)
    }
}

/** 各隐藏图标选项的语义色相（相邻行错开；与自绘回退图标的语义映射一致）。 */
private fun toneFor(option: StatusIconOption): IconTone =
    when (option) {
        StatusIconOption.StatusBar -> IconTone.INDIGO
        StatusIconOption.Signal -> IconTone.GREEN
        StatusIconOption.NetworkActivity -> IconTone.TEAL
        StatusIconOption.NetworkType -> IconTone.GREEN
        StatusIconOption.NetSpeed -> IconTone.ORANGE
        StatusIconOption.Battery -> IconTone.GREEN
        StatusIconOption.Clock -> IconTone.TEAL
        StatusIconOption.Bluetooth -> IconTone.BLUE
        StatusIconOption.Hd -> IconTone.GREEN
        StatusIconOption.Volume -> IconTone.PURPLE
        StatusIconOption.Nfc -> IconTone.INDIGO
        StatusIconOption.Headset -> IconTone.PINK
        StatusIconOption.Alarm -> IconTone.ORANGE
        StatusIconOption.Saver -> IconTone.GREEN
        StatusIconOption.Performance -> IconTone.ORANGE
        StatusIconOption.Zen -> IconTone.RED
        StatusIconOption.Vpn -> IconTone.BLUE
        StatusIconOption.Location -> IconTone.RED
    }

/** 系统图标不可用时的自绘清晰回退（键值覆盖全部选项，语义与系统图标一致）。 */
private fun fallbackIcon(option: StatusIconOption): FreeIconSpec =
    when (option) {
        StatusIconOption.StatusBar -> FreeIcons.StatusBar
        StatusIconOption.Signal -> FreeIcons.SignalCellularAlt
        StatusIconOption.NetworkActivity -> FreeIcons.SwapVert
        StatusIconOption.NetworkType -> FreeIcons.SignalCellularAlt
        StatusIconOption.NetSpeed -> FreeIcons.Speed
        StatusIconOption.Battery -> FreeIcons.Battery
        StatusIconOption.Clock -> FreeIcons.Timer
        StatusIconOption.Bluetooth -> FreeIcons.Bluetooth
        StatusIconOption.Hd -> FreeIcons.Phone
        StatusIconOption.Volume -> FreeIcons.VolumeOff
        StatusIconOption.Nfc -> FreeIcons.Nfc
        StatusIconOption.Headset -> FreeIcons.Headset
        StatusIconOption.Alarm -> FreeIcons.Timer
        StatusIconOption.Saver -> FreeIcons.ElectricalServices
        StatusIconOption.Performance -> FreeIcons.Speed
        StatusIconOption.Zen -> FreeIcons.DoNotDisturbOn
        StatusIconOption.Vpn -> FreeIcons.Lock
        StatusIconOption.Location -> FreeIcons.Location
    }

/** 系统状态栏图标的 Compose 绘制器：按主题色着色后直接矢量绘制，不生成位图。 */
private class SystemDrawablePainter(
    private val drawable: Drawable,
    tint: Color,
) : Painter() {
    private val colorFilter = PorterDuffColorFilter(tint.toArgb(), PorterDuff.Mode.SRC_IN)

    override val intrinsicSize: Size = Size.Unspecified

    override fun DrawScope.onDraw() {
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        if (width <= 0 || height <= 0) return
        drawable.colorFilter = colorFilter
        val intrinsicWidth = drawable.intrinsicWidth
        val intrinsicHeight = drawable.intrinsicHeight
        if (intrinsicWidth > 0 && intrinsicHeight > 0 && intrinsicWidth != intrinsicHeight) {
            // 非正方形状态栏矢量（电池 24×12、网络活动 26×16 等）按固有比例居中绘制，
            // 避免被强行拉伸成 24dp 正方形导致线条变形、边缘发糊。
            val fit = minOf(width.toFloat() / intrinsicWidth, height.toFloat() / intrinsicHeight)
            val drawnWidth = (intrinsicWidth * fit).roundToInt().coerceAtLeast(1)
            val drawnHeight = (intrinsicHeight * fit).roundToInt().coerceAtLeast(1)
            val left = (width - drawnWidth) / 2
            val top = (height - drawnHeight) / 2
            drawable.setBounds(left, top, left + drawnWidth, top + drawnHeight)
        } else {
            drawable.setBounds(0, 0, width, height)
        }
        drawIntoCanvas { canvas -> drawable.draw(canvas.nativeCanvas) }
    }
}

/**
 * 系统图标资源加载与缓存。
 *
 * 依次尝试 [StatusIconRowIcons.candidates]：ColorOS 系统设置的 ic_status_manager_*、
 * SystemUI 状态栏 stat_sys_* / stat_signal_*，最后框架图标；任一环节失败只返回 null，
 * 由调用方退回自绘图标，不抛异常、不阻塞页面。
 */
private object SystemStatusIconResources {
    private val packageResources = HashMap<String, Resources?>()

    fun load(context: Context, option: StatusIconOption): Drawable? {
        val app = context.applicationContext ?: context
        for (candidate in StatusIconRowIcons.candidates(option)) {
            val resources =
                when (candidate.packageName) {
                    StatusIconRowIcons.ANDROID_PACKAGE -> Resources.getSystem()
                    else -> resourcesFor(app, candidate.packageName)
                } ?: continue
            val id =
                runCatching {
                    resources.getIdentifier(candidate.drawableName, "drawable", candidate.packageName)
                }.getOrDefault(0)
            if (id == 0) continue
            val drawable =
                runCatching { resources.getDrawable(id, null) }.getOrNull()
                    ?: runCatching { resources.getDrawable(id, app.theme) }.getOrNull()
            if (drawable != null) {
                return runCatching { drawable.mutate() }.getOrDefault(drawable)
            }
        }
        return null
    }

    private fun resourcesFor(context: Context, packageName: String): Resources? {
        if (packageResources.containsKey(packageName)) return packageResources[packageName]
        val resources =
            runCatching { context.packageManager.getResourcesForApplication(packageName) }
                .getOrNull()
                ?: runCatching {
                    context.createPackageContext(packageName, Context.CONTEXT_IGNORE_SECURITY)
                        .resources
                }.getOrNull()
        packageResources[packageName] = resources
        return resources
    }
}
