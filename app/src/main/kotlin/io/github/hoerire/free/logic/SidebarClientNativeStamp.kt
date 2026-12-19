package io.github.hoerire.free.logic

/**
 * 原生更多面板可用性确认所用的指纹。
 *
 * 指纹是持久化确认值的一部分：侧边栏应用更新或系统 OTA 后指纹变化，旧的确认自动作废。
 * 各段的顺序、分隔符与缺省写法因此属于持久化格式，调整后已确认的设备会重新进入探测阶段。
 */
internal object SidebarClientNativeStamp {
    /** 包信息取不到时，版本号的写入值。 */
    const val UNKNOWN_VERSION_CODE: Long = -1L

    /** 包信息取不到时，更新时间的写入值。 */
    const val UNKNOWN_UPDATE_TIME: Long = -1L

    /**
     * 组成指纹：系统 API 版本、系统构建标识、侧边栏应用版本号、侧边栏应用更新时间，以「|」分隔。
     *
     * @param versionCode 侧边栏应用的版本号；包信息取不到时传 null。
     * @param lastUpdateTime 侧边栏应用的更新时间（毫秒）；包信息取不到时传 null。
     */
    fun compose(sdkInt: Int, display: String, versionCode: Long?, lastUpdateTime: Long?): String =
        sdkInt.toString() + "|" + display + "|" + (versionCode ?: UNKNOWN_VERSION_CODE) +
            "|" + (lastUpdateTime ?: UNKNOWN_UPDATE_TIME)
}
