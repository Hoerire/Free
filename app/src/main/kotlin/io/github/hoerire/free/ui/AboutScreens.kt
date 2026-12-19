package io.github.hoerire.free.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.core.content.FileProvider
import io.github.hoerire.free.BuildConfig
import io.github.hoerire.free.log.ModuleLogStore
import io.github.hoerire.free.logic.LauncherIcon
import io.github.hoerire.free.R
import io.github.hoerire.free.update.UpdateState
import io.github.hoerire.free.ui.component.ArrowPreference
import io.github.hoerire.free.ui.component.BasicComponent
import io.github.hoerire.free.ui.component.SettingsGroup
import io.github.hoerire.free.ui.component.SwitchPreference
import io.github.hoerire.free.ui.component.SettingsPage
import io.github.hoerire.free.ui.component.PreferenceIcon
import io.github.hoerire.free.ui.component.FreeIcons
import io.github.hoerire.free.ui.component.PreferenceVectorIcon
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.dp
import io.github.hoerire.free.ui.component.FreeAlertDialog
import io.github.hoerire.free.ui.component.FreeDialogButtonBar
import io.github.hoerire.free.theme.FreeUI
import io.github.hoerire.free.theme.FreeText

/**
 * 关于页。
 *
 * 版本号、更新检测、诊断开关、日志导出与两个仓库地址集中在同一张卡片内；
 * 有新版本时，更新动作插在检测结果之后。
 */
@Composable
internal fun AboutScreen(
    update: UpdateState,
    verboseLogEnabled: Boolean,
    /** 是否允许修改选项：非 ColorOS 时所有可改开关/操作置灰，只读查看与外部链接保持可用。 */
    optionsEnabled: Boolean,
    /** 诊断开关是否可写：框架服务可用且必需作用域齐全时才允许切换，否则仓库会静默拒绝。 */
    verboseLogEditable: Boolean,
    onBack: () -> Unit,
    onVerboseLogChange: (Boolean) -> Unit,
    onCheckUpdate: () -> Unit,
    onDismissUpdate: (String) -> Unit,
    onNavigateToLicenses: () -> Unit,
    onNavigateToChangelog: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.about_title),
        onBack = onBack,
        overlay = {
            UpdateOverlay(
                update = update,
                onDismissUpdate = onDismissUpdate,
            )
        },
    ) {
        item(key = "about") {
            SettingsGroup(modifier = Modifier.fillMaxWidth()) {
                AboutSettings(
                    update = update,
                    verboseLogEnabled = verboseLogEnabled,
                    optionsEnabled = optionsEnabled,
                    verboseLogEditable = verboseLogEditable,
                    onVerboseLogChange = onVerboseLogChange,
                    onCheckUpdate = onCheckUpdate,
                    onDismissUpdate = onDismissUpdate,
                    onNavigateToLicenses = onNavigateToLicenses,
                    onNavigateToChangelog = onNavigateToChangelog,
                )
            }
        }
    }
}

/** 检查更新这一行的小字：随检测状态变化。 */
@Composable
private fun updateSummary(update: UpdateState): String =
    when (update) {
        UpdateState.Idle -> stringResource(R.string.about_check_update_summary_idle)
        UpdateState.Checking -> stringResource(R.string.about_check_update_summary_checking)
        UpdateState.UpToDate -> stringResource(R.string.about_check_update_summary_latest)
        UpdateState.Failed -> stringResource(R.string.about_check_update_summary_failed)
        is UpdateState.Available ->
            stringResource(R.string.about_check_update_summary_available, update.version)
    }

