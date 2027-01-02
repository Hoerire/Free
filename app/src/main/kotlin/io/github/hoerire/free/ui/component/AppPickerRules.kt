package io.github.hoerire.free.ui.component

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.hoerire.free.R
import io.github.hoerire.free.config.ModulePreferences
import java.util.concurrent.atomic.AtomicBoolean

/** 按未筛选的目录判断首载，避免刷新时移除已有懒列表的 key。 */
internal fun showPickerLoading(loading: Boolean, apps: List<*>, clones: List<*> = emptyList<Any>()): Boolean =
    loading && apps.isEmpty() && clones.isEmpty()

/** 每次点击创建一份编辑，直到串行写入时才对最新名单做增删和容量判断。 */
internal class PickerToggle(
    private val key: String,
    private val onFull: () -> Unit,
    private val zoomExcluded: Boolean = false,
    private val bubbleKey: Boolean = false,
) {
    private val notified = AtomicBoolean(false)

    private fun canAdd(current: List<String>): Boolean =
        if (bubbleKey) ModulePreferences.canAddBubbleKey(current, key)
        else ModulePreferences.canAddPackage(current, key, zoomExcluded)

    fun applyTo(current: List<String>): List<String> {
        if (key in current) return current - key
        if (canAdd(current)) return current + key
        // 不把无效包名、分身键误报成容量不足。即使重算同一次编辑，也只提示一次。
        if (canAdd(emptyList()) && notified.compareAndSet(false, true)) onFull()
        return current
    }
}

@Composable
internal fun rememberPickerFullNotice(): () -> Unit {
    val app = LocalContext.current.applicationContext
    return remember(app) {
        val main = Handler(Looper.getMainLooper())
        val show: () -> Unit = {
            main.post { Toast.makeText(app, R.string.picker_list_full, Toast.LENGTH_SHORT).show() }
        }
        show
    }
}
