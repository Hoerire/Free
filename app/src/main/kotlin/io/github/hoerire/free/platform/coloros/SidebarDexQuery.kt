package io.github.hoerire.free.platform.coloros

import java.io.InterruptedIOException
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.MethodData

/**
 * 侧边栏符号定位。
 *
 * 宿主类名随版本漂移，唯一可靠的锚点是调用关系：面板间距读取方法上挂着两个方向谓词，
 * 谓词所属类又读着一个资源字段，再顺着面板主视图找到阴影入口。这里只按调用形状判定，
 * 不按 SDK 版本或混淆名挑类。任何一步不唯一就抛出带错误码的异常，由上层决定是否
 * 退回缓存或降级为「无阴影 / 无模糊」。
 *
 * 产出的键与描述符格式是持久化契约，见 [SidebarSymbolCache]。
 */
internal object SidebarDexQuery {
    const val RULE_VERSION = "sidebar-v2-dexkit-2.3.0"

    private const val UTILS_PACKAGE = "com.oplus.smartsidebar.utils"
    private const val SIZE_HELPER = "com.oplus.smartsidebar.panelview.edgepanel.utils.MainPanelSizeHelper"
    private const val PANEL_MAIN = "com.oplus.smartsidebar.panelview.edgepanel.PanelMainView"
    private const val PLATFORM_BLUR_HELPER = "$UTILS_PACKAGE.SidebarPlatformBlurHelper"

    private const val VIEW = "android.view.View"
    private const val BOOLEAN = "boolean"
    private const val FLOAT = "float"
    private const val INT = "int"
    private const val VOID = "void"
    private const val JAVA_STRING = "java.lang.String"
    private const val VIEW_ROOT_MANAGER = "com.oplus.view.ViewRootManager"
    private const val SET_ELEVATION = "Landroid/view/View;->setElevation(F)V"
    private const val HOVER_MARK = "isHoverMode : is fold state,not the hover move"
    private const val CANCELLED = "SIDEBAR_DEX_CANCELLED"

    private const val KIND_KEY_SHADOW = "shadowKind"
    private const val KIND_KEY_BLUR = "blurKind"
    private const val KIND_AVAILABLE = "available"
    private const val KIND_UNAVAILABLE = "unavailable"
    private const val KIND_PLATFORM = "platform"
    private const val KIND_PLATFORM_DEFAULTS = "platform-default"
    private const val KIND_LEGACY = "legacy"
    private const val SYNTHETIC_FLAG = 0x1000

    /** 方向谓词尾部：两个分支各判一次，之后是常量返回，横竖屏只差前缀里的分支指令。 */
    private val GAP_TAIL =
        listOf("invoke-virtual", "move-result", "if-nez", "invoke-virtual", "move-result", "if-nez", "const/4", "return", "const/4", "return")