/** 关于页的全部设置行：首页「关于」分组与独立关于页共用同一份。 */
@Composable
internal fun AboutSettings(
    update: UpdateState,
    verboseLogEnabled: Boolean,
    /** 是否允许修改选项：非 ColorOS 时隐藏图标 / 日志导出置灰；诊断开关另受 [verboseLogEditable] 控制。 */
    optionsEnabled: Boolean,
    /** 诊断开关是否可写：需框架服务可用且必需作用域齐全。 */
    verboseLogEditable: Boolean,
    onVerboseLogChange: (Boolean) -> Unit,
    onCheckUpdate: () -> Unit,
    onDismissUpdate: (String) -> Unit,
    onNavigateToLicenses: () -> Unit,
    onNavigateToChangelog: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val verboseEnabled = rememberUpdatedState(verboseLogEnabled)
    // 导出经由系统分享：日志先写入应用私有缓存，再经 FileProvider 以只读 URI 交给分享目标，
    // 不需要存储权限，也不需要 root；文件方式避免大日志经 Binder 传递 EXTRA_TEXT 时超限。
    val onExportLog: () -> Unit = {
        scope.launch {
            // 诊断模式关闭时不再写入任何日志，导出前先提醒开启，避免用户拿到空/过期文件。
            if (!verboseEnabled.value) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_requires_verbose,
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            val hasLogs =
                withContext(Dispatchers.IO) {
                    runCatching { ModuleLogStore.hasLogs(context) }.getOrDefault(false)
                }
            if (!hasLogs) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_empty,
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            val shareUri =
                withContext(Dispatchers.IO) {
                    runCatching { prepareLogShareFile(context, verboseEnabled.value) }
                        .getOrNull()
                }
            if (shareUri == null) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_failed,
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            try {
                val send =
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_STREAM, shareUri)
                        putExtra(Intent.EXTRA_SUBJECT, shareUri.lastPathSegment ?: "Free-logs.txt")
                        clipData =
                            android.content.ClipData.newRawUri("Free logs", shareUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                val chooser =
                    Intent.createChooser(
                        send,
                        context.getString(R.string.about_export_log_chooser_title),
                    ).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                context.startActivity(chooser)
                // 分享选择器已成功拉起后再清空历史日志：若拉起失败则保留日志以便重试。
                // 刚写入 cacheDir/log_export 的导出文件保持不动，确保分享目标仍能读取；
                // 清空只影响 filesDir/logs 中供下一次导出使用的历史日志。
                withContext(Dispatchers.IO) {
                    runCatching { ModuleLogStore.clearLogs(context) }
                }
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_failed,
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (_: RuntimeException) {
                Toast.makeText(
                    context,
                    R.string.about_export_log_failed,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val available = update as? UpdateState.Available
    BasicComponent(
        title = stringResource(R.string.about_check_update_title),
        summary = updateSummary(update),
        onClick = onCheckUpdate,
        startAction = { PreferenceIcon(FreeIcons.Refresh) },
    )
    if (available != null) {
        BasicComponent(
            title = stringResource(R.string.update_available_title, available.version),
            summary =
                stringResource(
                    R.string.update_available_summary,
                    BuildConfig.VERSION_NAME,
                ),
            startAction = { PreferenceIcon(FreeIcons.SystemUpdate) },
        )
        BasicComponent(
            title = stringResource(R.string.update_open_action),
            summary = stringResource(R.string.update_open_summary),
            onClick = {
                try {
                    uriHandler.openUri(available.pageUrl)
                } catch (_: IllegalArgumentException) {
                } catch (_: ActivityNotFoundException) {
                }
            },
        )
        BasicComponent(
            title = stringResource(R.string.update_dismiss_action),
            summary = stringResource(R.string.update_dismiss_summary),
            onClick = { onDismissUpdate(available.version) },
        )
    }
    BasicComponent(
        title = stringResource(R.string.about_own_repo_title),
        summary = stringResource(R.string.about_own_repo_summary),
        onClick = {
            try {
                uriHandler.openUri(OWN_REPO_URL)
            } catch (_: IllegalArgumentException) {
            } catch (_: ActivityNotFoundException) {
            }
        },
        startAction = {
            PreferenceVectorIcon(R.drawable.ic_github)
        },
    )
    ArrowPreference(
        title = stringResource(R.string.changelog_title),
        summary = stringResource(R.string.changelog_summary),
        onClick = onNavigateToChangelog,
        startAction = { PreferenceIcon(FreeIcons.Changelog) },
    )
    ArrowPreference(
        title = stringResource(R.string.about_licenses_title),
        summary = stringResource(R.string.about_licenses_summary),
        onClick = onNavigateToLicenses,
        startAction = { PreferenceIcon(FreeIcons.Description) },
    )
    // 隐藏图标与诊断是排障/进阶项，固定放在关于页最下面；隐藏图标放在诊断模式上方。
    var launcherHidden by remember { mutableStateOf(LauncherIcon.isHidden(context)) }
    SwitchPreference(
        checked = launcherHidden,
        onCheckedChange = { hidden ->
            launcherHidden = hidden
            LauncherIcon.setHidden(context, hidden)
        },
        title = stringResource(R.string.hide_launcher_icon_title),
        summary = stringResource(R.string.hide_launcher_icon_summary),
        enabled = optionsEnabled,
        startAction = {
            PreferenceIcon(FreeIcons.VisibilityOff, optionsEnabled)
        },
    )
    SwitchPreference(
        checked = verboseLogEnabled,
        onCheckedChange = onVerboseLogChange,
        title = stringResource(R.string.verbose_log_title),
        summary = stringResource(R.string.verbose_log_summary),
        enabled = verboseLogEditable,
        startAction = {
            PreferenceIcon(FreeIcons.Diagnostics, verboseLogEditable)
        },
    )
    BasicComponent(
        title = stringResource(R.string.about_export_log_title),
        summary =
            stringResource(
                if (verboseLogEnabled) {
                    R.string.about_export_log_summary
                } else {
                    R.string.about_export_log_summary_verbose_off
                },
            ),
        onClick = onExportLog,
        // 导出依赖诊断模式：关闭时整行禁用（标题/说明/图标灰显且不可点），
        // 与项目内其他禁用行一致；非 ColorOS 时选项整体禁用；onExportLog 内仍保留运行时保护。
        enabled = optionsEnabled && verboseLogEnabled,
        startAction = {
            PreferenceIcon(FreeIcons.Share, optionsEnabled && verboseLogEnabled)
        },
    )
}

/**
 * 把当前日志导出文本写入应用私有缓存目录，并返回可供分享目标只读访问的 FileProvider URI。
 * 日志文件本身仍由 [ModuleLogStore] 按原有容量与轮转策略保存；这里只保留最近一次导出的缓存副本。
 */
private fun prepareLogShareFile(context: Context, verboseEnabled: Boolean): Uri? {
    val text = ModuleLogStore.buildExportText(context, verboseEnabled) ?: return null
    val dir = File(context.cacheDir, ModuleLogStore.EXPORT_CACHE_DIR)
    if (!dir.exists() && !dir.mkdirs()) return null
    val fileName = ModuleLogStore.suggestedFileName()
    dir.listFiles()?.forEach { stale ->
        if (stale.isFile && stale.name != fileName) {
            runCatching { stale.delete() }
        }
    }
    val target = File(dir, fileName)
    val temp = File(dir, fileName + ".tmp")
    FileOutputStream(temp).use { stream ->
        stream.write(text.toByteArray(Charsets.UTF_8))
    }
    if (!temp.renameTo(target)) {
        temp.copyTo(target, overwrite = true)
        temp.delete()
    }
    return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", target)
}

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
