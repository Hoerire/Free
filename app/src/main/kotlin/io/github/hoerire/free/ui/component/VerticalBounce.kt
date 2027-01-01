package io.github.hoerire.free.ui.component

import android.content.Context
import android.content.res.Resources
import android.provider.Settings
import android.util.TypedValue
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.logic.theme.SystemStyleRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 纵向越界回弹状态：通过 NestedScrollConnection 捕获列表未消费的纵向位移并折算为
 * 带阻尼的 graphicsLayer.translationY（最多 56dp），松手后用 spring 回弹到 0。
 *
 * 只处理纵向，不影响横向分页、点击、滑条拖动和列表正常滚动；短内容不可滚动页面
 * 同样能收到 nestedScroll 分发并拉出回弹。
 */
/** 纵向回弹 spring 参数（dampingRatio/stiffness），来自系统资源或 ColorOS 平台等效默认值。 */
internal data class OverscrollSpringParams(
    val dampingRatio: Float,
    val stiffness: Float,
)

/**
 * 系统回弹参数解析：优先读取系统/ColorOS 设置暴露的 overscroll/spring_back 资源；
 * 读不到时回退 ColorOS 设置列表 SpringOverScroller.springBack 的平台等效默认值
 * （origami friction=12.19 → 37.57，origami tension=16.0×0.82=13.12 → 132.8944，
 * 等效 dampingRatio≈1.6295；系统设置列表为过阻尼平滑回弹）。
 */
internal object SystemOverscrollSpring {
    private const val SETTINGS_PACKAGE = "com.android.settings"
    private const val ANDROID_PACKAGE = "android"

    fun resolve(context: Context): OverscrollSpringParams {
        val resourcesList =
            listOfNotNull(
                runCatching { context.packageManager.getResourcesForApplication(SETTINGS_PACKAGE) }.getOrNull(),
                runCatching { Resources.getSystem() }.getOrNull(),
            )
        for (resources in resourcesList) {
            val directDamping = readFloatResource(resources, "overscroll_spring_damping_ratio")
            val directStiffness = readFloatResource(resources, "overscroll_spring_stiffness")
            if (directDamping != null && directStiffness != null && directDamping > 0f && directStiffness > 0f) {
                return OverscrollSpringParams(directDamping, directStiffness)
            }
            val origamiFriction = readFloatResource(resources, "spring_back_friction")
            val origamiTension = readFloatResource(resources, "spring_back_tension")
            if (origamiFriction != null && origamiTension != null && origamiFriction > 0f && origamiTension > 0f) {
                val friction = (origamiFriction - 8f) * 3f + 25f
                val tension = (origamiTension.toDouble() - 30.0) * 3.62 + 194.0
                if (friction > 0f && tension > 0.0) {
                    return OverscrollSpringParams(
                        dampingRatio = (friction / (2.0 * sqrt(tension))).toFloat(),
                        stiffness = tension.toFloat(),
                    )
                }
            }
        }
        return OverscrollSpringParams(
            dampingRatio = SystemStyleRules.Motion.OVERSCROLL_SPRING_DAMPING_RATIO,
            stiffness = SystemStyleRules.Motion.OVERSCROLL_SPRING_STIFFNESS,
        )
    }

    private fun readFloatResource(resources: Resources, name: String): Float? {
        val value = TypedValue()
        for (pkg in listOf(SETTINGS_PACKAGE, ANDROID_PACKAGE)) {
            val id = resources.getIdentifier(name, "dimen", pkg)
            if (id == 0) continue
            // Resources.getValue 返回 void 且资源缺失时抛 NotFoundException，必须 try/catch 后再读 value。
            val loaded = runCatching { resources.getValue(id, value, true) }.isSuccess
            if (!loaded) continue
            if (value.type == TypedValue.TYPE_FLOAT) {
                return value.float
            }
            if (value.type == TypedValue.TYPE_DIMENSION) {
                return TypedValue.complexToFloat(value.data)
            }
        }
        return null
    }
}

/** 读取系统动画时长缩放（Settings.Global.ANIMATOR_DURATION_SCALE）；关闭动画时回弹直接归零。 */
private fun readSystemAnimatorDurationScale(context: Context): Float =
    runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)

