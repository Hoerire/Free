package io.github.hoerire.free.hook

import android.os.Handler
import android.view.View
import io.github.hoerire.free.log.ModuleLog
import io.github.hoerire.free.log.VerboseLog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 隐藏图标的视图树诊断：仅在诊断模式开启时输出，用于确认图标的实际绘制者。
 *
 * 输出一次状态栏视图树与图标区两层子视图，每个进程只执行一次，不参与隐藏与补位。
 */
internal class StatusIconTreeDiagnostics(private val handler: Handler) {
    /** 一次性视图树诊断：仅在首次调度后执行一次，用于确认图标的实际绘制者。 */
    private val treeDumped = AtomicBoolean()

    /** 延迟 6 秒输出一次状态栏视图树（只输出图标相关节点，最多 70 行）。 */
    fun scheduleTreeDump(root: View) {
        // 一次性视图树诊断仅在诊断模式开启时调度。
        if (!VerboseLog.enabled) return
        if (!treeDumped.compareAndSet(false, true)) return
        handler.postDelayed(
            {
                runCatching {
                    if (!VerboseLog.enabled) return@runCatching
                    val lines = ArrayList<String>()
                    walkTree(root, 0, lines, intArrayOf(0))
                    for (line in lines.take(70)) ModuleLog.info(line)
                    dumpIconArea(root)
                }
            },
            6000L,
        )
    }

    /**
     * 一次性输出状态栏右侧图标区（StatusIconContainer）的两层子视图：
     * 类名 / id / 可见性 / x / 宽 / TextView 文本，用于定位堆叠模式下制式文字与
     * 上下行指示器的挂载视图。
     */
    private fun dumpIconArea(root: View) {
        if (!VerboseLog.enabled) return
        val queue = ArrayDeque<View>()
        queue.add(root)
        var container: View? = null
        var visited = 0
        while (queue.isNotEmpty() && visited < 800) {
            val view = queue.removeFirst()
            visited++
            if (view is android.view.ViewGroup &&
                view.javaClass.name.contains("StatusIconContainer")
            ) {
                container = view
                break
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
        val group = container as? android.view.ViewGroup ?: return
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_AREA_" + group.javaClass.simpleName + "_n" + group.childCount,
            null,
        )
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            logAreaView(child, index.toString() + "_")
            if (child is android.view.ViewGroup) {
                for (nested in 0 until child.childCount) {
                    logAreaView(child.getChildAt(nested), index.toString() + "." + nested + "_")
                }
            }
        }
    }

    private fun logAreaView(view: View, prefix: String) {
        val id = idNameOf(view)
        val text = (view as? android.widget.TextView)?.text?.toString()?.take(12)
        ModuleLog.raw(
            android.util.Log.INFO,
            "HIDE_ICON_AREA_" + prefix + view.javaClass.simpleName + "_" + (id ?: "-") +
                "_v" + view.visibility + "_x" + view.x.toInt() + "_w" + view.width +
                (if (text.isNullOrEmpty()) "" else "_t" + text),
            null,
        )
    }

    private fun walkTree(view: View, depth: Int, out: MutableList<String>, visited: IntArray) {
        if (out.size >= 80 || visited[0] >= 600) return
        visited[0]++
        val name = view.javaClass.simpleName
        val slot =
            if (view.javaClass.name.contains("StatusBarIconView")) {
                runCatching { view.javaClass.getMethod("getSlot").invoke(view) as? String }
                    .getOrNull()
            } else {
                null
            }
        if (slot != null ||
            name.contains("Icon") ||
            name.contains("Clock") ||
            name.contains("Battery") ||
            name.contains("Mobile") ||
            name.contains("Signal") ||
            name.contains("FakeFrame") ||
            name.contains("Compose") ||
            name.contains("Speed")
        ) {
            out.add(
                "HIDE_ICON_TREE_" + depth + "_" + name + "_" + (idNameOf(view) ?: "-") +
                    "_v" + view.visibility + "_" + (slot ?: "-"),
            )
        }
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) {
                walkTree(view.getChildAt(index), depth + 1, out, visited)
            }
        }
    }

    /** 资源 id 名；没有 id 或取不到名字时返回 null。 */
    private fun idNameOf(view: View): String? =
        if (view.id == View.NO_ID) {
            null
        } else {
            runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()
        }
}
