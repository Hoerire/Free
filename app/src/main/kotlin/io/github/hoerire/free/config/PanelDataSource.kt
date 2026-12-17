package io.github.hoerire.free.config

/**
 * 「更多」面板的数据来源。
 *
 * 存储值属于已发布配置格式，不要改作其他含义：
 * 0 = [SystemNative]：使用系统原生「全部应用」列表，不做收藏/最近重排；
 * 1 = [ModuleData]：使用模块数据（按模块收藏 + 最近重排并应用面板过滤，默认）。
 */
internal enum class PanelDataSource(val storedValue: Int) {
    /** 系统原生数据：保留侧边栏原厂列表与分组。 */
    SystemNative(0),

    /** 模块数据：模块注入收藏/最近分组（默认）。 */
    ModuleData(1),
    ;

    /** 是否由模块接管列表数据（注入收藏/最近并校正标题）。 */
    val usesModuleData: Boolean
        get() = this == ModuleData

    /** 是否直接使用系统原生列表数据。 */
    val usesSystemNativeData: Boolean
        get() = this == SystemNative

    companion object {
        fun fromStoredValue(value: Int): PanelDataSource =
            entries.firstOrNull { it.storedValue == value } ?: ModuleData
    }
}
