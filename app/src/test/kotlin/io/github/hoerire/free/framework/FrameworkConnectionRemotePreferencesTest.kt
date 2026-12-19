package io.github.hoerire.free.framework

import android.content.SharedPreferences
import io.github.hoerire.free.config.ModulePreferences
import io.github.hoerire.free.config.ModuleSettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 远程偏好读写：提交结果原样返回，框架服务调用失败折成失败，类型不符的存量值按默认值修复。 */
class FrameworkConnectionRemotePreferencesTest {
    @Test
    fun writeReturnsTheCommitResultOfTheRemotePreferences() {
        val prefs = MemoryPreferences()
        val settings = ModuleSettingsSnapshot(enabled = true, revision = 3)

        assertTrue(FrameworkConnectionRemotePreferences.write(prefs, settings))
        assertEquals(3, prefs.getInt(ModulePreferences.KEY_SETTINGS_REVISION, -1))
        assertTrue(prefs.getBoolean(ModulePreferences.KEY_MODULE_ENABLED, false))
    }

    @Test
    fun rejectedCommitIsReportedAsFailure() {
        assertFalse(FrameworkConnectionRemotePreferences.write(MemoryPreferences(commitResult = false), ModuleSettingsSnapshot()))
    }

    @Test
    fun failingRemoteCallIsReportedAsFailure() {
        val prefs = MemoryPreferences().apply { editFailure = IllegalStateException("remote call failed") }

        assertFalse(FrameworkConnectionRemotePreferences.write(prefs, ModuleSettingsSnapshot(enabled = true)))
        assertFalse(prefs.getBoolean(ModulePreferences.KEY_MODULE_ENABLED, false))
    }

    @Test
    fun readablePreferencesAreReturnedAsStored() {
        val prefs = MemoryPreferences()
        val settings = ModuleSettingsSnapshot(enabled = true, revision = 5)
        FrameworkConnectionRemotePreferences.write(prefs, settings)

        assertEquals(settings, FrameworkConnectionRemotePreferences.readOrRepair(prefs))
    }

    @Test
    fun unreadablePreferencesAreRepairedWithDefaults() {
        val prefs = MemoryPreferences(ModulePreferences.KEY_MODULE_ENABLED to "not a boolean")

        assertEquals(ModuleSettingsSnapshot(), FrameworkConnectionRemotePreferences.readOrRepair(prefs))
        assertTrue(prefs.contains(ModulePreferences.KEY_SETTINGS_REVISION))
    }

    @Test
    fun unreadablePreferencesStayFailedWhileTheRepairCannotBeWritten() {
        val prefs =
            MemoryPreferences(ModulePreferences.KEY_MODULE_ENABLED to "not a boolean", commitResult = false)

        assertNull(FrameworkConnectionRemotePreferences.readOrRepair(prefs))
    }
}

/**
 * 只用于单测的内存 SharedPreferences。
 *
 * 编辑先暂存，commit 时按 commitResult 决定是否落盘并返回结果；editFailure 用来模拟框架服务调用失败。
 */
private class MemoryPreferences(
    vararg seeded: Pair<String, Any>,
    private val commitResult: Boolean = true,
) : SharedPreferences {
    private val cells = LinkedHashMap<String, Any>().apply { putAll(seeded) }
    var editFailure: RuntimeException? = null

    override fun getAll(): Map<String, *> = cells.toMap()

    override fun getString(key: String, defValue: String?): String? = cells[key] as String? ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
        cells[key] as Set<String>? ?: defValues

    override fun getInt(key: String, defValue: Int): Int = cells[key] as Int? ?: defValue

    override fun getLong(key: String, defValue: Long): Long = cells[key] as Long? ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = cells[key] as Float? ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean = cells[key] as Boolean? ?: defValue

    override fun contains(key: String): Boolean = cells.containsKey(key)

    override fun edit(): SharedPreferences.Editor {
        editFailure?.let { failure -> throw failure }
        return Batch()
    }

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    private inner class Batch : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any>()
        private val dropped = LinkedHashSet<String>()
        private var wiped = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = stage(key, value)

        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor =
            stage(key, values?.toSet())

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = stage(key, value)

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = stage(key, value)

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = stage(key, value)

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = stage(key, value)

        override fun remove(key: String): SharedPreferences.Editor = apply {
            pending.remove(key)
            dropped += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            wiped = true
            pending.clear()
            dropped.clear()
        }

        override fun commit(): Boolean = commitResult.also { accepted -> if (accepted) settle() }

        override fun apply() {
            settle()
        }

        private fun stage(key: String, value: Any?): SharedPreferences.Editor {
            if (value == null) {
                pending.remove(key)
                dropped += key
            } else {
                dropped -= key
                pending[key] = value
            }
            return this
        }

        private fun settle() {
            if (wiped) cells.clear()
            dropped.forEach { key -> cells.remove(key) }
            cells.putAll(pending)
        }
    }
}
