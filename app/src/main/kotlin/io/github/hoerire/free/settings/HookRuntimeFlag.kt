package io.github.hoerire.free.settings

/**
 * 当前进程是否已加载 Xposed 模块（作用域进程）。
 *
 * 应用进程没有 libxposed API 类，任何直接引用 [ModuleRuntime] / XposedModule 的代码
 * 在该进程里会触发 NoClassDefFoundError；这里用不含 Xposed 类型的纯布尔标记隔开。
 */
internal object HookRuntimeFlag {
    @Volatile
    var active: Boolean = false
}
