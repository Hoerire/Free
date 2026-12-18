package io.github.hoerire.free.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.ui.component.FreeAlertDialog
import io.github.hoerire.free.ui.component.FreeDialogButtonBar
import io.github.hoerire.free.ui.theme.FreeUI
import io.github.hoerire.free.update.UpdateState
import io.github.hoerire.free.ui.component.FreeText

/**
 * 更新弹窗的统一入口。
 *
 * 用自研的 `FreeAlertDialog`（警告弹窗），按钮经 `FreeDialogButtonBar`：
 * 文案放不下时它会自动从横排翻成纵排，不再挤压文字。
 * 弹窗由页面骨架的 `overlay` 槽位承载。
 *
 * 弹窗常驻组合，仅切换可见性，以保留关闭动画；
 * 关闭或跳转后记录版本号，同一版本不再重复弹出。
 */
@Composable
internal fun UpdateOverlay(
    update: UpdateState,
    onDismissUpdate: (String) -> Unit,
) {
    val available = update as? UpdateState.Available
    var closedVersion by rememberSaveable { mutableStateOf<String?>(null) }
    val pending = available?.takeIf { it.version != closedVersion }
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    // 说明文本可滚动：每次弹出都回到顶部，避免沿用上次的滚动位置把开头截掉。
    val notesScroll = rememberScrollState()
    LaunchedEffect(pending) { notesScroll.scrollTo(0) }

    FreeAlertDialog(
        show = pending != null,
        title =
            pending?.let {
                stringResource(R.string.update_available_title, it.version)
            },
        onDismissRequest = {
            pending?.let {
                closedVersion = it.version
                onDismissUpdate(it.version)
            }
        },
    ) {
        // 自研弹窗的 content 插槽不带内边距（组件约定），
        // 所以说明文字要自己左右各留 24dp（与标题/摘要的内边距对齐），
        // 否则文字会贴着弹窗圆角边缘。按钮条已有自己的内边距，这里只补文字与按钮之间的间距。
        val notes = pending?.notes?.takeIf { it.isNotBlank() }
        if (notes != null) {
            FreeText(
                text = notes,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .heightIn(max = 300.dp)
                        .verticalScroll(notesScroll),
                style = FreeUI.textStyles.bodyS,
                color = FreeUI.colors.labelSecondary,
            )
            Spacer(Modifier.height(8.dp))
        }
        FreeDialogButtonBar(
            negativeText = stringResource(R.string.update_dismiss_action),
            onNegative = {
                pending?.let {
                    closedVersion = it.version
                    onDismissUpdate(it.version)
                }
            },
            positiveText = stringResource(R.string.update_open_action),
            onPositive = {
                pending?.let {
                    val opened = runCatching { uriHandler.openUri(it.pageUrl) }.isSuccess
                    if (opened) {
                        // 跳转成功同样记为已关闭，避免下次启动或另一入口重复弹出同一版本。
                        closedVersion = it.version
                        onDismissUpdate(it.version)
                    } else {
                        Toast.makeText(
                            context,
                            "无法打开链接，请手动前往发布页",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
        )
    }
}
