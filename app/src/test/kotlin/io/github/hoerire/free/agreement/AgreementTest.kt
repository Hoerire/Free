package io.github.hoerire.free.agreement

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// ==== 来源：agreement/AgreementGateTest.kt ====
/** 用户协议展示条件与「滚动到底才可同意」判定的契约测试。 */
class AgreementGateTest {
    @Test
    fun `首次打开没有同意记录时展示协议`() {
        assertTrue(AgreementGate.shouldShow(accepted = false))
    }

    @Test
    fun `已同意且正文未变时不再展示协议`() {
        assertFalse(AgreementGate.shouldShow(accepted = true, acceptedRevision = "abc", currentRevision = "abc"))
    }

    @Test
    fun `协议正文改过之后重新展示`() {
        assertTrue(AgreementGate.shouldShow(accepted = true, acceptedRevision = "abc", currentRevision = "def"))
        // 旧版本没有指纹记录时（空串）也重新展示一次，确保新条款被看到。
        assertTrue(AgreementGate.shouldShow(accepted = true, acceptedRevision = "", currentRevision = "def"))
    }

    @Test
    fun `正文指纹随内容变化且稳定`() {
        val a = AgreementGate.revisionOf("协议正文 A")
        val b = AgreementGate.revisionOf("协议正文 B")
        assertEquals(a, AgreementGate.revisionOf("协议正文 A"))
        assertNotEquals(a, b)
        assertEquals(16, a.length)
    }

    @Test
    fun `未滚动到底不能同意`() {
        assertFalse(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 0,
                maxScrollPx = 1200,
            ),
        )
        // 距底部还差 3px，超出 2px 容错，仍不可同意。
        assertFalse(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 1197,
                maxScrollPx = 1200,
                tolerancePx = 2,
            ),
        )
    }

    @Test
    fun `滚动到底或处于容错范围内才可同意`() {
        assertTrue(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 1198,
                maxScrollPx = 1200,
                tolerancePx = 2,
            ),
        )
        assertTrue(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 1200,
                maxScrollPx = 1200,
                tolerancePx = 0,
            ),
        )
        // 惯性回弹等场景下偏移可能超过最大值，仍视为已到底。
        assertTrue(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 1260,
                maxScrollPx = 1200,
                tolerancePx = 2,
            ),
        )
    }

    @Test
    fun `内容尚未加载时即使处于底部也不能同意`() {
        assertFalse(
            AgreementGate.canAccept(
                contentLoaded = false,
                scrollOffsetPx = 0,
                maxScrollPx = 0,
            ),
        )
    }

    @Test
    fun `内容不足一屏时视为已到底`() {
        assertTrue(AgreementGate.isAtBottom(scrollOffsetPx = 0, maxScrollPx = 0))
        assertTrue(AgreementGate.isAtBottom(scrollOffsetPx = 0, maxScrollPx = -1))
        assertTrue(
            AgreementGate.canAccept(
                contentLoaded = true,
                scrollOffsetPx = 0,
                maxScrollPx = 0,
            ),
        )
    }

    @Test
    fun `容错距离和负偏移按合法范围处理`() {
        assertFalse(
            AgreementGate.isAtBottom(
                scrollOffsetPx = -10,
                maxScrollPx = 100,
                tolerancePx = 2,
            ),
        )
        // 负数容错按 0 处理：必须真正滚到最大值。
        assertFalse(
            AgreementGate.isAtBottom(
                scrollOffsetPx = 99,
                maxScrollPx = 100,
                tolerancePx = -5,
            ),
        )
        assertTrue(
            AgreementGate.isAtBottom(
                scrollOffsetPx = 100,
                maxScrollPx = 100,
                tolerancePx = -5,
            ),
        )
    }
}

// ==== 来源：agreement/AgreementStoreTest.kt ====
/** 同意记录持久化：只有从未同意过才展示；同意一次后，重启或升级都不再展示。 */
class AgreementStoreTest {
    private val acceptedAt = 1_800_000_000_000L

    private fun store(preferences: FakePreferences): AgreementStore =
        AgreementStore(preferences) { acceptedAt }

    @Test
    fun `没有记录时展示协议`() {
        val preferences = FakePreferences()
        val store = store(preferences)
        assertTrue(store.shouldShow(CURRENT_REVISION))
        assertNull(store.acceptedRecord())
        assertEquals(0L, store.acceptedAtMs())
    }

