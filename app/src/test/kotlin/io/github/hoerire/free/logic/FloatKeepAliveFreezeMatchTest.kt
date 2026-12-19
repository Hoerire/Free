package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatKeepAliveFreezeMatch

/** 冻结入口识别与参数匹配的回归用例。 */
class FloatKeepAliveFreezeMatchTest {

    private val kept = setOf(10123, 4567)
    private val packages = setOf("com.short.drama")

    @Test
    fun lowLevelFreezeEntriesAreMatchedByNameFragment() {
        assertTrue(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("freezeprocess"))
        assertTrue(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("setprocessfrozen"))
        assertTrue(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("freezeapp"))
        // 只按名字片段匹配：与冻结无关的方法名不命中。
        assertFalse(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("isfreezermanuallydisabled"))
        assertFalse(FloatKeepAliveFreezeMatch.isLowLevelFreezeMethod("setprocesslimit"))
    }

    @Test
    fun onlyVoidOrBooleanEntriesCanBeGuarded() {
        assertTrue(FloatKeepAliveFreezeMatch.isGuardableReturnType(Void.TYPE))
        assertTrue(FloatKeepAliveFreezeMatch.isGuardableReturnType(Boolean::class.javaPrimitiveType!!))
        assertFalse(FloatKeepAliveFreezeMatch.isGuardableReturnType(Int::class.javaPrimitiveType!!))
        assertFalse(FloatKeepAliveFreezeMatch.isGuardableReturnType(Boolean::class.javaObjectType))
    }

    @Test
    fun hansFreezeEntriesExcludeUnfreeze() {
        assertTrue(FloatKeepAliveFreezeMatch.isHansFreezeMethod("freeze"))
        assertTrue(FloatKeepAliveFreezeMatch.isHansFreezeMethod("freezeapppid"))
        assertFalse(FloatKeepAliveFreezeMatch.isHansFreezeMethod("unfreezeapp"))
        assertFalse(FloatKeepAliveFreezeMatch.isHansFreezeMethod("unfreezepkg"))
        assertFalse(FloatKeepAliveFreezeMatch.isHansFreezeMethod("hfcand"))
    }

    @Test
    fun wakelockExemptEntryNeedsBooleanResultAndUidArgument() {
        assertTrue(FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod("isExemptFreezeImAppByWakelock", true, 1))
        assertFalse(FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod("isExemptFreezeImAppByWakelock", false, 1))
        assertFalse(FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod("isExemptFreezeImAppByWakelock", true, 0))
        assertFalse(FloatKeepAliveFreezeMatch.isHansWakelockExemptMethod("isFrozen", true, 1))
    }

    @Test
    fun lowLevelArgumentsHitOnIntOrIntArray() {
        assertTrue(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(10123, kept))
        assertTrue(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(intArrayOf(2, 4567), kept))
        assertFalse(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(9999, kept))
        assertFalse(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(intArrayOf(1, 2), kept))
        // 底层入口的参数不按包名匹配。
        assertFalse(FloatKeepAliveFreezeMatch.hitsLowLevelArgument("com.short.drama", kept))
        assertFalse(FloatKeepAliveFreezeMatch.hitsLowLevelArgument(null, kept))
    }

    @Test
    fun hansArgumentsAreSearchedRecursively() {
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument(10123, kept, packages))
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument(intArrayOf(1, 4567), kept, packages))
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument(arrayOf(1, listOf(2, 10123)), kept, packages))
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument("com.short.drama", kept, packages))
        assertTrue(FloatKeepAliveFreezeMatch.hitsHansArgument(setOf("com.other", 4567), kept, packages))
        assertFalse(FloatKeepAliveFreezeMatch.hitsHansArgument(arrayOf(1, listOf(2, 3)), kept, packages))
        assertFalse(FloatKeepAliveFreezeMatch.hitsHansArgument("com.other.app", kept, packages))
        assertFalse(FloatKeepAliveFreezeMatch.hitsHansArgument(null, kept, packages))
        assertFalse(FloatKeepAliveFreezeMatch.hitsHansArgument(3.5, kept, packages))
    }

    @Test
    fun summaryKeepsArgumentsCompact() {
        val summary =
            FloatKeepAliveFreezeMatch.summarize(
                listOf(10123, intArrayOf(1, 2, 3, 4, 5, 6, 7), arrayOf(1, 2), listOf("a", "b"), "pkg", null, 3.5),
            )
        assertEquals("10123,1;2;3;4;5;6,array2,list2,pkg,null,Double", summary)
    }
}
