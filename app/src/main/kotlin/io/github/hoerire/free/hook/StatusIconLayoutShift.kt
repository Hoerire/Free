package io.github.hoerire.free.hook

import android.view.View
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.logic.IconShiftBase
import io.github.hoerire.free.logic.StatusIconShiftGeometry
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.util.Collections
import java.util.WeakHashMap
import android.os.Handler
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 隐藏图标的补位：合上被隐藏图标在状态栏图标容器里留下的空档。
 *
 * StatusIconContainer 采用固定槽位，图标隐藏后其它图标不会自动回填。补位写入子视图自身的
 * translationX：收起态状态栏由无缝镜像绘制，父容器 drawChild / canvas.translate 不进入镜像的
 * display list，修改后不可见。
 *
 * 只对主状态栏补位：通知中心 / 控制中心里的图标顺序不是简单的右对齐行，补位会把 HD 图标推到网速上。
 */
internal class StatusIconLayoutShift(
    private val module: XposedModule,
    private val owner: StatusIconHider,
) {
    /** 已挂布局钩子的容器 class。 */
    private val layoutHookedClasses = Collections.synchronizedSet(HashSet<String>())

    /** 容器布局 / 槽位重算钩子是否已挂上。 */
    @Volatile
    private var layoutShiftHooked = false

    private val iconContainers = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    /** 视图 → 宿主布局基准 translationX（onLayout 时刷新）。 */
    private val baseTranslations = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /**
     * 容器子视图签名（容器宽度与每个可见子视图的宽度）。
     *
     * 宿主重排（VPN/信号图标增减、制式文字变宽）后旧补位基准失效；
     * 签名变化时先还原补位、触发一次布局，下一拍按新宽度重算。
     */
    private var lastGroupSignature = ""

    /** 视图 → 上一轮写入的 translationX（用于识别宿主是否重置了位移）。 */
    private val appliedTargets = Collections.synchronizedMap(WeakHashMap<View, Float>())

    /** 每个容器输出一次补位几何（核对基准有没有被自身的位移污染）。 */
    private val shiftDumped = Collections.synchronizedMap(WeakHashMap<android.view.ViewGroup, Boolean>())

    /** 当前是否有格子停在补位后的位置；名单清空后仍需再跑几轮把 translationX 还原。 */
    @Volatile
    private var shiftActive = false

    /** SystemUI 的 translationX ObjectAnimator tag；用于取消宿主动画，防止它覆盖补位。 */
    private var translationXTagResolved = false
    private var translationXTagId = 0
    private var shiftCancelLogged = false
    private var shiftApplySignature = ""
    private var shiftInvalidatePosted = false

    /** 补位钩子是否已挂上；入口侧与绘制层据此决定补位走容器 translationX。 */
    fun layoutShiftActive(): Boolean = layoutShiftHooked

    /** 当前是否有格子处于补位后的位置。 */
    fun hasActiveShift(): Boolean = shiftActive

    /**
     * 容器 onLayout 之后按真实布局补位（见 applyShiftsTo）。
     *
     * 补位必须写入视图自身的 translationX：收起态状态栏由无缝镜像绘制，
     * 父容器 drawChild / canvas.translate 不进入镜像的 display list，修改后不可见。
     */
    fun hookContainerLayout(group: android.view.ViewGroup) {
        val type = group.javaClass
        iconContainers[group] = true
        if (!layoutHookedClasses.add(type.name)) return
        installLayoutShiftHook(type)
        // ColorOS 的 StatusIconContainer 在 onLayout 之外也会调用 updateStates() 重算
        // 图标槽位；仅挂 onLayout 时，该路径会将写入的 translationX 重置回
        // 槽位，表现为「隐藏网速后偶发留出一格宽度」。两个入口均补一次，且幂等。
        installUpdateStatesShiftHook(type)
        ModuleLog.info("HIDE_ICON_SHIFT_HOOKS_" + (if (layoutShiftHooked) 1 else 0))
    }

    /** 主状态栏才补位：通知中心 / 控制中心的图标顺序不是简单的右对齐行（会把 HD 推到网速上）。 */
    private fun isMainStatusBar(container: android.view.ViewGroup): Boolean =
        runCatching {
            container.rootView.javaClass.name.contains("StatusBarWindowView")
        }.getOrDefault(false)

    private fun installLayoutShiftHook(type: Class<*>) {
        var search: Class<*>? = type
        var method: java.lang.reflect.Method? = null
        while (search != null && method == null) {
            method =
                runCatching {
                    search!!.getDeclaredMethod(
                        "onLayout",
                        Boolean::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    )
                }.getOrNull()
            search = search.superclass
        }
        val onLayout = method
        if (onLayout == null) {
            ModuleLog.warn("HIDE_ICON_SHIFT_LAYOUT_MISSING")
            return
        }
        onLayout.apply { isAccessible = true }
        runCatching {
            module
                .hook(onLayout)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.container_layout." + type.simpleName)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? android.view.ViewGroup)?.let { container ->
                        if (isMainStatusBar(container)) {
                            runCatching {
                                captureBaseTranslations(container)
                                applyShiftsTo(container)
                            }
                        }
                    }
                    proceeded
                }
        }.onSuccess {
            layoutShiftHooked = true
            ModuleLog.debug { "HIDE_ICON_SHIFT_LAYOUT_OK" }
        }.onFailure { ModuleLog.warn("HIDE_ICON_SHIFT_LAYOUT_FAILED", it) }
    }

    /**
     * 宿主重算槽位（onLayout 之外也会调用）之后补位。
     *
     * 只 hook 声明的 updateStates(): StatusIconContainer 上是 public final，沿继承链兜底。
     */
    private fun installUpdateStatesShiftHook(type: Class<*>) {
        var search: Class<*>? = type
        var method: java.lang.reflect.Method? = null
        while (search != null && method == null) {
            method = runCatching { search!!.getDeclaredMethod("updateStates") }.getOrNull()
            search = search.superclass
        }
        val updateStates = method ?: return
        updateStates.apply { isAccessible = true }
        runCatching {
            module
                .hook(updateStates)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("free.hide_icons.container_states." + type.simpleName)
                .intercept { hookCall ->
                    val proceeded = hookCall.proceed()
                    (hookCall.thisObject as? android.view.ViewGroup)?.let { container ->
                        if (isMainStatusBar(container)) {
                            runCatching {
                                captureBaseTranslations(container)
                                applyShiftsTo(container)
                            }
                        }
                    }
                    proceeded
                }
        }.onSuccess {
            layoutShiftHooked = true
            ModuleLog.debug { "HIDE_ICON_SHIFT_STATES_OK" }
        }.onFailure { ModuleLog.warn("HIDE_ICON_SHIFT_STATES_FAILED", it) }
    }

    /**
     * 记录宿主布局给的基准 translationX（每次 onLayout 都刷新）。
     *
     * 不可直接保存 child.translationX：其可能已包含上一轮补位（宿主 layout 不重置
     * translationX），用作基准会逐轮翻倍。以 IconShiftBase 区分
     * 「模块侧写入值」与「宿主写入值」。
     */
    private fun captureBaseTranslations(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            val current = child.translationX
            baseTranslations[child] =
                IconShiftBase.resolve(
                    current = current,
                    lastWritten = appliedTargets[child],
                    storedBase = baseTranslations[child],
                )
        }
    }

    /**
     * 容器第一次进入补位路径（或宿主重建子视图）时补齐缺失的基准。
     *
     * 仅填充空值，不覆盖 onLayout / updateStates 采集的基准：宿主会修改 translationX 执行
     * 入场动画，将动画中间值当作基准会使补位偏差累积。未挂钩的设备依靠此处
     * 首次 apply 取得槽位值，至少可补一次。
     */
    private fun ensureBaseTranslations(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            if (baseTranslations.containsKey(child)) continue
            baseTranslations[child] = child.translationX
        }
    }

    /**
     * 清零补位并让宿主重算槽位。
     *
     * ColorOS 的 StatusIconContainer 以 translationX 表示槽位，重排后旧值会残留于
     * 子视图上；先清零再调用一次 updateStates()，宿主按当前图标集合重新分配槽位，
     * updateStates 钩子随即按新基准补位。等同于「下拉一次状态栏」的手工修复。
     */
    private fun resetHostSlots(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            child.translationX = 0f
            appliedTargets.remove(child)
        }
        runCatching {
            var type: Class<*>? = group.javaClass
            var method: java.lang.reflect.Method? = null
            while (type != null && method == null) {
                method = runCatching { type!!.getDeclaredMethod("updateStates") }.getOrNull()
                type = type.superclass
            }
            if (method != null) {
                method.apply { isAccessible = true }
                method.invoke(group)
            }
        }.onFailure { ModuleLog.warn("HIDE_ICON_SHIFT_RESET_FAILED", it) }
        group.requestLayout()
        (group.parent as? View)?.requestLayout()
    }

    /** 诊断：宿主重排时把容器几何输出一行，定位叠位用（每次重排一行，量很小）。 */
    private fun logGroupLayout(group: android.view.ViewGroup) {
        val builder = StringBuilder("HIDE_ICON_LAYOUT_w").append(group.width)
            .append("_n").append(group.childCount)
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            builder.append('|').append(index).append(':')
                .append(child.javaClass.simpleName).append(':')
                .append(child.visibility).append(':')
                .append(child.left).append(':')
                .append(child.translationX.toInt()).append(':')
                .append(child.width)
        }
        ModuleLog.debug(ModuleLog.TAG) { builder.toString() }
    }

    /**
     * 可见子视图的宽度签名：数量或任一宽度变化即视为宿主重排过。
     *
     * 容器宽度亦须计入：录屏/投放等隐私指示出现时，宿主常将整排槽位整体
     * 平移、各子视图宽度不变（签名不变 → 不重算 → 网速固定在旧位置，
     * 表现为「跑到电池后面」）。容器宽度变化同样表明重排，必须重算。
     */
    private fun groupSignature(group: android.view.ViewGroup): String {
        val builder = StringBuilder("w").append(group.width).append('|')
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            builder.append(child.width).append(',')
        }
        return builder.toString()
    }

    /** 把子视图的 translationX 还原到宿主基准，清掉「上一轮写入」记录。 */
    private fun restoreShiftToBase(group: android.view.ViewGroup) {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            val base = baseTranslations[child] ?: continue
            if (kotlin.math.abs(child.translationX - base) > 0.5f) {
                child.translationX = base
            }
            appliedTargets.remove(child)
        }
    }

    /** 补位：按基准位置 + 空档宽度重算，每次 apply 都跑，开关切换立刻生效/还原。 */
    private fun applyShiftsTo(group: android.view.ViewGroup): Boolean {
        // 无隐藏图标且上一轮无补位：不修改 translationX，
        // 避免与宿主的图标入场动画争用属性。
        if (!owner.isHidingAnything() && !shiftActive) return false
        val layoutSignature = groupSignature(group)
        if (layoutSignature != lastGroupSignature) {
            lastGroupSignature = layoutSignature
            logGroupLayout(group)
            // 宿主刚重排：先清零补位、由宿主通过 updateStates() 重算槽位，
            // 再按新槽位补位。直接还原到旧基准会使定位图标所在格计算错误
            // （日志显示：重启 SystemUI 后首次定位出现叠位）。
            resetHostSlots(group)
            return false
        }
        ensureBaseTranslations(group)
        val factor = if (owner.isHidingAnything()) 1f - owner.revealProgress() else 0f
        var anyShift = false
        var changed = false
        var cancelled = 0
        if (VerboseLog.enabled && group.width > 0 && group.childCount > 0 &&
            shiftDumped.put(group, true) == null
        ) {
            runCatching { dumpShift(group) }
        }
        // 宿主动过某一格（重排/入场动画）就以宿主为准，见 syncBaseWithHost。
        val rebased = syncBaseWithHost(group)
        val holes = ArrayList<StatusIconShiftGeometry.Hole>()
        if (factor > 0.01f) {
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child.visibility == View.GONE || child.width <= 0) continue
                // 动画中的格子位置仍为中间值，不可作为空档依据。
                if (hostAnimating(child, group)) continue
                val key = owner.drawKeyOf(child) ?: continue
                if (!owner.selectedForHide(key)) continue
                val base = baseTranslations[child] ?: child.translationX
                holes.add(StatusIconShiftGeometry.Hole(base, child.width.toFloat()))
            }
        }
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            // 宿主正在移动该格：本拍不写入，待其落位后下一拍按新基准补位。
            // 写入会使宿主动画中断在中途，位置停在旧槽位。
            if (hostAnimating(child, group)) continue
            val base = baseTranslations[child] ?: continue
            var shift = 0f
            if (holes.isNotEmpty()) {
                // 被隐藏的格子自身不补位。
                val isSelected = owner.drawKeyOf(child)?.let { owner.selectedForHide(it) } == true
                shift = StatusIconShiftGeometry.shiftFor(base, isSelected, holes)
            }
            val target = base + shift * factor
            if (kotlin.math.abs(target - base) > 0.5f) anyShift = true
            if (kotlin.math.abs(child.translationX - target) > 0.5f) {
                // 宿主在 updateStates 中会对 translationX 启动 200ms 属性动画；
                // 动画的下一帧会将刚写入的补位覆盖回槽位，表现为「先空一格、
                // 稍后才收回」。写入补位前先取消该 X 动画，使补位保持。
                if (cancelTranslationXAnimation(child, group)) cancelled++
                child.translationX = target
                changed = true
            }
            // 记录「这一轮写入了多少」：下一次 onLayout 靠它把宿主基准和补位分开。
            appliedTargets[child] = target
        }
        if (changed) {
            // translationX 变化仅使子视图自身脏；无缝镜像帧读取父容器录制的
            // display list，因此此处显式标脏一次，保证下一帧按补位后的位置重录。
            group.invalidate()
            // reveal 动画期间 notifyPresentation() 每帧已标脏镜像帧，不重复 post；
            // 动画结束后的补位变化（宿主动画覆盖后重补）需额外标脏一次。
            if (!owner.revealAnimating()) scheduleShiftInvalidate()
        }
        val signature = "h" + holes.size + "_s" + (if (anyShift) 1 else 0) +
            "_c" + cancelled + "_r" + rebased + "_f" + (if (factor >= 0.999f) 1 else 0)
        if (signature != shiftApplySignature) {
            shiftApplySignature = signature
            ModuleLog.debug(ModuleLog.TAG) {
                "HIDE_ICON_SHIFT_APPLY_" + signature + "_w" + group.width +
                    "_n" + group.childCount
            }
        }
        return anyShift
    }

    /**
     * 宿主自己写过 translationX 时，把它当成新基准。
     *
     * 仅识别「非模块侧写入的值」：appliedTargets 记录上一轮写入的目标值；
     * 当前值与之相差超过半像素，说明该格已被宿主重排/动画移动。继续以旧基准 + 补位
     * 写入等于抹除宿主位移：录屏时隐私指示出现、整排槽位左移一段，
     * 网速会固定在旧位置，表现为「跑到电池后面」，须待下一次重排才恢复。
     *
     * @return 这一拍采纳了多少格宿主位移（诊断用，平时为 0）。
     */
    private fun syncBaseWithHost(group: android.view.ViewGroup): Int {
        var rebased = 0
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility == View.GONE) continue
            // 动画中的值是中间态，采纳了会停在半途（动画结束后没人再来纠正）。
            if (hostAnimating(child, group)) continue
            val current = child.translationX
            val written = appliedTargets[child]
            if (written == null) {
                // 没写过（复位后第一拍 / 动画刚结束）：当前值就是宿主槽位。
                val base = baseTranslations[child]
                if (base == null || kotlin.math.abs(current - base) > 0.5f) {
                    baseTranslations[child] = current
                    rebased++
                }
                continue
            }
            if (kotlin.math.abs(current - written) <= 0.5f) continue
            baseTranslations[child] = current
            appliedTargets.remove(child)
            rebased++
        }
        return rebased
    }

    /** 宿主正在对这一格做 translationX 动画：这一拍不写，等它落位。 */
    private fun hostAnimating(child: View, group: android.view.ViewGroup): Boolean {
        val tag = translationXAnimatorTag(group)
        if (tag == 0) return false
        val animator =
            runCatching { child.getTag(tag) as? android.animation.Animator }.getOrNull()
                ?: return false
        return runCatching { animator.isRunning }.getOrDefault(false)
    }

    /** 取 SystemUI 的 translation_x_animator_tag；取不到时不做任何事。 */
    private fun translationXAnimatorTag(group: android.view.ViewGroup): Int {
        if (!translationXTagResolved) {
            translationXTagResolved = true
            translationXTagId = runCatching {
                group.resources.getIdentifier(
                    "translation_x_animator_tag",
                    "id",
                    KnownPackages.SYSTEM_UI,
                )
            }.getOrDefault(0)
        }
        return translationXTagId
    }

    /** 取消宿主正在跑的 translationX 属性动画；返回是否真的取消了一条。 */
    private fun cancelTranslationXAnimation(
        view: View,
        group: android.view.ViewGroup,
    ): Boolean {
        val tag = translationXAnimatorTag(group)
        if (tag == 0) return false
        val animator = runCatching {
            view.getTag(tag) as? android.animation.Animator
        }.getOrNull() ?: return false
        val cancelled = runCatching {
            animator.cancel()
            true
        }.getOrDefault(false)
        if (cancelled && !shiftCancelLogged) {
            shiftCancelLogged = true
            ModuleLog.info("HIDE_ICON_SHIFT_CANCEL_X")
        }
        return cancelled
    }

    /** 补位变化后把镜像帧标脏一次；同一轮主线程循环内合并。 */
    private fun scheduleShiftInvalidate() {
        if (shiftInvalidatePosted) return
        shiftInvalidatePosted = true
        owner.handler.post {
            shiftInvalidatePosted = false
            runCatching { owner.requestPresentationInvalidate() }
        }
    }

    /** 一次性输出容器与子视图几何，用来核对补位基准（l=宿主 left，x=含 translationX）。 */
    private fun dumpShift(group: android.view.ViewGroup) {
        if (!VerboseLog.enabled) return
        val loc = IntArray(2)
        runCatching { group.getLocationOnScreen(loc) }
        // raw：绕过 ModuleLog.info 的 stableKey 去重（"_l0" 会使多个容器 key 冲突）；
        // 每个容器仅输出一次，不会刷屏。
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_SHIFT_PARENT_w" + group.width + "_n" + group.childCount + "_" +
                group.javaClass.simpleName + "_l" + group.left +
                "_x" + group.x.toInt() +
                "_scr" + loc[0] + "," + loc[1],
            null,
        )
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            ModuleLog.raw(
                android.util.Log.INFO,
                "HIDE_ICON_SHIFT_CHILD_" + index + "_" + child.javaClass.simpleName +
                    "_l" + child.left + "_x" + child.x.toInt() + "_w" + child.width +
                    "_tx" + child.translationX.toInt() +
                    "_b" + (baseTranslations[child] ?: -1f).toInt() +
                    "_v" + child.visibility + "_k" + (owner.drawKeyOf(child) ?: "-"),
                null,
            )
        }
        val id = group.rootView.resources.getIdentifier("battery", "id", KnownPackages.SYSTEM_UI)
        if (id != 0) {
            val battery = runCatching { group.rootView.findViewById<View>(id) }.getOrNull()
            if (battery != null) {
                val batteryLoc = IntArray(2)
                runCatching { battery.getLocationOnScreen(batteryLoc) }
                ModuleLog.raw(
                    android.util.Log.INFO,
                    "HIDE_ICON_SHIFT_BATTERY_l" + battery.left + "_x" + battery.x.toInt() +
                        "_w" + battery.width + "_scr" + batteryLoc[0] + "," + batteryLoc[1],
                    null,
                )
            }
        }
    }

    /** 对所有主状态栏图标容器补位；返回是否有格子停在补位后的位置。 */
    fun applyShifts() {
        var any = false
        for (container in synchronized(iconContainers) { ArrayList(iconContainers.keys) }) {
            val group = container as? android.view.ViewGroup ?: continue
            if (!group.rootView.javaClass.name.contains("StatusBarWindowView")) continue
            if (runCatching { applyShiftsTo(group) }.getOrDefault(false)) any = true
        }
        shiftActive = any
    }
}

