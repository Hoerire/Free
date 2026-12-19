package io.github.hoerire.free.apps

import io.github.hoerire.free.logic.SidebarAutoMapCode
import io.github.hoerire.free.logic.SidebarAutoMapDexFormat
import io.github.hoerire.free.logic.SidebarAutoMapStructure
import io.github.hoerire.free.logic.SidebarDexBody
import io.github.hoerire.free.logic.SidebarDexClass
import io.github.hoerire.free.logic.SidebarDexMethodInfo
import java.util.IdentityHashMap

/** 识屏工具的处理方法体里出现的协议串；只有它出现在字节码常量里的工具类才被认作识屏工具。 */
internal const val SCREEN_IDENTIFY_MARK = "full_screen_ocr"

/** 集合写入/清空调用（结构判定，不依赖方法名或日志串）。 */
internal val MUTATING_COLLECTION_CALLS =
    setOf("add", "addAll", "clear", "remove", "removeAll", "retainAll", "removeIf")
internal val CLEARING_COLLECTION_CALLS =
    setOf("clear", "remove", "removeAll", "retainAll", "removeIf")

/**
 * 侧边栏 APK 的类图：一次解析期间全部类定义的访问入口，并缓存已解码的方法体。
 *
 * 各组定位规则共用同一份缓存，同一个方法的方法体只解码一次。解码失败不写入缓存：
 * 调用方每次仍取得同一场异常并按各自的规则降级，规则看到的证据与不缓存时一致。
 * 类图只在一次解析内使用，不跨线程共享。
 */
internal class SidebarAutoMapClassGraph(
    val classes: LinkedHashMap<String, SidebarDexClass>,
    val format: SidebarAutoMapDexFormat,
    private val warn: (String, Throwable?) -> Unit,
) {
    private val bodyCache = IdentityHashMap<SidebarDexMethodInfo, SidebarDexBody>()

    /** 解码一个方法的 code item；越界时抛出异常，由调用方决定跳过还是按空证据处理。 */
    fun decodeBody(cls: SidebarDexClass, method: SidebarDexMethodInfo): SidebarDexBody {
        bodyCache[method]?.let { return it }
        val decoded = SidebarAutoMapCode.decodeBody(cls, method, format)
        bodyCache[method] = decoded
        return decoded
    }

    fun isCollectionType(type: String): Boolean = SidebarAutoMapStructure.isCollectionType(type, format)

    fun isCtor(name: String): Boolean = SidebarAutoMapStructure.isCtor(name)

    fun isSubclass(candidate: SidebarDexClass, ancestor: String): Boolean =
        SidebarAutoMapStructure.isSubclass(candidate, ancestor, classes)

    /** 规则内的日志出口：日志码由入口统一输出，规则不直接依赖 android.util.Log。 */
    fun logWarn(message: String, throwable: Throwable? = null) = warn(message, throwable)
}
