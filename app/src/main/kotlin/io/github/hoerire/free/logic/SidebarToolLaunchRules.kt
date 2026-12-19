package io.github.hoerire.free.logic

import io.github.hoerire.free.config.KnownPackages

/**
 * 工具处理失败后冷启动兜底的纯判断：把工具声明的目标包整理成候选，并按顺序决定尝试哪一个。
 *
 * 安装查询与启动调用经 lambda 传入，只在轮到该候选包时才执行。
 */
internal object SidebarToolLaunchRules {
    /** 工具实例上声明目标包的候选方法名；不同 ROM 可能混淆，按名字逐个尝试。 */
    val PACKAGE_GETTER_NAMES: List<String> = listOf("getValidPkg", "getPkgs")

    /**
     * 把工具方法的返回值并入候选集：只认非空白的字符串，以及字符串数组里的非空白字符串元素，其余类型忽略。
     * 候选集保持首次出现的顺序，冷启动按这个顺序尝试。
     */
    fun addDeclaredPackages(candidates: MutableSet<String>, value: Any?) {
        when (value) {
            is String -> if (value.isNotBlank()) candidates.add(value)
            is Array<*> -> value.filterIsInstance<String>().forEach {
                if (it.isNotBlank()) candidates.add(it)
            }
        }
    }

    /**
     * 依次尝试候选包，返回第一个冷启动成功的包；没有成功的包时返回 null。
     *
     * 侧边栏自身与模块自身不作为冷启动目标，与 ToolLaunchPolicy 对启动目标的排除一致。
     * 未安装的包不发起启动；[isInstalled] 与 [launch] 只在轮到该包且未被排除时调用。
     */
    fun coldStart(
        candidates: Collection<String>,
        isInstalled: (String) -> Boolean,
        launch: (String) -> Boolean,
    ): String? {
        for (pkg in candidates) {
            if (pkg == KnownPackages.SIDEBAR || pkg == KnownPackages.MODULE) continue
            if (!isInstalled(pkg)) continue
            if (launch(pkg)) return pkg
        }
        return null
    }
}
