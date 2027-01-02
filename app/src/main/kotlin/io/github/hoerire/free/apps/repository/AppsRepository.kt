package io.github.hoerire.free.apps.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.UserHandle
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import io.github.hoerire.free.platform.coloros.sidebar.SidebarEntryProtocol
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.drawable.BitmapDrawable
import android.os.Process
import io.github.hoerire.free.config.PinnedTarget
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.util.Log
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchDispatcher
import io.github.hoerire.free.platform.coloros.sidebar.ToolLaunchPolicy
import io.github.hoerire.free.settings.ModuleRuntime
import android.os.Bundle
import android.os.Parcel
import io.github.hoerire.free.config.PinnedTargetCodec
import java.io.File
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import io.github.hoerire.free.apps.automap.panelClassName
import io.github.hoerire.free.apps.automap.SidebarAutoMapResult
import io.github.hoerire.free.apps.sidebar.SidebarLocalTools

/**
 * 菜单与面板的取项规则。
 *
 * 两条链路共用一个「身份」函数：底角手势菜单按用户排好的钉住顺序去重后截断；
 * 面板先排最近使用、再接全量列表，最后剔除被排除的条目。
 */
internal object AppSelectionPolicy {
    fun <T> radialItems(
        availablePins: List<T>, identity: (T) -> Any, limit: Int,
    ): List<T> =
        availablePins.distinctBy(identity).take(limit)

    fun <T> panelItems(
        recent: List<T>, all: List<T>, excluded: Set<Any>, identity: (T) -> Any,
    ): List<T> {
        val merged = recent + all
        return merged.distinctBy(identity).filterNot { entry -> identity(entry) in excluded }
    }
}

/**
 * 分身的角标。
 *
 * 优先让系统画：`PackageManager.getUserBadgedIcon(空图, 分身用户)` 出来的就是原生那枚
 * 用户角标，位置与比例由系统决定。取不到（没有跨用户权限、或该 ROM 不画角标）时，
 * 自己画一个小圆标，保证「哪个是分身」在界面里仍然可分辨。
 */
internal object CloneBadges {
    fun of(context: Context, userId: Int): Bitmap? {
        if (userId <= 0) return null
        val size = SidebarEntryProtocol.ICON_SIZE
        val blank = createBitmap(size, size, Bitmap.Config.ARGB_8888).toDrawable(context.resources)
        val user = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
        val badged = runCatching { context.packageManager.getUserBadgedIcon(blank, user) }.getOrNull()
        if (badged != null && badged !== blank) {
            val bitmap = badged.toIconBitmap(size)
            if (bitmap.hasVisiblePixels()) return bitmap
        }
        return drawn(size)
    }

    /** 兜底：右下角实心圆 + 白色「分」字。 */
    private fun drawn(size: Int): Bitmap {
        val bitmap = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = size * 0.33f
        val cx = size - radius
        val cy = size - radius
        canvas.drawCircle(
            cx,
            cy,
            radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2F6BFF.toInt() },
        )
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = radius * 1.15f
            textAlign = Paint.Align.CENTER
        }
        val metrics = text.fontMetrics
        canvas.drawText("分", cx, cy - (metrics.ascent + metrics.descent) / 2f, text)
        return bitmap
    }

    private fun Drawable.toIconBitmap(size: Int): Bitmap =
        createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            setBounds(0, 0, it.width, it.height)
            draw(Canvas(it))
        }

    private fun Bitmap.hasVisiblePixels(): Boolean {
        val pixels = IntArray(width * height)
        getPixels(pixels, 0, width, 0, 0, width, height)
        return pixels.any { it ushr 24 != 0 }
    }

    private const val PER_USER_RANGE = 100_000
}

/** 一次只跑一轮；界面重复进入合并，扫描中的包变更则必须在其后重扫。 */
internal class AppCatalogRefresh {
    private var running = false
    private var changed = false
    private val mutableLoading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = mutableLoading.asStateFlow()

