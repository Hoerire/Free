package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.config.KnownPackages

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

/** 目录条目的整理结果：类别、固定项与展示字段；取图标所需的别名、包名、用户 id 与资源 id 一并给出。 */
internal data class SidebarToolEntry(
    val pinned: PinnedTarget.Sidebar,
    val kind: PinnedTarget.Kind,
    val alias: String,
    val packageName: String,
    val entryUserId: Int,
    val iconRes: Int,
    val title: String,
    val pkg: String,
)

/**
 * 侧边栏目录条目（EntryBean）的识别规则与数据整理。
 *
 * 字段名来自 SidebarAutoMap 的结构解析结果；字段值经 lambda 按需读取，前一项缺失或条目被排除时其后的字段不再读取。
 */
internal object SidebarToolEntryRules {
    /** type 为 2 的条目里，category 等于此值的归为应用入口；分身的判定不使用这个值。 */
    const val LAUNCHER_SHORTCUT_CATEGORY = 11

    /** 标题的长度上限，超出部分截断。 */
    const val MAX_TITLE_CHARS = 160

    /** 包名的长度上限，超出部分截断。 */
    const val MAX_PACKAGE_CHARS = 256

    /**
     * 条目类别判定，与原生侧边栏一致。
     *
     * - type 为 0 且不是分身：工具。
     * - type 为 1 且不是分身：快捷方式。
     * - type 为 2 且不是分身，category 为应用入口类别：应用入口。
     * - type 为 2 的分身，category 不是应用入口类别，用户 id 有效且不等于目录所属用户：分身应用。
     *
     * 其余组合返回 null，条目不进目录。
     */
    fun kindOf(
        type: Int,
        category: Int,
        cloned: Boolean,
        entryUserId: Int,
        ownerUserId: Int,
    ): PinnedTarget.Kind? =
        when {
            type == 0 && !cloned -> PinnedTarget.Kind.Tool
            type == 1 && !cloned -> PinnedTarget.Kind.Shortcut
            type == 2 && !cloned && category == LAUNCHER_SHORTCUT_CATEGORY -> PinnedTarget.Kind.AppEntry
            type == 2 && cloned && category != LAUNCHER_SHORTCUT_CATEGORY &&
                SidebarToolUserIds.isCloneUserId(entryUserId) && entryUserId != ownerUserId ->
                PinnedTarget.Kind.CloneApp

            else -> null
        }

