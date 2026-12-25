package io.github.hoerire.free.logic.fluidcloud

/**
 * 厂商流体云插件（SystemUIPlugin.apk）的一条可适配数据管线 profile。
 *
 * 字段是反编译证据里的类名入口；真正的合同仍由 hook 层逐项做构造器/方法/字段签名校验，
 * 全部通过才采用。这里只保留纯数据与选择规则，便于在 JVM 单测里验证。
 *
 * @property logName 诊断日志码后缀（FLUID_CLOUD_PLUGIN_PROFILE_<logName>）。
 * @property modelClass 通知模型类：构造器 (SBN, data, EntryType)，含 A()/B() 与 source/data 字段。
 * @property parserClass 解析器类：构造器 (Context, Context)，含 (SBN) -> data 的解析方法。
 * @property listenerClass 入口监听器类：构造器 (repository, EntryType)，含 b(List)/d(List)。
 * @property dataClass 模型构造器第二参的数据类型。
 * @property repositoryClass 监听器构造器第一参的仓库类型（静态自类型单例）。
 * @property flattenedLayout 是否扁平化 r8 布局：true 时容器需满足 getController() 返回 r8 类；
 *   false（legacy）不限制 getController 返回类型，按通用容器结构校验。
 * @property prepareOnUpdate 更新已有模型时是否在写回字段后先调用 prepare(A()) 再调用 updateViews(B())。
 * @property mismatchPrefix 合同不匹配日志前缀：扁平化沿用原日志码（空），legacy 带 LEGACY_。
 */
internal data class FluidCloudPluginProfile(
    val logName: String,
    val modelClass: String,
    val parserClass: String,
    val listenerClass: String,
    val dataClass: String,
    val repositoryClass: String,
    val flattenedLayout: Boolean,
    val prepareOnUpdate: Boolean,
    val mismatchPrefix: String,
)

/**
 * 流体云插件的候选 profile 与纯选择规则。
 *
 * 候选按顺序尝试：扁平化 r8 布局优先（现有实现路径不变），legacy 未混淆数据管线在后。
 * 只要 profile 的模型/解析器/监听器任一锚类存在就认为它“与本次插件有关”，由 hook 层做完整校验；
 * 两者都不沾边时返回空列表，由调用方记录 PROFILE 不匹配并安全放弃。
 */
internal object FluidCloudPluginProfiles {
    /** 本机 ColorOS 17.0.2.x 的 R8 扁平化布局（原实现）。 */
    val FLATTENED_R8 =
        FluidCloudPluginProfile(
            logName = "FLATTENED_R8",
            modelClass = "com.oplus.systemui.plugins.r8.ix0",
            parserClass = "com.oplus.systemui.plugins.r8.yw0",
            listenerClass = "com.oplus.systemui.plugins.r8.zl0",
            dataClass = "com.oplus.systemui.plugins.r8.yi0",
            repositoryClass = "com.oplus.systemui.plugins.seedling.data.interactor.a",
            flattenedLayout = true,
            prepareOnUpdate = false,
            mismatchPrefix = "",
        )

    /** PME110 / ColorOS 17.0.1.200 等固件的 legacy 未混淆数据管线布局。 */
    val LEGACY_UNOBFUSCATED =
        FluidCloudPluginProfile(
            logName = "LEGACY_UNOBFUSCATED",
            modelClass = "com.oplus.systemui.livealert.notification.origin.d",
            parserClass = "com.oplus.systemui.plugins.shared.data.parse.r",
            listenerClass = "com.oplus.systemui.plugins.seedling.data.interactor.d",
            dataClass = "com.oplus.systemui.plugins.shared.api.d",
            repositoryClass = "com.oplus.systemui.plugins.seedling.data.interactor.l",
            flattenedLayout = false,
            prepareOnUpdate = true,
            mismatchPrefix = "LEGACY_",
        )

    /** 候选 profile 的固定尝试顺序：扁平化优先，legacy 其次。 */
    val candidates: List<FluidCloudPluginProfile> = listOf(FLATTENED_R8, LEGACY_UNOBFUSCATED)

    /**
     * 选出与本次插件有关的 profile，保持 [candidates] 的顺序。
     *
     * @param available 类名是否存在于插件类加载器；只读取模型/解析器/监听器三个锚类。
     */
    fun select(available: (String) -> Boolean): List<FluidCloudPluginProfile> =
        candidates.filter { profile ->
            available(profile.modelClass) || available(profile.parserClass) || available(profile.listenerClass)
        }

    /** 采用 profile 后记录的诊断日志码。 */
    fun profileLogCode(profile: FluidCloudPluginProfile): String =
        "FLUID_CLOUD_PLUGIN_PROFILE_" + profile.logName

    /** 该 profile 某项合同不匹配时的日志码：扁平化保持原样，legacy 加 LEGACY_ 前缀。 */
    fun mismatchCode(profile: FluidCloudPluginProfile, part: String): String =
        "FLUID_CLOUD_CONTRACT_MISMATCH_" + profile.mismatchPrefix + part
}
