package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.AllAppsPanelPosture.Posture
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.AllAppsPanelPosture

/** 更多面板摆放姿态的纯逻辑：姿态来源的优先级与按需调用。 */
class AllAppsPanelPostureTest {
    private val calls = ArrayList<String>()

    private fun decide(
        tabletop: Boolean? = null,
        configurationLandscape: Boolean = false,
        configurationPortrait: Boolean = false,
        landscape: Boolean? = null,
        portrait: Boolean? = null,
    ): Posture {
        fun trace(name: String, value: Boolean?): Boolean? {
            calls.add(name)
            return value
        }

        return AllAppsPanelPosture.decide(
            tabletop = { trace("tabletop", tabletop) },
            configurationLandscape = { trace("configLandscape", configurationLandscape) == true },
            configurationPortrait = { trace("configPortrait", configurationPortrait) == true },
            landscape = { trace("landscape", landscape) },
            portrait = { trace("portrait", portrait) },
        )
    }

    @Test
    fun `桌平姿态优先 其后的来源都不读取`() {
        assertEquals(Posture.TABLETOP, decide(tabletop = true, configurationLandscape = true))
        assertEquals(listOf("tabletop"), calls)
    }

    @Test
    fun `Configuration 已判定为横屏时不再调用宿主横竖判定`() {
        assertEquals(Posture.LANDSCAPE, decide(configurationLandscape = true, landscape = false, portrait = true))
        assertEquals(listOf("tabletop", "configLandscape"), calls)
    }

    @Test
    fun `Configuration 已判定为竖屏时不再调用宿主横竖判定`() {
        assertEquals(Posture.PORTRAIT, decide(configurationPortrait = true, landscape = true))
        assertEquals(listOf("tabletop", "configLandscape", "configPortrait"), calls)
    }

    @Test
    fun `Configuration 没有给出横竖屏时先用宿主横屏判定`() {
        assertEquals(Posture.LANDSCAPE, decide(landscape = true, portrait = true))
        assertEquals(listOf("tabletop", "configLandscape", "configPortrait", "landscape"), calls)
    }

    @Test
    fun `宿主横屏判定不成立时才用宿主竖屏判定`() {
        assertEquals(Posture.PORTRAIT, decide(landscape = false, portrait = true))
        assertEquals(listOf("tabletop", "configLandscape", "configPortrait", "landscape", "portrait"), calls)
    }

    @Test
    fun `宿主判定调用失败或都不成立时为大竖屏`() {
        assertEquals(Posture.LARGE_PORTRAIT, decide(landscape = null, portrait = null))
        assertEquals(Posture.LARGE_PORTRAIT, decide(landscape = false, portrait = false))
    }
}
