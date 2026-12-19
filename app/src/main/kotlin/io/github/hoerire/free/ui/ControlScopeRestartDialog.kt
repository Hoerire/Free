package io.github.hoerire.free.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.R
import io.github.hoerire.free.theme.FreeText
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.ui.component.FreeAlertDialog
import io.github.hoerire.free.ui.component.FreeDialogButtonBar

/**
 * 「重启所有作用域」执行前的确认弹窗：重启会中断全部模块作用域进程，先确认再执行。
 */
@Composable
internal fun ControlScopeRestartDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    FreeAlertDialog(
        show = show,
        title = stringResource(R.string.scope_restart_title),
        onDismissRequest = onDismiss,
    ) {
        FreeText(
            text = stringResource(R.string.scope_restart_message),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
            style = FreeUI.textStyles.bodyS,
            color = FreeUI.colors.labelSecondary,
        )
        Spacer(Modifier.height(12.dp))
        FreeDialogButtonBar(
            negativeText = stringResource(R.string.scope_restart_cancel),
            onNegative = onDismiss,
            positiveText = stringResource(R.string.scope_restart_confirm),
            onPositive = onConfirm,
        )
    }
}
