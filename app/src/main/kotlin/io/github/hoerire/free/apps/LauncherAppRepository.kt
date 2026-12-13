package io.github.hoerire.free.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import androidx.core.graphics.createBitmap
import io.github.hoerire.free.config.PinnedTarget
import java.text.Collator
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class LauncherAppRepository(private val context: Context) {
    private val worker =
        ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue<Runnable>(1),
            java.util.concurrent.ThreadFactory { task -> Thread(task, THREAD_NAME) },
            ThreadPoolExecutor.DiscardOldestPolicy(),
        )
    private val mutableApps = MutableStateFlow<List<SelectableEntry>>(emptyList())
    private val mutableLoading = MutableStateFlow(false)

    /** 后台刷新期间沿用上次扫描结果，避免应用列表短暂清空。 */
    private var cachedNonLauncherEntries: List<SelectableEntry>? = null
    private var cachedLauncherEntries: List<SelectableEntry> = emptyList()
    val apps: StateFlow<List<SelectableEntry>> = mutableApps.asStateFlow()
    val loading: StateFlow<Boolean> = mutableLoading.asStateFlow()

    private val packageReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = refresh()
        }

    init {
        val filter = IntentFilter()
        for (action in PACKAGE_ACTIONS) filter.addAction(action)
        filter.addDataScheme("package")
        // Application 一直持有 Repository 直到进程结束，所以广播接收器注册一次就够。
        context.registerReceiver(packageReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    }

    /**
     * 重新加载候选应用：桌面图标列表 + 其余全部已安装应用。
     *
     * 桌面图标列表（LauncherApps）只包含有启动图标的应用，而「排除列表」「禁用浮窗」都按
     * 包名匹配——系统组件、预装组件往往没有图标，只扫桌面列表就永远选不到它们
     * （例：「无线耳机」com.oplus.melody）。所以这里把剩余的已安装应用一并列出，
     * 按包名去重，保留先出现的（带启动入口的那条）。
     */
    fun refresh() {
        // 上一次扫描的结果先顶上：首次扫描要重建数百个图标，期间不能只让界面停在空列表。
        cachedNonLauncherEntries?.let { emit(cachedLauncherEntries, it) }
        mutableLoading.value = true
        worker.execute {
            val launcherApps =
                context.getSystemService(LauncherApps::class.java)
                    ?: run {
                        mutableLoading.value = false
                        return@execute
                    }
            val launcherEntries =
                launcherApps
                    .getActivityList(null, Process.myUserHandle())
                    .asSequence()
                    .filterNot { it.componentName.packageName == context.packageName }
                    .mapNotNull(::launcherEntryOf)
                    .toList()
            cachedLauncherEntries = launcherEntries
            // 桌面图标列表之外的应用（系统组件、预装组件、没有图标的包）一并列出。
            val otherEntries =
                nonLauncherEntries(launcherEntries.mapTo(HashSet()) { it.pkg })
                    .also { cachedNonLauncherEntries = it }
            emit(launcherEntries, otherEntries)
            mutableLoading.value = false
        }
    }

    /** 以固定排序规则合成最终列表。 */
    private fun emit(
        launcherEntries: List<SelectableEntry>,
        otherEntries: List<SelectableEntry>,
    ) {
        val collator = Collator.getInstance(Locale.getDefault())
        mutableApps.value =
            (launcherEntries + otherEntries)
                .distinctBy(SelectableEntry::pkg)
                .sortedWith { first, second -> collator.compare(first.title, second.title) }
    }

    /**
     * 非桌面应用条目：桌面图标列表之外的所有已安装应用。
     *
     * 这里**不要求有启动入口**：跨端互联、消息同步这类系统组件本身没有桌面图标，
     * 但会以调用方身份拉起界面；排除列表按包名匹配，必须能选到它们。
     * 没有启动入口的条目只用于「按包名豁免」，不参与菜单可启动应用的挑选。
     *
     * 也**不按系统标记过滤**：ColorOS 有一批预装组件装在 /data/app 里，既没有
     * `FLAG_SYSTEM`、也没有桌面图标（例：「无线耳机」`com.oplus.melody`），
     * 只按系统标记扫会让它们在排除列表里彻底选不到。桌面图标列表里已有的包跳过，
     * 避免重复加载图标。
     */
    private fun nonLauncherEntries(known: Set<String>): List<SelectableEntry> {
        val manager = context.packageManager
        return manager
            .getInstalledApplications(0)
            .asSequence()
            .filter { it.packageName != context.packageName && it.packageName !in known }
            .mapNotNull { info ->
                runCatching {
                    val component = manager.getLaunchIntentForPackage(info.packageName)?.component
                    SelectableEntry(
                        pinned = PinnedTarget.App(info.packageName, component?.className.orEmpty()),
                        pkg = info.packageName,
                        title = manager.getApplicationLabel(info).toString().trim()
                            .ifEmpty { info.packageName },
                        glyph = manager.getApplicationIcon(info).toBitmap(),
                    )
                }.getOrNull()
            }
            .toList()
    }

    /** 桌面条目：图标、标签与组件身份；单个条目失败不影响整次扫描。 */
    private fun launcherEntryOf(info: LauncherActivityInfo): SelectableEntry? =
        runCatching {
            val component = info.componentName
            SelectableEntry(
                title = info.label?.toString()?.trim().orEmpty().ifEmpty { component.packageName },
                glyph = info.getIcon(context.resources.displayMetrics.densityDpi).toBitmap(),
                pkg = component.packageName,
                pinned = PinnedTarget.App(component.packageName, component.className),
            )
        }.getOrNull()

    private fun Drawable.toBitmap(): Bitmap {
        val targetSize = (ICON_CACHE_SIZE_DP * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        if (this is BitmapDrawable && bitmap != null) {
            if (bitmap.width == targetSize && bitmap.height == targetSize) return bitmap
            return Bitmap.createScaledBitmap(bitmap, targetSize, targetSize, true)
        }
        val result = createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        setBounds(0, 0, canvas.width, canvas.height)
        draw(canvas)
        return result
    }

    private companion object {
        const val THREAD_NAME = "Free-AppCatalog"
        const val ICON_CACHE_SIZE_DP = 48f
        val PACKAGE_ACTIONS = arrayOf(
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_CHANGED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED,
        )
    }
}
