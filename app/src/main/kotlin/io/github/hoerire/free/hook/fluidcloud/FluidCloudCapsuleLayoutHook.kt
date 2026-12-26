package io.github.hoerire.free.hook.fluidcloud

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.view.DisplayCutout
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.TextView
import io.github.hoerire.free.bubble.ticker.statusScrollDp
import io.github.hoerire.free.hook.system.StatusBarClockLocator
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleAppearance
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleFade
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleFade.Mask
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleGeometry
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleGeometry.AlignedRow
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleGeometry.Break
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleGeometry.BreakKind
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleGeometry.DrawPasses
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleGeometry.Leaf
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleSizing
import io.github.hoerire.free.logic.fluidcloud.FluidCloudCapsuleText
import io.github.hoerire.free.logic.ticker.StatusBarClockRules
import io.github.hoerire.free.logic.ticker.StatusScrollForeground
import io.github.hoerire.free.runtime.NotificationIconMonoBridge
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 灵动通知胶囊的内容布局：内容连成一行并整体居中，在摄像头挖孔处「跳过去」。
 *
 * ColorOS 17 的原生胶囊页面是「左组 | 摄像头避让区 | 右组」，两组分别贴在避让区两侧、各占胶囊的一半：
 * 图标在最左边，文字在挖孔右边，中间空出避让区那么宽。这里只对本模块发布的胶囊（[publish] 登记过的通知）
 * 改成连续的一行，系统自己的胶囊不在登记表里，不受影响。
 *
 * - **居中的连续内容**：图标与文字紧挨着排成一行（间距 4dp），整行以挖孔为中心摆放在胶囊里，内容短时也一样。
 *   胶囊宽度 = 两侧留白 + 行宽 + 挖孔宽度，不小于原生最小宽度，不超过时钟与电池让出的宽度；
 *   超过时只挤窄文字，交给跑马灯滚动。文字排满可用宽度，右缘一直延伸到胶囊内容区的右缘。
 * - **挖孔处跳过去**：页面根布局（插件自带的 ConstraintLayout）绘制时分两遍（[drawSplit]）：
 *   第一遍只画分段线左边的内容，按原位置；第二遍把分段线右边的内容整体向右挪一段再画一遍，
 *   从挖孔右缘开始。两遍画在同一张画布上，中间空出的正是挖孔的宽度，内容不丢、不被摄像头挡住。
 *   文字滚动时，流到分段线的内容从第一遍里消失，同时从挖孔右缘在第二遍里出现。
 * - **分段线落在字形边界上**：文字不滚动时，分段线对齐到字与字（词与词）之间，不把字切开；
 *   为此整行在胶囊里相应挪动，胶囊加宽同样的两倍（见 [alignedRow]）。
 * - **滚动连续、不切字**：文字滚动时滚动偏移连续变化（不取整到字缝），两遍绘制每帧按当前偏移
 *   重新取分段线：分段阈值是挖孔左缘左边固定的一个横坐标（静止时正好落在字形边界上）；
 *   第一遍画到阈值左边最近的字形边界，第二遍从阈值右边最近的字形边界开始、整体右移
 *   （挖孔右缘 − 阈值）后从挖孔右缘接着画。两遍同速左移、始终按字形边界裁剪，任何一帧都不切字；
 *   正在跨过阈值的那一个字在穿过挖孔期间不画（从挖孔右缘消失，随后从挖孔左侧出现），
 *   其余内容逐帧平滑移动。滚动期间两遍绘制叠上渐隐遮罩：文字视图两端与挖孔两侧的进出边缘
 *   使用与滚动通知相同的渐隐宽度，文字进出可见边界时平滑淡入淡出；静止停留不加遮罩。
 * - **文字视图上的原生跑马灯配套一并停掉**（[calmNativeTicker]）：插件绑定文字时把视图置为
 *   selected 并设 MARQUEE 省略方式，framework 的原生跑马灯随即自己起滚（平台固定每秒 30dp），
 *   与这里的滚动叠加；文字溢出时插件还给视图右缘盖上黑渐变前景层、模板另开横向渐隐边缘，
 *   滚到视图两缘的字被一段段抹黑。页面交还原生时恢复。
 *
 * - **图标与文字差不多高**：图标组的内容实体（应用图标）按主文字视图高度压成正方形，只压不放大；
 *   胶囊外高仍保留图标原始高度，图标与文字在内容高度里垂直居中。只改图标视图的 LayoutParams 宽高，
 *   页面交还原生时恢复，系统原生流体云胶囊不受影响。
 * - **透明无边框外观**：本模块发布的胶囊始终把底板（CapsuleView 的 background）与前景描边
 *   （foreground，即边框）透明度调为 0；文字与模块生成的单色字形图标跟随状态栏前景色在亮色页面变黑、
 *   深色页面保持白色，跟随系统的原色图标保留插件原色、不套前景滤镜
 *   （见 [syncPageForeground]），间距、挖孔两侧分段绘制、滚动都不变，系统原生胶囊保持原样。
 *   页面交还原生、胶囊视图被回收给系统胶囊或插件重连时恢复原透明度（见 [syncCapsuleBackground]）
 *   与原前景色（见 [restorePageForeground]）。
 *
 * 实现分两步，都在钩子里完成，不改插件的布局文件与约束（插件的 ConstraintLayout 经 R8 混淆，
 * 布局参数字段已改名，按字段名改约束不可靠）：
 * 1. 接管页面根布局的测量与摆放（[measure]、[layout]，钩子挂在 [FluidCloudCapsuleSizingHook]）：
 *    图标紧贴文字排成一行，避让区不占宽度；
 * 2. 接管页面根布局的绘制（[drawSplit]）：整行内容按挖孔左缘分成两遍画，图标与文字一视同仁，
 *    不依赖各个文字视图自己的绘制方法，也不改它们的内边距。
 *
 * 胶囊本身的位置仍由系统决定（居中在摄像头上），这里不平移胶囊。所有入口都不向宿主抛异常；
 * 个别页面排不出本模块的排法（取不到可信的挖孔位置、识别不出页面结构、测量或绘制失败）时，
 * 只记一条 warn（FLUID_CAPSULE_LAYOUT_FALLBACK_原因）并交回宿主原生测量、摆放与绘制继续显示，
 * 绝不因此收回或不发布胶囊（见 [fallback]）。
 */
internal object FluidCloudCapsuleLayoutHook {
    /**
     * 本模块发布的胶囊：通知 key → 这一条登记的胶囊文字与图标是否单色字形。
     *
     * [Owned.text] 为 null 只表示原生另有安排、没有由本模块整理的文字（应用自己指定了短文本，或显示实时计时）；
     * 这一条仍然是本模块发布的胶囊：同样排成居中的一行、同样受宽度钳位，与其它本模块胶囊没有区别。
     * [Owned.monochromeIcon] 来自发布时的图标样式：只有它为真（图标是模块生成的单色字形）时，
     * 前景自适应才给图标套状态栏前景色滤镜；跟随系统的原色图标必须保留原色。
     */
    private val owned = LinkedHashMap<String, Owned>()

    /** 一条已登记的本模块胶囊：胶囊文字（可为 null）与图标是否单色字形。 */
    private class Owned(
        val text: FluidCloudCapsuleText.CapsuleText?,
        val monochromeIcon: Boolean,
    )

    /** 已调成透明无边框外观的本模块胶囊：胶囊视图 → 原背景、边框与原透明度。只在主线程读写。 */
    private val transparentCapsules = WeakHashMap<View, BackgroundState>()

    /** 状态栏时钟的缓存（按窗口根视图）：用来取状态栏前景色，与滚动通知同一条取色规则。只在主线程读写。 */
    private var clockRoot: WeakReference<View>? = null
    private var clockView: WeakReference<TextView>? = null

    /** 时钟未找到的负缓存：同窗口下到时间前不再每帧重查视图树。只在主线程读写。 */
    private var clockMissing: Boolean = false
    private var clockNextSearchAt: Long = 0L

    /** 与滚动通知一致的样式色缓存：时钟取不到时作为次要来源，避免退回到不准确的夜间模式猜测。只在主线程读写。 */
    private var foregroundStyleColor: Int = StatusScrollForeground.UNSET

    /** 已识别的胶囊页面：页面根布局 → 页面。只在主线程读写。 */
    private val pages = WeakHashMap<View, Page>()

    /** 是否有「已注销、仍挂在窗口上」的页面（见 [unpublish]）；没有时查询不必遍历页面表。 */
    @Volatile
    private var anyRetired: Boolean = false

    /** 是否有按本模块排法摆好的页面；没有时绘制钩子直接执行原生绘制，不查页面表。 */
    @Volatile
    private var anyManual: Boolean = false

    /** 每个页面根布局上一次记录过的排法，用来去重状态日志。只在主线程读写。 */
    private val reported = WeakHashMap<View, IntArray>()

    /** 每个页面根布局上一次记录过的分段绘制范围，用来去重绘制日志。只在主线程读写。 */
    private val reportedPasses = WeakHashMap<View, IntArray>()

    /** 每个页面根布局已经报告过的退回原生排法原因，同一个页面同一个原因只报告一次。只在主线程读写。 */
    private val reportedReasons = WeakHashMap<View, String>()

    /** 停掉原生跑马灯的方法（TextView.stopMarquee，protected，沿类链查找），按视图类缓存；主线程读写。 */
    private val stopMarqueeMethods = HashMap<Class<*>, Method?>()

    /** 胶囊视图取出「当前视图项」的方法，按胶囊视图的类缓存。 */
    private val viewItemMethods = ConcurrentHashMap<String, Method>()

    /** 视图项里的通知 key 字段，按视图项的类缓存。 */
    private val keyFields = ConcurrentHashMap<String, Field>()

    /** 页面根布局取自身最小宽度的方法（插件 ConstraintLayout 的 getMinWidth），按类名缓存。 */
    private val minWidthMethods = ConcurrentHashMap<String, Method>()

    /** 没有 getMinWidth 的根布局类，按类名记录，不再重复查找。 */
    private val noMinWidth = ConcurrentHashMap.newKeySet<String>()

    /** 插件资源 id：同一份插件资源只解析一次。 */
    @Volatile
    private var ids: Ids? = null

    /**
     * 已收回的胶囊退场结束时的回调（主线程）：参数是通知 key。
     * 页面脱离窗口（退场动画播完、系统移除胶囊视图）时触发，每个页面只触发一次。
     */
    @Volatile
    var onCapsuleGone: ((key: String) -> Unit)? = null

    /** 视图在窗口里的位置，逐次计算时复用。 */
    private val location = IntArray(2)

    /** View 设置测量结果的方法（受保护的成员，经反射调用）。 */
    private val setMeasuredDimension: Method? =
        runCatching {
            View::class.java
                .getDeclaredMethod(
                    "setMeasuredDimension",
                    Int::class.javaPrimitiveType!!,
                    Int::class.javaPrimitiveType!!,
                )
                .apply { isAccessible = true }
        }.getOrNull()

    /**
     * ViewGroup 的 dispatchDraw(Canvas)（受保护的成员，经反射调用）：页面分两遍绘制时用它画出全部子视图。
     *
     * 注意：反射调用它时会再次进入挂在 dispatchDraw 上的分段绘制钩子（插件类覆写了这个方法），
     * 由 [drawingSplit] 做重入保护，见 [drawSplit]。
     */
    private val groupDispatchDraw: Method? =
        runCatching {
            ViewGroup::class.java
                .getDeclaredMethod("dispatchDraw", Canvas::class.java)
                .apply { isAccessible = true }
        }.getOrNull()

    /**
     * 正在执行分段绘制的页面根布局。
     *
     * 分段绘制要画出全部子视图，用的是反射调用 dispatchDraw；而 dispatchDraw 上挂着分段绘制钩子本身，
     * 反射调用会再次进入钩子。钩子看到「这个页面正在分段绘制」就直接执行原生绘制、不再分段，
     * 这样两遍绘制各自只画一次，不会无限递归（递归会让主线程卡死，系统界面被结束）。
     * 绘制只发生在主线程，单个引用即可。
     */
    @Volatile
    private var drawingSplit: View? = null

    /** 渐隐遮罩画笔：只经 DST_IN 把遮罩的透明度乘到已经画好的文字层上。 */
    private val fadePaint: Paint by lazy {
        Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    }

    /** 是否有按本模块排法摆好的页面。供绘制钩子在查页面表之前快速判断。 */
    fun hasManualPages(): Boolean = anyManual

    /** 同步「是否有按本模块排法摆好的页面」。只在主线程调用。 */
    private fun refreshManual() {
        anyManual = pages.values.any { it.manual }
    }