    /** 平台模糊的两种 attach 形态：是否带 int（默认背景色）。 */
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
            .map { reading -> reading.field }
            .distinctBy { reading -> reading.descriptor }
            .singleOrNull { field -> field.typeName == owner.name && Modifier.isStatic(field.modifiers) }
            ?: throw NoSuchFieldException("SIDEBAR_DEX_RESOURCE_OWNER_NOT_UNIQUE")
        return Orientation(
            resource = resource.descriptor,
            landscape = landscape.descriptor,
            portrait = portrait.descriptor,
            hover = hover.descriptor,
        )
    }

    private fun panelGapReader(bridge: DexKitBridge): MethodData =
        bridge.getClassData(SIZE_HELPER)
            ?.methods
            ?.singleOrNull { method -> method.name == "getPanelGap" && method.paramCount == 0 }
            ?: throw NoSuchMethodException("SIDEBAR_DEX_GAP_NOT_UNIQUE")

    private fun orientationPredicate(predicates: List<MethodData>, branch: String, errorCode: String): MethodData {
        val expected = listOf("invoke-virtual", "move-result", branch) + GAP_TAIL
        return predicates.singleOrNull { predicate -> normalizedOpcodes(predicate) == expected }
            ?: throw NoSuchMethodException(errorCode)
    }

    /** goto 与 return 在宿主里互换过，折叠成同一形状再比对，否则跨版本会假失败。 */
    private fun normalizedOpcodes(method: MethodData): List<String> =
        method.opNames.map { opcode -> if (opcode == "goto") "return" else opcode }

    private fun requireTwinCallees(landscape: MethodData, portrait: MethodData) {
        val callees = landscape.invokes.map { invoked -> invoked.descriptor }.toSet()
        require(callees.size == 3 && callees == portrait.invokes.map { invoked -> invoked.descriptor }.toSet()) {
            "SIDEBAR_DEX_ORIENTATION_DEPENDENCIES_MISMATCH"
        }
    }

    /** Unit 单例：宿主里只有 kotlin.Unit 的 toString 会返回那个固定串。 */
    private fun findUnitInstance(bridge: DexKitBridge): Map<String, String> {
        val unit = bridge.findMethod {
            searchPackages("kotlin")
            matcher {
                name = "toString"
                paramTypes()
                returnType = JAVA_STRING
                usingEqStrings("kotlin.Unit")
            }
        }.singleOrNull()?.declaredClass ?: throw NoSuchMethodException("SIDEBAR_DEX_UNIT_NOT_UNIQUE")
        val instance = unit.fields
            .singleOrNull { field -> field.typeName == unit.name && Modifier.isStatic(field.modifiers) }
            ?.descriptor ?: throw NoSuchFieldException("SIDEBAR_DEX_UNIT_INSTANCE_NOT_UNIQUE")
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

    /** 阴影：面板主视图直接调用一个 View+float 的静态更新方法，再找它的同视图 setup。 */
    private fun findShadow(bridge: DexKitBridge): Map<String, String> {
        val panelCalls = bridge.getClassData(PANEL_MAIN)
            ?.methods
            ?.flatMap { method -> method.invokes }
            ?.distinctBy { invoked -> invoked.descriptor }
            ?: throw NoSuchMethodException("SIDEBAR_DEX_MAIN_MISSING")
        val update = panelCalls
            .filter { call ->
                call.className.startsWith("$UTILS_PACKAGE.") &&
                    Modifier.isStatic(call.modifiers) &&
                    call.returnTypeName == VOID &&
                    call.paramTypeNames == listOf(VIEW, FLOAT)
            }
            .filter { call -> call.touchesElevation() }
            .unique("SHADOW_UPDATE")
        val holder = checkNotNull(update.declaredClass)
        val setup = holder.methods
            .filter { candidate ->
                candidate.className == update.className &&
                    candidate.paramTypeNames == listOf(VIEW) &&
                    candidate.returnTypeName == VOID &&
                    Modifier.isStatic(candidate.modifiers) &&
                    candidate.callers.any { caller -> isPanelMain(caller.className) }
            }
            .unique("SHADOW_SETUP")
        return mapOf(
            "shadowKind" to KIND_AVAILABLE,
            "shadowSetup" to setup.descriptor,
            "shadowUpdate" to update.descriptor,
        )
    }

    private fun isPanelMain(className: String): Boolean = className == PANEL_MAIN || className.startsWith(PANEL_MAIN + "$")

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

    private fun findBlur(bridge: DexKitBridge): Map<String, String> {
        val platform = bridge.getClassData(PLATFORM_BLUR_HELPER)
        if (platform == null) return legacyBlur(bridge)
        val attach = platform.methods.filter { candidate -> isPlatformAttach(candidate) }.unique("BLUR_ATTACH")
        val update = platform.methods.findMethod {
            matcher {
                paramTypes(FLOAT)
                returnType = VOID
                addInvoke("Landroid/view/View;->invalidate()V")
            }
        }.unique("BLUR_UPDATE")
        val close = platform.methods.findMethod {
            matcher {
                paramTypes()
                returnType = VOID
                usingEqStrings("SidebarPlatformBlur", "release")
            }
        }.unique("BLUR_CLOSE")
        require(listOf(attach, update, close).none { member -> Modifier.isStatic(member.modifiers) })
        val withDefaults =
            if (attach.paramCount == 4) {
                platform.methods
                    .filter { candidate -> isDefaultsBridge(candidate, platform.name, attach) }
                    .unique("BLUR_ATTACH_DEFAULTS")
            } else {
                null
            }
        return mapOf(
            "blurKind" to if (withDefaults == null) KIND_PLATFORM else KIND_PLATFORM_DEFAULTS,
            "blurAttach" to (withDefaults ?: attach).descriptor,
            "blurUpdate" to update.descriptor,
            "blurClose" to close.descriptor,
        )
    }

    /** Kotlin 默认参数桥：静态、synthetic、最后一项 Any? 由宿主签名解析（mask 保留默认背景色）。 */
    private fun isDefaultsBridge(candidate: MethodData, ownerName: String, attach: MethodData): Boolean =
        Modifier.isStatic(candidate.modifiers) &&
            (candidate.modifiers and SYNTHETIC_FLAG) != 0 &&
            candidate.returnTypeName == BOOLEAN &&
            candidate.paramTypeNames == listOf(ownerName, VIEW, BOOLEAN, BOOLEAN, INT, INT, "java.lang.Object") &&
            candidate.invokes.any { invoked -> invoked.descriptor == attach.descriptor }

    private fun isPlatformAttach(method: MethodData): Boolean =
        method.returnTypeName == BOOLEAN &&
            !Modifier.isStatic(method.modifiers) &&
            method.paramTypeNames in PLATFORM_ATTACH_SIGNATURES &&
            "applyTo: blur not supported" in method.usingStrings

    /** 旧实现：模糊能力散在一组静态方法里，attach 返回宿主自己的 ViewRootManager。 */
    private fun legacyBlur(bridge: DexKitBridge): Map<String, String> {
        val attach = bridge.findMethod {
            searchPackages(UTILS_PACKAGE)
            matcher {
                paramTypes(VIEW, BOOLEAN, BOOLEAN)
                returnType = VIEW_ROOT_MANAGER
                usingEqStrings("initBlurBackGroundView  failed, case view not attached")
            }
        }.unique("BLUR_ATTACH")
        val impl = checkNotNull(attach.declaredClass)
        val update = impl.methods.findMethod {
            matcher {
                paramTypes(VIEW, VIEW_ROOT_MANAGER, FLOAT)
                returnType = VOID
                addInvoke("Lcom/oplus/view/ViewRootManager;->setBlurRadius(I)V")
            }
        }.unique("BLUR_UPDATE")
        // 三个开关读取方法各自被一个总开关汇总，靠"调用了全部三个"定位总开关。
        val gates = listOf("getBlurToggle: ", "getGaussianLevel: ", "getGaussianSupport: ").map { marker ->
            impl.methods.findMethod {
                matcher {
                    paramTypes()
                    returnType = BOOLEAN
                    usingEqStrings(marker)
                }
            }.unique("BLUR_SUPPORT_COMPONENT").descriptor
        }.toSet()
        val supports = impl.methods
            .filter { candidate ->
                candidate.paramCount == 0 &&
                    candidate.returnTypeName == BOOLEAN &&
                    candidate.invokes.map { invoked -> invoked.descriptor }.toSet().containsAll(gates)
            }
            .unique("BLUR_SUPPORT")
        require(listOf(attach, update, supports).all { member -> Modifier.isStatic(member.modifiers) })
        return mapOf(
            "blurKind" to KIND_LEGACY,
            "blurAttach" to attach.descriptor,
            "blurUpdate" to update.descriptor,
            "blurSupports" to supports.descriptor,
        )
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
    )

    private fun List<MethodData>.unique(code: String): MethodData =
        singleOrNull() ?: throw NoSuchMethodException("SIDEBAR_DEX_${code}_NOT_UNIQUE: candidates=$size")
}
