package io.github.hoerire.free.ui.component

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import io.github.hoerire.free.theme.FreeIconSpec

/**
 * 系统图标资源定位：包名 + drawable 资源名。
 *
 * [keepOfficialColors] 为 true 表示该官方资源自带固定语义色与透明度（例如 ColorOS 设置
 * settings_notify_center_ic 的 #0080FF 铃铛 + 40% 浅蓝圆点、settings_lock_ic、settings_brightness_ic、
 * settings_application_manage_ic、settings_wallpaper_ic、SystemUI 的
 * ic_doc_document、framework 的 ic_doc_image / ic_signal_cellular_alt_24px），
 * 加载后必须保留官方原色原透明度，不能再按语义色 tint 成单一颜色。
 * 注意：settings_gesture_ic 的浅绿 #67C292 已按用户反馈弃用，手势统一走单色 ic_gesture_24px 并按色板着色。
 */
internal data class SystemIconCandidate(
    val packageName: String,
    val drawableName: String,
    val keepOfficialColors: Boolean = false,
)

private const val SETTINGS_PACKAGE = "com.android.settings"
private const val ANDROID_PACKAGE = "android"
private const val SYSTEMUI_PACKAGE = "com.android.systemui"

private fun settingsIcon(name: String, keepOfficialColors: Boolean = false) =
    SystemIconCandidate(SETTINGS_PACKAGE, name, keepOfficialColors)

private fun androidIcon(name: String, keepOfficialColors: Boolean = false) =
    SystemIconCandidate(ANDROID_PACKAGE, name, keepOfficialColors)

private fun systemUiIcon(name: String, keepOfficialColors: Boolean = false) =
    SystemIconCandidate(SYSTEMUI_PACKAGE, name, keepOfficialColors)

/**
 * 行首/功能图标与系统（ColorOS 设置 / framework）矢量图标的语义映射。
 *
 * 候选按优先级排列：ColorOS 设置行图标 → 设置内 Material 矢量 → framework 矢量。
 * 找不到对应资源、资源加载失败、横纵比异常（如 80×40 导航栏按键图）、绘制后完全空白或
 * 几乎满幅纯色（如黑球/实心块）时，[SystemIconLoader] 返回 null，由 FreeIcon 回退到
 * FreeIcons 自绘矢量；GitHub 黑白猫剪影、解除限制开口解锁、启用交互电源按钮、图钉、
 * 定位图钉、贴边浮标、主页与小窗等特殊语义或无可靠系统同款图标的项不在此表内，
 * 始终使用自绘矢量（避免系统资源错配/黑球/怪形状）；QQ 应用图标与「关于本机」图标
 * 直接使用随包内置的官方图标资源（见 PreferenceOfficialIcon），不走本映射。
 *
 * 官方自带固定语义色的系统矢量（ColorOS 通知铃铛、锁、亮度、应用管理、壁纸、文档、信号等）
 * 由 [SystemIconLoader] 标记为保留原色：不再 tint，保留官方高饱和配色与半透明次级图形；
 * 其余单色系统矢量才由 [io.github.hoerire.free.ui.component.PreferenceIcon] 按语义色板 tint
 * （禁用态统一灰化），与自绘图标观感一致。
 */
