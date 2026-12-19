package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatKeepAliveBackgroundPolicy

/** 贴边挂机后台运行保障判定的回归用例。 */
class FloatKeepAliveBackgroundPolicyTest {

    @Test
    fun callerIsKeptOnlyWithResolvedTask() {
        assertTrue(FloatKeepAliveBackgroundPolicy.isKeptCaller(7))
        assertFalse(FloatKeepAliveBackgroundPolicy.isKeptCaller(0))
        assertFalse(FloatKeepAliveBackgroundPolicy.isKeptCaller(-1))
    }

    @Test
    fun displayStateIsPatchedOnlyForRealNonScreenOnState() {
        // STATE_OFF = 1、STATE_DOZE = 3 都改报为 STATE_ON = 2。
        assertTrue(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(true, 1, 2))
        assertTrue(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(true, 3, 2))
        // 已是亮屏、读不到状态或读不到显示信息：不改写。
        assertFalse(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(true, 2, 2))
        assertFalse(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(true, -1, 2))
        assertFalse(FloatKeepAliveBackgroundPolicy.needsDisplayStatePatch(false, 1, 2))
    }

    @Test
    fun excludedPackagesIsTheThirdStringArray() {
        val types =
            listOf<Class<*>>(
                String::class.java,
                Array<String>::class.java,
                Int::class.javaPrimitiveType!!,
                Array<String>::class.java,
                IntArray::class.java,
                Array<String>::class.java,
            )
        assertEquals(5, FloatKeepAliveBackgroundPolicy.excludedPackagesIndex(types))
        assertEquals(-1, FloatKeepAliveBackgroundPolicy.excludedPackagesIndex(types.take(5)))
    }

    @Test
    fun mergedExclusionsKeepOrderAndDropDuplicates() {
        val merged =
            FloatKeepAliveBackgroundPolicy.mergeExcludedPackages(
                listOf("android", "com.a"),
                listOf("com.b", "android"),
            )
        assertEquals(listOf("android", "com.a", "com.b"), merged.toList())
    }

    @Test
    fun packageCacheIsReusedWithinTtl() {
        val cached = setOf("com.a")
        assertEquals(cached, FloatKeepAliveBackgroundPolicy.usablePackageCache(cached, 999L, 1_000L))
        assertNull(FloatKeepAliveBackgroundPolicy.usablePackageCache(cached, 1_000L, 1_000L))
        assertNull(FloatKeepAliveBackgroundPolicy.usablePackageCache(null, 0L, 1_000L))
    }

    @Test
    fun exemptionIsReleasedOnceNoTaskStaysFloating() {
        val exempted = setOf("com.a", "com.b", "com.c")
        val released = FloatKeepAliveBackgroundPolicy.releasedPackages(exempted, setOf("com.b"))
        assertEquals(listOf("com.a", "com.c"), released)
        // 开关关闭时贴边浮标列表不计入：全部撤销。
        assertEquals(exempted.toList(), FloatKeepAliveBackgroundPolicy.releasedPackages(exempted, emptySet()))
    }

    @Test
    fun hansWhitelistAcceptsCollectionAndStringArray() {
        assertTrue(FloatKeepAliveBackgroundPolicy.acceptsCollection(List::class.java))
        assertTrue(FloatKeepAliveBackgroundPolicy.acceptsCollection(ArrayList::class.java))
        assertFalse(FloatKeepAliveBackgroundPolicy.acceptsCollection(Array<String>::class.java))
        assertTrue(FloatKeepAliveBackgroundPolicy.acceptsStringArray(Array<String>::class.java))
        assertFalse(FloatKeepAliveBackgroundPolicy.acceptsStringArray(ArrayList::class.java))
        assertFalse(FloatKeepAliveBackgroundPolicy.acceptsStringArray(IntArray::class.java))
    }
}
