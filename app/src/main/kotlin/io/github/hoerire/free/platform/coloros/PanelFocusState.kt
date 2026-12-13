package io.github.hoerire.free.platform.coloros

/**
 * 「更多」面板打开那一刻的前台应用包名。
 *
 * 侧边栏进程没有 GET_TASKS，查不到当前前台应用；由 system_server 在面板打开时
 * 判定一次并广播过来，面板点击时直接比对——点当前应用才改走「原地变小窗」。
 */
internal object PanelFocusState {
    @Volatile
    var focusedPackage: String? = null

    /**
     * 焦点任务所在用户。
     *
     * 分身与主应用共用包名，只比包名会把「点分身」当成「点当前应用」——
     * 「更多」面板因此会把主应用原地切成小窗，而不是打开分身。0 表示主用户。
     */
    @Volatile
    var focusedUserId: Int = 0

    fun update(packageName: String?, userId: Int = 0) {
        focusedPackage = packageName?.takeIf { it.isNotBlank() }
        focusedUserId = userId.coerceAtLeast(0)
    }
}
