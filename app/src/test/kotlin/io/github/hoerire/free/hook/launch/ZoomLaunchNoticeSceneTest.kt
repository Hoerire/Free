package io.github.hoerire.free.hook.launch

import io.github.hoerire.free.logic.window.ZoomLaunchNoticeScene
import org.junit.Assert.assertEquals
import org.junit.Test

/** 系统界面发布的场景值与判定层场景的换算；只引用常量，不触碰 Android 类。 */
class ZoomLaunchNoticeSceneTest {
    @Test
    fun `通知横幅与通知中心的场景值各自换算，其余按未知`() {
        assertEquals(ZoomLaunchNoticeScene.HeadsUp, ZoomLaunchHostQueries.noticeSceneOf(ZoomLaunchSpec.SCENE_HEADS_UP))
        assertEquals(ZoomLaunchNoticeScene.Notice, ZoomLaunchHostQueries.noticeSceneOf(ZoomLaunchSpec.SCENE_NOTICE))
        assertEquals(ZoomLaunchNoticeScene.Unknown, ZoomLaunchHostQueries.noticeSceneOf(0))
        assertEquals(ZoomLaunchNoticeScene.Unknown, ZoomLaunchHostQueries.noticeSceneOf(3))
        assertEquals(ZoomLaunchNoticeScene.Unknown, ZoomLaunchHostQueries.noticeSceneOf(-1))
    }
}
