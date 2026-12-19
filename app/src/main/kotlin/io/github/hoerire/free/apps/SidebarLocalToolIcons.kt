package io.github.hoerire.free.apps

import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.UserHandle
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import io.github.hoerire.free.apps.SidebarLocalToolReflection.declaredMethod
import io.github.hoerire.free.apps.SidebarLocalToolReflection.findField
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.SidebarToolIconRules
import io.github.hoerire.free.logic.SidebarToolUserIds
import io.github.hoerire.free.platform.coloros.SidebarEntryProtocol

/**
 * 目录条目的图标：工具取侧边栏包内的资源图标，分身取启动器图标与系统绘制的分身角标，
 * 其余条目取宿主快捷方式助手给出的图标字节，取不到时退回应用图标。
 *
 * @param context 当前进程的 Context，用来取应用图标、启动器服务与系统徽标。
 * @param helpers 宿主助手类的单例获取与初始化；读取快捷方式图标时使用。
 * @param autoMap 侧边栏 APK 的结构解析结果；只在读取快捷方式图标时取值。
 */
internal class SidebarLocalToolIcons(
    private val context: Context,
    private val helpers: SidebarLocalToolHelpers,
    private val autoMap: () -> SidebarAutoMapResult?,
) {
    /** 工具图标：资源 id 为 0 或取不到资源时退回侧边栏应用图标。 */
    fun toolIcon(packageContext: Context, resId: Int): Bitmap {
        val drawable = if (resId != 0) {
            runCatching { packageContext.getDrawable(resId) }.getOrNull()
        } else null
        return (drawable ?: appIcon(packageContext, null)).toIconBitmap()
    }

    /** 应用图标：按包名取；包名为空或取不到时依次退回侧边栏应用图标、系统默认活动图标。 */
    fun appIcon(packageContext: Context, packageName: String?): Drawable {
        val drawable = packageName?.takeIf { it.isNotBlank() }?.let { name ->
            runCatching { context.packageManager.getApplicationIcon(name) }.getOrNull()
        }
        return drawable
            ?: runCatching { context.packageManager.getApplicationIcon(KnownPackages.SIDEBAR) }.getOrNull()
            ?: context.packageManager.defaultActivityIcon
    }

    /** 应用图标的位图形式，尺寸为 ICON_SIZE。 */
    fun appIconBitmap(packageContext: Context, packageName: String): Bitmap =
        appIcon(packageContext, packageName).toIconBitmap()

    /**
     * 快捷方式图标：auto.getShortcut(alias) 取到快捷方式对象后，先读 auto.shortcutGetIcon 对应的方法，
     * 再读 auto.shortcutIconField 对应的字段，得到图标字节。
     * 任一步取不到、字节为空或超过上限、解不出尺寸时返回 null，由调用方退回应用图标。
     */
    fun shortcutIcon(loader: ClassLoader, alias: String): Bitmap? {
        val bytes = runCatching {
            val auto = autoMap() ?: return@runCatching null
            val shortcutName = auto.getShortcut ?: return@runCatching null
            val shortcutHelperName = auto.shortcutHelperClass?.let { panelClassName(it) }
                ?: return@runCatching null
            val helperClass = loader.loadClass(shortcutHelperName)
            val helper =
                helpers.helperInstance(helperClass, auto.shortcutSingletonField)
                    ?: return@runCatching null
            val method =
                declaredMethod(helperClass, shortcutName, String::class.java)
                    ?: return@runCatching null
            val instance = runCatching { method.invoke(helper, alias) }.getOrNull()
                ?: return@runCatching null
            var iconBytes: ByteArray? = null
            val getterName = auto.shortcutGetIcon
            if (getterName != null) {
                val getter = declaredMethod(instance.javaClass, getterName)
                if (getter != null && getter.parameterCount == 0 &&
                    getter.returnType == ByteArray::class.java
                ) {
                    iconBytes = runCatching { getter.invoke(instance) as? ByteArray }.getOrNull()
                }
            }
            if (iconBytes == null) {
                val fieldName = auto.shortcutIconField
                if (fieldName != null) {
                    iconBytes = runCatching {
                        findField(instance.javaClass, fieldName)?.get(instance) as? ByteArray
                    }.getOrNull()
                }
            }
            iconBytes
        }.getOrNull() ?: return null
        if (!SidebarToolIconRules.isDecodableSize(bytes.size)) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize =
                SidebarToolIconRules.sampleSize(
                    bounds.outWidth,
                    bounds.outHeight,
                    SidebarEntryProtocol.ICON_SIZE * 2,
                )
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.toIconBitmap()
    }

    /** 分身应用的启动入口：在分身用户里按包名解析到的第一个启动 Activity；包名为空或用户 id 无效时返回 null。 */
    fun cloneActivity(packageName: String, entryUserId: Int): LauncherActivityInfo? {
        if (packageName.isBlank() || !SidebarToolUserIds.isCloneUserId(entryUserId)) return null
        return try {
            context.getSystemService(LauncherApps::class.java)
                ?.getActivityList(
                    packageName,
                    UserHandle.getUserHandleForUid(SidebarToolUserIds.uidOfUserId(entryUserId)),
                )
                ?.firstOrNull()
        } catch (_: RuntimeException) {
            null
        }
    }

    fun launcherIcon(info: LauncherActivityInfo): Bitmap? = try {
        info.getIcon(context.resources.displayMetrics.densityDpi)?.toIconBitmap()
    } catch (_: RuntimeException) {
        null
    }

    /** 让系统在透明底图上绘制分身角标，位置与比例沿用系统徽标规则。 */
    fun cloneBadge(info: LauncherActivityInfo): Bitmap? {
        val size = SidebarEntryProtocol.ICON_SIZE
        val blank = createBitmap(size, size, Bitmap.Config.ARGB_8888).toDrawable(context.resources)
        val badged = try {
            context.packageManager.getUserBadgedIcon(blank, info.user)
        } catch (_: RuntimeException) {
            return null
        }
        if (badged === blank) return null
        return badged.toIconBitmap().takeIf { bitmap ->
            IntArray(size * size)
                .also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
                .any { it ushr 24 != 0 }
        }
    }

    /** 把图标绘制到 ICON_SIZE 见方的位图上。 */
    private fun Drawable.toIconBitmap(): Bitmap = createBitmap(
        SidebarEntryProtocol.ICON_SIZE,
        SidebarEntryProtocol.ICON_SIZE,
        Bitmap.Config.ARGB_8888,
    ).also {
        setBounds(0, 0, it.width, it.height)
        draw(Canvas(it))
    }

    private fun Bitmap.toIconBitmap(): Bitmap = this
}
