package io.github.hoerire.free.config

import android.content.SharedPreferences
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置快照分组写入的前提。
 *
 * 写入按功能组分段调用，各段的先后不影响结果，依据是同一个键在一次写入里只被写或删一次；
 * 出现第二次写入或先写后删时结果会取决于分段顺序，因此直接断言该前提成立。
 */
class ModuleSettingsSnapshotCodecTest {
    @Test
    fun `一次写入里每个键只被写或删一次`() {
        for (pinsSaved in listOf(false, true)) {
            val editor = RecordingEditor()
            ModuleSettingsSnapshot(pinsSaved = pinsSaved).writeTo(editor)
            val repeated = editor.touchedKeys.groupBy { it }.filterValues { it.size > 1 }.keys
            assertTrue("pinsSaved=$pinsSaved 时重复出现的键：$repeated", repeated.isEmpty())
        }
    }

    @Test
    fun `写入入口返回调用方传入的编辑器`() {
        val editor = RecordingEditor()
        assertSame(editor, ModuleSettingsSnapshot().writeTo(editor))
    }
}

/** 只记录被操作键的编辑器；读写实现只调用 put 与 remove，不需要真正的存储。 */
private class RecordingEditor : SharedPreferences.Editor {
    val touchedKeys = ArrayList<String>()

    override fun putString(key: String, value: String?): SharedPreferences.Editor = record(key)

    override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
        record(key)

    override fun putInt(key: String, value: Int): SharedPreferences.Editor = record(key)

    override fun putLong(key: String, value: Long): SharedPreferences.Editor = record(key)

    override fun putFloat(key: String, value: Float): SharedPreferences.Editor = record(key)

    override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = record(key)

    override fun remove(key: String): SharedPreferences.Editor = record(key)

    override fun clear(): SharedPreferences.Editor = record("")

    override fun commit(): Boolean = true

    override fun apply() = Unit

    private fun record(key: String): SharedPreferences.Editor {
        touchedKeys += key
        return this
    }
}
