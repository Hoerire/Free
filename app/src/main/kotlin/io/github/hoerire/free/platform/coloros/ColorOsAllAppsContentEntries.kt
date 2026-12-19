package io.github.hoerire.free.platform.coloros

/**
 * 列表条目的字段读取：适配器数据里的行（app label data）与行内 EntryBean 的字段访问。
 *
 * 行与 EntryBean 的字段名都取自结构解析（PanelAutoMap 的 labels 与 SidebarAutoMap 的 entryFields），
 * 按语义名（type、alias、pkg、activity 等）取值；字段缺失或读取失败时返回 null。
 */
internal class ColorOsAllAppsContentEntries(
    private val access: ColorOsAllAppsContentAccess,
) {
    private val panel get() = access.panel
    private val dataClass get() = access.dataClass

    /** 行的标签键（宿主 labels 的 key 字段）。 */
    fun labelKey(item: Any?): Any? = access.readField(item, panel.labels.keyField)

    /** 行内的 EntryBean；结构字段与 getter 都取不到时为 null。 */
    fun entryBean(item: Any?): Any? {
        if (item == null) return null
        panel.labels.entryBeanField?.let { field ->
            access.readField(item, field)?.let { return it }
        }
        panel.labels.entryBeanGetter?.let { getter ->
            runCatching { access.invokeSymbol(item, dataClass, getter) }.getOrNull()?.let { return it }
        }
        return null
    }

    /** EntryBean 按语义名取字段；结构解析没有给出该语义的字段名时为 null。 */
    fun entryField(entry: Any?, semantic: String): Any? {
        val fieldName = access.auto?.entryFields?.get(semantic) ?: return null
        return access.readNamedField(entry, fieldName)
    }

    /** 把点击类型写回 EntryBean；EntryBean 为空、宿主没有该字段或写入失败时不做处理。 */
    fun writeClickType(entry: Any?, clickType: Int) {
        if (entry == null) return
        val symbol = panel.labels.clickTypeField ?: return
        val field = access.findDeclaredField(entry.javaClass, symbol.name) ?: return
        runCatching { field.set(entry, clickType) }
    }

    /** 条目类型（EntryBean 的 type）；取不到时为 null。 */
    fun type(item: Any?): Int? =
        (entryBean(item)?.let { entryField(it, "type") } as? Number)?.toInt()

    /** 适配器的数据列表（宿主 adapter 的 data 字段）；字段缺失或读取失败时为 null。 */
    fun adapterData(adapter: Any): List<*>? =
        runCatching { access.readField(adapter, panel.adapter.dataField) as? List<*> }.getOrNull()

    /** 取 adapter 第 [index] 个条目本身。 */
    fun itemAt(adapter: Any, index: Int): Any? = adapterData(adapter)?.getOrNull(index)

    /** 取 adapter 第 [index] 个条目的 alias（重排后按 alias 回查系统列表）。 */
    fun aliasAt(adapter: Any, index: Int): String? {
        val item = itemAt(adapter, index) ?: return null
        val bean = entryBean(item) ?: return null
        return entryField(bean, "alias") as? String
    }

    /** 系统列表里的条目是否带有该 alias；条目没有 EntryBean 或读取抛出异常时为 false。 */
    fun hasAlias(data: Any?, alias: String): Boolean = try {
        val bean = entryBean(data) ?: return false
        entryField(bean, "alias") == alias
    } catch (_: Throwable) {
        false
    }
}
