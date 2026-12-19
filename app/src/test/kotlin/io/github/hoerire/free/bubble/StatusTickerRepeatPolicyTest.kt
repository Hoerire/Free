package io.github.hoerire.free.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.bubble.ticker.MusicNotificationPolicy
import io.github.hoerire.free.bubble.ticker.StatusTickerRepeatGate

class StatusTickerRepeatPolicyTest {
    @Test
    fun `普通通知不参与常驻去重`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("k", persistent = false, music = false, contentKey = ""))
        assertTrue(gate.allow("k", persistent = false, music = false, contentKey = ""))
    }

    @Test
    fun `常驻非音乐通知同一key只滚一次`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("k", persistent = true, music = false, contentKey = "a"))
        assertFalse(gate.allow("k", persistent = true, music = false, contentKey = "a"))
        // 即使文案变化（下载进度等），常驻非音乐也仍然只滚一次
        assertFalse(gate.allow("k", persistent = true, music = false, contentKey = "b"))
    }

    @Test
    fun `不同key各自允许一次`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("k1", persistent = true, music = false, contentKey = ""))
        assertTrue(gate.allow("k2", persistent = true, music = false, contentKey = ""))
        assertFalse(gate.allow("k1", persistent = true, music = false, contentKey = ""))
    }

    @Test
    fun `音乐切歌内容变化允许再滚一次而同曲刷新跳过`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("music", persistent = true, music = true, contentKey = "歌A|歌手A"))
        assertFalse(gate.allow("music", persistent = true, music = true, contentKey = "歌A|歌手A"))
        assertTrue(gate.allow("music", persistent = true, music = true, contentKey = "歌B|歌手B"))
        assertFalse(gate.allow("music", persistent = true, music = true, contentKey = "歌B|歌手B"))
        // 切回上一首也算新的内容变化
        assertTrue(gate.allow("music", persistent = true, music = true, contentKey = "歌A|歌手A"))
    }

    @Test
    fun `音乐通知未标记常驻时也按曲目去重`() {
        val gate = StatusTickerRepeatGate()
        assertTrue(gate.allow("m", persistent = false, music = true, contentKey = "A"))
        assertFalse(gate.allow("m", persistent = false, music = true, contentKey = "A"))
        assertTrue(gate.allow("m", persistent = false, music = true, contentKey = "B"))
    }

    @Test
    fun `记录数量有上限并淘汰最旧项`() {
        val gate = StatusTickerRepeatGate(maxEntries = 2)
        assertTrue(gate.allow("k1", persistent = true, music = false, contentKey = ""))
        assertTrue(gate.allow("k2", persistent = true, music = false, contentKey = ""))
        assertFalse(gate.allow("k2", persistent = true, music = false, contentKey = ""))
        assertTrue(gate.allow("k3", persistent = true, music = false, contentKey = ""))
        // k1 已被淘汰，重新出现时按新条目处理
        assertTrue(gate.allow("k1", persistent = true, music = false, contentKey = ""))
        assertFalse(gate.allow("k3", persistent = true, music = false, contentKey = ""))
    }
}

class MusicNotificationPolicyTest {
    @Test
    fun `transport类别识别为音乐`() {
        assertTrue(MusicNotificationPolicy.isMusic("com.example.app", "transport", null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.example.app", "TRANSPORT", null, false))
    }

    @Test
    fun `MediaStyle模板或mediaSession识别为音乐`() {
        assertTrue(
            MusicNotificationPolicy.isMusic(
                "com.example.app",
                null,
                "android.app.Notification.MediaStyle",
                false,
            ),
        )
        assertTrue(MusicNotificationPolicy.isMusic("com.example.app", null, null, true))
    }

    @Test
    fun `主流音乐包名兜底识别`() {
        assertTrue(MusicNotificationPolicy.isMusic("com.netease.cloudmusic", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.tencent.qqmusic", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.kugou.android", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("cn.kuwo.player", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.ximalaya.ting.android", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.luna.music", null, null, false))
        assertTrue(MusicNotificationPolicy.isMusic("com.miui.player", null, null, false))
    }

    @Test
    fun `普通应用不误判为音乐`() {
        assertFalse(MusicNotificationPolicy.isMusic("com.tencent.mm", null, null, false))
        assertFalse(MusicNotificationPolicy.isMusic("com.example.downloader", null, null, false))
        assertFalse(MusicNotificationPolicy.isMusic("", null, null, false))
        assertFalse(MusicNotificationPolicy.isMusic(null, null, null, false))
    }
}
