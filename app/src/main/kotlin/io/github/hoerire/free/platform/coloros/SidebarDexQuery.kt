package io.github.hoerire.free.platform.coloros

import java.io.InterruptedIOException
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.result.MethodData

/**
 * 侧边栏符号定位。
 *
 * 宿主类名随版本漂移，唯一可靠的锚点是结构：面板间距读取方法读三个 panel_gap_* 资源字段，
 * 它调用的两个方向谓词共享同一组无参布尔子调用且首分支极性相反，谓词所属类又读着一个
 * 静态资源字段；阴影按 (View,float) 静态更新方法 + 同类 setup 配对定位；模糊按
 * "applyTo: blur not supported" 标记定位类，再按行为找 update/close。这里只按结构判定，
 * 不按 SDK 版本或混淆名挑类。任何一步不唯一就抛出带错误码的异常，由上层决定是否
 * 退回缓存或降级为「无阴影 / 无模糊」。
 *
 * 产出的键与描述符格式是持久化契约，见 [SidebarSymbolCache]。
 */
internal object SidebarDexQuery {
    const val RULE_VERSION = "sidebar-v3-dexkit-2.3.0"

    /** 类路径在 4 个目标 APK 保留；方法本身按三个资源字段读取的结构形状定位。 */
    private const val SIZE_HELPER = "com.oplus.smartsidebar.panelview.edgepanel.utils.MainPanelSizeHelper"

    private const val VIEW = "android.view.View"
    private const val BOOLEAN = "boolean"
    private const val FLOAT = "float"
    private const val INT = "int"
    private const val VOID = "void"
    private const val JAVA_STRING = "java.lang.String"
    private const val SET_ELEVATION = "Landroid/view/View;->setElevation(F)V"
    private const val HOVER_MARK = "isHoverMode : is fold state,not the hover move"
    private const val BLUR_APPLY_MARK = "applyTo: blur not supported"
    private const val CANCELLED = "SIDEBAR_DEX_CANCELLED"

    private const val KIND_KEY_SHADOW = "shadowKind"
    private const val KIND_KEY_BLUR = "blurKind"
    private const val KIND_AVAILABLE = "available"
    private const val KIND_UNAVAILABLE = "unavailable"
    private const val KIND_PLATFORM = "platform"
    private const val KIND_PLATFORM_DEFAULTS = "platform-default"
    private const val SYNTHETIC_FLAG = 0x1000

    /** 面板间距方法直接读取的三个资源字段。 */
    private val GAP_RESOURCE_FIELDS =
        setOf("panel_gap_horizontal", "panel_gap_small_screen", "panel_gap_middle_screen")

    /** 旧式平台模糊实例 attach 的两种形态：是否带 int（默认背景色）。 */
    private val PLATFORM_ATTACH_SIGNATURES =
        listOf(
            listOf(VIEW, BOOLEAN, BOOLEAN),
            listOf(VIEW, BOOLEAN, BOOLEAN, INT),
        )

    @JvmOverloads
    fun find(bridge: DexKitBridge, report: (String, Throwable?) -> Unit = { _, _ -> }): Map<String, String> {
        val symbols = LinkedHashMap<String, String>()
        val orientation = resolveOrientation(bridge)
        symbols["resource"] = orientation.resource
        symbols["landscape"] = orientation.landscape
        symbols["portrait"] = orientation.portrait
        symbols["hover"] = orientation.hover
        symbols["panelGap"] = orientation.panelGap
        ensureActive()
        symbols.putAll(
            collectOrDegrade(
                reportCode = "SIDEBAR_DEX_SHADOW_UNAVAILABLE",
                kindKey = KIND_KEY_SHADOW,
                report = report,
                resolve = { findShadow(bridge) },
            ),
        )
        symbols.putAll(findUnitInstance(bridge))
        ensureActive()
        symbols.putAll(
            collectOrDegrade(
                reportCode = "SIDEBAR_DEX_BLUR_UNAVAILABLE",
                kindKey = KIND_KEY_BLUR,
                report = report,
                resolve = { findBlur(bridge) },
            ),
        )
        ensureActive()
        return symbols
    }

