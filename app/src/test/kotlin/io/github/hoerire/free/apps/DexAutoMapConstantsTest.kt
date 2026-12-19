package io.github.hoerire.free.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.apps.automap.DexAutoMapConstants

/** EntryBean Parcel 形态表：现代 17 字段与 ColorOS 15 的 18 次读取都必须按完整类型序列识别。 */
class DexAutoMapConstantsTest {
    @Test
    fun `现代与 ColorOS 15 的 EntryBean 形态都能按类型序列识别`() {
        val modern = DexAutoMapConstants.parcelSchemaFor(DexAutoMapConstants.PARCEL_TYPES)
        assertNotNull(modern)
        modern!!
        assertEquals(17, modern.types.size)
        assertEquals(DexAutoMapConstants.PARCEL_SEMANTICS, modern.semantics)
        assertTrue("mutiUserId" in modern.semantics)

        val legacy = DexAutoMapConstants.parcelSchemaFor(DexAutoMapConstants.LEGACY_PARCEL_TYPES)
        assertNotNull(legacy)
        legacy!!
        assertEquals(18, legacy.types.size)
        assertEquals(DexAutoMapConstants.LEGACY_PARCEL_SEMANTICS, legacy.semantics)
        assertTrue("isCloned" in legacy.semantics)
        assertTrue("iconLink" in legacy.semantics)
        assertTrue("extraData" in legacy.semantics)
        assertFalse("mutiUserId" in legacy.semantics)
        assertNotEquals(modern, legacy)
    }

    @Test
    fun `形态表按长度与全部类型严格匹配`() {
        assertNull(DexAutoMapConstants.parcelSchemaFor(emptyList()))
        assertNull(DexAutoMapConstants.parcelSchemaFor(DexAutoMapConstants.PARCEL_TYPES.dropLast(1)))
        assertNull(DexAutoMapConstants.parcelSchemaFor(DexAutoMapConstants.LEGACY_PARCEL_TYPES.dropLast(1)))
        assertNull(
            DexAutoMapConstants.parcelSchemaFor(
                DexAutoMapConstants.PARCEL_TYPES.toMutableList().also { it[0] = "I" },
            ),
        )
    }
}
