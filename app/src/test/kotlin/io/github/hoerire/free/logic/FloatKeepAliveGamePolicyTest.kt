package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.window.FloatKeepAliveGamePolicy

/** 游戏应用识别的回归用例。 */
class FloatKeepAliveGamePolicyTest {

    @Test
    fun gameCategoryDecidesWithoutEngineLookup() {
        var lookedUp = false
        assertTrue(FloatKeepAliveGamePolicy.isGame(FloatKeepAliveGamePolicy.CATEGORY_GAME) { lookedUp = true; false })
        assertFalse(lookedUp)
    }

    @Test
    fun undeclaredCategoryFallsBackToEngineLibrary() {
        assertTrue(FloatKeepAliveGamePolicy.isGame(FloatKeepAliveGamePolicy.CATEGORY_UNDEFINED) { true })
        assertFalse(FloatKeepAliveGamePolicy.isGame(FloatKeepAliveGamePolicy.CATEGORY_UNDEFINED) { false })
    }

    @Test
    fun engineLibrariesCoverUnityUnrealAndCocos() {
        val libraries = FloatKeepAliveGamePolicy.GAME_ENGINE_LIBS
        assertTrue("libunity.so" in libraries)
        assertTrue("libil2cpp.so" in libraries)
        assertTrue("libUE4.so" in libraries)
        assertTrue("libcocos2djs.so" in libraries)
        assertFalse("libc++_shared.so" in libraries)
    }

    @Test
    fun categoryConstantsMatchApplicationInfo() {
        assertEquals(-1, FloatKeepAliveGamePolicy.CATEGORY_UNDEFINED)
        assertEquals(0, FloatKeepAliveGamePolicy.CATEGORY_GAME)
    }
}
