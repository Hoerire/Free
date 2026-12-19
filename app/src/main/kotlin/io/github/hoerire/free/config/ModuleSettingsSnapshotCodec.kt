/**
 * 设置快照的读写入口；各功能组的读写实现见同前缀的其余文件，读取与写入在每个功能组内成对出现。
 *
 * [ModuleSettingsSnapshot.readFrom] 与 [ModuleSettingsSnapshot.writeTo] 只做转发，
 * 数据类文件因此只保留字段与派生判定。
 *
 * 键名、类型与默认值一经发布不得改动：设置应用与各注入进程按同一套键读写已落盘的偏好，
 * 改动任何一项都会让已保存的设置读不回来，或让新旧进程对同一个键读出不同的值。
 * 新增设置项时在所属功能组内同时补上读取与写入。
 */
package io.github.hoerire.free.config

import android.content.SharedPreferences

/**
 * 先以快照版本号建一份默认快照，再由各功能组逐个覆盖自己负责的字段。
 * 每个字段只由一个功能组赋值，结果与一次性传满全部构造参数相同。
 */
internal fun readModuleSettingsSnapshot(preferences: SharedPreferences): ModuleSettingsSnapshot =
    ModuleSettingsSnapshot(
        revision = preferences.getInt(ModulePreferences.KEY_SETTINGS_REVISION, 0),
    )
        .readCornerSwitchesAndRanges(preferences)
        .readRadialMenu(preferences)
        .readPinsAndMorePanel(preferences)
        .readBackGesture(preferences)
        .readZoom(preferences)
        .readZoomGestures(preferences)
        .readFloatHandle(preferences)
        .readSystemEnhance(preferences)
        .readBubble(preferences)
        .readBubbleSkipAndSuggestions(preferences)

/**
 * 写入按功能组分段调用。同一个键在一次写入里只出现一次，各段的先后因此不影响写入结果；
 * 对同一个键的第二次写入或先写后删会让结果取决于分段顺序，新增写入时不得出现。
 */
internal fun ModuleSettingsSnapshot.writeToPreferences(
    editor: SharedPreferences.Editor,
): SharedPreferences.Editor {
    writeModuleAndCornerSwitches(editor)
    writeRadialMenu(editor)
    writePinsAndMorePanel(editor)
    writeBackGesture(editor)
    writeZoom(editor)
    writeZoomGestures(editor)
    writeFloatHandle(editor)
    writeSystemEnhance(editor)
    writeBubble(editor)
    writeBubbleSkipAndSuggestions(editor)
    editor.putInt(ModulePreferences.KEY_SETTINGS_REVISION, revision)
    return editor
}

// ---- SharedPreferences 读写短扩展（供各功能组的编解码文件共用） --------------
// 键名、默认值与类型由各功能组的读写函数逐条写明，这里只收起 get/put 的重复样板：
// 每个设置项的读写因此只剩「读哪个键、默认取什么」这一层。

internal fun SharedPreferences.readBool(key: String, default: Boolean): Boolean =
    getBoolean(key, default)

internal fun SharedPreferences.readInt(key: String, default: Int): Int =
    getInt(key, default)

internal fun SharedPreferences.readString(key: String, default: String?): String? =
    getString(key, default)

internal fun SharedPreferences.hasKey(key: String): Boolean = contains(key)

internal fun SharedPreferences.Editor.writeBool(
    key: String,
    value: Boolean,
): SharedPreferences.Editor = putBoolean(key, value)
