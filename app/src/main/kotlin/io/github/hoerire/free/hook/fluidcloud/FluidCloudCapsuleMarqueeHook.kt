package io.github.hoerire.free.hook.fluidcloud

import android.graphics.Rect
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.logic.fluidcloud.FluidCloudMarqueeMotion
import io.github.hoerire.free.runtime.OemReflection
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 胶囊文字滚动：只向左、从开头滚到末尾，最后一个字完整滚出左侧边界后回调收起（灵动通知只滚一遍）。
 *
 * 滚动直接作用在原生胶囊的文字视图上，不改模板、不动图标：文字视图绑定时就是单行、不省略的宽行，
 * 用 scrollTo 让它按时间连续左移（不取整到字缝，逐帧位移均匀）；挖孔处的分段绘制
 * （[FluidCloudCapsuleLayoutHook.drawSplit]）每帧按当前偏移落在字形边界上的位置切分，任何一帧都不切字。
 * 滚动期间把文字视图自己的绘制裁在它的边界内，滚出去的文字不会压到图标上。
 *
 * 完成条件是「整行完全滚出左侧裁剪边界」：滚动距离 = 文字整行宽度 + 行首到裁剪左缘的内边距
 * （[FluidCloudMarqueeMotion.exitDistancePx]），不是只把末尾滚到文字视图右缘。
 *
 * 只滚动页面当前的主文字视图（由 [bindPageText] 登记的、页面文字组里正在显示的那个）：同一模型上
 * 历史绑定过的其它文字视图（旧页面、隐藏内容页等）不加入滚动，不会把它们的测量超时或隐藏当成完成。
 * 起滚前主文字视图一直不可见或量不到布局时静默停止（不是完成，不回调）；起滚后暂时不可见
 * （系统胶囊顶替时原生动画把本模块胶囊设为不可见）暂停推进，重新可见后接着滚完；[ScrollCallback.onFinished]
 * 只在整行滚出左侧边界时回调一次。[ScrollCallback.onMeasured] 也只回报一次：需要滚动会在第一帧真正可见、
 * 开始滚动前回报 true，不需要滚动回报 false 且不再有 onFinished。
 *
 * 没有使用原生跑马灯：它的速度是平台固定值（本机 framework 的 TextView.Marquee 为每秒 30dp，
 * 调整需要反射框架私有字段），也没有「滚完」回调，无法照用滚动通知的「滚动速度」。
 * 插件绑定文字时遗留在视图上的原生跑马灯与两缘抹黑层由布局钩子停掉并恢复
 * （[FluidCloudCapsuleLayoutHook.calmNativeTicker]），这里只管逐帧推进。
 *
 * - 只有文字的实测宽度超过文字视图的可用宽度才滚动（长消息），不超过时静止（短消息）；
 * - 量宽前先核对文字：布局与绑定一致，主文字视图的绑定与本次发布的文字一致才量；
 * - 每个文字视图由一个滚动会话逐帧推进，胶囊隐藏或移除后不再排队帧回调；
 * - 范围：只处理 [claim] 登记过的模型的主文字视图，系统原生流体云与展开后的卡片不受影响；
 * - 入口：[scroll]、[isScrolling]、[stopScroll]、[stopAllScrolls]、[bindPageText]、[releasePageTexts]；
 *   显示多久、何时收起胶囊由调用方决定。
 */
internal class FluidCloudCapsuleMarqueeHook(private val module: XposedModule) {