    /** 方向谓词与资源字段同源：三者必须确认来自同一个类，否则跨类组合出的描述符不可用。 */
    private fun resolveOrientation(bridge: DexKitBridge): Orientation {
        val gap = panelGapReader(bridge)
        val predicates = gap.invokes
            .filter { invoked -> invoked.paramCount == 0 && invoked.returnTypeName == BOOLEAN }
            .distinctBy { invoked -> invoked.descriptor }
        require(predicates.size == 2) { "SIDEBAR_DEX_ORIENTATION_NOT_UNIQUE" }
        val landscape = orientationPredicate(predicates, "if-nez", "SIDEBAR_DEX_LANDSCAPE_NOT_UNIQUE")
        val portrait = orientationPredicate(predicates, "if-eqz", "SIDEBAR_DEX_PORTRAIT_NOT_UNIQUE")
        require(landscape.className == portrait.className) { "SIDEBAR_DEX_ORIENTATION_OWNER_MISMATCH" }
        requireTwinCallees(landscape, portrait)
        val owner = checkNotNull(landscape.declaredClass)
        val hover = owner.methods.findMethod {
            matcher {
                paramTypes(BOOLEAN)
                returnType = BOOLEAN
                usingEqStrings(HOVER_MARK, "ResourceUtil")
            }
        }.singleOrNull() ?: throw NoSuchMethodException("SIDEBAR_DEX_HOVER_NOT_UNIQUE")
        val resource = gap.usingFields
            .filter { reading -> reading.usingType == FieldUsingType.Read }
            .map { reading -> reading.field }
            .distinctBy { reading -> reading.descriptor }
            .singleOrNull { field -> field.typeName == owner.name && Modifier.isStatic(field.modifiers) }
            ?: throw NoSuchFieldException("SIDEBAR_DEX_RESOURCE_OWNER_NOT_UNIQUE")
        return Orientation(
            resource = resource.descriptor,
            landscape = landscape.descriptor,
            portrait = portrait.descriptor,
            hover = hover.descriptor,
            panelGap = gap.descriptor,
        )
    }

    /** 面板间距读取：静态无参返回 int，且方法体读取三个 panel_gap_* 资源字段；不按方法名挑。 */
    private fun panelGapReader(bridge: DexKitBridge): MethodData {
        val helper = bridge.getClassData(SIZE_HELPER)
            ?: throw NoSuchMethodException("SIDEBAR_DEX_GAP_CLASS_MISSING")
        val candidates = helper.methods.filter { method ->
            Modifier.isStatic(method.modifiers) &&
                method.paramCount == 0 &&
                method.returnTypeName == INT &&
                GAP_RESOURCE_FIELDS.all { name ->
                    method.usingFields.any { reading ->
                        reading.usingType == FieldUsingType.Read && fieldName(reading.field.descriptor) == name
                    }
                }
        }
        return candidates.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_GAP_NOT_UNIQUE: candidates=" + candidates.size)
    }

    private fun fieldName(descriptor: String): String =
        descriptor.substringAfter("->").substringBefore(":")

    /**
     * 方向谓词：全部子调用都是无参布尔方法，条件分支只出现 if-nez/if-nez；
     * 只有首个条件分支区分横竖屏（横屏 if-nez 继续，竖屏首个 if-eqz 跳走）。
     * 不依赖 invoke-virtual/invoke-static 或中间的字段读取指令。
     */
    private fun orientationPredicate(predicates: List<MethodData>, branch: String, errorCode: String): MethodData =
        predicates.singleOrNull { predicate ->
            val branches = predicate.opNames.filter { opcode -> opcode.startsWith("if-") }
            val calls = predicate.invokes
            calls.isNotEmpty() &&
                calls.size >= 2 &&
                calls.all { invoked -> invoked.paramCount == 0 && invoked.returnTypeName == BOOLEAN } &&
                branches.isNotEmpty() &&
                branches.first() == branch &&
                branches.all { opcode -> opcode == "if-nez" || opcode == "if-eqz" } &&
                branches.drop(1).all { opcode -> opcode == "if-nez" }
        } ?: throw NoSuchMethodException(errorCode)

    /** 两个方向谓词必须调用同一组无参布尔依赖。 */
    private fun requireTwinCallees(landscape: MethodData, portrait: MethodData) {
        val callees = landscape.invokes.map { invoked -> invoked.descriptor }.toSet()
        require(callees.size >= 2 && callees == portrait.invokes.map { invoked -> invoked.descriptor }.toSet()) {
            "SIDEBAR_DEX_ORIENTATION_DEPENDENCIES_MISMATCH"
        }
    }

