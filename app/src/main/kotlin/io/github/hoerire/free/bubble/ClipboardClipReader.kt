package io.github.hoerire.free.bubble

import android.content.ClipData
import android.content.Context
import io.github.hoerire.free.logic.ClipboardPayloadRules

/**
 * 剪贴板内容的读取：判断条目是否为 URI，并把各条目转成参与分类的文本。
 *
 * 本对象只读取 ClipData，不做分类判断：条目的合并规则在 logic/ClipboardPayloadRules，
 * 分类规则经 [ClipboardClassifier] 调用。system_server 的剪贴板钩子与 SystemUI 的即时建议监听
 * 共用这一处读取。
 */
internal object ClipboardClipReader {
    /** 任一条目本身是 URI（复制文件 / 图片）时返回 true：这类内容不是可执行文本，调用方直接忽略。 */
    fun isUriClip(clip: ClipData?): Boolean {
        if (clip == null || clip.itemCount == 0) return false
        for (index in 0 until clip.itemCount) {
            if (clip.getItemAt(index).uri != null) return true
        }
        return false
    }

    /**
     * 剪贴板里参与分类的文本。
     *
     * 每个条目经 `coerceToText` 转成文本，单个条目读取失败时按空文本处理；
     * 条目的合并规则见 [ClipboardPayloadRules.textOf]。
     */
    fun textOf(clip: ClipData?, context: Context): String {
        if (clip == null || clip.itemCount == 0) return ""
        return ClipboardPayloadRules.textOf(clip.itemCount) { index ->
            runCatching { clip.getItemAt(index).coerceToText(context)?.toString() }
                .getOrNull()
        }
    }
}