    @Synchronized
    fun start(packageChanged: Boolean, restoring: Boolean, hasCache: Boolean): Boolean {
        if (running) {
            if (packageChanged) changed = true
            return false
        }
        if (!packageChanged && restoring && hasCache) return false
        running = true
        mutableLoading.value = true
        return true
    }

    /** 返回 true 时当前结果已过期，保持 loading，仍由原线程执行下一轮。 */
    @Synchronized
    fun finish(publish: () -> Unit): Boolean {
        if (changed) {
            changed = false
            return true
        }
        publish()
        running = false
        mutableLoading.value = false
        return false
    }
}

internal class LauncherAppRepository(private val context: Context) {
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, THREAD_NAME) }
    private val refresh = AppCatalogRefresh()
    // 只保存已完整排序的结果。刷新期间不从两批异步缓存重新拼接旧名单。
    private val mutableApps = MutableStateFlow<List<SelectableEntry>>(emptyList())
    val apps: StateFlow<List<SelectableEntry>> = mutableApps.asStateFlow()
    val loading: StateFlow<Boolean> = refresh.loading

    private val packageReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = requestScan(packageChanged = true)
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
    fun onUiStart(restoring: Boolean) = requestScan(restoring = restoring)

    private fun requestScan(packageChanged: Boolean = false, restoring: Boolean = false) {
        if (!refresh.start(packageChanged, restoring, mutableApps.value.isNotEmpty())) return
        worker.execute {
            while (true) {
                val entries = try {
                    scan()
                } catch (_: RuntimeException) {
                    // 系统目录暂时不可用时保留旧结果；首载也要结束 loading，允许下次重试。
                    null
                }
                val retry = refresh.finish { if (entries != null) mutableApps.value = entries }
                if (!retry) break
            }
        }
    }

    private fun scan(): List<SelectableEntry>? {
        val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return null
        val launcherEntries = launcherApps.getActivityList(null, Process.myUserHandle())
            .asSequence()
            .filterNot { it.componentName.packageName == context.packageName }
            .mapNotNull(::launcherEntryOf)
            .toList()
        val otherEntries = nonLauncherEntries(launcherEntries.mapTo(HashSet()) { it.pkg })
        return sortedEntries(launcherEntries, otherEntries)
    }

    /** 以固定排序规则合成最终列表。 */
    private fun sortedEntries(
        launcherEntries: List<SelectableEntry>,
        otherEntries: List<SelectableEntry>,
    ): List<SelectableEntry> {
        val collator = Collator.getInstance(Locale.getDefault())
        return (launcherEntries + otherEntries)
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

/** `overlay` 是一层与 `glyph` 等大的透明叠图；绘制时不会被图标轮廓裁掉。 */
internal data class SelectableEntry(
    val pinned: PinnedTarget,
    val title: String,
    val pkg: String,
    val glyph: Bitmap,
    val overlay: Bitmap? = null,
)

/**
 * 把结构解析出的宿主平台启动通道（静态 (Intent)→void 方法）接入统一工具启动层。
 *
 * 只在作用域进程加载（[io.github.hoerire.free.settings.HookRuntimeFlag.active]）：
 * 应用进程没有 libxposed API 类，直接加载本类会 NoClassDefFoundError。
 *
 * system_server 里优先交给 [ToolLaunchDispatcher]（补冷启动契约、盖自启动 token、失败回退）；
 * 启动器尚未就绪或明确不接管（例如侧边栏自己的设置页）时，直接退回 packageContext.startActivity，
 * 保证不破坏既有工具。
 */
internal object SidebarAppPlatformHook {
    private const val TAG = "FreeSidebarLocal"

    @Volatile
    private var hooked = false

    fun install(packageContext: Context, loader: ClassLoader, auto: SidebarAutoMapResult?) {
        if (hooked) return
        val module = runCatching { ModuleRuntime.module }.getOrNull() ?: return
        val resolved = auto ?: return
        val platformName = resolved.appPlatformClass?.let { panelClassName(it) } ?: return
        val platformClass = runCatching { loader.loadClass(platformName) }.getOrNull() ?: return
        val launchName = resolved.appPlatformLaunch ?: return
        val method =
            runCatching {
                platformClass.getDeclaredMethod(launchName, Intent::class.java).apply {
                    isAccessible = true
                }
            }.getOrNull() ?: return
        runCatching {
            module
                .hook(method)
                .setId("free.sidebar.appplatform")
                .setExceptionMode(io.github.libxposed.api.XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { hookCall ->
                    val intent = hookCall.getArg(0) as? Intent
                    if (intent != null) {
                        val handled =
                            runCatching {
                                ToolLaunchDispatcher.isReady() &&
                                    ToolLaunchDispatcher.dispatch(ToolLaunchPolicy.Kind.ACTIVITY, intent)
                            }.getOrDefault(false)
                        if (!handled) {
                            logFallback(packageContext, intent)
                        }
                    }
                    null
                }
            hooked = true
            Log.i(TAG, "APP_PLATFORM_HOOKED")
        }.onFailure { Log.w(TAG, "APP_PLATFORM_HOOK_FAILED", it) }
    }

    private fun logFallback(packageContext: Context, intent: Intent) {
        runCatching {
            packageContext.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.w(TAG, "APP_PLATFORM_START_FAILED", it) }
    }
}

/**
 * 侧边栏目录的本地缓存。
 *
 * 目录由本进程直接解析侧边栏 APK 得到（见 [SidebarEntryRepository]），但解析失败或
 * 侧边栏尚未就绪时可能临时取不到；每次读不到就把界面清空，用户会误以为功能失效。
 * 这里把上一次成功读到的条目连同图标落到缓存目录，下次取不到时先用它显示，刷新成功后覆盖。
 *
 * 条目包含 Bitmap，使用系统 Parcel 统一序列化条目和图标。
 */
internal class SidebarCatalogCache(context: android.content.Context) {
    private val file = File(context.filesDir, FILE_NAME)
    private val temp = File(context.filesDir, FILE_NAME + ".tmp")

    fun load(): List<SelectableEntry> {
        if (!file.exists()) return emptyList()
        return try {
            val bytes = file.readBytes()
            val parcel = Parcel.obtain()
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            val bundle = Bundle.CREATOR.createFromParcel(parcel)
            parcel.recycle()
            bundle.classLoader = javaClass.classLoader
            val count = bundle.getInt(KEY_COUNT, 0)
            (0 until count).mapNotNull { index ->
                val target = bundle.getString(KEY_TARGET + index) ?: return@mapNotNull null
                val label = bundle.getString(KEY_LABEL + index) ?: return@mapNotNull null
                val packageName = bundle.getString(KEY_PACKAGE + index) ?: return@mapNotNull null
                val icon = bundle.getParcelable(KEY_ICON + index, android.graphics.Bitmap::class.java)
                    ?: return@mapNotNull null
                val badge = bundle.getParcelable(KEY_BADGE + index, android.graphics.Bitmap::class.java)
                SelectableEntry(
                    pinned = PinnedTargetCodec.decode(target) ?: return@mapNotNull null,
                    title = label,
                    pkg = packageName,
                    glyph = icon,
                    overlay = badge,
                )
            }
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    fun save(entries: List<SelectableEntry>) {
        if (entries.isEmpty()) return
        try {
            val bundle = Bundle()
            bundle.putInt(KEY_COUNT, entries.size)
            entries.forEachIndexed { index, entry ->
                bundle.putString(KEY_TARGET + index, PinnedTargetCodec.encode(entry.pinned))
                bundle.putString(KEY_LABEL + index, entry.title)
                bundle.putString(KEY_PACKAGE + index, entry.pkg)
                bundle.putParcelable(KEY_ICON + index, entry.glyph)
                bundle.putParcelable(KEY_BADGE + index, entry.overlay)
            }
            val parcel = Parcel.obtain()
            bundle.writeToParcel(parcel, 0)
            val bytes = parcel.marshall()
            parcel.recycle()
            temp.writeBytes(bytes)
            temp.renameTo(file)
        } catch (_: RuntimeException) {
            // 缓存仅作兜底：写失败不影响正常读取。
        }
    }

    private companion object {
        const val FILE_NAME = "sidebar_catalog.bin"
        const val KEY_COUNT = "count"
        const val KEY_TARGET = "target"
        const val KEY_LABEL = "label"
        const val KEY_PACKAGE = "package"
        const val KEY_ICON = "icon"
        const val KEY_BADGE = "badge"
    }
}

internal data class SidebarCatalogState(
    val entries: List<SelectableEntry> = emptyList(),
    val status: SidebarCatalogStatus = SidebarCatalogStatus.Idle,
)
internal enum class SidebarCatalogStatus { Idle, Loading, Ready, Unavailable }

/**
 * 侧边栏条目目录，**只在本进程读**。
 *
 * 不走「广播给 system_server 再 bind 侧边栏 `:ui` 服务」的链路：那条链路在部分机型上
 * 绑定必失败、且死 binder 不会自愈。本进程用 DexClassLoader/已安装包的 ClassLoader
 * 打开侧边栏 APK，直接读它的工具表（见 [SidebarLocalTools]）。页面可见时刷新一次即可，
 * 没有超时重试链路。
 */
internal class SidebarEntryRepository(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val cache = SidebarCatalogCache(context)
    // 先用上次成功读到的目录顶上：首帧就不会把已固定的工具显示成"条目已移除"。
    private val mutableState = MutableStateFlow(
        cache.load().let { cached ->
            if (cached.isEmpty()) {
                SidebarCatalogState()
            } else {
                SidebarCatalogState(cached, SidebarCatalogStatus.Ready)
            }
        },
    )
    val state = mutableState.asStateFlow()
    private val local = SidebarLocalTools(context)
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Free-LocalCatalog")
    }

    /** 每次刷新递增；迟到的结果直接丢弃，避免旧结果覆盖新状态。 */
    private var generation = 0
    private val timeout = Runnable { fail() }

    fun refresh() {
        val current = ++generation
        enterLoading()
        // 先撤上一轮的超时再排新的：连续刷新时旧超时会提前到点，把新一轮误判为失败。
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, LOAD_TIMEOUT_MS)
        worker.execute {
            val entries = try {
                local.load()
            } catch (caught: Throwable) {
                // 加载 OEM dex 可能抛 LinkageError/NoClassDefFoundError，按失败处理。
                android.util.Log.w("FreeSidebarCatalog", "SIDEBAR_CATALOG_LOAD_FAILED", caught)
                emptyList()
            }
            if (entries.isEmpty()) {
                android.util.Log.w(
                    "FreeSidebarCatalog",
                    "SIDEBAR_CATALOG_EMPTY_" + (local.lastError ?: "UNKNOWN"),
                )
            }
            if (entries.isNotEmpty()) cache.save(entries)
            handler.post {
                if (current != generation) return@post
                handler.removeCallbacks(timeout)
                mutableState.value = if (entries.isEmpty()) {
                    SidebarCatalogState(mutableState.value.entries, SidebarCatalogStatus.Unavailable)
                } else {
                    SidebarCatalogState(entries, SidebarCatalogStatus.Ready)
                }
            }
        }
    }

    /** 页面离开：丢掉本轮结果，下次进入重新读。 */
    fun cancel() {
        generation++
        handler.removeCallbacks(timeout)
        val state = mutableState.value
        if (state.status != SidebarCatalogStatus.Loading) return
        mutableState.value = state.copy(status = SidebarCatalogStatus.Idle)
    }

    private fun enterLoading() {
        mutableState.value = mutableState.value.copy(status = SidebarCatalogStatus.Loading)
    }

    private fun fail() {
        // 读不到时保留上一次成功的结果，避免固定位的工具/快捷项变成空格。
        if (mutableState.value.entries.isNotEmpty()) {
            mutableState.value = mutableState.value.copy(status = SidebarCatalogStatus.Ready)
            return
        }
        mutableState.value = mutableState.value.copy(status = SidebarCatalogStatus.Unavailable)
    }

    private companion object {
        /** 首次加载侧边栏 dex 需要一两百毫秒；超过这个时间按失败处理，不让界面干等。 */
        const val LOAD_TIMEOUT_MS = 15_000L
    }
}
