package io.github.hoerire.free.config

/**
 * 名单类设置的落盘编解码：隐藏图标名单、气泡通知「应用范围」名单的键、按场景排除名单、包名名单。
 *
 * 解析与编码只有这一份实现，[ModulePreferences] 的同名成员转发到这里：设置应用与各 Hook 进程
 * 读写同一种字符串格式，两侧各拼一份会让同一份名单解析出不同的结果。
 */
internal object ModulePreferencesCodec {
    /**
     * 气泡通知「应用范围」名单的条数上限；滚动通知的过滤名单复用同一对函数，因此同受此限。
     * 解码与编码取同一个值，读出的名单原样写回时不会多丢条目。
     */
    private const val MAX_BUBBLE_WHITELIST = 200

    /**
     * 包名名单与按场景排除名单的条数上限。解码与编码取同一个值，读出的名单原样写回时不会多丢条目。
     */
    private const val MAX_BLACKLIST_PACKAGES = 200

    /**
     * 气泡通知「应用范围」名单的单行格式：包名，或 `包名#userId`。
     * userId 为 1–6 位且不以 0 开头：主应用的键不带后缀，带后缀的键只用于分身。
     */
    private val BUBBLE_KEY_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+(?:#[1-9][0-9]{0,5})?")

    /** 包名的规范写法：至少两段，每段以字母或下划线开头，其余字符为字母、数字或下划线。 */
    private val PACKAGE_PATTERN = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")

    fun decodeStatusIcons(raw: String?): List<String> =
        raw.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { StatusIconOption.ofKey(it) != null }
            .distinct()

    fun encodeStatusIcons(keys: List<String>): String =
        keys.map { it.trim() }
            .filter { StatusIconOption.ofKey(it) != null }
            .distinct()
            .joinToString(",")

    fun decodeBubbleKeys(raw: String?): List<String> =
        raw.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { BUBBLE_KEY_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BUBBLE_WHITELIST)
            .toList()

    fun encodeBubbleKeys(keys: List<String>): String =
        keys.filter { BUBBLE_KEY_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BUBBLE_WHITELIST)
            .joinToString("\n")

    fun decodeZoomSceneExcluded(raw: String?): Map<ZoomScenario, List<String>> =
        raw.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .mapNotNull { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) return@mapNotNull null
                val scenario = ZoomScenario.entries.firstOrNull { it.storedValue == line.substring(0, separator) }
                    ?: return@mapNotNull null
                val packageName = line.substring(separator + 1)
                if (!PACKAGE_PATTERN.matches(packageName)) return@mapNotNull null
                scenario to packageName
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, packages) -> packages.distinct().take(MAX_BLACKLIST_PACKAGES) }

    fun encodeZoomSceneExcluded(excluded: Map<ZoomScenario, List<String>>): String =
        ZoomScenario.entries
            .flatMap { scenario ->
                excluded[scenario].orEmpty()
                    .filter { PACKAGE_PATTERN.matches(it) }
                    .distinct()
                    .take(MAX_BLACKLIST_PACKAGES)
                    .map { scenario.storedValue + ":" + it }
            }
            .joinToString("\n")

    fun decodePackages(raw: String?): List<String> =
        raw.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .filter { PACKAGE_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BLACKLIST_PACKAGES)
            .toList()

    fun encodePackages(packages: List<String>): String =
        packages
            .filter { PACKAGE_PATTERN.matches(it) }
            .distinct()
            .take(MAX_BLACKLIST_PACKAGES)
            .joinToString("\n")
}
