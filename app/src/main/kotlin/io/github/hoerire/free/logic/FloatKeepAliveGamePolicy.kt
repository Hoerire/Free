package io.github.hoerire.free.logic

/**
 * 游戏应用识别：按应用类别判断，不维护包名表。
 *
 * 贴边挂机对游戏应用保持窗口可见，对非游戏应用只拦暂停与停止，因此需要先分清应用类别。
 */
internal object FloatKeepAliveGamePolicy {

    /** ApplicationInfo.CATEGORY_UNDEFINED：未声明 appCategory。 */
    const val CATEGORY_UNDEFINED = -1

    /** 游戏分类：ApplicationInfo.CATEGORY_GAME。 */
    const val CATEGORY_GAME = 0

    /**
     * 是否游戏：类别声明为游戏，或 APK 自带游戏引擎库。
     *
     * 引擎库只在类别不是游戏时才检查，避免对已判定的应用再做一次目录读取。
     */
    fun isGame(category: Int, hasEngineLibrary: () -> Boolean): Boolean =
        category == CATEGORY_GAME || hasEngineLibrary()

    /**
     * 游戏引擎的 native 库。
     *
     * ColorOS 的游戏识别（云端包名表）与 appCategory 都判不出来时用它兜底：大量小游戏既不声明
     * appCategory，也不在厂商云表里，会被判成普通应用；贴边后按非游戏处理，窗口被拒绝抬成可见，
     * 画面停住。Unity（Mono / IL2CPP）、UE、Cocos 的产物必有其中之一，普通应用几乎不带。
     */
    val GAME_ENGINE_LIBS =
        setOf(
            "libunity.so",
            "libil2cpp.so",
            "libmonobdwgc-2.0.so",
            "libUE4.so",
            "libUnreal.so",
            "libcocos2djs.so",
            "libcocos2d.so",
            "libcocos.so",
        )
}
