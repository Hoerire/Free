package io.github.hoerire.free.platform.coloros

import io.github.hoerire.free.apps.PanelAutoMapResult
import io.github.hoerire.free.apps.panelClassName

/**
 * 面板行元素的只读访问：判断行类型，读取条目的 bean、别名、包名、标题文本与内容签名。
 *
 * 行元素是侧边栏的原生 bean：应用条目是包着 EntryBean 的 AppLabelData，分组标题是 TitleLabelData。
 * 字段名与类名全部取自结构解析结果（PanelAutoMapResult）；取不到时返回 null，由调用方决定降级。
 */
internal object FavoriteGroupRowAccess {
    private val reflect = FavoriteGroupPanelReflection

    fun adapterItemCount(adapter: Any): Int? =
        runCatching { adapter.javaClass.getMethod("getItemCount").invoke(adapter) as? Int }.getOrNull()

    fun panelDataOf(adapter: Any, dataFieldName: String): List<Any?>? {
        val field = reflect.findFieldByName(adapter.javaClass, dataFieldName) ?: return null
        @Suppress("UNCHECKED_CAST")
        return runCatching { field.get(adapter) as? List<Any?> }.getOrNull()
    }

    fun entryBeanOf(item: Any?, panel: PanelAutoMapResult): Any? {
        if (item == null) return null
        val beanField = panel.labels.entryBeanField ?: return null
        val field = reflect.findFieldByName(item.javaClass, beanField.name) ?: return null
        return runCatching { field.get(item) }.getOrNull()
    }

    fun aliasOf(item: Any?, panel: PanelAutoMapResult?): String? = try {
        if (panel == null) {
            null
        } else {
            val bean = entryBeanOf(item, panel) ?: return null
            val aliasField = panel.labels.entryFields["alias"] ?: return null
            reflect.readInstanceField(bean, aliasField) as? String
        }
    } catch (_: Throwable) {
        null
    }

    /**
     * 条目所属包名。
     *
     * 优先读 EntryBean 的 pkg 字段；取不到时退回 alias 前缀：
     * 主应用的 alias 是 包名#Activity，分身是 包名#Activity#userId（旧推送别名 包名#userId），都在第一个 # 之前。
     */
    fun packageOf(item: Any?, panel: PanelAutoMapResult?): String? {
        val fromBean =
            try {
                val bean = if (panel != null) entryBeanOf(item, panel) else null
                val pkgField = panel?.labels?.entryFields?.get("pkg")
                if (bean != null && pkgField != null) {
                    reflect.readInstanceField(bean, pkgField) as? String
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
        if (!fromBean.isNullOrEmpty()) return fromBean
        return aliasOf(item, panel)?.substringBefore('#')?.takeIf { it.isNotEmpty() }
    }

    /** 标题行的文本：优先 text 字段，取不到退回 key（两者都写着分组名）。 */
    fun titleTextOf(item: Any?, panel: PanelAutoMapResult): String? {
        if (item == null) return null
        val name = panel.labels.textField?.name ?: panel.labels.keyField?.name ?: return null
        return (reflect.readInstanceField(item, name) as? String)?.takeIf { it.isNotEmpty() }
    }

    fun isTitleRow(item: Any?, panel: PanelAutoMapResult): Boolean {
        if (item == null) return false
        val desc = panel.classes.titleLabelData ?: return false
        val name = panelClassName(desc) ?: return false
        return item.javaClass.name == name
    }

    fun isAppRow(item: Any?, panel: PanelAutoMapResult): Boolean {
        if (item == null) return false
        val desc = panel.classes.appLabelData ?: return false
        val name = panelClassName(desc) ?: return false
        return item.javaClass.name == name
    }

    fun itemSignature(item: Any?, panel: PanelAutoMapResult): String {
        if (item == null) return "null"
        if (isTitleRow(item, panel)) {
            val text = panel.labels.textField?.name?.let { reflect.readInstanceField(item, it) }?.toString()
                ?: panel.labels.keyField?.name?.let { reflect.readInstanceField(item, it) }?.toString()
                ?: "?"
            return "T:" + text
        }
        aliasOf(item, panel)?.let { return "A:" + it }
        return "C:" + item.javaClass.name
    }

}