    @Test
    fun `同意后写入标记、时间与版本并可跨实例读取`() {
        val preferences = FakePreferences()
        val record =
            store(preferences)
                .accept(versionCode = 2026121502L, versionName = "4.2.1", revision = CURRENT_REVISION)
        assertEquals(acceptedAt, record.acceptedAtMs)
        assertEquals(2026121502L, record.versionCode)
        assertEquals("4.2.1", record.versionName)

        assertTrue(preferences.getBoolean(AgreementGate.KEY_ACCEPTED, false))
        assertEquals(acceptedAt, preferences.getLong(AgreementGate.KEY_ACCEPTED_AT, 0L))
        assertEquals(2026121502L, preferences.getLong(AgreementGate.KEY_ACCEPTED_VERSION_CODE, 0L))
        assertEquals("4.2.1", preferences.getString(AgreementGate.KEY_ACCEPTED_VERSION_NAME, null))

        // 重新创建存储（模拟重启应用）后仍然视为已同意，且记录一致。
        val reopened = AgreementStore(preferences)
        assertFalse(reopened.shouldShow(CURRENT_REVISION))
        assertEquals(record, reopened.acceptedRecord())
    }

    @Test
    fun `同意一次后应用升级仍不再展示`() {
        val preferences = FakePreferences()
        store(preferences)
            .accept(versionCode = 2026121502L, versionName = "4.2.1", revision = CURRENT_REVISION)
        // 升级后安装包的版本号/版本名会变化；展示判定只看已同意标记与正文指纹，不比较版本。
        val upgraded = AgreementStore(preferences)
        assertFalse(upgraded.shouldShow(CURRENT_REVISION))
        assertEquals(2026121502L, upgraded.acceptedRecord()?.versionCode)

        // 即使留档版本与当前安装包不同（旧版本同意后升级），也不会重新弹出。
        preferences.edit().putLong(AgreementGate.KEY_ACCEPTED_VERSION_CODE, 2026010101L).apply()
        assertFalse(AgreementStore(preferences).shouldShow(CURRENT_REVISION))
    }

    @Test
    fun `协议正文改过之后重新展示`() {
        val preferences = FakePreferences()
        store(preferences)
            .accept(versionCode = 2026121502L, versionName = "4.2.1", revision = "old-revision")
        // 正文追加条款后指纹变化：即使已同意过，也要重新弹出。
        assertTrue(AgreementStore(preferences).shouldShow(CURRENT_REVISION))
    }

    private companion object {
        const val CURRENT_REVISION = "rev-current"
    }
}

/** 只用于单测的内存 SharedPreferences，行为与项目内其它偏好测试一致。 */
private class FakePreferences(vararg seeded: Pair<String, Any>) : SharedPreferences {
    private val cells: LinkedHashMap<String, Any> =
        LinkedHashMap<String, Any>().apply { seeded.forEach { (key, value) -> put(key, value) } }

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

    override fun edit(): SharedPreferences.Editor = Batch()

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

        override fun commit(): Boolean = true.also { settle() }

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

// ==== 来源：agreement/AgreementTextTest.kt ====
/** 协议正文解析：空行分段、章节标题识别与空白清理。 */
class AgreementTextTest {
    @Test
    fun `按空行分段并识别章节标题`() {
        val raw =
            "\r\n开头说明第一段。\r\n\r\n## 一、章节标题\r\n\r\n正文第一段。\n\n正文第二段。\n"
        val blocks = AgreementText.parse(raw)
        assertEquals(4, blocks.size)
        assertFalse(blocks[0].heading)
        assertEquals("开头说明第一段。", blocks[0].text)
        assertTrue(blocks[1].heading)
        assertEquals("一、章节标题", blocks[1].text)
        assertFalse(blocks[2].heading)
        assertEquals("正文第一段。", blocks[2].text)
        assertEquals("正文第二段。", blocks[3].text)
    }

    @Test
    fun `只有空白的文本解析为空列表`() {
        assertTrue(AgreementText.parse("").isEmpty())
        assertTrue(AgreementText.parse(" \n\n\t\n").isEmpty())
    }

    @Test
    fun `普通段落中的井号不当作标题`() {
        val blocks = AgreementText.parse("# 不是二级标题\n正文")
        assertEquals(1, blocks.size)
        assertFalse(blocks[0].heading)
        assertEquals("# 不是二级标题\n正文", blocks[0].text)
    }
}