    /**
     * Unit 单例：不假设类在 kotlin 包（部分宿主把 Unit 随 R8/OEM 一起搬到别的包），
     * 只按结构定位——无参实例 toString():String 引用固定串 "kotlin.Unit"，
     * 且所属类恰有一个同类型的静态字段。字段与类名都不写死。
     */
    private fun findUnitInstance(bridge: DexKitBridge): Map<String, String> {
        ensureActive()
        val methods = bridge.findMethod {
            matcher {
                name = "toString"
                paramTypes()
                returnType = JAVA_STRING
                usingEqStrings("kotlin.Unit")
            }
        }.filter { method ->
            !Modifier.isStatic(method.modifiers) &&
                method.paramCount == 0 &&
                method.returnTypeName == JAVA_STRING
        }
        ensureActive()
        val classes = methods.mapNotNull { method -> method.declaredClass }.distinctBy { holder -> holder.name }
        if (classes.isEmpty()) throw NoSuchMethodException("SIDEBAR_DEX_UNIT_MISSING")
        val instances = classes.mapNotNull { holder ->
            val instance = holder.fields
                .filter { field -> Modifier.isStatic(field.modifiers) && field.typeName == holder.name }
                .singleOrNull() ?: return@mapNotNull null
            instance.descriptor
        }
        if (instances.isEmpty()) throw NoSuchFieldException("SIDEBAR_DEX_UNIT_INSTANCE_MISSING")
        val instance = instances.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_UNIT_NOT_UNIQUE: candidates=" + instances.size)
        return mapOf("unit" to instance)
    }

    private fun collectOrDegrade(
        reportCode: String,
        kindKey: String,
        report: (String, Throwable?) -> Unit,
        resolve: () -> Map<String, String>,
    ): Map<String, String> =
        try {
            resolve()
        } catch (failure: ReflectiveOperationException) {
            report(reportCode, failure)
            mapOf(kindKey to KIND_UNAVAILABLE)
        } catch (failure: IllegalArgumentException) {
            report(reportCode, failure)
            mapOf(kindKey to KIND_UNAVAILABLE)
        }

    /**
     * 阴影：全局找静态 (View,float) 且触碰 elevation（直接或同类一层委托）的更新方法；
     * 它所在类还必须有一个静态 (View) 的 setup，setup 体内调用同类静态方法；
     * 唯一配对才接受。
     */
    private fun findShadow(bridge: DexKitBridge): Map<String, String> {
        val updates = bridge.findMethod {
            matcher {
                paramTypes(VIEW, FLOAT)
                returnType = VOID
            }
        }.filter { call ->
            Modifier.isStatic(call.modifiers) &&
                call.returnTypeName == VOID &&
                call.paramTypeNames == listOf(VIEW, FLOAT) &&
                call.touchesElevation()
        }
        val pairs = ArrayList<Pair<MethodData, MethodData>>()
        for (update in updates) {
            val holder = update.declaredClass ?: continue
            for (candidate in holder.methods) {
                if (!Modifier.isStatic(candidate.modifiers)) continue
                if (candidate.paramTypeNames != listOf(VIEW) || candidate.returnTypeName != VOID) continue
                if (candidate.invokes.none { invoked -> invoked.className == update.className }) continue
                pairs.add(update to candidate)
            }
        }
        val pair = pairs.singleOrNull()
            ?: throw NoSuchMethodException("SIDEBAR_DEX_SHADOW_NOT_UNIQUE: candidates=" + pairs.size)
        return mapOf(
            "shadowKind" to KIND_AVAILABLE,
            "shadowSetup" to pair.second.descriptor,
            "shadowUpdate" to pair.first.descriptor,
        )
    }

    /**
     * 阴影更新有两条路径：自己调 setElevation，或把参数打包成同类里的三参方法再转发。
     * 只沿这一层实际调用检查，避免把无关的 View 工具方法吸进来。
     */
    private fun MethodData.touchesElevation(): Boolean =
        invokes.any { invoked -> invoked.descriptor == SET_ELEVATION } ||
            invokes.any { delegate -> delegate.isElevationRelayOf(this) }