    /** 在插件类加载器就绪后安装，与胶囊尺寸钩子同批；插件重新加载后对新类再次安装。 */
    fun install(pluginLoader: ClassLoader) {
        runCatching {
            // 插件重新加载后页面登记全部作废：旧视图不再算主文字视图。
            synchronized(lock) { mainTexts.clear() }
            val switchClass =
                OemReflection.loadOrNull(pluginLoader, CONTENT_SWITCH_VIEW)
                    ?: return skipped("CONTENT_SWITCH_VIEW")
            // 插件类的方法对类本身查找，不走 OemReflection.findMethod 的全局缓存：
            // 插件重新加载后类名不变、类是新的，缓存里是上一个类加载器的旧方法。
            val currentView =
                pluginMethod(switchClass, "getCurrentView") ?: return skipped("CURRENT_VIEW")
            val textViewClass = currentView.returnType
            if (!TextView::class.java.isAssignableFrom(textViewClass)) return skipped("TEXT_VIEW")
            // 绑定方法按签名定位，不依赖混淆后的方法名：参数为「文字、最大行数、repeat」。
            val bind =
                textViewClass.declaredMethods.singleOrNull { candidate ->
                    !Modifier.isStatic(candidate.modifiers) &&
                        candidate.returnType == Void.TYPE &&
                        candidate.parameterCount == 3 &&
                        candidate.parameterTypes[0] == CharSequence::class.java &&
                        candidate.parameterTypes[1] == Int::class.javaObjectType &&
                        candidate.parameterTypes[2] == Int::class.javaObjectType
                } ?: return skipped("BIND")
            bind.isAccessible = true
            module
                .hook(bind)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(HOOK_ID)
                .intercept { hookCall ->
                    val result = hookCall.proceed()
                    (hookCall.thisObject as? TextView)?.let { view -> onTextBound(view) }
                    result
                }
            ModuleLog.info("FLUID_CAPSULE_MARQUEE_HOOK_INSTALLED")
        }.onFailure { ModuleLog.warn("FLUID_CAPSULE_MARQUEE_HOOK_FAILED", it) }
    }