/**
 * 隐藏图标的视图树诊断：仅在诊断模式开启时输出，用于确认图标的实际绘制者。
 *
 * 输出一次状态栏视图树与图标区两层子视图，每个进程只执行一次，不参与隐藏与补位。
 */
internal class StatusIconTreeDiagnostics(private val handler: Handler) {
    /** 一次性视图树诊断：仅在首次调度后执行一次，用于确认图标的实际绘制者。 */
    private val treeDumped = AtomicBoolean()

    /** 延迟 6 秒输出一次状态栏视图树（只输出图标相关节点，最多 70 行）。 */
    fun scheduleTreeDump(root: View) {
        // 一次性视图树诊断仅在诊断模式开启时调度。
        if (!VerboseLog.enabled) return
        if (!treeDumped.compareAndSet(false, true)) return
        handler.postDelayed(
            {
                runCatching {
                    if (!VerboseLog.enabled) return@runCatching
                    val lines = ArrayList<String>()
                    walkTree(root, 0, lines, intArrayOf(0))
                    for (line in lines.take(70)) ModuleLog.info(line)
                    dumpIconArea(root)
                }
            },
            6000L,
        )
    }

    /**
     * 一次性输出状态栏右侧图标区（StatusIconContainer）的两层子视图：
     * 类名 / id / 可见性 / x / 宽 / TextView 文本，用于定位堆叠模式下制式文字与
     * 上下行指示器的挂载视图。
     */
    private fun dumpIconArea(root: View) {
        if (!VerboseLog.enabled) return
        val queue = ArrayDeque<View>()
        queue.add(root)
        var container: View? = null
        var visited = 0
        while (queue.isNotEmpty() && visited < 800) {
            val view = queue.removeFirst()
            visited++
            if (view is android.view.ViewGroup &&
                view.javaClass.name.contains("StatusIconContainer")
            ) {
                container = view
                break
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
        val group = container as? android.view.ViewGroup ?: return
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_AREA_" + group.javaClass.simpleName + "_n" + group.childCount,
            null,
        )
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            logAreaView(child, index.toString() + "_")
            if (child is android.view.ViewGroup) {
                for (nested in 0 until child.childCount) {
                    logAreaView(child.getChildAt(nested), index.toString() + "." + nested + "_")
                }
            }
        }
    }