    private fun MethodData.isElevationRelayOf(owner: MethodData): Boolean =
        className == owner.className &&
            Modifier.isStatic(modifiers) &&
            returnTypeName == VOID &&
            paramCount == 3 &&
            paramTypeNames[0] == VIEW &&
            paramTypeNames[1].startsWith(owner.className + "$") &&
            paramTypeNames.last() == FLOAT &&
            invokes.any { relayed -> relayed.descriptor == SET_ELEVATION }

    /**
     * 模糊：含 "applyTo: blur not supported" 日志标记的类即平台模糊助手；
     * attach 支持旧实例 r(View,Z,Z[,I])（有 Kotlin synthetic 默认桥时优先用桥）
     * 和新版静态 e(owner,View,Z,I,I)，update/close 按行为（invalidate / release 串）定位。
     */
    private fun findBlur(bridge: DexKitBridge): Map<String, String> {
        val attach = bridge.findMethod {
            matcher {
                returnType = BOOLEAN
                usingEqStrings(BLUR_APPLY_MARK)
            }
        }.filter { candidate -> isPlatformAttach(candidate) }.unique("BLUR_ATTACH")
        val owner = attach.declaredClass
            ?: throw NoSuchMethodException("SIDEBAR_DEX_BLUR_OWNER_MISSING")
        val update = owner.methods.findMethod {
            matcher {
                paramTypes(FLOAT)
                returnType = VOID
                addInvoke("Landroid/view/View;->invalidate()V")
            }
        }.unique("BLUR_UPDATE")
        val close = owner.methods.findMethod {
            matcher {
                paramTypes()
                returnType = VOID
                usingEqStrings("SidebarPlatformBlur", "release")
            }
        }.unique("BLUR_CLOSE")
        require(!Modifier.isStatic(update.modifiers) && !Modifier.isStatic(close.modifiers)) {
            "SIDEBAR_DEX_BLUR_UPDATE_INSTANCE_MISMATCH"
        }
        val staticAttach = Modifier.isStatic(attach.modifiers)
        val withDefaults =
            if (!staticAttach && attach.paramCount == 4) {
                owner.methods
                    .filter { candidate -> isDefaultsBridge(candidate, owner.name, attach) }
                    .unique("BLUR_ATTACH_DEFAULTS")
            } else {
                null
            }
        val bridgeAttach = staticAttach || withDefaults != null
        val attachDescriptor =
            when {
                staticAttach -> attach.descriptor
                withDefaults != null -> withDefaults.descriptor
                else -> attach.descriptor
            }
        return mapOf(
            "blurKind" to if (bridgeAttach) KIND_PLATFORM_DEFAULTS else KIND_PLATFORM,
            "blurAttach" to attachDescriptor,
            "blurUpdate" to update.descriptor,
            "blurClose" to close.descriptor,
        )
    }

    /** Kotlin 默认参数桥：静态、synthetic、最后一项 Any?（mask 保留默认背景色）。 */
    private fun isDefaultsBridge(candidate: MethodData, ownerName: String, attach: MethodData): Boolean =
        Modifier.isStatic(candidate.modifiers) &&
            (candidate.modifiers and SYNTHETIC_FLAG) != 0 &&
            candidate.returnTypeName == BOOLEAN &&
            candidate.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, BOOLEAN, INT, INT, "java.lang.Object") &&
            candidate.invokes.any { invoked -> invoked.descriptor == attach.descriptor }

    /** 实例 attach 只接受已核对的 View+布尔(+背景色) 形态；新版静态桥接受 owner+View+Z+I+I。 */
    private fun isPlatformAttach(method: MethodData): Boolean {
        if (method.returnTypeName != BOOLEAN || BLUR_APPLY_MARK !in method.usingStrings) return false
        val ownerName = method.className
        return if (Modifier.isStatic(method.modifiers)) {
            method.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, INT, INT) ||
                method.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, BOOLEAN, INT, INT, "java.lang.Object")
        } else {
            method.paramTypeNames in PLATFORM_ATTACH_SIGNATURES
        }
    }

    private fun ensureActive() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException(CANCELLED)
    }

    /** 已校准过的四个描述符；顺序与写入缓存的顺序一致。 */
    private class Orientation(
        val resource: String,
        val landscape: String,
        val portrait: String,
        val hover: String,
        val panelGap: String,
    )

    private fun List<MethodData>.unique(code: String): MethodData =
        singleOrNull() ?: throw NoSuchMethodException("SIDEBAR_DEX_${code}_NOT_UNIQUE: candidates=$size")
}