    /**
     * 胶囊里的主文字视图重新绑定了文字：登记在案的页面主文字视图才处理，按 [ScrollRequest.onTextBound]
     * 核对文字是否换了。插件在后台线程绑定文字，转到主线程再处理。
     */
    private fun onTextBound(view: TextView) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (offMainReported.compareAndSet(false, true)) ModuleLog.debug { "FLUID_CAPSULE_MARQUEE_BOUND_OFF_MAIN" }
            mainHandler.post { onTextBound(view) }
            return
        }
        runCatching {
            val key = synchronized(lock) { mainTexts[view] }
            if (key != null) {
                requestForKey(key)?.onTextBound(view, key)
            }
            ModuleLog.debug { "FLUID_CAPSULE_MARQUEE_BOUND" }
        }.onFailure { ModuleLog.warn("FLUID_CAPSULE_MARQUEE_BIND_FAILED", it) }
    }

    /** 安装阶段缺少合同项：只发生一次，记 warn（不依赖诊断模式，也不受日志镜像限速影响）。 */
    private fun skipped(part: String) {
        ModuleLog.warn("FLUID_CAPSULE_MARQUEE_HOOK_SKIPPED_" + part, null)
    }

    companion object {
        /** 胶囊文字滚动的回调，都在主线程。 */
        interface ScrollCallback {
            /**
             * 模型的胶囊主文字视图完成量宽：每次请求至多一次。
             *
             * @param scrolls 是否需要滚动。为真表示已开始滚动，整行滚出左侧边界后会回调一次 [onFinished]；
             *   为假表示文字保持静止，不会再有 [onFinished]，由调用方收起。
             */
            fun onMeasured(scrolls: Boolean)

            /**
             * 整行内容已全部从右往左滚过、最后一个字完整越过胶囊左侧边界（文字视图左侧裁剪边）。
             * 每次请求至多一次，只在量出需要滚动并真正滚完后回调；隐藏、移除、中止都不回调。
             */
            fun onFinished()
        }

        /** 保护下面几张映射表；登记与绑定回调都在主线程，加锁只为避免推测性问题。 */
        private val lock = Any()

        /** 每个已登记的模型对应的通知 key。 */
        private val claimedKeys = WeakHashMap<Any, String>()

        /** 每个通知 key 的页面主文字视图（文字组里正在显示的那个，由 [bindPageText] 登记）：只滚动它。 */
        private val mainTexts = WeakHashMap<TextView, String>()

        /** 「文字在后台线程上绑定」只记一次。 */
        private val offMainReported = AtomicBoolean(false)

        /** 进行中的滚动请求，按模型索引。 */
        private val scrollRequests = WeakHashMap<Any, ScrollRequest>()

        /** 滚动过的文字视图：页面离开时把它们的滚动位置与裁剪范围还原，不影响之后复用这些视图的其它胶囊。 */
        private val scrolledViews = WeakHashMap<TextView, Boolean>()

        /** 逐帧推进用的 Choreographer：只在主线程取。 */
        private val choreographer: Choreographer by lazy { Choreographer.getInstance() }

        /** 把后台线程上的文字绑定转到主线程。 */
        private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

        /** View.isAggregatedVisible()：隐藏 API，只查一次；取不到时按可见处理。 */
        private val aggregatedVisibleMethod: Method? by lazy {
            runCatching { View::class.java.getMethod("isAggregatedVisible") }.getOrNull()
        }

        /** 登记一个模块自己构造的胶囊模型和它的通知 key；重复登记无副作用。 */
        fun claim(model: Any, key: String) {
            synchronized(lock) { claimedKeys[model] = key }
        }

        /** 模型对应的通知 key；没有登记时为 null。 */
        private fun keyOf(model: Any): String? = synchronized(lock) { claimedKeys[model] }

        /** 通知 key 当前进行中的滚动请求；没有时为 null。 */
        private fun requestForKey(key: String): ScrollRequest? =
            synchronized(lock) {
                scrollRequests.entries.firstOrNull { claimedKeys[it.key] == key }?.value
            }

        /**
         * 让模型的主文字视图在超过可用宽度时开始滚动一遍。
         *
         * 只滚动页面当前的主文字视图（[bindPageText] 登记）；页面还没排好时请求先挂起，排好登记时再接上。
         * 同一模型重复调用时，上一次滚动先静默停止（不回调），再按新请求重新开始。
         *
         * @param model 由模块构造并经 [claim] 登记的胶囊模型。
         * @param rounds 滚动轮数，小于 1 时按 1 处理。灵动通知固定传 1：只滚一遍，滚完即收。
         * @param pxPerSecond 滚动速度（像素/秒），小于 1 时按 1 处理。
         * @param callback 测量与结束的回调；文字不超过可用宽度时只有一次 [ScrollCallback.onMeasured]。
         */
        fun scroll(model: Any, rounds: Int, pxPerSecond: Int, callback: ScrollCallback) {
            val key = keyOf(model)
            val previous = synchronized(lock) { scrollRequests.remove(model) }
            previous?.stop()
            val request =
                ScrollRequest(rounds.coerceAtLeast(1), pxPerSecond.coerceAtLeast(1).toFloat(), callback)
            synchronized(lock) { scrollRequests[model] = request }
            if (key != null) {
                val main = synchronized(lock) { mainTexts.entries.firstOrNull { it.value == key }?.key }
                if (main != null) request.onPageText(key, main)
            }
        }

        /**
         * 模型是否已有进行中的滚动请求（含等待主文字视图登记、等待量宽）：还没有结束（仍在滚动，
         * 或者还未量完）。发布成功后据此决定要不要重新请求：已有请求时不再请求，正在滚动的文字不会被拨回开头。
         */
        fun isScrolling(model: Any): Boolean = synchronized(lock) { scrollRequests.containsKey(model) }

        /** 停止模型的文字滚动，文字立即放回开头；模型没有在滚动时不做任何事。不回调。 */
        fun stopScroll(model: Any) {
            val request = synchronized(lock) { scrollRequests.remove(model) } ?: return
            request.stop()
        }

        /** 停止全部滚动，文字立即放回开头。不回调。 */
        fun stopAllScrolls() {
            val requests =
                synchronized(lock) {
                    val all = scrollRequests.values.toList()
                    scrollRequests.clear()
                    all
                }
            requests.forEach { it.stop() }
        }

        /**
         * 胶囊页面排好之后，把页面文字组里正在显示的文字视图登记为这个通知 key 的主文字视图；
         * 有进行中的滚动请求时立即接上（换用了新的主文字视图时，旧会话静默停止）。
         *
         * @param key 页面所属胶囊的通知 key。
         * @param view 页面文字组里正在显示的文字视图。
         */
        fun bindPageText(key: String, view: TextView) {
            synchronized(lock) {
                // 同一个 key 只认当前显示的主文字视图：页面换用了别的视图实例时，旧视图不再代表主文字。
                mainTexts.entries.removeAll { it.value == key && it.key !== view }
                mainTexts[view] = key
            }
            requestForKey(key)?.onPageText(key, view)
        }

        /** [view] 是不是这个通知 key 的主文字视图；只在主线程调用。 */
        private fun isMainText(key: String?, view: TextView): Boolean {
            if (key == null) return false
            return synchronized(lock) { mainTexts[view] == key }
        }

        private fun markScrolled(view: TextView) {
            synchronized(lock) { scrolledViews[view] = true }
        }

        private fun unmarkScrolled(view: TextView) {
            synchronized(lock) { scrolledViews.remove(view) }
        }

        /**
         * 页面不再由本模块排版：还原它的文字视图在滚动期间改动过的滚动位置与裁剪范围，并撤销主文字视图登记。
         * 只在主线程调用。
         *
         * @param group 页面里的一个组（图标组或文字组）。
         */
        fun releasePageTexts(group: View?) {
            if (group == null) return
            findTextViews(group) { view ->
                val scrolled =
                    synchronized(lock) {
                        mainTexts.remove(view)
                        scrolledViews.remove(view) != null
                    }
                if (scrolled) {
                    view.scrollTo(0, 0)
                    view.clipBounds = null
                }
            }
        }

        private fun findTextViews(view: View, found: (TextView) -> Unit) {
            if (view is TextView) {
                found(view)
                return
            }
            if (view !is ViewGroup) return
            for (index in 0 until view.childCount) {
                findTextViews(view.getChildAt(index), found)
            }
        }

        /** View.isAggregatedVisible()：取不到时按可见处理。 */
        private fun capsuleTextVisible(view: View): Boolean =
            runCatching { aggregatedVisibleMethod?.invoke(view) as? Boolean }.getOrNull() ?: true

        /**
         * 一次滚动请求：只对应页面当前的一个主文字视图（换用新的主文字视图时替换会话）。
         *
         * 量宽结果只回报一次 [ScrollCallback.onMeasured]；量出要滚后，只有当前会话整行滚出左侧边界
         * 才回报一次 [ScrollCallback.onFinished]。起滚前中止（一直不可见、量不到布局超时）静默丢弃，不回报；
         * 起滚后暂时不可见只暂停推进，重新可见接着滚完。
         * 换绑成新文字时旧会话静默作废，新文字重新量过、整行滚出左侧后才回报完成。
         */
        class ScrollRequest(
            val rounds: Int,
            val pxPerSecond: Float,
            private val callback: ScrollCallback,
        ) {
            private var session: ScrollSession? = null
            private var measuredReported = false
            private var released = false

            /** 页面主文字视图登记：接上或更新这次请求唯一的滚动会话。 */
            fun onPageText(key: String, view: TextView) {
                if (released) return
                val current = session
                if (current != null && current.target === view && !current.ended) {
                    // 同一个文字视图重新排布/绑定：文字没换就沿用当前滚动，不把文字拨回开头。
                    if (current.rebindNeeded(view)) replace(current, view, key)
                    return
                }
                if (current != null) current.stop()
                start(view, key)
            }

            /** 主文字视图重新绑定文字：文字没变沿用当前滚动，换了文字就按新文字重新量。 */
            fun onTextBound(view: TextView, key: String) {
                if (released) return
                val current = session ?: return
                if (current.target !== view) return
                if (current.rebindNeeded(view)) replace(current, view, key)
            }

            private fun replace(old: ScrollSession, view: TextView, key: String) {
                old.stop()
                start(view, key)
            }

            private fun start(view: TextView, key: String) {
                val created = ScrollSession(view, key, this)
                session = created
                created.start()
            }

            fun onMeasured(view: ScrollSession, scrolls: Boolean) {
                if (released || view !== session) return
                if (!measuredReported) {
                    measuredReported = true
                    if (!scrolls) {
                        // 文字不超过可用宽度：只回报这一次，之后不再滚动、不再有 onFinished。
                        session = null
                        release()
                        callback.onMeasured(false)
                        return
                    }
                    callback.onMeasured(true)
                    return
                }
                if (!scrolls) {
                    // 已回报要滚（滚动中换了文字）而新文字不用滚：静默结束，不把没滚过的内容当成完成回报。
                    session = null
                    release()
                }
            }

            fun onFinished(view: ScrollSession) {
                if (released || view !== session) return
                session = null
                release()
                callback.onFinished()
            }

            /** 起滚前的会话中止（一直不可见、测量超时）：静默丢弃，不回报完成。 */
            fun onAborted(view: ScrollSession) {
                if (view !== session) return
                session = null
                release()
            }

            fun stop() {
                if (released) return
                released = true
                val current = session
                session = null
                current?.stop()
                synchronized(lock) { scrollRequests.values.remove(this) }
            }

            private fun release() {
                released = true
                synchronized(lock) { scrollRequests.values.remove(this) }
            }
        }

        /** 单个主文字视图的滚动会话：等布局完成后按实测宽度决定是否滚动，逐帧按时间连续推进直到整行滚出左侧。 */
        class ScrollSession(
            private val view: TextView,
            private val key: String?,
            private val request: ScrollRequest,
        ) {
            /** 整行完全滚出左侧裁剪边界所需的滚动距离（像素）。 */
            private var distance = 0f

            /** 量出 [distance] 时视图上绑定的文字；尚未测量时为 null。 */
            var measuredText: CharSequence? = null
                private set

            var ended: Boolean = false
                private set
            private var startedAtNanos = 0L
            private var lastOffset = 0

            /** 起滚后不可见的起始帧时间；重新可见时把起滚时刻顺延隐藏时长，从暂停处接着滚。 */
            private var pausedAtNanos = 0L
            private var attempts = 0
            private var hiddenFrames = 0
            private var seenVisible = false
            private var reportedScroll = false

            /** 文字视图的裁剪范围是不是这个会话设置的；是的话文字放回开头时要还原。 */
            private var clipped = false

            /** 这个会话挪动的那一个文字视图。 */
            val target: TextView
                get() = view

            /** 文字视图所在的页面根布局：分段裁剪与渐隐遮罩在它的绘制里，滚动时随文字视图一起重绘。
             *  每帧现取：会话建立时页面可能还没登记，取早了会一直为空。 */
            private val pageRoot: View?
                get() = FluidCloudCapsuleLayoutHook.pageRootOf(view)

            /**
             * 重新绑定后这个会话是否需要作废：已经量过宽度、而视图上绑定的文字换了
             * （同一条通知的更新换了文案）。还在等布局的会话由 measure 的核对自行接上，不在这里作废。
             */
            fun rebindNeeded(view: TextView): Boolean {
                val measured = measuredText ?: return false
                return !textEquals(view.text, measured)
            }

            private val measureFrame = Choreographer.FrameCallback { measure() }
            private val scrollFrame = Choreographer.FrameCallback { nanos -> step(nanos) }

            fun start() {
                view.scrollTo(0, 0)
                choreographer.postFrameCallback(measureFrame)
            }

            /** 外部停止（替换、取消、页面交还）：不再排队帧回调、不再回报，文字立即放回开头。 */
            fun stop() {
                if (ended) return
                ended = true
                choreographer.removeFrameCallback(measureFrame)
                choreographer.removeFrameCallback(scrollFrame)
                resetView()
            }

            /** 起滚前静默中止（一直不可见、测量超时）：还原文字视图，不回报完成。 */
            private fun abort(reason: String) {
                if (ended) return
                ended = true
                choreographer.removeFrameCallback(measureFrame)
                choreographer.removeFrameCallback(scrollFrame)
                ModuleLog.debug("FLUID_CAPSULE_MARQUEE_ABORT") {
                    reason + " attached" + view.isAttachedToWindow + " shown" + view.isShown +
                        " aggregated" + capsuleTextVisible(view)
                }
                resetView()
                request.onAborted(this)
            }

            /** 自然滚完：停在末尾（整行已滚出左侧），等胶囊离开、页面交还原生时再放回开头。 */
            private fun finish() {
                if (ended) return
                ended = true
                choreographer.removeFrameCallback(measureFrame)
                choreographer.removeFrameCallback(scrollFrame)
                request.onFinished(this)
            }

            /** 把这个文字视图放回开头，并还原滚动会话设置的裁剪范围。 */
            private fun resetView() {
                view.scrollTo(0, 0)
                if (!clipped) return
                clipped = false
                view.clipBounds = null
                unmarkScrolled(view)
            }

            /**
             * 把文字视图自己的绘制裁在它的边界内：它的上一层不裁剪子视图，滚出边界的内容要在这里裁掉。
             * 插件自己给文字视图设了裁剪范围时不改它。滚动过的文字视图记下来，页面离开时还原（见 [releasePageTexts]）。
             */
            private fun clipToBounds() {
                val current = view.clipBounds
                if (!clipped) {
                    if (current != null) return
                    clipped = true
                    markScrolled(view)
                }
                if (current == null || current.width() != view.width || current.height() != view.height) {
                    view.clipBounds = Rect(0, 0, view.width, view.height)
                }
            }

            private fun measure() {
                if (ended) return
                val layout = view.layout
                if (view.width <= 0 || layout == null || layout.lineCount == 0 || !layoutIsCurrent(layout)) {
                    // 文字视图还没布局（胶囊尚未挂上），或者布局还不是当前要显示的文字：下一帧再看，等待有上限。
                    if (++attempts < MAX_WAIT_FRAMES) {
                        choreographer.postFrameCallback(measureFrame)
                    } else {
                        // 等不到可用布局：静默中止（不回报不滚动、也不回报完成），由调用方的量宽截止收尾。
                        abort("MEASURE_TIMEOUT")
                    }
                    return
                }
                val available = view.width - view.compoundPaddingLeft - view.compoundPaddingRight
                val lineWidth = layout.getLineWidth(0)
                val fade = fadingEdgeWidth(view)
                val overflow =
                    FluidCloudMarqueeMotion.distancePx(
                        textWidthPx = lineWidth,
                        viewWidthPx = available.toFloat(),
                        fadeWidthPx = fade.toFloat(),
                    )
                measuredText = view.text
                if (overflow <= 0f) {
                    ended = true
                    request.onMeasured(this, scrolls = false)
                    return
                }
                // 完成距离 = 整行宽度 + 行首到裁剪左缘的内边距（向上取整）：最后一个字完整滚出左侧边界。
                distance =
                    ceil(
                        FluidCloudMarqueeMotion.exitDistancePx(lineWidth, view.compoundPaddingLeft.toFloat()),
                    )
                ModuleLog.debug {
                    "FLUID_CAPSULE_MARQUEE_MEASURE_w" + available + "_line" + lineWidth.toInt() +
                        "_d" + distance.toInt() + "_p" + view.compoundPaddingLeft
                }
                // 等布局用掉的等待次数不计入后面「等待胶囊可见」的次数。
                attempts = 0
                clipToBounds()
                // 量出要滚动后，等第一帧真正可见再回报 onMeasured(true)：不可见时由量宽截止收尾，不会进入无人收回的滚动状态。
                choreographer.postFrameCallback(scrollFrame)
            }

            /**
             * 布局是不是「当前要显示的文字」的布局。
             *
             * 两条核对，任何一条不满足都等：
             * - 布局文字 = 视图绑定的文字：布局被复用（上一个文字的布局还没重建）时量出的是旧宽度；
             * - 主文字视图的绑定文字 = 本模块发布的文字（[FluidCloudCapsuleLayoutHook.publishedTextOf]，
             *   主文字视图由 [bindPageText] 按 key 登记）：重新绑定落后于发布时，绑定的还是上一条的文字，
             *   量它得出的宽度不代表本次要显示的长消息。
             */
            private fun layoutIsCurrent(layout: Layout): Boolean {
                val bound = view.text
                if (!textEquals(layout.text, bound)) return false
                if (!isMainText(key, view)) return true
                val published = FluidCloudCapsuleLayoutHook.publishedTextOf(key ?: return true) ?: return true
                return textEquals(bound, published)
            }

            /** 文字内容是否相同：先比长度，再比内容。 */
            private fun textEquals(a: CharSequence, b: CharSequence): Boolean {
                if (a.length != b.length) return false
                if (a is String && b is String) return a == b
                for (index in a.indices) {
                    if (a[index] != b[index]) return false
                }
                return true
            }

            /**
             * 文字视图右缘渐隐的宽度：系统的横向渐隐，或者插件给文字视图加在前景上的渐隐层
             * （图层向右缩进到视图右缘之间，文字放不下时才加）。只用来判断文字是否需要滚动。
             */
            private fun fadingEdgeWidth(view: TextView): Int {
                val fading = if (view.isHorizontalFadingEdgeEnabled) view.horizontalFadingEdgeLength else 0
                val layers = view.foreground as? LayerDrawable ?: return fading
                if (layers.numberOfLayers <= 0) return fading
                val inset = runCatching { layers.getLayerInsetLeft(0) }.getOrDefault(0)
                return max(fading, view.width - inset)
            }

            /** 起滚后不可见（系统胶囊顶替时原生动画把本模块胶囊设为不可见）：暂停推进并等重新可见。 */
            private fun pause(frameNanos: Long) {
                if (pausedAtNanos == 0L) {
                    pausedAtNanos = frameNanos
                    ModuleLog.debug("FLUID_CAPSULE_MARQUEE_PAUSED") {
                        "attached" + view.isAttachedToWindow + " shown" + view.isShown +
                            " aggregated" + capsuleTextVisible(view)
                    }
                }
                choreographer.postFrameCallback(scrollFrame)
            }

            /** 重新可见：起滚时刻顺延隐藏时长，文字从暂停处接着滚，不跳进度。 */
            private fun resume(frameNanos: Long) {
                val hiddenNanos = frameNanos - pausedAtNanos
                startedAtNanos += hiddenNanos
                pausedAtNanos = 0L
                ModuleLog.debug("FLUID_CAPSULE_MARQUEE_RESUMED") { "hidden" + hiddenNanos / NANOS_PER_MILLIS }
            }

            private fun step(frameNanos: Long) {
                if (ended) return
                val visible = view.isAttachedToWindow && view.isShown && capsuleTextVisible(view)
                if (visible) {
                    if (pausedAtNanos != 0L) resume(frameNanos)
                    seenVisible = true
                    hiddenFrames = 0
                } else if (reportedScroll) {
                    // 起滚后不可见不中止会话：暂停推进，等重新可见接着滚完；胶囊离开由控制器 stopScroll 结束。
                    pause(frameNanos)
                    return
                } else {
                    if (seenVisible) {
                        // 起滚前暂时不可见：容忍极短闪烁，持续不可见则静默中止，由量宽截止收尾。
                        if (++hiddenFrames > HIDDEN_GRACE_FRAMES) {
                            abort("HIDDEN")
                            return
                        }
                    } else if (++attempts >= MAX_WAIT_FRAMES) {
                        // 一直没显示出来：静默中止，不回报完成。
                        abort("NEVER_VISIBLE")
                        return
                    }
                    choreographer.postFrameCallback(scrollFrame)
                    return
                }
                if (startedAtNanos == 0L) startedAtNanos = frameNanos
                if (!reportedScroll) {
                    reportedScroll = true
                    request.onMeasured(this, scrolls = true)
                    if (ended) return
                }
                clipToBounds()
                val elapsed = (frameNanos - startedAtNanos) / NANOS_PER_MILLIS
                val state =
                    FluidCloudMarqueeMotion.stateAt(elapsed, distance, request.pxPerSecond, request.rounds)
                // 连续偏移：位置只由时间决定，不取整到字缝；分段绘制按当前偏移与字形边界动态切分。
                val offset = state.offsetPx.roundToInt()
                if (offset != lastOffset) {
                    lastOffset = offset
                    view.scrollTo(offset, 0)
                    // 分段裁剪与渐隐遮罩画在页面根布局的绘制里：滚动只让文字视图重绘时根布局不会重画，
                    // 这里一并让根布局重绘，遮罩才会按当前偏移逐帧生效。
                    pageRoot?.invalidate()
                }
                if (state.finished) {
                    finish()
                    return
                }
                choreographer.postFrameCallback(scrollFrame)
            }
        }

        private const val HOOK_ID = "free.systemui.fluid_cloud.capsule_marquee"

        /** 文字视图的宿主：它持有的文字视图即原生胶囊与卡片里的全部文字。 */
        private const val CONTENT_SWITCH_VIEW =
            "com.oplus.systemui.plugins.shared.template.component.view.ContentSwitchView"

        /** 等待文字视图布局或可见的最多帧数（约 1.5 秒@60Hz）。 */
        private const val MAX_WAIT_FRAMES = 90

        /** 起滚前文字视图连续不可见的容忍帧数：超过即静默中止。 */
        private const val HIDDEN_GRACE_FRAMES = 2

        private const val NANOS_PER_MILLIS = 1_000_000L
    }
}