    private fun logAreaView(view: View, prefix: String) {
        val id = idNameOf(view)
        val text = (view as? android.widget.TextView)?.text?.toString()?.take(12)
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_AREA_" + prefix + view.javaClass.simpleName + "_" + (id ?: "-") +
                "_v" + view.visibility + "_x" + view.x.toInt() + "_w" + view.width +
                (if (text.isNullOrEmpty()) "" else "_t" + text),
            null,
        )
    }

    private fun walkTree(view: View, depth: Int, out: MutableList<String>, visited: IntArray) {
        if (out.size >= 80 || visited[0] >= 600) return
        visited[0]++
        val name = view.javaClass.simpleName
        val slot =
            if (view.javaClass.name.contains("StatusBarIconView")) {
                runCatching { view.javaClass.getMethod("getSlot").invoke(view) as? String }
                    .getOrNull()
            } else {
                null
            }
        if (slot != null ||
            name.contains("Icon") ||
            name.contains("Clock") ||
            name.contains("Battery") ||
            name.contains("Mobile") ||
            name.contains("Signal") ||
            name.contains("FakeFrame") ||
            name.contains("Compose") ||
            name.contains("Speed")
        ) {
            out.add(
                "HIDE_ICON_TREE_" + depth + "_" + name + "_" + (idNameOf(view) ?: "-") +
                    "_v" + view.visibility + "_" + (slot ?: "-"),
            )
        }
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                walkTree(view.getChildAt(index), depth + 1, out, visited)
            }
        }
    }

    /** 资源 id 名；没有 id 或取不到名字时返回 null。 */
    private fun idNameOf(view: View): String? =
        if (view.id == View.NO_ID) {
            null
        } else {
            runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
        }
}
