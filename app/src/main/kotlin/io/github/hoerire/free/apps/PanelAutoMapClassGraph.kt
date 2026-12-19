package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.PanelAutoMapCode
import io.github.hoerire.free.logic.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.PanelAutoMapRules
import io.github.hoerire.free.logic.PanelDexBody
import io.github.hoerire.free.logic.PanelDexClass
import io.github.hoerire.free.logic.PanelDexFieldInfo
import io.github.hoerire.free.logic.PanelDexInsn
import io.github.hoerire.free.logic.PanelDexMethodInfo
import java.util.IdentityHashMap

/** 规则按参数与返回类型匹配宿主方法时使用的 dex 描述符；与侧边栏入口解析共用的三项取自 DexAutoMapConstants。 */
internal const val DESC_CONTEXT = DexAutoMapConstants.DESC_CONTEXT
internal const val DESC_STRING = DexAutoMapConstants.DESC_STRING
internal const val DESC_OBJECT = DexAutoMapConstants.DESC_OBJECT
internal const val DESC_VIEW_GROUP = "Landroid/view/ViewGroup;"
internal const val DESC_LIST = "Ljava/util/List;"
internal const val DESC_CHAR_SEQUENCE = "Ljava/lang/CharSequence;"
internal const val DESC_KEY_EVENT = "Landroid/view/KeyEvent;"
internal const val DESC_Z = "Z"

/**
 * 更多面板的侧边栏 dex 解析的类图：按类名取类、沿继承链取字段与方法，并缓存方法体与指令流。
 *
 * 各规则组共用同一份缓存，同一方法的方法体与指令流只解码一次。类数据越界时字段与方法按空列表处理，
 * 单个畸形类不影响其余类的规则。
 */
internal class PanelAutoMapClassGraph(
    val classes: LinkedHashMap<String, PanelDexClass>,
    val format: PanelAutoMapDexFormat,
    private val warn: (String, Throwable?) -> Unit,
) {
    private val bodyCache = IdentityHashMap<PanelDexMethodInfo, PanelDexBody>()
    private val insnCache = IdentityHashMap<PanelDexMethodInfo, List<PanelDexInsn>>()

    fun cls(name: String?): PanelDexClass? = if (name == null) null else classes[name]

    fun fields(c: PanelDexClass?): List<PanelDexFieldInfo> =
        runCatching { c?.data()?.fields }.getOrNull().orEmpty()

    fun methods(c: PanelDexClass?): List<PanelDexMethodInfo> =
        runCatching { c?.data()?.methods }.getOrNull().orEmpty()

    fun findSuffix(suffix: String): PanelDexClass? =
        classes.values.firstOrNull { it.name.endsWith(suffix) }

    fun hierarchy(c: PanelDexClass?): List<PanelDexClass> {
        val out = ArrayList<PanelDexClass>()
        var cur = c
        var guard = 0
        while (cur != null && guard++ < 64) {
            out.add(cur)
            cur = cur.superName?.let { classes[it] }
        }
        return out
    }

    fun isSubclass(candidate: PanelDexClass, ancestor: String): Boolean =
        hierarchy(candidate).any { it.name == ancestor }

    fun findMethodExact(c: PanelDexClass?, name: String, params: List<String>? = null, ret: String? = null): PanelDexMethodInfo? {
        if (c == null) return null
        return methods(c).firstOrNull { m ->
            m.name == name &&
                (params == null || m.params == params) &&
                (ret == null || m.ret == ret)
        }
    }

    fun isLazyType(type: String): Boolean {
        val c = classes[type] ?: return false
        return methods(c).any { it.name == "getValue" && it.params.isEmpty() }
    }

    fun isFuncInterface(type: String, arity: Int): Boolean {
        val c = classes[type] ?: return false
        val m = methods(c).firstOrNull { it.name == "invoke" && it.params.size == arity } ?: return false
        return m.ret == DESC_OBJECT || m.ret == "V" || m.ret == "Ljava/lang/Boolean;"
    }

    fun body(cls: PanelDexClass, m: PanelDexMethodInfo): PanelDexBody {
        bodyCache[m]?.let { return it }
        val decoded = PanelAutoMapCode.decodeBody(cls, m, format)
        bodyCache[m] = decoded
        return decoded
    }

    fun rawBody(cls: PanelDexClass, m: PanelDexMethodInfo): PanelDexBody =
        PanelAutoMapCode.decodeBody(cls, m, format)

    fun insns(cls: PanelDexClass, m: PanelDexMethodInfo): List<PanelDexInsn> {
        insnCache[m]?.let { return it }
        val decoded = PanelAutoMapCode.decodeInsns(cls, m, format)
        insnCache[m] = decoded
        return decoded
    }

    /** 规则内的日志出口：日志码由入口统一输出，规则不直接依赖 android.util.Log。 */
    fun logWarn(message: String, throwable: Throwable? = null) = warn(message, throwable)

    fun symbol(owner: PanelDexClass, m: PanelDexMethodInfo): PanelSymbol =
        PanelSymbol(owner.name, m.name, m.params, m.ret, m.isStatic)

    fun fieldSymbol(owner: PanelDexClass, f: PanelDexFieldInfo): PanelField =
        PanelField(owner.name, f.name, f.type, f.isStatic)

    /** 集合类型判断需要 dex 格式常量，经类图转调 logic/PanelAutoMapRules。 */
    fun isCollectionType(type: String): Boolean = PanelAutoMapRules.isCollectionType(type, format)

    fun isCtor(name: String): Boolean = PanelAutoMapRules.isCtor(name)
}