internal fun systemIconCandidates(icon: FreeIconSpec): List<SystemIconCandidate> =
    when (icon) {
        FreeIcons.ArrowBack ->
            listOf(
                settingsIcon("ic_arrow_back"),
                settingsIcon("coui_back_arrow_normal"),
                androidIcon("ic_ab_back_material"),
            )
        FreeIcons.ChevronRight ->
            listOf(
                settingsIcon("ic_chevron_right_24dp"),
                settingsIcon("coui_btn_next"),
            )
        FreeIcons.Add ->
            listOf(
                settingsIcon("ic_add_24dp"),
                settingsIcon("coui_stepper_plus"),
                androidIcon("ic_plus"),
            )
        FreeIcons.Remove ->
            listOf(
                settingsIcon("ic_remove_24dp"),
                settingsIcon("coui_stepper_minus"),
                androidIcon("ic_minus"),
            )
        FreeIcons.Check ->
            listOf(
                settingsIcon("ic_check_24dp"),
                settingsIcon("mtrl_ic_check_mark"),
                settingsIcon("coui_btn_check_mark"),
            )
        FreeIcons.Search ->
            listOf(
                settingsIcon("ic_search_24dp"),
                settingsIcon("ic_menu_search"),
                settingsIcon("coui_search_view_icon"),
            )
        // 官方 settings_notify_center_ic：鲜艳蓝铃铛 #0080FF + 40% 浅蓝圆点，保留官方原色与透明度。
        FreeIcons.Notifications ->
            listOf(
                settingsIcon("settings_notify_center_ic", keepOfficialColors = true),
                settingsIcon("ic_notifications"),
                androidIcon("ic_notifications"),
            )
        FreeIcons.Block ->
            listOf(
                settingsIcon("ic_block_24px"),
                settingsIcon("ic_block"),
            )
        FreeIcons.DoNotDisturbOn ->
            listOf(
                settingsIcon("ic_do_not_disturb_on_24dp"),
                androidIcon("ic_zen_mode_type_special_dnd"),
            )
        FreeIcons.Info ->
            listOf(
                settingsIcon("ic_info_outline_24dp"),
                settingsIcon("ic_info_outline_24"),
                androidIcon("ic_info_outline"),
            )
        FreeIcons.Timer -> listOf(settingsIcon("ic_clock_black_24dp"))
        FreeIcons.Widgets -> listOf(androidIcon("ic_widgets"))
        // 官方 settings_application_manage_ic：鲜艳绿 #00BD13 + 40% 次级图形，优先于单色 ic_apps。
        FreeIcons.Apps ->
            listOf(
                settingsIcon("settings_application_manage_ic", keepOfficialColors = true),
                settingsIcon("ic_apps"),
                androidIcon("ic_apps"),
            )
        FreeIcons.ContentCopy ->
            listOf(
                androidIcon("ic_menu_copy_material"),
                settingsIcon("abc_ic_menu_copy_mtrl_am_alpha"),
            )
        FreeIcons.ContentPaste ->
            listOf(
                androidIcon("ic_menu_paste_material"),
                settingsIcon("abc_ic_menu_paste_mtrl_am_alpha"),
            )
        FreeIcons.Share -> listOf(androidIcon("ic_menu_share_material"))
        // 官方 ic_doc_document（SystemUI）自带 #4883F3 文档色，保留原色。
        FreeIcons.Description ->
            listOf(
                systemUiIcon("ic_doc_document", keepOfficialColors = true),
                androidIcon("ic_doc_document"),
            )
        // 官方 settings_lock_ic：鲜艳蓝 #0080FF + 40% 次级图形，保留官方原色与透明度。
        FreeIcons.Lock ->
            listOf(
                settingsIcon("settings_lock_ic", keepOfficialColors = true),
                settingsIcon("ic_lock_24dp"),
                settingsIcon("ic_lock"),
                androidIcon("ic_lock"),
            )
        FreeIcons.VisibilityOff -> listOf(settingsIcon("design_ic_visibility_off"))
        FreeIcons.Lightbulb -> listOf(settingsIcon("ic_lightbulb_outline_24"))
        // 官方 settings_brightness_ic：鲜亮琥珀黄 #FFB200，保留官方原色。
        FreeIcons.LightMode ->
            listOf(
                settingsIcon("settings_brightness_ic", keepOfficialColors = true),
                settingsIcon("settings_brightness_sun"),
            )
        FreeIcons.BlurCircular -> listOf(settingsIcon("ic_blur"))
        FreeIcons.Contrast -> listOf(androidIcon("ic_accessibility_color_inversion"))
        FreeIcons.ScreenRotation ->
            listOf(
                settingsIcon("ic_screen_rotation_24dp"),
                settingsIcon("ic_screen_rotation"),
            )
        FreeIcons.OpenInNew ->
            listOf(
                settingsIcon("ic_open_in_new"),
                androidIcon("ic_action_open"),
            )
        FreeIcons.UnfoldMore ->
            listOf(
                settingsIcon("ic_settings_expand_more"),
                androidIcon("ic_expand_more"),
            )
        FreeIcons.UnfoldLess ->
            listOf(
                settingsIcon("ic_settings_expand_less"),
                settingsIcon("ic_expand_less"),
            )
        // 弃用 settings_gesture_ic 的 #67C292 浅绿：优先单色 ic_gesture_24px 并按语义色板着色，
        // 仅在其缺失时退回同样会被 tint 的 settings_gesture_ic，任何场景都不再出现 #67C292。
        FreeIcons.Gesture ->
            listOf(
                settingsIcon("ic_gesture_24px"),
                settingsIcon("settings_gesture_ic"),
            )
        FreeIcons.TouchApp -> listOf(settingsIcon("touch_app"))
        // 蜂窝信号优先标准信号条矢量；framework 版本自带 #4285F4 官方蓝，保留原色。
        // ColorOS settings_mobile_network_ic 为“移动网络”自定义图标（可能非信号条），不再优先。
        FreeIcons.SignalCellularAlt ->
            listOf(androidIcon("ic_signal_cellular_alt_24px", keepOfficialColors = true))
        FreeIcons.Refresh ->
            listOf(
                androidIcon("ic_refresh"),
                settingsIcon("ic_settings_sync"),
            )
        FreeIcons.SystemUpdate ->
            listOf(
                settingsIcon("ic_system_update"),
                settingsIcon("ic_android_update"),
            )
        FreeIcons.Keyboard -> listOf(settingsIcon("ic_keyboard_black_24dp"))
        // 官方彩色图标：framework ic_doc_image（#DB4437）与 settings_wallpaper_ic（#FF7700 + 40% 次级图形）
        // 均自带固定颜色，保留官方原色；优先图片语义的标准矢量，壁纸图标兜底。
        FreeIcons.Image ->
            listOf(
                androidIcon("ic_doc_image", keepOfficialColors = true),
                settingsIcon("settings_wallpaper_ic", keepOfficialColors = true),
            )
        FreeIcons.SportsEsports -> listOf(settingsIcon("ic_videogame_vd_theme_24"))
        FreeIcons.DeleteSweep ->
            listOf(
                settingsIcon("ic_delete"),
                settingsIcon("ic_settings_delete"),
            )
        FreeIcons.Forum ->
            listOf(
                settingsIcon("ic_chat_bubble_24dp"),
                settingsIcon("ic_feedback"),
            )
        FreeIcons.Memory ->
            listOf(
                settingsIcon("ic_settings_memory"),
                settingsIcon("ic_information_memory"),
            )
        FreeIcons.Flashlight ->
            listOf(
                settingsIcon("ic_settings_flashlight"),
                androidIcon("ic_qs_flashlight"),
                settingsIcon("ic_signal_flashlight"),
            )
        FreeIcons.Phone ->
            listOf(
                settingsIcon("ic_phone"),
                androidIcon("ic_phone"),
            )
        // GitHub（单色猫剪影，无白底）、LockOpen（解除限制开口解锁）、PowerButton/PowerSettingsNew（电源按钮）、
        // Location/PushPin/FloatHandle/Home/PictureInPicture 等以及无同款系统语义的自绘图标：
        // 始终走 FreeIcons 自绘矢量，避免系统资源黑球/错配/怪形状。
        else -> emptyList()
    }

