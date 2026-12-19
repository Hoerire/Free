package io.github.hoerire.free.logic

/** 目录代理的类别，对应结构解析出的三个代理类描述符。 */
internal enum class SidebarToolProxyKind { LAUNCHER, TOOL, SHORTCUT }

/**
 * 侧边栏目录读取中的纯判断：目录代理的归类、非启动器代理预加载方法名的取舍、目录条目对象的识别。
 *
 * 输入都是 SidebarAutoMap 结构解析给出的类描述符与方法名；这里只做比对，不做反射。
 */
internal object SidebarToolCatalogRules {
    /** 类名换成 JVM 描述符（foo.Bar → Lfoo/Bar;），与结构解析给出的代理类描述符同一写法。 */
    fun descriptorOf(className: String): String = "L" + className.replace('.', '/') + ";"

    /**
     * 代理是否属于目录的三类代理（启动器、工具、快捷方式）。
     *
     * 其余代理（如用户布局代理）会重复携带工具 / 应用条目，混入后目录出现同别名的重复项，因此不读取。
     */
    fun isCatalogProxy(
        className: String,
        launcherDescriptor: String?,
        toolDescriptor: String?,
        shortcutDescriptor: String?,
    ): Boolean {
        val descriptor = descriptorOf(className)
        return descriptor == launcherDescriptor || descriptor == toolDescriptor ||
            descriptor == shortcutDescriptor
    }

    /**
     * 代理的类别；不属于三类目录代理时返回 null。
     * 多个描述符相同时按启动器、工具、快捷方式的顺序取先命中者，与按类别分支处理的顺序一致。
     */
    fun proxyKindOf(
        className: String,
        launcherDescriptor: String?,
        toolDescriptor: String?,
        shortcutDescriptor: String?,
    ): SidebarToolProxyKind? {
        val descriptor = descriptorOf(className)
        return when {
            descriptor == launcherDescriptor -> SidebarToolProxyKind.LAUNCHER
            descriptor == toolDescriptor -> SidebarToolProxyKind.TOOL
            descriptor == shortcutDescriptor -> SidebarToolProxyKind.SHORTCUT
            else -> null
        }
    }

    /**
     * 非启动器代理的预加载方法名。
     *
     * preload 与 clearLike（名称为清空、销毁一类的破坏性方法）重名时返回 null：调用这类方法会清掉代理里的数据。
     * preload 本身为空时同样返回 null，不按名字猜测。
     */
    fun preloadNameOf(preload: String?, clearLike: Collection<String>): String? =
        preload?.takeIf { it !in clearLike }

    /**
     * 对象是否为目录条目：对象所在类与结构解析出的 EntryBean 类同名。
     * 没有解析出 EntryBean 类时一律不是，不按字段或继承关系猜测。
     */
    fun isEntryBean(className: String, entryBeanDescriptor: String?): Boolean =
        PanelAutoMapRules.classNameOf(entryBeanDescriptor) == className
}
