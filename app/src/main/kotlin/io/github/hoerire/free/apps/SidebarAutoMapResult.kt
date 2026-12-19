package io.github.hoerire.free.apps

/**
 * 侧边栏 APK 的运行时自动解析结果：语义名到宿主成员名（方法名 / 字段名）的映射，供反射调用使用。
 *
 * 成员名全部来自已安装 APK 的 dex 结构证据与字节码证据（见 [SidebarAutoMap]）。为 null 的项表示证据不足，
 * 调用方按能力缺失降级；按写死的短名兜底会在宿主升级后指向错误的成员。
 */
internal data class SidebarAutoMapResult(
    val helperClass: String? = null,
    val init: String? = null,
    val proxiesField: String? = null,
    val initProxies: String? = null,
    val helperSingletonField: String? = null,
    /** 旧 ROM 的静态单例工厂（结构解析：无参、返回助手自身、写单例字段并 new 自身）。 */
    val helperSingletonFactory: String? = null,
    /** 助手类是否有公开无参构造（宿主 17.13 起没有静态工厂，只能构造后调用 init）。 */
    val helperNoArgConstructor: Boolean = false,
    val dataAccessor: String? = null,
    val preload: String? = null,
    val clearLike: List<String> = emptyList(),
    val launcherLoad: String? = null,
    /** 语义名（alias/label/iconRes/type/pkg/category/mutiUserId/isHidden/...）→ 实际字段名。 */
    val entryFields: Map<String, String> = emptyMap(),
    val getToolByAlias: String? = null,
    val toolSingletonField: String? = null,
    val handle: String? = null,
    /** 形如 "k=26" 的覆盖计数摘要，按次数降序，仅用于诊断。 */
    val handleCounts: List<String> = emptyList(),
    val getShortcut: String? = null,
    val shortcutSingletonField: String? = null,
    val shortcutIconField: String? = null,
    val shortcutGetIcon: String? = null,
    val panelStateCandidates: List<String> = emptyList(),
    val appPlatformLaunch: String? = null,
    /** 工具基类的 Context 实例字段（按字段类型定位，不依赖字段名）。 */
    val absToolContextField: String? = null,
    /** 工具助手类描述符（结构解析，供面板工具入口加载）。 */
    val toolHelperClass: String? = null,
    /** 工具助手的静态无参工厂（读取 toolSingletonField 并返回自身，无则 null）。 */
    val toolSingletonFactory: String? = null,
    /** 快捷方式助手类描述符（结构解析，供快捷方式图标读取）。 */
    val shortcutHelperClass: String? = null,
    /** EntryBean 类描述符（由 Parcelable 读写结构与字段类型序列定位）。 */
    val entryBeanClass: String? = null,
    /** 三个目录代理类描述符（由 DataProxy 子类的方法签名结构定位）。 */
    val launcherProxyClass: String? = null,
    val toolProxyClass: String? = null,
    val shortcutProxyClass: String? = null,
    /** 平台启动工具类与静态 (Intent)V 启动方法（按调用形状结构定位）。 */
    val appPlatformClass: String? = null,
    /** 识屏工具类（AbsTool 子类中处理体含识屏协议串的唯一子类）。 */
    val screenIdentifyToolClass: String? = null,
    /** 助手使用的应用级 Context 静态字段（由助手类方法体引用结构定位）。 */
    val appContextClass: String? = null,
    val appContextField: String? = null,
    /** 「更多」面板内容的完整结构映射。 */
    val panel: PanelAutoMapResult? = null,
) {
    fun entryField(semantic: String): String? = entryFields[semantic]

    fun summary(): String {
        val fields = entryFields
        return buildString {
            append("i=").append(initProxies ?: "-")
            append(";x=").append(proxiesField ?: "-")
            append(";d=").append(dataAccessor ?: "-")
            append(";p=").append(preload ?: "-")
            append(";l=").append(launcherLoad ?: "-")
            append(";t=").append(getToolByAlias ?: "-")
            append(";h=").append(handle ?: "-")
            handleCounts.firstOrNull()?.let { first ->
                val count = first.substringAfter("=", "")
                if (count.isNotEmpty()) append(":").append(count)
            }
            append(";s=").append(getShortcut ?: "-")
            append(";c=").append(shortcutIconField ?: shortcutGetIcon ?: "-")
            append(";S=").append(panelStateCandidates.firstOrNull() ?: "-")
            append(";a=").append(appPlatformLaunch ?: "-")
            append(";f=")
                .append(fields["alias"] ?: "-").append("/")
                .append(fields["label"] ?: "-").append("/")
                .append(fields["iconRes"] ?: "-").append("/")
                .append(fields["type"] ?: "-").append("/")
                .append(fields["pkg"] ?: "-").append("/")
                .append(fields["category"] ?: "-").append("/")
                .append(fields["mutiUserId"] ?: "-").append("/")
                .append(fields["isHidden"] ?: "-")
            append(";P=").append(panel?.summary() ?: "-")
        }.take(360)
    }
}
