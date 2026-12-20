package io.github.hoerire.free.hook.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// ==== 来源：hook/launch/ZoomSceneMarkerTest.kt ====
/**
 * 通知点击场景标记的纯逻辑：单 long 打包/有效期/回放身份判定。
 * 不触碰 Android 类，Settings 读写链路不在 JVM 单测范围内。
 */
class ZoomSceneMarkerTest {
    @Test
    fun `场景值与时间戳打包进同一个 long 后可完整解出`() {
        for (scene in listOf(ZoomLaunchSpec.SCENE_HEADS_UP, ZoomLaunchSpec.SCENE_NOTICE)) {
            val at = 123_456_789L
            val value = ZoomLaunchSpec.encodeScene(scene, at)
            assertEquals(scene, ZoomLaunchSpec.sceneKindOf(value))
            assertTrue(ZoomLaunchSpec.sceneFresh(value, at + 200L))
        }
    }

    @Test
    fun `TTL 边界：1500ms 内有效，超出即过期`() {
        val at = 10_000L
        val value = ZoomLaunchSpec.encodeScene(ZoomLaunchSpec.SCENE_HEADS_UP, at)
        assertTrue(ZoomLaunchSpec.sceneFresh(value, at))
        assertTrue(ZoomLaunchSpec.sceneFresh(value, at + 1500L))
        assertFalse(ZoomLaunchSpec.sceneFresh(value, at + 1501L))
    }

    @Test
    fun `零值、零时间戳与负向时钟漂移都按未知处理`() {
        assertFalse(ZoomLaunchSpec.sceneFresh(0L, 1000L))
        val zeroAt = ZoomLaunchSpec.encodeScene(ZoomLaunchSpec.SCENE_NOTICE, 0L)
        assertFalse(ZoomLaunchSpec.sceneFresh(zeroAt, 1000L))
        val value = ZoomLaunchSpec.encodeScene(ZoomLaunchSpec.SCENE_NOTICE, 2000L)
        assertFalse(ZoomLaunchSpec.sceneFresh(value, 1999L))
    }

    @Test
    fun `非法场景值解出 0`() {
        val at = 5_000L
        assertEquals(0, ZoomLaunchSpec.sceneKindOf(ZoomLaunchSpec.encodeScene(0, at)))
        assertEquals(0, ZoomLaunchSpec.sceneKindOf(ZoomLaunchSpec.encodeScene(3, at)))
        assertEquals(0, ZoomLaunchSpec.sceneKindOf(ZoomLaunchSpec.encodeScene(-1, at)))
    }

    @Test
    fun `时间戳超过 48 位时按掩码截断，场景位不受污染`() {
        val at = (1L shl 48) + 77L
        val value = ZoomLaunchSpec.encodeScene(ZoomLaunchSpec.SCENE_NOTICE, at)
        assertEquals(ZoomLaunchSpec.SCENE_NOTICE, ZoomLaunchSpec.sceneKindOf(value))
        assertTrue(ZoomLaunchSpec.sceneFresh(value, 77L + 100L))
    }

    @Test
    fun `回放只在 300ms 窗口内成立`() {
        val id = ZoomLaunchSpec.SceneLaunchId("com.a/.Main", "||")
        assertTrue(ZoomLaunchSpec.replayMatches(id, id, 0L))
        assertTrue(ZoomLaunchSpec.replayMatches(id, id, 300L))
        assertFalse(ZoomLaunchSpec.replayMatches(id, id, 301L))
        assertFalse(ZoomLaunchSpec.replayMatches(id, id, -1L))
    }

    @Test
    fun `组件不同即不是同一次启动`() {
        val a = ZoomLaunchSpec.SceneLaunchId("com.a/.Main", "android.intent.action.MAIN||")
        val b = ZoomLaunchSpec.SceneLaunchId("com.b/.Main", "android.intent.action.MAIN||")
        assertFalse(ZoomLaunchSpec.replayMatches(a, b, 50L))
    }

    @Test
    fun `隐式意图组件后解析出来时按 action 加包名加数据回放`() {
        val before = ZoomLaunchSpec.SceneLaunchId(null, "android.intent.action.VIEW|com.a|https://x")
        val after = ZoomLaunchSpec.SceneLaunchId("com.a/.Link", "android.intent.action.VIEW|com.a|https://x")
        assertTrue(ZoomLaunchSpec.replayMatches(before, after, 50L))
        assertTrue(ZoomLaunchSpec.replayMatches(after, before, 50L))
        val other = ZoomLaunchSpec.SceneLaunchId("com.a/.Link", "android.intent.action.VIEW|com.a|https://y")
        assertFalse(ZoomLaunchSpec.replayMatches(before, other, 50L))
    }

    @Test
    fun `身份缺失或全空不回放`() {
        val id = ZoomLaunchSpec.SceneLaunchId("com.a/.Main", "||")
        assertFalse(ZoomLaunchSpec.replayMatches(null, id, 50L))
        assertFalse(ZoomLaunchSpec.replayMatches(id, null, 50L))
        val empty = ZoomLaunchSpec.SceneLaunchId(null, "")
        assertFalse(ZoomLaunchSpec.replayMatches(empty, empty, 50L))
    }
}