internal class VerticalBounceState internal constructor(
    private val maxOffsetPx: Float,
    private val scope: CoroutineScope,
    private val springParams: OverscrollSpringParams,
    private val animatorDurationScale: () -> Float,
) {
    private var offset by mutableFloatStateOf(0f)
    private var springJob: Job? = null
    /** 当前是否有手指/触控笔按住屏幕（用于区分用户拖动与惯性/侧效应滚动，避免误取消回弹）。 */
    private var pointerDown = false
    /** 用户纵向拖动越界期间为 true（仅用于底栏隐藏；松手立即复位，不等待回弹归零）。 */
    private var dragging by mutableStateOf(false)

    /** 当前回弹位移（px，供底栏自动隐藏等观察拖动/回弹活动；只读）。 */
    internal val currentOffset: Float
        get() = offset

    /** 用户是否正在纵向拖动越界（触控/短内容页；松手即 false）。 */
    internal val isDragging: Boolean
        get() = dragging

    /** 滚动容器自身附加的位移修饰符（由 mutableFloatStateOf 驱动重绘）。 */
    val offsetModifier: Modifier =
        Modifier.graphicsLayer {
            translationY = offset
        }

    /**
     * 抬手/取消兜底：在 Final pass 只读监听指针全部抬起，确保不可滚动短内容页或无 fling 松手时
     * 也能触发 spring 回弹；不消费任何指针事件，不影响点击、滚动与横向分页。
     */
    val releaseModifier: Modifier =
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                var wasDown = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    if (event.changes.isEmpty()) continue
                    val down = event.changes.any { it.pressed }
                    pointerDown = down
                    if (wasDown && !down) {
                        dragging = false
                        ensureSpring()
                    }
                    wasDown = down
                }
            }
        }

    val connection: NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (offset == 0f || available.y == 0f) return Offset.Zero
                val current = offset
                val unwind =
                    when {
                        current > 0f && available.y < 0f -> min(-available.y, current)
                        current < 0f && available.y > 0f -> min(available.y, -current)
                        else -> 0f
                    }
                if (unwind <= 0f) return Offset.Zero
                if (pointerDown) dragging = true
                cancelSpring()
                offset = current - if (current > 0f) unwind else -unwind
                return Offset(0f, if (current > 0f) -unwind else unwind)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y == 0f) return Offset.Zero
                // 只处理纵向越界；横向位移（分页/横滑）原样留给父级。
                if (abs(available.x) > abs(available.y)) return Offset.Zero
                // 回弹期间的非触摸越界滚动（惯性/侧效应）不再写入位移，避免与唯一 spring 动画互相拉扯。
                if (springJob?.isActive == true && !pointerDown) return Offset.Zero
                // 用户触摸拖动接管：标记拖动中（底栏隐藏）、取消旧回弹并直接从当前 offset 继续跟手（同步写入，不逐事件起协程）。
                if (pointerDown) {
                    dragging = true
                    cancelSpring()
                }
                val current = offset
                val direction = if (available.y > 0f) 1f else -1f
                val sameDirection = current == 0f || (current > 0f) == (available.y > 0f)
                if (!sameDirection) {
                    val reduce = min(abs(current), abs(available.y))
                    offset = current + direction * reduce
                    val remaining = available.y - direction * reduce
                    if (remaining != 0f) applyDamped(remaining)
                    return Offset(0f, available.y)
                }
                applyDamped(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (offset == 0f) return Velocity.Zero
                ensureSpring()
                // 回弹期间消费甩动速度，避免列表与回弹位移互相打架。
                return available
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                // 不阻塞/不重复启动动画：只保证有位移时唯一 spring 任务已启动，直接返回。
                if (offset != 0f) ensureSpring()
                return Velocity.Zero
            }
        }

    private fun applyDamped(deltaY: Float) {
        val current = offset
        val progress = (abs(current) / maxOffsetPx).coerceIn(0f, 1f)
        val factor = SystemStyleRules.Motion.OVERSCROLL_PULL_FACTOR * (1f - progress)
        offset = (current + deltaY * factor).coerceIn(-maxOffsetPx, maxOffsetPx)
    }

    /** 保证有回弹位移时启动回弹（已有回弹任务时不重复启动，避免抖动）。 */
    private fun ensureSpring() {
        if (offset == 0f) return
        if (springJob?.isActive == true) return
        startSpring()
    }

    /** 兜底立即归零：用于极端情况下回弹任务异常/卡住时恢复底栏，避免永久隐藏。 */
    internal fun settleNow() {
        dragging = false
        cancelSpring()
        offset = 0f
    }

    private fun cancelSpring() {
        val job = springJob ?: return
        // 先清空引用再取消：旧任务的 finally 通过身份比较不会误清新任务。
        springJob = null
        job.cancel()
    }

    /** 单一统一回弹动画：启动前取消旧任务，从当前 offset 平滑接管；正常结束归零。 */
    private fun startSpring() {
        if (offset == 0f) return
        // 系统关闭动画（animator duration scale = 0）时直接归零，不播回弹。
        if (animatorDurationScale() <= 0.001f) {
            cancelSpring()
            offset = 0f
            return
        }
        cancelSpring()
        val job =
            scope.launch {
                val self = coroutineContext[Job]
                try {
                    animate(
                        initialValue = offset,
                        targetValue = 0f,
                        animationSpec =
                            spring(
                                dampingRatio = springParams.dampingRatio,
                                stiffness = springParams.stiffness,
                                // 对齐 ColorOS SpringOverScroller SPRING_BACK_STOP_THRESHOLD=0.25px，避免过阻尼尾部拖长。
                                visibilityThreshold = 0.25f,
                            ),
                    ) { value, _ ->
                        offset = value
                    }
                    offset = 0f
                } finally {
                    if (springJob === self) {
                        springJob = null
                    }
                }
            }
        springJob = job
    }
}

@Composable
internal fun rememberVerticalBounceState(): VerticalBounceState {
    val density = LocalDensity.current
    val maxOffsetPx = with(density) { SystemStyleRules.Motion.OVERSCROLL_MAX_DP.dp.toPx() }
    val appContext = LocalContext.current.applicationContext
    val springParams = remember(appContext) { SystemOverscrollSpring.resolve(appContext) }
    val scope = rememberCoroutineScope()
    return remember(maxOffsetPx, scope, springParams) {
        VerticalBounceState(maxOffsetPx, scope, springParams) {
            readSystemAnimatorDurationScale(appContext)
        }
    }
}