    /**
     * 按固定顺序读取一条 EntryBean 并整理为目录条目；返回 null 表示该条不进目录。
     *
     * 必填字段（type / category / isHidden / alias / pkg / label / iconRes）缺任一项即放弃该条。
     * 字段名全部来自结构解析，不按写死的字段名或 getter 分支补读：宿主升级后写死的名字会读到别的成员。
     * mutiUserId 与 isCloned 至少要有其一：17 的 EntryBean 以 mutiUserId != 0 表示分身；ColorOS 15 没有
     * mutiUserId 字段，退回读取 isCloned 布尔。
     *
     * 分身条目的固定项按应用侧约定生成：别名 = 包名#用户id，userId = 条目自己的用户 id。这样与气泡通知的
     * 分身目录产出同一个固定项，不会重复；按目录所属用户生成则会在所属用户为 0 时误启动主用户。
     *
     * @param entryFields 语义名 → 实际字段名。
     * @param ownerUserId 读取目录的进程所属用户；非分身条目的固定项使用它。
     * @param read 按实际字段名读值，只在轮到该字段时调用。
     */
    fun decode(
        entryFields: Map<String, String>,
        ownerUserId: Int,
        read: (field: String) -> Any?,
    ): SidebarToolEntry? {
        val typeField = entryFields["type"] ?: return null
        val categoryField = entryFields["category"] ?: return null
        // 17 的 EntryBean 记录分身用户 id；ColorOS 15（15.5.7）只有一个 isCloned 布尔。
        val userIdField = entryFields["mutiUserId"]
        val clonedField = entryFields["isCloned"]
        if (userIdField == null && clonedField == null) return null
        val hiddenField = entryFields["isHidden"] ?: return null
        val aliasField = entryFields["alias"] ?: return null
        val pkgField = entryFields["pkg"] ?: return null
        val labelField = entryFields["label"] ?: return null
        val iconField = entryFields["iconRes"] ?: return null
        val nativeType = read(typeField) as? Int ?: return null
        val category = read(categoryField) as? Int ?: return null
        val entryUserId = (userIdField?.let { read(it) } as? Int) ?: 0
        val cloned =
            if (userIdField != null) {
                entryUserId != 0
            } else {
                (clonedField?.let { read(it) } as? Boolean) == true
            }
        val hidden = (read(hiddenField) as? Boolean) == true
        if (hidden) return null
        val kind = kindOf(nativeType, category, cloned, entryUserId, ownerUserId) ?: return null
        val aliasRaw = read(aliasField) as? String
        val alias = aliasRaw?.takeIf { it.isNotBlank() } ?: return null
        val packageName = (read(pkgField) as? String).orEmpty()
        val label = (read(labelField) as? String)?.takeIf { it.isNotBlank() } ?: alias
        val pinned =
            if (kind == PinnedTarget.Kind.CloneApp) {
                PinnedTarget.Sidebar(kind, packageName + "#" + entryUserId, entryUserId)
            } else {
                PinnedTarget.Sidebar(kind, alias, ownerUserId)
            }
        val iconRes = (read(iconField) as? Int) ?: 0
        return SidebarToolEntry(
            pinned = pinned,
            kind = kind,
            alias = alias,
            packageName = packageName,
            entryUserId = entryUserId,
            iconRes = iconRes,
            title = label.take(MAX_TITLE_CHARS),
            pkg = packageName.take(MAX_PACKAGE_CHARS),
        )
    }
}

/**
 * 快捷方式图标解码前的纯判断：图标字节是否可解码、解码的采样比例。
 */
internal object SidebarToolIconRules {
    /** 图标字节数的上限；为空或超过上限的字节不解码。 */
    const val MAX_ICON_BYTES = 1_048_576

    /** 字节数在 1 到 [MAX_ICON_BYTES] 之间（含两端）才解码。 */
    fun isDecodableSize(byteCount: Int): Boolean = byteCount in 1..MAX_ICON_BYTES

    /**
     * 解码采样比例：长边超过 [maxEdge] 时按 2 的幂逐级缩小，直到缩小后的长边不超过 [maxEdge]。
     * 取 2 的幂与 BitmapFactory.inSampleSize 的语义一致。
     */
    fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var inSampleSize = 1
        while (maxOf(width, height) / inSampleSize > maxEdge) inSampleSize *= 2
        return inSampleSize
    }
}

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

/**
 * 侧边栏目录涉及的用户编号换算：进程 uid 与用户 id 互转、分身用户 id 的有效范围。
 *
 * 换算只做整数运算，不依赖 android.*；UserHandle 一类的系统类由调用方按换算结果使用。
 */
internal object SidebarToolUserIds {
    /** 每个用户占用的 uid 段长度，uid 除以它得到用户 id。 */
    const val USER_OFFSET = 100_000

    /** 分身用户 id 的上限（含）；0 是主用户，不在分身范围内。 */
    const val MAX_USER_ID = 21_474

    /** 读取目录的进程所属用户：进程 uid 除以每个用户的 uid 段长度。 */
    fun userIdOfUid(uid: Int): Int = uid / USER_OFFSET

    /** 用户 id 所在 uid 段的起点；UserHandle.getUserHandleForUid 以它定位用户。 */
    fun uidOfUserId(userId: Int): Int = userId * USER_OFFSET

    /** 用户 id 能否作为分身目标：落在 1 到 [MAX_USER_ID] 之间（含两端）。 */
    fun isCloneUserId(userId: Int): Boolean = userId in 1..MAX_USER_ID
}