/**
 * 已解析的系统图标：drawable 与是否保留官方原色的标记。
 * [keepOfficialColors] 为 true 时调用方不得再 setTint，否则会把官方鲜艳配色与半透明圆点压灰。
 */
internal class LoadedSystemIcon(
    val drawable: Drawable,
    val keepOfficialColors: Boolean,
)

/**
 * 系统矢量图标加载器：优先复用 ColorOS 设置 / SystemUI / framework 的矢量 drawable。
 * 单色系统矢量按传入 tint 着色；官方自带固定语义色的资源（keepOfficialColors）保留原色原透明度。
 *
 * 结果按 FreeIconSpec 缓存：成功时保存资源定位，失败时缓存 null 让 FreeIcon 直接走自绘回退；
 * 每个候选资源在首次解析时先核对固有横纵比（拒绝非方形导航栏按键/横幅图），再绘制到
 * 32×32 小画布统计非透明像素占比（1%~70% 之外视为空图形或黑球/实心块并拒绝），
 * 避免系统资源缺失、空绘制、错配或黑球导致图标空白/怪异，所有异常都被捕获，不会崩溃。
 */
internal object SystemIconLoader {
    private data class ResolvedSystemIcon(
        val resources: Resources,
        val resId: Int,
        val keepOfficialColors: Boolean,
    )