    /** 插件（重新）连接：上一个插件的胶囊连同反射缓存、资源 id 一并作废。 */
    fun onPluginConnected() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            restoreAllCapsuleBackgrounds()
            for (pageRoot in pages.keys.toList()) {
                release(pageRoot)
            }
            pages.clear()
            anyRetired = false
            refreshManual()
        }
        synchronized(owned) { owned.clear() }
        // 插件重新加载后类是新的，上一个插件类加载器里取到的方法与字段不能再沿用。
        viewItemMethods.clear()
        keyFields.clear()
        minWidthMethods.clear()
        noMinWidth.clear()
        ids = null
    }

    /**
     * 登记一条本模块发布的胶囊。
     *
     * 本模块的胶囊一律居中：有没有由本模块整理的文字都排成居中的连续一行，也都受宽度钳位。
     *
     * @param text 这一条的胶囊文字；为 null 表示原生另有安排（应用自己指定了短文本，或显示实时计时），
     *   没有由本模块整理的文字。它仍是本模块发布的胶囊，[isModuleCapsule] 同样返回 true。
     * @param monochromeIcon 这一条的图标是否为模块生成的单色字形（透明底 + 单色字形）；
     *   只有为真时前景自适应才给图标套状态栏前景色滤镜，跟随系统的原色图标传 false。
     */
    fun publish(
        key: String?,
        text: FluidCloudCapsuleText.CapsuleText?,
        monochromeIcon: Boolean = false,
    ) {
        if (key == null) return
        val evicted = ArrayList<String>(1)
        synchronized(owned) {
            owned[key] = Owned(text, monochromeIcon)
            while (owned.size > OWNED_LIMIT) {
                // 被淘汰的条目如果还有胶囊在显示，与通知离开同样处理：页面沿用注销前的排法到离开窗口为止。
                val earliest = owned.keys.first()
                owned.remove(earliest)
                evicted += earliest
            }
        }
        evicted.forEach(::retirePagesOf)
    }

    /**
     * 这条胶囊不再由本模块发布：把 [key] 从登记表移除。
     *
     * 登记表立即生效：之后系统为同一个通知 key 显示自己的胶囊，不会被当成本模块的。
     * 它的胶囊页面不会立刻改动：收回的通知发出后原生侧还有一段退场动画，胶囊在这期间仍然可见，
     * 这时交还原生排法会让内容在退场途中跳动。所以页面先保持原样，
     * 等它脱离窗口（退场结束、原生移除胶囊视图）再恢复，见 [retirePagesOf]。
     * key 为 null 或没有登记过时不做任何事。
     */
    fun unpublish(key: String?) {
        if (key == null) return
        // 登记值可以为 null（通知自带短文本或实时计时的胶囊），所以按「是否有这个 key」判断，不能看取出的值。
        val removed = synchronized(owned) { owned.containsKey(key).also { owned.remove(key) } }
        if (!removed) return
        retirePagesOf(key)
        ModuleLog.debug { "FLUID_CAPSULE_LAYOUT_UNPUBLISH" }
    }

    /** 登记表里是否还有本模块发布的胶囊（胶囊显示/退场期间为真，通知离开并注销后为假）。 */
    fun hasPublishedCapsules(): Boolean = synchronized(owned) { owned.isNotEmpty() }

    /**
     * 这条胶囊是否由本模块发布。
     *
     * 只看登记表：通知一离开（[unpublish]）就不再算。原生自带短文本或实时计时的胶囊同样是本模块发布的。
     */
    fun isModuleCapsule(capsuleView: View): Boolean {
        val key = keyOf(capsuleView) ?: return false
        return synchronized(owned) { owned.containsKey(key) }
    }

    /**
     * 这条胶囊此刻是否仍按本模块的方式显示：登记表里有它，或者它的页面已经注销、但还挂在窗口上
     * （退场动画期间沿用注销前的排法，见 [unpublish]）。
     *
     * 只读、宽度限幅用这个判断：胶囊从出现到真正离开窗口，表现保持一致，
     * 不会在退场途中变回可点击或变宽。
     */
    fun isShownByModule(capsuleView: View): Boolean {
        if (isModuleCapsule(capsuleView)) return true
        if (!anyRetired || Looper.myLooper() != Looper.getMainLooper()) return false
        return pages.entries.any { (pageRoot, page) -> page.retired && pageRoot.parent?.parent === capsuleView }
    }

    // ---- 透明无边框外观：只改本模块胶囊的底板与边框 ----------------------------------------------

    /**
     * 让胶囊底板与边框保持透明无边框外观，或在本模块胶囊视图被回收给系统胶囊时恢复原样。
     *
     * 只处理本模块发布的胶囊（[isShownByModule]）：系统原生胶囊不改；
     * 本模块胶囊被回收去显示系统胶囊时，会在这里把背景与边框恢复成原透明度。
     * 只调 background 与 foreground 两个 drawable 的 alpha：背景透明、前景描边（边框）透明去掉；
     * 形状、圆角轮廓（clipToOutline）与内容都不变，因此图标、文字、间距、挖孔两侧分段绘制、滚动、只读、
     * 时钟避让与系统胶囊顶替都不受影响。只调 alpha 不触发重新测量，可在 onMeasure 钩子里调用。
     */
    fun syncCapsuleBackground(capsuleView: View) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val state = transparentCapsules[capsuleView]
        val module = isShownByModule(capsuleView)
        val current = capsuleView.background
        val currentForeground = capsuleView.foreground
        if (FluidCloudCapsuleAppearance.shouldUseTransparentBackground(module)) {
            if (current == null) {
                if (state != null) {
                    restoreDrawableAlpha(state)
                    transparentCapsules.remove(capsuleView)
                }
                return
            }
            if (state != null && state.drawable === current && state.foreground === currentForeground) {
                val target = FluidCloudCapsuleAppearance.backgroundAlpha(module, state.originalAlpha)
                if (current.alpha != target) {
                    runCatching { current.alpha = target }
                        .onFailure {
                            ModuleLog.debug("FLUID_CAPSULE_BACKGROUND_TRANSPARENT_FAILED", it) { "alpha" }
                        }
                }
                currentForeground?.let { foreground ->
                    val borderTarget =
                        FluidCloudCapsuleAppearance.borderAlpha(module, state.foregroundAlpha)
                    if (foreground.alpha != borderTarget) {
                        runCatching { foreground.alpha = borderTarget }
                            .onFailure {
                                ModuleLog.debug("FLUID_CAPSULE_BACKGROUND_TRANSPARENT_FAILED", it) { "border" }
                            }
                    }
                }
                return
            }
            if (state != null) restoreDrawableAlpha(state)
            val originalAlpha = FluidCloudCapsuleAppearance.restoredAlpha(current.alpha)
            val borderOriginal = currentForeground?.let { FluidCloudCapsuleAppearance.restoredAlpha(it.alpha) }
            val target = FluidCloudCapsuleAppearance.backgroundAlpha(module, originalAlpha)
            val applied =
                runCatching {
                    current.mutate()
                    current.alpha = target
                }.onFailure {
                    ModuleLog.debug("FLUID_CAPSULE_BACKGROUND_TRANSPARENT_FAILED", it) { "alpha" }
                }.isSuccess
            if (!applied) return
            if (currentForeground != null && borderOriginal != null) {
                runCatching {
                    currentForeground.mutate()
                    currentForeground.alpha =
                        FluidCloudCapsuleAppearance.borderAlpha(module, borderOriginal)
                }.onFailure {
                    ModuleLog.debug("FLUID_CAPSULE_BACKGROUND_TRANSPARENT_FAILED", it) { "border" }
                }
            }
            transparentCapsules[capsuleView] =
                BackgroundState(current, originalAlpha, currentForeground, borderOriginal ?: 255)
            ModuleLog.debug { "FLUID_CAPSULE_BACKGROUND_TRANSPARENT" }
            return
        }
        if (state == null) return
        restoreDrawableAlpha(state)
        transparentCapsules.remove(capsuleView)
        ModuleLog.debug { "FLUID_CAPSULE_BACKGROUND_RESTORED" }
    }

    /** 恢复被改成透明的背景与边框 drawable 的原透明度。 */
    private fun restoreDrawableAlpha(state: BackgroundState) {
        runCatching {
            state.drawable.alpha = FluidCloudCapsuleAppearance.restoredAlpha(state.originalAlpha)
        }.onFailure {
            ModuleLog.debug("FLUID_CAPSULE_BACKGROUND_RESTORE_FAILED", it) { "alpha" }
        }
        state.foreground?.let { foreground ->
            runCatching {
                foreground.alpha = FluidCloudCapsuleAppearance.restoredAlpha(state.foregroundAlpha)
            }.onFailure {
                ModuleLog.debug("FLUID_CAPSULE_BACKGROUND_RESTORE_FAILED", it) { "border" }
            }
        }
    }

    /** 恢复某个胶囊视图被改过的背景与边框并忘掉记录。只在主线程调用。 */
    private fun restoreCapsuleBackground(capsuleView: View) {
        val state = transparentCapsules.remove(capsuleView) ?: return
        restoreDrawableAlpha(state)
    }

    /** 插件重新连接：恢复并忘掉旧插件胶囊的背景记录（旧视图随插件一起作废）。只在主线程调用。 */
    private fun restoreAllCapsuleBackgrounds() {
        for (state in transparentCapsules.values) {
            restoreDrawableAlpha(state)
        }
        transparentCapsules.clear()
    }

    /**
     * 胶囊居中时的宽度上限（像素）：左右两半各自不越过时钟与电池，上限是较小一侧可用宽度的两倍。
     *
     * 胶囊中心取挖孔中心（窗口 insets 的挖孔包围矩形中点）：胶囊由系统居中在挖孔上，
     * 挖孔是几何的锚点，不随容器在切换（顶替）期间的瞬时布局漂移；挖孔取不到时沿用容器当前的中心。
     * 两半的可用宽度都由 [FluidCloudCapsuleSizing.resolve] 得出；
     * 容器还没布局过、或任一侧没有可用空间时返回 null，由调用方沿用原有的宽度规则。
     */
    fun centeredWidthLimit(capsuleView: View, clockRight: Int, capsuleRight: Int, margin: Int): Int? {
        val container = capsuleView.parent as? View ?: return null
        if (container.width <= 0) return null
        val center = holeCenterOf(capsuleView) ?: run {
            container.getLocationInWindow(location)
            location[0] + container.width / 2
        }
        val left = FluidCloudCapsuleSizing.resolve(UNBOUNDED, clockRight, center, 0, margin).capsuleWidth
        val right = FluidCloudCapsuleSizing.resolve(UNBOUNDED, center, capsuleRight, 0, margin).capsuleWidth
        // 胶囊本体与 clockRight 保持 margin 间距即可；避让区宽度由占位钩子按分钟区右缘单独限幅。
        val half = min(left, right)
        return if (half > 0) half * 2 else null
    }

    /**
     * 挖孔中心在窗口里的横坐标：窗口 insets 的挖孔上缘包围矩形的中点（与 [cutoutRect] 同源，
     * 这里只需要横坐标）。窗口没有挖孔或取不到时为 null。
     */
    private fun holeCenterOf(view: View): Int? =
        runCatching {
            val rect = view.rootView.rootWindowInsets?.displayCutout?.boundingRectTop
            if (rect == null || rect.isEmpty) null else (rect.left + rect.right) / 2
        }.getOrNull()

    /**
     * 文字视图所在的本模块胶囊的通知 key：从它向上找得到胶囊视图（CapsuleView）、而这个胶囊由本模块发布时返回 key。
     * 不依赖胶囊页面是否已经排好：原生绑定文字时页面还没有测量，所以只看登记表。
     * 不在本模块发布的胶囊里时为 null。
     */
    fun keyOfCapsuleContaining(view: View): String? {
        val capsuleView = capsuleViewOf(view) ?: return null
        val key = keyOf(capsuleView) ?: return null
        return if (synchronized(owned) { owned.containsKey(key) }) key else null
    }

    /**
     * 本模块为这条胶囊发布的整行文字（写入 android.shortCriticalText 的那一段）。
     *
     * 跑马灯钩子用它核对文字视图上绑定的文字是不是本次发布的：插件在后台线程重建页面，
     * 重新绑定落后于发布，量到旧文字的布局就起滚会让长消息不滚（见 FluidCloudCapsuleMarqueeHook）。
     * 没有登记（key 为 null）或原生另有安排（应用自带短文本、实时计时）时为 null。
     */
    fun publishedTextOf(key: String): String? = synchronized(owned) { owned[key]?.text?.body }

    /** 文字视图所在的、已按本模块排法摆好的页面根布局；沿父链向上第一个在页面表里的祖先，找不到为 null。 */
    fun pageRootOf(text: View): View? {
        var current: View = text
        while (true) {
            val parent = current.parent as? View ?: return null
            if (pages.containsKey(parent)) return parent
            current = parent
        }
    }

    // ---- 居中的连续内容：测量 --------------------------------------------------------------------

    /**
     * 胶囊页面根布局的测量：本模块发布的胶囊在这里量成居中的连续内容。
     *
     * 根布局的宽度 = 两侧留白 + 图标 + 间距 + 文字 + 挖孔宽度（分段线落在字缝上时再加宽，见 [alignedRow]），
     * 不小于原生给根布局的最小宽度，不超过父布局给的上限。放不下时先保证图标，再把剩下的宽度给文字，
     * 被挤窄的只有文字（交给跑马灯）。
     *
     * @return 是否已由本方法完成测量；为 false 时调用方应执行原生测量
     *   （系统自己的胶囊、胶囊里不是页面的其它布局、无法按本模块排法显示的页面）。
     */
    fun measure(pageRoot: View, widthSpec: Int, heightSpec: Int): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        val setDimension = setMeasuredDimension ?: return false
        val page = pageOf(pageRoot) ?: return false
        val wasManual = page.manual
        val handled =
            runCatching { measurePage(page, pageRoot, widthSpec, heightSpec, setDimension) }
                .onFailure { fallback(page, "MEASURE_FAILED", it) }
                .getOrDefault(false)
        refreshManual()
        if (wasManual && !page.manual) redrawNatively(pageRoot)
        runCatching { syncPageForeground(page, pageRoot) }
            .onFailure { ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_SYNC_FAILED", it) { "measure" } }
        return handled
    }

    private fun measurePage(page: Page, root: View, widthSpec: Int, heightSpec: Int, setDimension: Method): Boolean {
        val left = page.left.get() ?: return false
        val right = page.right.get() ?: return false
        page.manual = false
        page.drawn = false
        val padStart = root.paddingLeft
        val padEnd = root.paddingRight
        val padTop = root.paddingTop
        val padBottom = root.paddingBottom
        val widthMode = View.MeasureSpec.getMode(widthSpec)
        val widthSize = View.MeasureSpec.getSize(widthSpec)
        val heightMode = View.MeasureSpec.getMode(heightSpec)
        val heightSize = View.MeasureSpec.getSize(heightSpec)

        // 两组都按「不超过根布局的内容高度」量，摆放时在内容高度里垂直居中。
        val boundHeight = heightMode != View.MeasureSpec.UNSPECIFIED
        val innerHeight = if (boundHeight) (heightSize - padTop - padBottom).coerceAtLeast(0) else 0
        val childHeightSpec =
            View.MeasureSpec.makeMeasureSpec(
                innerHeight,
                if (boundHeight) View.MeasureSpec.AT_MOST else View.MeasureSpec.UNSPECIFIED,
            )
        val available =
            if (widthMode == View.MeasureSpec.UNSPECIFIED) null else (widthSize - padStart - padEnd).coerceAtLeast(0)

        // 挖孔：取不到可信的位置时退回宿主原生的测量与摆放继续显示（本模块的居中排法需要挖孔位置）。
        val hole = cutoutRect(root)
        if (hole == null) {
            fallback(page, "CUTOUT", null)
            return false
        }
        val minimumWidth = minimumWidthOf(root)
        // 胶囊上下都不与挖孔重叠，或者挖孔不在这条胶囊的内容区上（挖孔在屏幕别处）：内容不需要让开挖孔。
        var holeWidth = 0
        if (overlapsVertically(root, hole)) {
            val offset = holeOffset(root, hole)
            val holeRelLeft = offset - hole.width() / 2
            val holeRelRight = holeRelLeft + hole.width()
            val half = minimumWidth / 2
            val beside = holeRelRight <= -half + padStart || holeRelLeft >= half - padEnd
            if (!beside) holeWidth = hole.width()
        }

        // 两组的自然宽度（不被挤窄时的宽度）：上限取窗口宽度，胶囊不会比窗口还宽。
        // 先量文字组得到主文字视图高度，再把图标压到与文字差不多高，最后量图标组。
        val naturalLimit = root.rootView.width.takeIf { it > 0 } ?: NATURAL_LIMIT
        val naturalRight = measureGroup(right, naturalLimit, childHeightSpec)
        // 文字实体按主文字视图解析（模板的文字组里不止一个可见叶子——空置的标题行也是叶子），
        // 与滚动钩子驱动的是同一个视图，测得的宽度才是分段对齐用的那一行。
        val rightText = mainTextOf(right)
        fitIconHeight(page, root, left, rightText)
        val naturalLeft = measureGroup(left, naturalLimit, childHeightSpec)
        if (naturalLeft <= 0 && naturalRight <= 0) return false

        // 一行 = 图标 + 间距 + 文字，按两组里实体的宽度计；组里自带的留白叠在间距上，不占宽度。
        val gap = iconTextGap(root)
        val naturalIcon = inkWidth(inkLeaf(left), naturalLeft)
        val naturalText = inkWidth(rightText, naturalRight)
        val leftMargin = margins(left)
        val rightMargin = margins(right)
        // 一行里挖孔先占掉屏幕上的一个挖孔宽度，其余才分给图标、间距与文字。
        val room = available?.let { (it - holeWidth - leftMargin - rightMargin).coerceAtLeast(0) }
        val plan = FluidCloudCapsuleGeometry.row(iconWidth = naturalIcon + gap, textWidth = naturalText, available = room)
        val icon = (plan.iconWidth - gap).coerceAtLeast(0)
        val leftWidth = measureWithin(left, (naturalLeft - naturalIcon) + icon, childHeightSpec, naturalLeft)
        val rightWidth = measureWithin(right, (naturalRight - naturalText) + plan.textWidth, childHeightSpec, naturalRight)
        val iconWidth = inkWidth(inkLeaf(left), leftWidth)
        val textWidth = inkWidth(rightText, rightWidth)
        val rowWidth = iconWidth + gap + textWidth
        // 文字在组内的横坐标还不知道时，先按组内的全部留白都排在文字前面估算。
        if (page.rightInset < 0) page.rightInset = (naturalRight - naturalText).coerceAtLeast(0)

        val base = FluidCloudCapsuleGeometry.capsuleWidth(rowWidth, holeWidth, padStart, padEnd) + leftMargin + rightMargin
        // 静止停留（文字放得下）与滚动（文字被挤窄、停留期间从文字开头显示）都让分段线落在字缝上：
        // 停留期间由这里的行对齐保证；滚动期间由绘制钩子按当前偏移动态取字形边界保证；加宽后的胶囊不得超过可用宽度。
        val aligned =
            if (holeWidth <= 0 || rightText == null) {
                null
            } else {
                alignedRow(
                    text = rightText,
                    textX = iconWidth + gap,
                    rowWidth = rowWidth,
                    maxExtraWidth = available?.let { (it - base).coerceAtLeast(0) } ?: Int.MAX_VALUE,
                )
            }
        val contentWidth = base + (aligned?.extraWidth ?: 0)
        val width =
            when (widthMode) {
                View.MeasureSpec.EXACTLY -> widthSize
                View.MeasureSpec.AT_MOST -> FluidCloudCapsuleGeometry.measuredSize(contentWidth, minimumWidth, widthSize)
                else -> FluidCloudCapsuleGeometry.measuredSize(contentWidth, minimumWidth, null)
            }
        // 挖孔左缘在根布局里的位置，它同时是绘制时的分段线。挖孔只压住内容区的一部分（胶囊没有以挖孔为中心）时
        // 本模块排法排不下：退回宿主原生的测量与摆放继续显示，不收回胶囊。
        val splitX = (width - holeWidth) / 2 + holeOffset(root, hole)
        if (holeWidth > 0 && (splitX < padStart || splitX + holeWidth > width - padEnd)) {
            fallback(page, "CUTOUT_POSITION", null)
            return false
        }

        val contentHeight = max(groupHeight(left), groupHeight(right))
        // 图标压小后胶囊外高保持原样：内容高度下限取图标原始高度加页面上下留白。
        val minimumHeight =
            max(
                max(root.minimumHeight, root.background?.minimumHeight ?: 0),
                FluidCloudCapsuleGeometry.preservedHeightPx(padTop, padBottom, page.iconOriginalHeight),
            )
        val neededHeight = padTop + contentHeight + padBottom
        val height =
            when (heightMode) {
                View.MeasureSpec.EXACTLY -> heightSize
                View.MeasureSpec.AT_MOST -> FluidCloudCapsuleGeometry.measuredSize(neededHeight, minimumHeight, heightSize)
                else -> FluidCloudCapsuleGeometry.measuredSize(neededHeight, minimumHeight, null)
            }
        val childState = View.combineMeasuredStates(left.measuredState, right.measuredState)
        val widthState = childState and View.MEASURED_STATE_MASK
        val heightState = (childState and View.MEASURED_STATE_MASK) shl View.MEASURED_HEIGHT_STATE_SHIFT
        setDimension.invoke(root, width or widthState, height or heightState)

        page.holeWidth = holeWidth
        page.splitX = if (holeWidth > 0) splitX else 0
        page.rowWidth = rowWidth
        page.gap = gap
        // 分段线落在字缝上时的位置（行内横坐标）；不对齐时为 -1，摆放时行以挖孔为中心并避开图标。
        page.splitInRow = aligned?.split ?: -1
        page.leaves =
            listOf(
                Leaf(start = 0, end = iconWidth, text = inkLeaf(left) is TextView),
                Leaf(start = iconWidth, end = rowWidth, text = true),
            )
        page.manual = true
        return true
    }

    /** 量一组：不超过 [limit]、不可见的组不量并按 0 宽计。返回量得的宽度。 */
    private fun measureGroup(group: View, limit: Int, heightSpec: Int): Int {
        if (group.visibility == View.GONE) return 0
        group.measure(View.MeasureSpec.makeMeasureSpec(limit.coerceAtLeast(0), View.MeasureSpec.AT_MOST), heightSpec)
        return group.measuredWidth
    }

    /** 一组已经按自然宽度量过：上限不比自然宽度小就不重量，否则按上限重量。返回量得的宽度。 */
    private fun measureWithin(group: View, limit: Int, heightSpec: Int, naturalWidth: Int): Int {
        if (group.visibility == View.GONE) return 0
        if (limit >= naturalWidth) return naturalWidth
        return measureGroup(group, limit, heightSpec)
    }

    /** 图标与文字之间的间距（像素）。 */
    private fun iconTextGap(root: View): Int =
        (FluidCloudCapsuleGeometry.ICON_TEXT_GAP_DP * root.resources.displayMetrics.density).roundToInt()

    /**
     * 页面左组里的应用图标视图：优先按插件模板 id img_primary 查找（在左组内），
     * 找不到时退回左组唯一的内容实体。
     */
    private fun iconViewOf(root: View, left: View): View? {
        val id = ids(root)?.iconPrimary ?: 0
        if (id != 0) {
            left.findViewById<View>(id)?.let { if (it.visibility == View.VISIBLE) return it }
        }
        return inkLeaf(left)
    }

    /**
     * 把图标压到与文字差不多高：图标正方形边长取文字视图高度与图标原始边长的较小者（只压不放大）。
     *
     * 只改图标视图 LayoutParams 的宽高字段，不调用 requestLayout / setLayoutParams：
     * 页面根布局的测量由这里接管，随后量左组时 ConstraintLayout 直接按新尺寸测量图标。
     * 原始宽高记在页面上，页面交还原生时由 [restoreIcon] 恢复，系统原生胶囊不受影响。
     */
    private fun fitIconHeight(page: Page, root: View, left: View, text: TextView?) {
        val icon = iconViewOf(root, left) ?: return
        if (page.resizedIcon?.get() !== icon) {
            restoreIcon(page)
            val lp = icon.layoutParams ?: return
            if (lp.width <= 0 || lp.height <= 0) return
            page.resizedIcon = WeakReference(icon)
            page.iconOriginalWidth = lp.width
            page.iconOriginalHeight = lp.height
        }
        val lp = icon.layoutParams ?: return
        val originalSide = min(page.iconOriginalWidth, page.iconOriginalHeight)
        val side = FluidCloudCapsuleGeometry.iconSidePx(originalSide, text?.measuredHeight ?: 0)
        if (side <= 0) return
        if (lp.width != side || lp.height != side) {
            lp.width = side
            lp.height = side
        }
    }

    /** 页面交还原生：把被压小的图标视图恢复成插件原始宽高。 */
    private fun restoreIcon(page: Page) {
        val icon = page.resizedIcon?.get() ?: return
        page.resizedIcon = null
        val lp = icon.layoutParams ?: return
        if (page.iconOriginalWidth > 0 && page.iconOriginalHeight > 0) {
            lp.width = page.iconOriginalWidth
            lp.height = page.iconOriginalHeight
        }
    }

    /** 组里唯一可见的内容实体：图标组里是图标，文字组里是文字。没有内容实体，或者不止一个时为 null。 */
    private fun inkLeaf(group: View): View? {
        var found: View? = null
        var count = 0
        findLeaves(group) { leaf ->
            count++
            if (found == null) found = leaf
        }
        return if (count == 1) found else null
    }

    /**
     * 找出 [view] 子树里可见的内容实体（[FluidCloudCapsuleGeometry.isInkLeaf]）：
     * 不进入不可见节点，有可见子节点的容器不算实体，测量宽高为 0 的空占位容器（如未使用的 fl_title）也不算。
     */
    private fun findLeaves(view: View, found: (View) -> Unit) {
        if (view.visibility != View.VISIBLE) return
        var visibleChildren = 0
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                val child = view.getChildAt(index)
                if (child.visibility != View.VISIBLE) continue
                visibleChildren++
                findLeaves(child, found)
            }
        }
        if (FluidCloudCapsuleGeometry.isInkLeaf(
                visible = true,
                hasVisibleChildren = visibleChildren > 0,
                measuredWidth = view.measuredWidth,
                measuredHeight = view.measuredHeight,
            )
        ) {
            found(view)
        }
    }

    /**
     * 组里实体的宽度：实体自身准确到可见内容（文字视图去掉 compound 左右内边距，
     * 图标等其它视图去掉左右内边距）；组里没有唯一实体时退回整组宽度。
     */
    private fun inkWidth(leaf: View?, groupWidth: Int): Int =
        when {
            leaf == null -> groupWidth
            leaf is TextView ->
                FluidCloudCapsuleGeometry.inkWidth(leaf.measuredWidth, leaf.compoundPaddingLeft, leaf.compoundPaddingRight)
            else -> FluidCloudCapsuleGeometry.inkWidth(leaf.measuredWidth, leaf.paddingLeft, leaf.paddingRight)
        }

    /**
     * 让分段线落在文字的字缝上：返回选中的字缝在行内的横坐标，以及胶囊因此要多出的宽度。
     * 文字里没有可落分段线的位置、或者胶囊要加宽的宽度超过 [maxExtraWidth] 时为 null。
     *
     * @param text 文字视图，按它当前的排版取每个位置在行内的横坐标。
     * @param textX 文字视图的左缘在行内的横坐标。
     */
    private fun alignedRow(text: TextView?, textX: Int, rowWidth: Int, maxExtraWidth: Int): AlignedRow? {
        val layout = text?.layout?.takeIf { it.lineCount > 0 } ?: return null
        val content = text.text ?: return null
        // 每个位置在行内的横坐标：文字视图的左缘 + 排版给出的位置 + 文字视图自己的左内边距。
        val positions = IntArray(content.length + 1) { textX + layout.getPrimaryHorizontal(it).roundToInt() + text.compoundPaddingLeft }
        if (positions.size > 1 && positions[content.length] <= positions[0]) {
            // 排版给不出位置（末尾与开头重合）：按文字逐段实测。
            for (index in 1..content.length) {
                positions[index] = positions[index - 1] + text.paint.measureText(content, index - 1, index).roundToInt()
            }
        }
        val breaks = ArrayList<Break>()
        for (index in 0..content.length) {
            val kind = FluidCloudCapsuleGeometry.breakBefore(content, index)
            if (kind == BreakKind.NONE) continue
            breaks += Break(x = positions[index], strong = kind == BreakKind.STRONG)
        }
        // 两个汉字之间的位置可以分段，但优先选词与词之间的分隔处：相差不到半个字时取后者。
        val weakPenalty = (text.paint.textSize / 2f).roundToInt()
        return FluidCloudCapsuleGeometry.alignedRow(rowWidth, breaks, weakPenalty, maxExtraWidth)
    }

    /** 一组的行内边距之和；不可见的组或没有外边距的组为 0。 */
    private fun margins(group: View): Int {
        if (group.visibility == View.GONE) return 0
        val params = group.layoutParams as? ViewGroup.MarginLayoutParams ?: return 0
        return (params.leftMargin + params.rightMargin).coerceAtLeast(0)
    }

    private fun groupHeight(group: View): Int = if (group.visibility == View.GONE) 0 else group.measuredHeight

    /**
     * 挖孔中心相对胶囊中心的横向偏移（像素，右为正）。固定为 0：摄像头在屏幕正中，胶囊显示稳定后由系统居中摆放在
     * 摄像头正中，避让区因此始终在页面正中。不按胶囊当时的布局位置推算：胶囊进场途中宽度还在变化，
     * 那一刻量到的胶囊中心不是最终位置，算出的偏移会让避让区偏离摄像头。
     */
    private fun holeOffset(root: View, hole: Rect): Int = 0

    /** 胶囊在上下方向是否与挖孔重叠：按胶囊上一次摆放的位置判断，还没有摆放过时按重叠处理。 */
    private fun overlapsVertically(root: View, hole: Rect): Boolean {
        val capsuleView = capsuleViewOf(root) ?: return true
        if (capsuleView.height <= 0) return true
        var top = 0
        var current: View? = capsuleView
        while (current != null) {
            top += current.top
            current = current.parent as? View
        }
        return top < hole.bottom && top + capsuleView.height > hole.top
    }

    /** 视图左缘在窗口里的位置：从视图开始逐级加上各级的布局位置（不含动画中的平移与缩放）。 */
    private fun layoutX(view: View): Int {
        var x = 0
        var current: View? = view
        while (current != null) {
            x += current.left - current.scrollX
            current = current.parent as? View
        }
        return x
    }

    /**
     * 摄像头挖孔在窗口里的矩形。两个来源，取得到而且可信的那一个：
     *
     * - 根视图的 displayCutout（窗口 insets，窗口坐标）：状态栏窗口横跨挖孔，最直接；
     * - 显示器的 cutout（显示坐标）：窗口 insets 里没有挖孔时使用，按窗口原点在显示器上的位置换算到窗口坐标。
     *
     * 两个来源都说这块屏幕没有挖孔时返回空矩形（内容不需要让开）；
     * 有挖孔但取不到、或者取到的范围宽得不像挖孔（超过窗口宽度的三分之一）时返回 null（位置不可信）。
     */
    private fun cutoutRect(root: View): Rect? {
        val rootView = root.rootView
        val fromInsets = runCatching { rootView.rootWindowInsets?.displayCutout }.getOrNull()?.let(::boundsOf)
        if (trusted(fromInsets, rootView.width)) return fromInsets
        // 取不到显示器（视图还没挂上窗口）时无法判断有没有挖孔。
        val display = runCatching { root.display }.getOrNull() ?: return null
        val fromDisplay = runCatching { display.cutout }.getOrNull()?.let(::boundsOf)
        if (fromDisplay == null) {
            // 两个来源都没有挖孔：这块屏幕没有摄像头挖孔。只有窗口 insets 里有、但不可信时才算取不到。
            return if (fromInsets == null) Rect() else null
        }
        if (!trusted(fromDisplay, rootView.width)) return null
        val origin = windowOrigin(rootView) ?: return null
        fromDisplay.offset(-origin[0], -origin[1])
        return fromDisplay
    }

    /** 挖孔四条边包围矩形的并集。 */
    private fun boundsOf(cutout: DisplayCutout): Rect {
        val rect = Rect()
        union(rect, cutout.boundingRectLeft)
        union(rect, cutout.boundingRectTop)
        union(rect, cutout.boundingRectRight)
        union(rect, cutout.boundingRectBottom)
        return rect
    }

    private fun union(out: Rect, rect: Rect?) {
        if (rect == null || rect.isEmpty) return
        out.union(rect)
    }

    /** 挖孔矩形是否可信：非空，而且宽度不超过窗口宽度的三分之一（窗口宽度未知时不限）。 */
    private fun trusted(rect: Rect?, windowWidth: Int): Boolean {
        if (rect == null || rect.isEmpty || rect.width() <= 0) return false
        return windowWidth <= 0 || rect.width() <= windowWidth / MAX_CUTOUT_PART
    }

    /** 窗口原点在显示器上的位置（显示坐标）；取不到时为 null。 */
    private fun windowOrigin(rootView: View): IntArray? {
        if (!runCatching { rootView.getLocationOnScreen(location) }.isSuccess) return null
        return intArrayOf(location[0] - rootView.left, location[1] - rootView.top)
    }

    /** 根布局的宽度下限：android:minWidth、背景图的最小宽度与插件设置的最小宽度（capsule_view_min_width）取最大。 */
    private fun minimumWidthOf(root: View): Int =
        max(max(root.minimumWidth, root.background?.minimumWidth ?: 0), pluginMinWidth(root))

    /** 插件给根布局设的最小宽度：经公开的 getMinWidth 读取，取不到时按 0，不影响其余规则。 */
    private fun pluginMinWidth(root: View): Int {
        val type = root.javaClass
        val name = type.name
        val method =
            minWidthMethods[name] ?: if (noMinWidth.contains(name)) {
                null
            } else {
                runCatching { type.getMethod("getMinWidth") }
                    .getOrNull()
                    ?.also { minWidthMethods[name] = it }
                    .also { if (it == null) noMinWidth.add(name) }
            }
        val value = method?.let { runCatching { it.invoke(root) as? Int }.getOrNull() }
        return value ?: 0
    }

    // ---- 居中的连续内容：摆放 --------------------------------------------------------------------

    /**
     * 胶囊页面根布局的摆放：上一次测量由这里完成时，两组首尾相接成一行，以挖孔为中心摆放在根布局里、
     * 垂直居中；其余子视图（摄像头避让区）不占宽度。
     *
     * @return 是否已由本方法完成摆放；为 false 时调用方应执行原生摆放。
     */
    fun layout(pageRoot: View): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        val page = pageOf(pageRoot) ?: return false
        val handled =
            runCatching { layoutPage(page, pageRoot) }
                .onFailure { fallback(page, "PLACE_FAILED", it) }
                .getOrDefault(false)
        refreshManual()
        runCatching { syncPageForeground(page, pageRoot) }
            .onFailure { ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_SYNC_FAILED", it) { "layout" } }
        return handled
    }

    private fun layoutPage(page: Page, root: View): Boolean {
        if (!page.manual) return false
        val group = root as? ViewGroup ?: return false
        val leftGroup = page.left.get() ?: return false
        val rightGroup = page.right.get() ?: return false
        val padTop = root.paddingTop
        val innerHeight = (root.height - padTop - root.paddingBottom).coerceAtLeast(0)
        val start = rowStartOf(page, root)
        // 文字组按主文字视图摆放（模板的文字组里不止一个可见叶子），与测量时的解析同一个视图。
        val rightText = mainTextOf(rightGroup)
        val icon = placeInk(leftGroup, start, padTop, innerHeight, page.leftInset, inkLeaf(leftGroup))
        page.leftInset = icon.second
        val text = placeInk(rightGroup, start + icon.first + page.gap, padTop, innerHeight, page.rightInset, rightText)
        page.rightInset = text.second
        val x = start + page.rowWidth
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child === leftGroup || child === rightGroup || child.visibility == View.GONE) continue
            // 摄像头避让区不占宽度：内容在绘制时让开挖孔（见 drawSplit）。
            child.layout(x, padTop, x, padTop + innerHeight)
        }
        page.rowStart = start
        page.drawn = false
        // 页面里的文字视图按通知 key 登记为主文字视图，长消息才能起滚；已注销、仍在退场的页面不再登记。
        page.rightText = rightText?.let { WeakReference(it) }
        if (!page.retired) rightText?.let { FluidCloudCapsuleMarqueeHook.bindPageText(page.key, it) }
        // 字形边界网格与分段阈值：静止时阈值落在挖孔左缘左边最近的字形边界上，
        // 边界到挖孔左缘的残差留在挖孔左侧的空隙里，图标与文字之间的间距不因此变化。
        page.glyphGrid = null
        if (page.holeWidth > 0 && rightText != null) {
            runCatching { ensureGlyphGrid(page, root, rightText) }
        }
        // 停掉插件遗留的原生跑马灯与两缘的抹黑层。
        calmNativeTicker(page)
        // 分段的位置随摆放变化：让页面重新录制一遍绘制内容。
        root.invalidate()
        // 状态日志只是辅助，出错也不影响已经摆好的内容。
        runCatching { report(page, root, leftGroup, rightGroup) }
        return true
    }

    /**
     * 行左端的位置：分段线落在字缝上时，让这个字缝正好对着挖孔左缘；
     * 否则行以挖孔为中心摆放，并且分段线不落在图标上（FluidCloudCapsuleGeometry.rowStart）。
     */
    private fun rowStartOf(page: Page, root: View): Int {
        val minStart = root.paddingLeft
        val maxStart = max(minStart, root.width - root.paddingRight - page.rowWidth - page.holeWidth)
        if (page.holeWidth > 0 && page.splitInRow >= 0) return (page.splitX - page.splitInRow).coerceIn(minStart, maxStart)
        return FluidCloudCapsuleGeometry.rowStart(
            capsuleWidth = root.width,
            holeLeft = page.splitX,
            hole = page.holeWidth,
            padStart = minStart,
            padEnd = root.paddingRight,
            rowWidth = page.rowWidth,
            leaves = page.leaves,
        )
    }

    /**
     * 把一组摆进页面：组里实体（[leaf]：图标组是图标，文字组是主文字视图）的左缘落在 [inkX]，
     * 在内容高度里垂直居中。先按上一次摆放时实体在组内的横坐标 [assumedInset] 摆一次，
     * 再核对它实际的位置，不对就再摆一次。[leaf] 为 null 时整组的左缘（含外边距）落在 [inkX]。
     * 返回实体的宽度与它在组内的横坐标。
     */
    private fun placeInk(
        group: View,
        inkX: Int,
        padTop: Int,
        innerHeight: Int,
        assumedInset: Int,
        leaf: View?,
    ): Pair<Int, Int> {
        if (group.visibility == View.GONE) return 0 to 0
        val params = group.layoutParams as? ViewGroup.MarginLayoutParams
        val top = padTop + ((innerHeight - group.measuredHeight) / 2).coerceAtLeast(0)
        val bottom = top + group.measuredHeight
        val margin = params?.leftMargin ?: 0
        val inset = if (leaf == null) 0 else assumedInset
        fun place(x: Int) = group.layout(x, top, x + group.measuredWidth, bottom)
        place(inkX - inset - margin)
        var actual = 0
        if (leaf != null) {
            actual = inkLeftWithin(group, leaf)
            if (actual != inset) place(inkX - actual - margin)
        }
        return inkWidth(leaf, group.measuredWidth) to actual
    }

    /** 实体在组内的横坐标（可见内容起点）：从它到组逐级加上布局位置，再算上实体自己的左内边距。 */
    private fun inkLeftWithin(group: View, leaf: View): Int {
        var x = if (leaf is TextView) leaf.compoundPaddingLeft else leaf.paddingLeft
        var current: View? = leaf
        while (current != null && current !== group) {
            x += current.left
            current = current.parent as? View
        }
        return x
    }

    // ---- 挖孔处跳过去：分段绘制 ------------------------------------------------------------------

    /**
     * 页面根布局的分段绘制（由绘制钩子在页面的 dispatchDraw 上调用，代替原生的那一次绘制）：
     * 整行内容按分段线分成两遍画——第一遍只画左边的一段，按原位置；第二遍把右边的一段整体右移
     * （挖孔右缘 − 分段阈值），从挖孔右缘开始。子视图照常各画各的（图标、文字都一样），文字视图自己的滚动不受影响。
     *
     * 文字在滚动时，分段线不是屏幕上的固定点：每帧按文字当前偏移（scrollX）在字形边界网格里取
     * 阈值左边最近与右边最近的两个字形边界，第一遍裁到前一个边界、第二遍从后一个边界平移后开始，
     * 两遍各自落在字形边界上；跨过阈值的那一个字（夹在这两个边界之间）这一帧不画，
     * 它在穿过挖孔后从左侧出现。文字静止时分段阈值正好是字形边界，不会被跳过。
     *
     * 文字滚动时两遍画进同一个离屏层，画完再按文字视图两端、挖孔两侧的渐隐遮罩乘上透明度
     * （[FluidCloudCapsuleFade]）：挖孔两侧先留出一段最大字宽的全透明平台再渐隐，整字跳进/跳出都落在
     * 全透明区里，裁剪边仍按字形边界逐帧取；文字视图两端沿用滚动通知的端头渐隐。
     * 静止停留（scrollX = 0）时不建离屏层、不加遮罩。
     *
     * @return 是否已由本方法完成这次绘制；为 false 时调用方应执行原生绘制
     *   （不是本模块的页面、页面没有按本模块排法摆好、内容不需要让开挖孔、不在主线程）。
     */
    fun drawSplit(pageRoot: View, canvas: Canvas): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        // 重入：本次调用来自下面两遍绘制里的反射调用，按原生方式画出这一遍的内容。
        if (drawingSplit === pageRoot) return false
        val page = pages[pageRoot] ?: return false
        if (!page.manual) return false
        if (page.holeWidth <= 0) return false
        val dispatch = groupDispatchDraw
        if (dispatch == null) {
            // 画不出分段的内容：退回宿主原生绘制，内容照常显示。
            fallback(page, "DRAW_METHOD", null)
            return false
        }
        val width = pageRoot.width
        if (width <= 0) return false
        val text = page.rightText?.get()
        val grid = if (text != null) runCatching { ensureGlyphGrid(page, pageRoot, text) }.getOrNull() else null
        val keptRight: Float
        val movedLeft: Float
        val shift: Float
        val moveRight: Boolean
        // 分段阈值与右移量按是否滚动分别取值：
        // - 静止时分段线对齐到字缝（grid.anchorX），整行不缺字；右移量取「挖孔右缘 − 字缝」。
        // - 滚动时分段阈值取挖孔左缘本身，右移量固定为挖孔宽度：右侧内容从挖孔右缘开始画，渐隐地带以挖孔为中心。
        val anchorX: Float
        if (grid != null && text != null) {
            // 动态分段：两遍的裁剪边都落在字形边界上，两遍的内容都按当前 scrollX 连续左移。
            val scrollX = text.scrollX
            anchorX = if (scrollX > 0) page.splitX.toFloat() else grid.anchorX
            val target = anchorX + scrollX
            val positions = grid.positions
            val floor = floorIndex(positions, target)
            val ceil = ceilIndex(positions, target)
            val viewLeft = (grid.inkX - text.compoundPaddingLeft).toFloat()
            keptRight = max(if (floor >= 0) positions[floor] - scrollX else viewLeft, viewLeft)
            shift =
                if (scrollX > 0) {
                    page.holeWidth.toFloat()
                } else {
                    (page.splitX + page.holeWidth).toFloat() - grid.anchorX
                }
            val hasRight = ceil < positions.size
            movedLeft = if (hasRight) positions[ceil] - scrollX + shift else Float.POSITIVE_INFINITY
            moveRight = hasRight && movedLeft < width
        } else {
            // 取不到字形网格（没有文字或排版尚未就绪）：按挖孔左缘静态分段。
            val passes =
                FluidCloudCapsuleGeometry.drawPasses(width, page.splitX, page.splitX + page.holeWidth)
                    ?: return false
            keptRight = passes.keptRight.toFloat()
            movedLeft = passes.movedLeft.toFloat()
            shift = passes.shift.toFloat()
            anchorX = page.splitX.toFloat()
            moveRight = true
        }
        // 滚动期间给两遍绘制各加渐隐遮罩：挖孔两侧罩住整字裁剪边的跳动，文字视图两端按滚动通知渐隐；静止不建遮罩、不建离屏层。
        val fade =
            if (grid != null && text != null && text.scrollX > 0) {
                FluidCloudCapsuleFade.masks(
                    viewLeft = (grid.inkX - text.compoundPaddingLeft).toFloat(),
                    viewWidth = text.width.toFloat(),
                    compoundPaddingLeft = text.compoundPaddingLeft.toFloat(),
                    lineWidth = grid.layout.getLineWidth(0),
                    scrollX = text.scrollX.toFloat(),
                    threshold = anchorX,
                    holeRight = anchorX + shift,
                    keptRight = keptRight,
                    movedLeft = movedLeft,
                    shift = shift,
                    rootWidth = width.toFloat(),
                    maxFade = pageRoot.resources.statusScrollDp(FluidCloudCapsuleFade.EDGE_FADE_DP).toFloat(),
                    maxGlyph = grid.maxGlyph,
                )
            } else {
                null
            }
        reportFade(page, fade)
        val height = pageRoot.height.toFloat()
        var failure: Throwable? = null
        val saved = canvas.save()
        val previous = drawingSplit
        drawingSplit = pageRoot
        try {
            // 渐隐遮罩作用于两遍画出的文字：先把两遍画进同一层，全部画完再通过 DST_IN 乘上透明度。
            if (fade != null) canvas.saveLayer(0f, 0f, width.toFloat(), height, null)
            // 第一遍：分段线左边的内容，按原位置。
            if (keptRight > 0f) {
                canvas.save()
                try {
                    canvas.clipRect(0f, 0f, min(keptRight, width.toFloat()), height)
                    dispatch.invoke(pageRoot, canvas)
                } finally {
                    canvas.restore()
                }
            }
            // 第二遍：分段线右边的内容向右挪 shift，紧挨着挖孔右缘。
            if (moveRight) {
                canvas.save()
                try {
                    canvas.clipRect(movedLeft, 0f, width.toFloat(), height)
                    canvas.translate(shift, 0f)
                    dispatch.invoke(pageRoot, canvas)
                } finally {
                    canvas.restore()
                }
            }
            if (fade != null) {
                fade.first?.let { drawFadeMask(page, canvas, it, height, second = false) }
                fade.second?.let { drawFadeMask(page, canvas, it, height, second = true) }
            }
        } catch (error: Throwable) {
            failure = error
        } finally {
            drawingSplit = previous
            canvas.restoreToCount(saved)
        }
        val error = failure
        if (error != null) {
            // 分段绘制失败：退回宿主原生绘制，内容照常显示。
            fallback(page, "DRAW_FAILED", error)
            return false
        }
        val firstDraw = !page.drawn
        page.drawn = true
        if (firstDraw) {
            // 每个页面每次摆放后只记一次绘制范围（静态分段参数），滚动时每帧的分段边界不刷日志。
            val logKept = if (grid != null) grid.anchorX.roundToInt() else page.splitX
            val logShift =
                if (grid != null) (page.splitX + page.holeWidth - grid.anchorX).roundToInt() else page.holeWidth
            reportPasses(
                page,
                pageRoot,
                DrawPasses(
                    keptRight = logKept,
                    movedLeft = page.splitX + page.holeWidth,
                    movedRight = width,
                    shift = logShift,
                ),
            )
        }
        return true
    }

    /**
     * 把一段文字上的渐隐遮罩乘到当前离屏层上：遮罩的渐变只随边界与渐隐宽度变化，按签名缓存 Shader，
     * 滚动期间逐帧只更新绘制矩形，不重建 Shader。
     */
    private fun drawFadeMask(page: Page, canvas: Canvas, mask: Mask, height: Float, second: Boolean) {
        val key =
            FadeKey(
                mask.gradientLeft,
                mask.gradientRight,
                mask.leftPlateau,
                mask.leftFade,
                mask.rightPlateau,
                mask.rightFade,
            )
        val cached = if (second) page.fadeSecond else page.fadeFirst
        val shader =
            if (cached != null && cached.key == key) {
                cached.shader
            } else {
                // 白色仅作透明度遮罩：DST_IN 只取源 alpha；透明色与不透明色同色，渐变只改透明度。
                val alphaStops = mask.alphaStops()
                if (alphaStops.isEmpty()) return
                val colors = IntArray(alphaStops.size) { if (alphaStops[it].alpha > 0f) FADE_OPAQUE else FADE_CLEAR }
                val positions = FloatArray(alphaStops.size) { alphaStops[it].position }
                val created =
                    LinearGradient(
                        mask.gradientLeft,
                        0f,
                        mask.gradientRight,
                        0f,
                        colors,
                        positions,
                        Shader.TileMode.CLAMP,
                    )
                val entry = FadeShader(key, created)
                if (second) page.fadeSecond = entry else page.fadeFirst = entry
                created
            }
        val paint = fadePaint
        paint.shader = shader
        canvas.drawRect(mask.drawLeft, 0f, mask.drawRight, height, paint)
    }

    /** 滚动期间渐隐配置（渐变区间、平台与渐隐宽度）变化时记一条日志，供真机核对遮罩已生效。 */
    private fun reportFade(page: Page, fade: FluidCloudCapsuleFade.Masks?) {
        if (fade == null) {
            page.fadeReported = null
            return
        }
        val signature = fade.signature()
        if (page.fadeReported == signature) return
        page.fadeReported = signature
        ModuleLog.debug("FLUID_CAPSULE_LAYOUT_FADE") { signature }
    }

    /** 两遍遮罩的几何签名（像素取整）。 */
    private fun FluidCloudCapsuleFade.Masks.signature(): String {
        fun one(mask: Mask?): String =
            mask?.let {
                "g" + it.gradientLeft.roundToInt() + "-" + it.gradientRight.roundToInt() +
                    " l" + it.leftPlateau.roundToInt() + "/" + it.leftFade.roundToInt() +
                    " r" + it.rightPlateau.roundToInt() + "/" + it.rightFade.roundToInt()
            } ?: "-"
        return "first=" + one(first) + " second=" + one(second)
    }

    /**
     * 页面文字的字形边界网格：按当前排版建立或复用，排版、文字位置或挖孔位置变了就重建，并算出分段阈值。
     * 没有可用的排版或文字时返回 null（调用方按静态分段退回）。
     */
    private fun ensureGlyphGrid(page: Page, root: View, text: TextView): GlyphGrid? {
        val layout = text.layout?.takeIf { it.lineCount > 0 } ?: return null
        val content = text.text?.takeIf { it.isNotEmpty() } ?: return null
        // 排版与绑定文字长度不一致（正在换文字）时不建网格，避免按旧排版取新文字的位置。
        if (layout.text.length != content.length) return null
        val viewLeft = leftWithin(root, text) ?: return null
        val inkX = viewLeft + text.compoundPaddingLeft
        val cached = page.glyphGrid
        if (cached != null &&
            cached.layout === layout &&
            cached.inkX == inkX &&
            cached.splitX == page.splitX &&
            cached.splitInRow == page.splitInRow
        ) {
            return cached
        }
        val positions = glyphPositions(text, layout, content, inkX) ?: return null
        var maxGlyph = 0f
        for (index in 1 until positions.size) {
            val gap = positions[index] - positions[index - 1]
            if (gap > maxGlyph) maxGlyph = gap
        }
        if (maxGlyph <= 0f) return null
        val anchor = anchorFor(positions, page.splitX, page.splitInRow)
        val grid = GlyphGrid(layout, inkX, positions, anchor, page.splitX, page.splitInRow, maxGlyph)
        page.glyphGrid = grid
        return grid
    }

    /**
     * [content] 的全部字形边界在页面根布局里的横坐标（未滚动，含首尾，升序）。
     * 排版给不出位置（末尾与开头重合）时按文字逐段实测；仍然无效时为 null。
     */
    private fun glyphPositions(text: TextView, layout: Layout, content: CharSequence, inkX: Int): FloatArray? {
        val count = content.length
        val all = FloatArray(count + 1)
        for (index in 0..count) {
            all[index] = inkX + layout.getPrimaryHorizontal(index)
        }
        if (count > 0 && all[count] <= all[0]) {
            for (index in 1..count) {
                all[index] = all[index - 1] + text.paint.measureText(content, index - 1, index)
            }
        }
        if (count == 0 || all[count] <= all[0]) return null
        var size = 0
        for (index in 0..count) {
            if (FluidCloudCapsuleGeometry.glyphBoundary(content, index)) size++
        }
        val positions = FloatArray(size)
        var cursor = 0
        for (index in 0..count) {
            if (FluidCloudCapsuleGeometry.glyphBoundary(content, index)) {
                positions[cursor++] = all[index]
            }
        }
        // 排序后二分查找只依赖横坐标；双向文字（位置不按逻辑下标递增）也能正确取到最近的字形边界。
        positions.sort()
        return positions
    }

    /**
     * 分段阈值在页面根布局里的横坐标（未滚动的文字坐标）。
     * 静态排布已经把挖孔左缘对齐到字缝（[splitInRow] ≥ 0）时取离挖孔左缘最近的字形边界（就是那个字缝）；
     * 否则取挖孔左缘左边最近的字形边界，挖孔左边还没有文字时取第一个字形边界。
     */
    private fun anchorFor(positions: FloatArray, splitX: Int, splitInRow: Int): Float {
        if (splitInRow >= 0) {
            var best = positions[0]
            var bestDistance = abs(best - splitX)
            for (index in 1 until positions.size) {
                val distance = abs(positions[index] - splitX)
                if (distance < bestDistance) {
                    best = positions[index]
                    bestDistance = distance
                }
            }
            return best
        }
        var anchor = positions[0]
        for (position in positions) {
            if (position > splitX) break
            anchor = position
        }
        return anchor
    }

    /** [values]（升序）里不超过 [target] 的最后一个下标；没有时为 -1。 */
    private fun floorIndex(values: FloatArray, target: Float): Int {
        var low = 0
        var high = values.size - 1
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (values[mid] <= target) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    /** [values]（升序）里不小于 [target] 的第一个下标；没有时为 [values].size。 */
    private fun ceilIndex(values: FloatArray, target: Float): Int {
        var low = 0
        var high = values.size - 1
        var result = values.size
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (values[mid] >= target) {
                result = mid
                high = mid - 1
            } else {
                low = mid + 1
            }
        }
        return result
    }

    // ---- 文字滚动：原生跑马灯治理 ------------------------------------------------------------------

    /** [view] 左缘在 [ancestor] 坐标里的横坐标：逐级加上各层的布局位置；[view] 不在 [ancestor] 之下时为 null。 */
    private fun leftWithin(ancestor: View, view: View): Int? {
        var x = 0
        var current: View? = view
        while (current != null && current !== ancestor) {
            x += current.left
            current = current.parent as? View
        }
        return if (current === ancestor) x else null
    }

    /**
     * 滚动前治理文字视图上的原生跑马灯配套：停掉 framework 跑马灯，关掉横向渐隐边缘，
     * 摘掉插件给溢出文字加的黑渐变前景层。
     *
     * 插件绑定文字时把视图置为 selected 并设 MARQUEE 省略方式，framework 的原生跑马灯随即自己起滚
     * （平台固定每秒 30dp），与本模块逐帧驱动的滚动叠加，滚动偏移不再归这里控制；
     * 文字溢出时插件还给视图右缘盖上一层「透明渐变到不透明黑」的前景（zf1.h()），模板另开横向渐隐边缘，
     * 滚到视图两缘的字被一段段抹黑，深色胶囊上就是「文字一段黑一段白」。
     * 这些都是原生跑马灯的配套，模块的滚动用不上；页面交还原生时恢复（见 [release]）。
     */
    private fun calmNativeTicker(page: Page) {
        val view = page.rightText?.get() ?: return
        stopMarquee(view)
        if (view.isHorizontalFadingEdgeEnabled) {
            page.calmedFading = true
            view.isHorizontalFadingEdgeEnabled = false
        }
        // 插件的黑渐变前景层（zf1.h()）：单层 LayerDrawable，里面是一个「左透明渐变到右不透明黑」的
        // GradientDrawable，贴在视图右缘。认准这个指纹才摘，别的层不动；页面交还原生时放回去。
        val foreground = view.foreground as? LayerDrawable ?: return
        if (foreground.numberOfLayers != 1) return
        val gradient = foreground.getDrawable(0) as? GradientDrawable ?: return
        val colors = gradient.colors ?: return
        if (colors.size == 2 && colors[0] == Color.TRANSPARENT && colors[1] == Color.BLACK) {
            page.savedForeground = foreground
            view.foreground = null
        }
    }

    /** 停掉 framework 的原生跑马灯（TextView.stopMarquee，protected，沿类链反射查找并置可访问，按类缓存）。 */
    private fun stopMarquee(view: TextView) {
        val type = view.javaClass
        val method = stopMarqueeMethods.getOrPut(type) {
            lookup(type) { current ->
                runCatching { current.getDeclaredMethod("stopMarquee") }.getOrNull()?.apply { isAccessible = true }
            }
        } ?: return
        runCatching { method.invoke(view) }
            .onFailure { ModuleLog.debug("FLUID_CAPSULE_MARQUEE_STOP_FAILED", it) { "stop marquee" } }
    }

    // ---- 页面的登记与注销 ------------------------------------------------------------------------

    /**
     * 这个页面排不出本模块的排法：记一条 warn（每个页面每个原因只记一次）后交回宿主原生处理。
     * 只记录、不收回胶囊，也不熔断；下一次测量会重新尝试本模块排法。
     */
    private fun fallback(page: Page, reason: String, error: Throwable?) {
        val root = page.root.get() ?: return
        reportFallback(root, reason, error)
    }

    /** 这个页面不再由这里排版：注销它，并让它按原样重新画一遍（之后交给原生测量与摆放）。只在主线程调用。 */
    private fun release(pageRoot: View) {
        capsuleViewOf(pageRoot)?.let(::restoreCapsuleBackground)
        // 页面不再由这里排版：它的文字视图在滚动期间改过的滚动位置与裁剪范围一并还原。
        pages[pageRoot]?.let { page ->
            restorePageForeground(page)
            detachForegroundObserver(page)
            restoreIcon(page)
            FluidCloudCapsuleMarqueeHook.releasePageTexts(page.left.get())
            FluidCloudCapsuleMarqueeHook.releasePageTexts(page.right.get())
            // 文字视图交还原生：放回摘掉的前景层，恢复被关掉的横向渐隐边缘
            // （原生跑马灯在插件下次绑定、重新布局时会自己再起）。
            page.rightText?.get()?.let { view ->
                if (page.calmedFading) {
                    page.calmedFading = false
                    view.isHorizontalFadingEdgeEnabled = true
                }
                page.savedForeground?.let { view.foreground = it }
            }
            page.savedForeground = null
            page.rightText = null
        }
        pages.remove(pageRoot)
        reported.remove(pageRoot)
        reportedPasses.remove(pageRoot)
        reportedReasons.remove(pageRoot)
        refreshManual()
        redrawNatively(pageRoot)
    }

    /**
     * 页面不再按本模块的排法绘制：让它重新录制绘制内容。
     * 分段绘制录制在页面的显示列表里，页面不再归这里排版之后（例如被系统拿去显示自己的胶囊），
     * 不重新录制的话还会按原来的分段画。
     */
    private fun redrawNatively(pageRoot: View) {
        runCatching { pageRoot.invalidate() }
    }

    /**
     * 通知已离开：它的胶囊页面记为「已注销」，但先不改动。
     *
     * 从收回的通知发出，到原生把胶囊视图移除，中间有一段退场动画，胶囊在这期间仍然可见。
     * 这时如果交还原生测量与摆放，页面会在退场途中突然变回原生排法，内容跳动。
     * 所以已注销的页面保持注销前的排法（居中的测量、摆放与分段绘制都不动），直到页面脱离窗口才恢复（[retiredRelease]）。
     * 其间页面被复用去显示别的胶囊时，[pageOf] 会先释放它；同一个通知重新登记时，[pageOf] 把它恢复成正常页面。
     */
    private fun retirePagesOf(key: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        for (pageRoot in pages.filterValues { it.key == key }.keys.toList()) {
            val page = pages[pageRoot] ?: continue
            page.retired = true
            if (page.releaseArmed) continue
            page.releaseArmed = true
            runCatching { pageRoot.addOnAttachStateChangeListener(retiredRelease) }
                .onFailure { ModuleLog.debug("FLUID_CAPSULE_LAYOUT_RELEASE_LISTENER_FAILED", it) { "detach listener" } }
        }
        anyRetired = pages.values.any { it.retired }
    }

    /** 已注销的页面脱离窗口：通知退场结束，注销它并忘掉这个页面。 */
    private fun releaseRetired(pageRoot: View) {
        val page = pages[pageRoot] ?: return
        if (!page.retired) return
        val key = page.key
        release(pageRoot)
        onCapsuleGone?.invoke(key)
    }

    /** 已注销的页面重新归本模块（同一个通知再次登记）：恢复成正常页面，排法不变。 */
    private fun unretire(page: Page) {
        if (!page.retired) return
        page.retired = false
        anyRetired = pages.values.any { it.retired }
    }

    /** 已注销的页面脱离窗口时的回调：退场结束或原生移除了胶囊视图，这时才注销页面。 */
    private val retiredRelease: View.OnAttachStateChangeListener =
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit

            override fun onViewDetachedFromWindow(view: View) {
                if (Looper.myLooper() == Looper.getMainLooper()) releaseRetired(view)
            }
        }

    /**
     * 页面根布局对应的胶囊页面；不是本模块发布的胶囊的页面时为 null。
     *
     * 从这个根布局向上找胶囊视图（CapsuleView），不依赖固定的层级深度：胶囊里的其它布局（例如分节）向上也能找到
     * 同一个胶囊视图，所以还要在它下面找得到左组与右组（left_section、right_section）才算页面根布局。
     * 登记表以页面根布局为弱引用键，而左右两组都挂在它下面，所以页面里对视图只持弱引用，否则胶囊回收不掉。
     *
     * 页面之前归这里排版、现在不再归了（换成了别的通知，或通知已注销而页面又被系统拿来显示别的胶囊）时，
     * 在这里注销它。通知刚注销、页面还挂在窗口上时（退场动画期间）例外：页面沿用注销前的排法到离开窗口为止，
     * 见 [unpublish]。
     */
    private fun pageOf(pageRoot: View): Page? {
        val capsuleView = capsuleViewOf(pageRoot) ?: return null
        val key = keyOf(capsuleView) ?: return null
        val registered = synchronized(owned) { owned.containsKey(key) }
        val known = pages[pageRoot]
        if (known != null) {
            // 已注销但仍在窗口上的页面沿用注销前的排法；同一个通知再次登记时恢复成正常页面。
            if (key == known.key && (registered || known.retired)) {
                if (registered) unretire(known)
                return known
            }
            release(pageRoot)
        }
        if (!registered) return null
        val resolved = ids(pageRoot)
        val left = resolved?.leftSection?.let { pageRoot.findViewById<View>(it) }
        val right = resolved?.rightSection?.let { pageRoot.findViewById<View>(it) }
        if (left == null || right == null) {
            // 胶囊里不是页面的布局（分节等）认不出左右两组是正常的；只有页面根布局自己认不出才是无法排布。
            if (isPageRootOf(pageRoot, capsuleView)) reportFallback(pageRoot, "SECTIONS", null)
            return null
        }
        val monochromeIcon = synchronized(owned) { owned[key]?.monochromeIcon == true }
        val page = Page(key, pageRoot, left, right, monochromeIcon)
        pages[pageRoot] = page
        return page
    }

    /** [pageRoot] 是不是这个胶囊视图的页面根布局：按本机插件的结构，它是胶囊视图的上一层的上一层。 */
    private fun isPageRootOf(pageRoot: View, capsuleView: View): Boolean = pageRoot.parent?.parent === capsuleView

    /** 还没有登记成页面时就发现排不出本模块排法：记一条 warn（每个视图每个原因只记一次），不收回胶囊。 */
    private fun reportFallback(root: View, reason: String, error: Throwable?) {
        if (reportedReasons[root] == reason) return
        reportedReasons[root] = reason
        ModuleLog.warn(FALLBACK + reason, error)
    }

    /** 从 [view] 向上找胶囊视图（CapsuleView）；向上有限几层之内找不到时为 null。 */
    private fun capsuleViewOf(view: View): View? {
        var current: View? = view
        var depth = 0
        while (current != null && depth < MAX_ANCESTORS) {
            if (current.javaClass.name == CAPSULE_VIEW) return current
            current = current.parent as? View
            depth++
        }
        return null
    }

    /** 胶囊的通知 key：来自胶囊视图的「当前视图项」里唯一的字符串字段。 */
    private fun keyOf(capsuleView: View): String? {
        val method = viewItemMethod(capsuleView.javaClass) ?: return null
        val item = runCatching { method.invoke(capsuleView) }.getOrNull() ?: return null
        val field = keyField(item.javaClass) ?: return null
        return runCatching { field.get(item) as? String }.getOrNull()
    }

    /** 胶囊视图取出「当前视图项」的方法：按特征定位，不依赖混淆后的类名与方法名。 */
    private fun viewItemMethod(type: Class<*>): Method? =
        viewItemMethods[type.name] ?: lookup(type) { current ->
            current.declaredMethods.singleOrNull { candidate ->
                !Modifier.isStatic(candidate.modifiers) &&
                    candidate.parameterCount == 0 &&
                    looksLikeViewItem(candidate.returnType)
            }
        }?.also {
            it.isAccessible = true
            viewItemMethods[type.name] = it
        }

    /** 视图项的特征：恰好一个实例字符串字段（通知 key），并且有实例 View 字段（胶囊视图、迷你视图）。 */
    private fun looksLikeViewItem(type: Class<*>): Boolean {
        if (type.isPrimitive || type.name.startsWith("java.")) return false
        var strings = 0
        var views = 0
        for (field in type.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) continue
            if (field.type == String::class.java) strings++
            if (View::class.java.isAssignableFrom(field.type)) views++
        }
        return strings == 1 && views > 0
    }

    /** 视图项里唯一的通知 key 字段。 */
    private fun keyField(type: Class<*>): Field? =
        keyFields[type.name] ?: lookup(type) { current ->
            current.declaredFields.singleOrNull {
                !Modifier.isStatic(it.modifiers) && it.type == String::class.java
            }
        }?.also {
            it.isAccessible = true
            keyFields[type.name] = it
        }

    /** 沿继承链逐个类执行 [find]，命中即返回。 */
    private inline fun <T> lookup(type: Class<*>, find: (Class<*>) -> T?): T? {
        var current: Class<*>? = type
        while (current != null) {
            find(current)?.let { return it }
            current = current.superclass
        }
        return null
    }

    /** 插件里胶囊页面相关视图的资源 id。 */
    private fun ids(view: View): Ids? {
        val resources = view.resources
        ids?.let { cached -> if (cached.resources === resources) return cached }
        val resolved =
            Ids(
                resources = resources,
                leftSection = resources.getIdentifier("left_section", "id", PLUGIN_PACKAGE),
                rightSection = resources.getIdentifier("right_section", "id", PLUGIN_PACKAGE),
                iconPrimary = resources.getIdentifier("img_primary", "id", PLUGIN_PACKAGE),
            )
        if (!resolved.complete) return null
        ids = resolved
        return resolved
    }

    // ---- 状态日志 ----------------------------------------------------------------

    /**
     * 每次摆放后记录一次胶囊的实际排法，用来在真机上核对每一步是否生效；数值与上次相同（或只差 2px 以内）时不重复记录。
     * left 是图标的宽度，right 是文字实体的宽度，row = left + gap + right；align 是分段线对齐到的字缝（行内横坐标，-1 为不对齐）；
     * h 是页面高度，iconH 是图标视图高度，textH 是主文字视图高度（用来核对图标压到与文字差不多高且胶囊外高不变）。
     */
    private fun report(page: Page, root: View, leftGroup: View, rightGroup: View) {
        val text = mainTextOf(rightGroup) ?: mainTextOf(leftGroup)
        var textLeft = -1
        var textRight = -1
        if (text != null && text.visibility == View.VISIBLE) {
            // 文字实体在窗口里的范围：让开挖孔之前的位置，画到挖孔右侧时整体右移一个挖孔宽度。
            text.getLocationInWindow(location)
            textLeft = location[0] + text.compoundPaddingLeft
            textRight = location[0] + text.width - text.compoundPaddingRight
        }
        val state =
            intArrayOf(
                root.width,
                page.holeWidth,
                page.splitX,
                page.rowStart,
                page.rowWidth,
                inkWidth(inkLeaf(leftGroup), widthOf(leftGroup)),
                inkWidth(mainTextOf(rightGroup), widthOf(rightGroup)),
                text?.width ?: -1,
                text?.layout?.takeIf { it.lineCount > 0 }?.let { it.getLineWidth(0).toInt() } ?: -1,
                textLeft,
                textRight,
                root.paddingLeft,
                page.gap,
                page.splitInRow,
                root.height,
                inkLeaf(leftGroup)?.measuredHeight ?: -1,
                text?.measuredHeight ?: -1,
            )
        val previous = reported[root]
        if (previous != null && previous.size == state.size && previous.indices.all { abs(previous[it] - state[it]) <= 2 }) {
            return
        }
        reported[root] = state
        if (!page.reported) {
            page.reported = true
            ModuleLog.info("FLUID_CAPSULE_LAYOUT_CENTERED")
        }
        ModuleLog.debug("FLUID_CAPSULE_LAYOUT_STATE") {
            "w" + state[0] + " hole" + state[1] + " split" + state[2] +
                " row" + state[4] + " start" + state[3] + " left" + state[5] + " right" + state[6] +
                " text" + state[7] + " line" + state[8] + " textX" + state[9] + "-" + state[10] +
                " padStart" + state[11] + " gap" + state[12] + " align" + state[13] +
                " h" + state[14] + " iconH" + state[15] + " textH" + state[16]
        }
    }

    /** 每个页面第一次分段绘制、以及分段范围变了才记录一次。 */
    private fun reportPasses(page: Page, root: View, passes: DrawPasses) {
        val state = intArrayOf(passes.keptRight, passes.movedRight - passes.movedLeft, passes.shift)
        val previous = reportedPasses[root]
        if (previous != null && previous.contentEquals(state)) return
        reportedPasses[root] = state
        ModuleLog.debug("FLUID_CAPSULE_LAYOUT_SPLIT_DRAWN") {
            "w" + root.width + " kept" + state[0] + " moved" + state[1] + " shift" + state[2]
        }
    }

    private fun widthOf(group: View): Int = if (group.visibility == View.GONE) 0 else group.width

    /** 一组里正在显示的文字视图：取子树里最靠后的可见文字视图，没有可见的取最靠后的。 */
    private fun mainTextOf(group: View): TextView? {
        var visible: TextView? = null
        var last: TextView? = null
        findTexts(group) { text ->
            last = text
            if (text.visibility == View.VISIBLE) visible = text
        }
        return visible ?: last
    }

    private fun findTexts(view: View, found: (TextView) -> Unit) {
        if (view is TextView) {
            found(view)
            return
        }
        if (view !is ViewGroup) return
        for (index in 0 until view.childCount) {
            findTexts(view.getChildAt(index), found)
        }
    }

    // ---- 透明无边框外观：前景（文字、单色字形图标）跟随状态栏亮暗 ----------------------------------

    /**
     * 同步本模块胶囊的前景颜色，规则与滚动通知一致 [StatusScrollForeground]：亮色页面变黑、深色页面白色。
     *
     * 只作用于本模块发布的胶囊页面；页面交还原生或不再由本模块显示时恢复原色。
     * 首次应用时在页面根布局上挂一个 preDraw 监听：胶囊显示期间页面从亮色切到深色（或反之）也能立刻换色，
     * 颜色没变时不做任何写入，不产生额外重绘。
     */
    private fun syncPageForeground(page: Page, root: View) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val capsule = capsuleViewOf(root)
        val moduleCapsule = capsule != null && isShownByModule(capsule)
        val adapt =
            capsule != null &&
                FluidCloudCapsuleAppearance.shouldAdaptForeground(moduleCapsule = moduleCapsule)
        if (!adapt) {
            restorePageForeground(page)
            detachForegroundObserver(page)
            return
        }
        val color = statusBarForeground(root)
        val changed = color != page.foregroundColor
        applyPageForeground(page, root, color, changed, moduleCapsule)
        if (changed) {
            page.foregroundColor = color
            ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_ADAPTED") {
                "color#" + Integer.toHexString(color)
            }
        }
        ensureForegroundObserver(page, root)
    }

    /**
     * 按当前状态栏前景色设置页面文字与图标滤镜；保存原值以便恢复。
     *
     * 文字一律换前景色；图标只在它是模块生成的单色字形时（[FluidCloudCapsuleAppearance.shouldTintIcon]）
     * 才套 SRC_IN 前景滤镜。跟随系统时图标是插件按原色渲染的应用图标/备用图，SRC_IN 会把整块
     * 不透明区域压成同一种颜色（实心黑/白圆点），所以必须保留原色：原本没套滤镜的不动，
     * 之前套过（样式从单色切成跟随系统）的恢复原滤镜并忘掉记录。
     */
    private fun applyPageForeground(
        page: Page,
        root: View,
        color: Int,
        colorChanged: Boolean,
        moduleCapsule: Boolean,
    ) {
        val left = page.left.get()
        val right = page.right.get()
        if (left != null) applyTextForeground(page, left, color)
        if (right != null) applyTextForeground(page, right, color)
        val icon = left?.let { iconViewOf(root, it) as? ImageView } ?: return
        if (FluidCloudCapsuleAppearance.shouldTintIcon(moduleCapsule, monochromeIconOf(page))) {
            var saved = page.savedIconFilters[icon]
            if (saved == null) {
                saved = SavedFilter(icon.colorFilter)
                page.savedIconFilters[icon] = saved
            }
            // 系统或插件可能重置/换掉滤镜：每帧比对实际 colorFilter，发现被重置就重新套用，避免自适应丢失。
            val needsApply = colorChanged || saved.applied == null || icon.colorFilter !== saved.applied
            if (needsApply) {
                val filter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
                runCatching { icon.colorFilter = filter }
                    .onSuccess { saved.applied = filter }
                    .onFailure { ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_FAILED", it) { "icon" } }
            }
        } else {
            val saved = page.savedIconFilters.remove(icon) ?: return
            runCatching { icon.colorFilter = saved.original }
                .onFailure { ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_FAILED", it) { "icon restore" } }
        }
    }

    /**
     * 这条胶囊当前的图标是否是模块生成的单色字形。
     *
     * 登记表里还在时以最新发布值为准（同一条通知的图标样式可能从单色切成跟随系统、反之亦然）；
     * 已注销、退场动画期间仍挂在窗口上的页面沿用注销前最后一次登记的值。
     */
    private fun monochromeIconOf(page: Page): Boolean {
        val current = synchronized(owned) { owned[page.key]?.monochromeIcon }
        if (current != null) page.monochromeIcon = current
        return page.monochromeIcon
    }

    private fun applyTextForeground(page: Page, group: View, color: Int) {
        findTexts(group) { text ->
            if (text.currentTextColor != color) {
                if (!page.savedTextColors.containsKey(text)) {
                    page.savedTextColors[text] = SavedTextColor(text.textColors, text.currentTextColor)
                }
                runCatching { text.setTextColor(color) }
                    .onFailure { ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_FAILED", it) { "text" } }
            }
        }
    }

    /** 恢复透明胶囊外观下改过的文字颜色与图标滤镜。 */
    private fun restorePageForeground(page: Page) {
        var restored = false
        for ((text, saved) in page.savedTextColors.entries.toList()) {
            runCatching {
                val colors = saved.colors
                if (colors != null) text.setTextColor(colors) else text.setTextColor(saved.color)
            }.onFailure { ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_FAILED", it) { "text restore" } }
            restored = true
        }
        page.savedTextColors.clear()
        for ((icon, saved) in page.savedIconFilters.entries.toList()) {
            runCatching { icon.colorFilter = saved.original }
                .onFailure { ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_FAILED", it) { "icon restore" } }
            restored = true
        }
        page.savedIconFilters.clear()
        if (restored || page.foregroundColor != StatusScrollForeground.UNSET) {
            ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_RESTORED") { "restore" }
        }
        page.foregroundColor = StatusScrollForeground.UNSET
    }

    /** 页面根布局第一次应用透明前景时挂上 preDraw 监听，页面亮暗切换时同步换色。 */
    private fun ensureForegroundObserver(page: Page, root: View) {
        if (page.foregroundObserver?.get() != null && page.foregroundListener != null) return
        val pageRef = WeakReference(page)
        val listener =
            ViewTreeObserver.OnPreDrawListener {
                val currentPage = pageRef.get()
                val currentRoot = currentPage?.root?.get()
                if (currentPage != null && currentRoot != null) {
                    runCatching { syncPageForeground(currentPage, currentRoot) }
                        .onFailure {
                            ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_SYNC_FAILED", it) { "preDraw" }
                        }
                }
                true
            }
        runCatching { root.viewTreeObserver.addOnPreDrawListener(listener) }
            .onSuccess {
                page.foregroundObserver = WeakReference(root)
                page.foregroundListener = listener
            }.onFailure {
                ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_OBSERVER_FAILED", it) { "add" }
            }
    }

    private fun detachForegroundObserver(page: Page) {
        val view = page.foregroundObserver?.get()
        val listener = page.foregroundListener
        page.foregroundObserver = null
        page.foregroundListener = null
        if (view != null && listener != null) {
            runCatching { view.viewTreeObserver.removeOnPreDrawListener(listener) }
                .onFailure {
                    ModuleLog.debug("FLUID_CAPSULE_FOREGROUND_OBSERVER_FAILED", it) { "remove" }
                }
        }
    }

    /**
     * 状态栏此刻的前景色：沿用滚动通知的 [StatusScrollForeground.resolve] 取色顺序
     * （时钟色 → 样式色 → 状态栏图标色 → 夜间模式兜底）；样式色缓存与滚动通知一样保留最近一次
     * 取到的实际前景色，避免时钟暂时取不到时退化到夜间模式猜测。
     */
    private fun statusBarForeground(root: View): Int {
        val clockColor = locateClock(root)?.currentTextColor
        if (clockColor != null && StatusScrollForeground.hasAlpha(clockColor)) {
            foregroundStyleColor = clockColor
        }
        val night =
            (root.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        val color =
            StatusScrollForeground.resolve(
                clockColor = { clockColor },
                styleColor = foregroundStyleColor,
                statusBarIconColor = {
                    NotificationIconMonoBridge.access?.lastStatusBarColor ?: StatusScrollForeground.UNSET
                },
                nightMode = { night },
            )
        if (color != StatusScrollForeground.UNSET) {
            foregroundStyleColor = color
        }
        return color
    }

    /**
     * 定位状态栏时钟（按窗口根缓存）：优先资源 id，取不到时按类名/资源名兜底；共用
     * [StatusBarClockLocator]。找不到时做负缓存，默认 1 秒内不重复遍历视图树（preDraw 每帧调用）。
     */
    private fun locateClock(root: View): TextView? {
        val windowRoot = root.rootView
        val sameWindow = clockRoot?.get() === windowRoot
        val cached = clockView?.get()
        if (sameWindow) {
            if (cached != null && cached.parent != null) return cached
            if (cached == null && clockMissing && SystemClock.uptimeMillis() < clockNextSearchAt) {
                return null
            }
        }
        val found =
            StatusBarClockLocator.find(
                windowRoot,
                StatusBarClockRules.Priority.ANDROID_STATUS_BAR_CLOCK_FIRST,
            )
        clockRoot = WeakReference(windowRoot)
        clockView = found?.let { WeakReference(it) }
        clockMissing = found == null
        clockNextSearchAt =
            if (found == null) SystemClock.uptimeMillis() + CLOCK_MISSING_RETRY_MS else 0L
        return found
    }

    /** 被调成透明无边框外观的胶囊背景与边框：原 drawable（用于核对是否仍是同一份）与原透明度。 */
    private class BackgroundState(
        val drawable: Drawable,
        val originalAlpha: Int,
        val foreground: Drawable?,
        val foregroundAlpha: Int,
    )

    /** 文字视图被透明前景改色前的原颜色（ColorStateList 与单色兜底）。 */
    private class SavedTextColor(val colors: ColorStateList?, val color: Int)

    /** 图标视图被透明前景加上滤镜前的原滤镜与本次套用的滤镜（用于被系统/插件重置后补回）。 */
    private class SavedFilter(val original: ColorFilter?) {
        var applied: ColorFilter? = null
    }

    /** 一个胶囊页面：根布局（左组 | 避让区 | 右组）里的左右两组、所属胶囊的通知 key，以及最近一次测量与摆放的结果。 */
    private class Page(
        key: String,
        root: View,
        left: View,
        right: View,
        monochromeIcon: Boolean,
    ) {
        /** 所属胶囊的通知 key：与当前胶囊的 key 不同、或登记表里没有这个 key 时，这个页面不再归布局处理。 */
        val key: String = key

        /** 图标是否为模块生成的单色字形（见 [monochromeIconOf]）；只有为真时才给图标套前景色滤镜。 */
        var monochromeIcon: Boolean = monochromeIcon

        /** 页面根布局：记录退回原生排法的原因时按它去重。 */
        val root = WeakReference(root)

        /**
         * 通知已注销，但页面还挂在窗口上（退场动画期间）：沿用注销前的排法，
         * 直到页面脱离窗口才恢复，见 [retirePagesOf]。
         */
        var retired: Boolean = false

        /** 是否已经为这个页面挂上「脱离窗口时恢复」的监听。 */
        var releaseArmed: Boolean = false

        val left = WeakReference(left)
        val right = WeakReference(right)

        /** 最近一次测量是否由这里完成：是则摆放与分段绘制由这里接管，否则交还原生。 */
        var manual: Boolean = false

        /** 最近一次摆放之后是否已经经过分段绘制（见 [drawSplit]）；用来每次摆放后只记录一次绘制范围。 */
        var drawn: Boolean = false

        /** 这一行内容的宽度（图标 + 间距 + 文字，不含挖孔）。 */
        var rowWidth: Int = 0

        /** 这一行内容在页面根布局里的横坐标（左端）。 */
        var rowStart: Int = 0

        /** 挖孔宽度（像素）；内容不需要让开挖孔时为 0。 */
        var holeWidth: Int = 0

        /** 挖孔左缘在页面根布局里的横坐标，即绘制时的分段线；挖孔宽度为 0 时无意义。 */
        var splitX: Int = 0

        /** 图标与文字之间的间距（像素）。 */
        var gap: Int = 0

        /** 分段线对齐到的字缝在行内的横坐标；不对齐时为 -1。 */
        var splitInRow: Int = -1

        /** 上一次摆放时图标、文字各自在组内的横坐标：下一次摆放先按它摆，再核对。 */
        var leftInset: Int = 0
        var rightInset: Int = -1

        /** 被本模块压小的图标视图，以及它被改前的原始宽高（像素）；页面交还原生时按原始宽高还原。 */
        var resizedIcon: WeakReference<View>? = null
        var iconOriginalWidth: Int = 0
        var iconOriginalHeight: Int = 0

        /** 这一行里的各段内容在行内的横向范围：图标不能被分段线切开。 */
        var leaves: List<Leaf> = emptyList()

        /** 是否已记录过「居中的连续内容已生效」。 */
        var reported: Boolean = false

        /** 页面文字组里正在显示的文字视图：滚动分段对齐与原生跑马灯治理都按它进行。 */
        var rightText: WeakReference<TextView>? = null

        /** 这个页面的文字视图是否被关掉了横向渐隐边缘（页面交还原生时恢复）。 */
        var calmedFading: Boolean = false

        /** 治理前文字视图的前景层（插件给溢出文字加的黑渐变），页面交还原生时放回去。 */
        var savedForeground: Drawable? = null

        /** 文字的字形边界网格与分段阈值；还没有算出来时为 null（按挖孔左缘静态分段）。 */
        var glyphGrid: GlyphGrid? = null

        /** 两遍渐隐遮罩的 Shader 缓存；遮罩的渐变区间、平台与渐隐宽度不变时复用。 */
        var fadeFirst: FadeShader? = null
        var fadeSecond: FadeShader? = null

        /** 上次记过日志的渐隐几何签名。 */
        var fadeReported: String? = null

        /** 透明前景改过颜色的文字视图 → 原颜色。 */
        val savedTextColors = WeakHashMap<TextView, SavedTextColor>()

        /** 透明前景加过滤镜的图标视图 → 原滤镜。 */
        val savedIconFilters = WeakHashMap<ImageView, SavedFilter>()

        /** 当前页面上应用的透明前景色；未应用时为 StatusScrollForeground.UNSET。 */
        var foregroundColor: Int = StatusScrollForeground.UNSET

        /** 透明前景 preDraw 监听所在的页面根布局与监听器。 */
        var foregroundObserver: WeakReference<View>? = null
        var foregroundListener: ViewTreeObserver.OnPreDrawListener? = null
    }

    /** 渐隐遮罩 Shader 的缓存签名：渐变区间、两端透明平台与渐隐宽度。 */
    private data class FadeKey(
        val left: Float,
        val right: Float,
        val leftPlateau: Float,
        val leftFade: Float,
        val rightPlateau: Float,
        val rightFade: Float,
    )

    /** 缓存的渐隐 Shader 与其签名。 */
    private class FadeShader(val key: FadeKey, val shader: Shader)

    /**
     * 滚动文字的字形边界网格：未滚动时（scrollX = 0）各字形边界在页面根布局里的横坐标，升序。
     *
     * @property layout 生成网格时的文字排版；排版换了（文字或宽度变了）网格作废。
     * @property inkX 文字实体左缘在页面里的横坐标（文字视图左缘 + 左内边距）。
     * @property positions 字形边界的横坐标（含首尾）。
     * @property anchorX 分段阈值在页面里的横坐标：静止时正好落在字形边界上，不把字切开。
     * @property splitX 生成网格时的挖孔左缘；挖孔位置变了网格作废。
     * @property splitInRow 生成网格时的静态对齐位置（[Page.splitInRow]）。
     * @property maxGlyph 相邻字形边界的最大间距：整字裁剪边逐帧跳动的最大幅度。
     */
    private class GlyphGrid(
        val layout: Layout,
        val inkX: Int,
        val positions: FloatArray,
        val anchorX: Float,
        val splitX: Int,
        val splitInRow: Int,
        val maxGlyph: Float,
    )

    /** 已解析的插件资源 id；任一为 0 表示这份插件里没有对应的视图。 */
    private class Ids(
        val resources: android.content.res.Resources,
        val leftSection: Int,
        val rightSection: Int,
        val iconPrimary: Int,
    ) {
        val complete: Boolean
            get() = leftSection != 0 && rightSection != 0
    }

    /** 退回宿主原生排法的日志码前缀，后面接原因：FLUID_CAPSULE_LAYOUT_FALLBACK_<原因>。 */
    private const val FALLBACK = "FLUID_CAPSULE_LAYOUT_FALLBACK_"

    /** 流体云插件（SystemUIPlugin.apk）的资源包名。 */
    private const val PLUGIN_PACKAGE = "com.oplus.systemui.plugins"

    /** 插件的胶囊视图：页面根布局向上几层之内就是它。 */
    private const val CAPSULE_VIEW = "com.oplus.systemui.plugins.seedling.capsule.ui.view.CapsuleView"

    /** 登记的胶囊数量上限：通知移除后不逐条注销，超出后淘汰最早的。 */
    private const val OWNED_LIMIT = 64

    /** 量一组自然宽度时的上限（像素）：窗口宽度还取不到时使用，远宽于任何胶囊，又不会在第三方视图的算术里溢出。 */
    private const val NATURAL_LIMIT = 1 shl 13

    /** 挖孔宽度超过窗口宽度的这个分之一时视为不可信。 */
    private const val MAX_CUTOUT_PART = 3

    /** 向上找胶囊视图最多经过的层数：页面根布局之上是 2 层，页面里的文字视图之上是 7 层，再多留几层。 */
    private const val MAX_ANCESTORS = 12

    /** 求「可用宽度」时传入的内容宽度：足够大，结果只取决于时钟与电池留出的空间。 */
    private const val UNBOUNDED = Int.MAX_VALUE / 4

    /** 渐隐遮罩的不透明与透明颜色（DST_IN 只取 alpha，白色即可）。 */
    private const val FADE_OPAQUE = -1
    private const val FADE_CLEAR = 0x00FFFFFF

    /** 时钟找不到时的重查间隔：preDraw 每帧调用定位，负缓存避免反复遍历整棵状态栏视图树。 */
    private const val CLOCK_MISSING_RETRY_MS = 1000L
}