    private val packageResources = HashMap<String, Resources?>()
    private val resolvedIcons = HashMap<FreeIconSpec, ResolvedSystemIcon?>()

    @Synchronized
    fun load(context: Context, icon: FreeIconSpec): LoadedSystemIcon? {
        val resolved = resolve(context, icon) ?: return null
        return try {
            val drawable = resolved.resources.getDrawable(resolved.resId, null) ?: return null
            LoadedSystemIcon(drawable.mutate(), resolved.keepOfficialColors)
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    private fun resolve(context: Context, icon: FreeIconSpec): ResolvedSystemIcon? {
        if (resolvedIcons.containsKey(icon)) return resolvedIcons[icon]
        var result: ResolvedSystemIcon? = null
        val candidates = systemIconCandidates(icon)
        for (candidate in candidates) {
            val resources = resourcesFor(context, candidate.packageName) ?: continue
            val resId =
                try {
                    resources.getIdentifier(candidate.drawableName, "drawable", candidate.packageName)
                } catch (_: Throwable) {
                    0
                }
            if (resId == 0) continue
            val drawable =
                try {
                    resources.getDrawable(resId, null)
                } catch (_: Throwable) {
                    null
                } ?: continue
            val usable =
                try {
                    isUsableSystemIcon(drawable)
                } catch (_: Throwable) {
                    false
                }
            if (usable) {
                result = ResolvedSystemIcon(resources, resId, candidate.keepOfficialColors)
                break
            }
        }
        resolvedIcons[icon] = result
        return result
    }

    private fun resourcesFor(context: Context, packageName: String): Resources? {
        if (packageName == ANDROID_PACKAGE) return Resources.getSystem()
        if (packageResources.containsKey(packageName)) return packageResources[packageName]
        val resources =
            try {
                context.packageManager.getResourcesForApplication(packageName)
            } catch (_: Throwable) {
                // SystemUI 等系统包在个别版本上对包可见性敏感，退回忽略安全校验的包上下文再试一次。
                try {
                    context.createPackageContext(packageName, Context.CONTEXT_IGNORE_SECURITY).resources
                } catch (_: Throwable) {
                    null
                }
            }
        packageResources[packageName] = resources
        return resources
    }

    /** 固有尺寸横纵比的合法范围：拒绝 80×40 导航栏按键等非方形错配资源。 */
    private const val MIN_INTRINSIC_ASPECT = 0.7f
    private const val MAX_INTRINSIC_ASPECT = 1.4f

    /** 32×32 画布上非透明像素占比的合法范围（百分数）：低于下限为空白，高于上限为黑球/实心块。 */
    private const val MIN_VISIBLE_PERCENT = 1
    private const val MAX_VISIBLE_PERCENT = 70

    /**
     * 系统图标可用性校验：
     * 1) 固有宽高均为正时要求接近方形（0.7~1.4）；
     * 2) 绘制到 32×32 画布统计非透明像素占比，必须在 1%~70% 之间。
     * 任一不满足都返回 false，交由 FreeIcon 回退到自绘清晰矢量。
     */
    private fun isUsableSystemIcon(drawable: Drawable): Boolean {
        val intrinsicWidth = drawable.intrinsicWidth
        val intrinsicHeight = drawable.intrinsicHeight
        if (intrinsicWidth > 0 && intrinsicHeight > 0) {
            val aspect = intrinsicWidth.toFloat() / intrinsicHeight.toFloat()
            if (aspect < MIN_INTRINSIC_ASPECT || aspect > MAX_INTRINSIC_ASPECT) return false
        }
        val size = 32
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        var visible = 0
        var y = 0
        while (y < size) {
            var x = 0
            while (x < size) {
                if (Color.alpha(bitmap.getPixel(x, y)) > 0) visible++
                x++
            }
            y++
        }
        val percent = visible * 100 / (size * size)
        return percent in MIN_VISIBLE_PERCENT..MAX_VISIBLE_PERCENT
    }
}
