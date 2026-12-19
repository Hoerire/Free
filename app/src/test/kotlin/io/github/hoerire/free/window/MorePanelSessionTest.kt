package io.github.hoerire.free.window

import io.github.hoerire.free.platform.coloros.sidebar.SidebarProtocol
import io.github.hoerire.free.window.radial.MorePanelSession.Effect
import org.junit.Assert.assertSame
import org.junit.Test
import io.github.hoerire.free.window.radial.MorePanelSession

class MorePanelSessionTest {
    private fun session(id: String = REQUEST, budget: Long = 100L) = MorePanelSession(id, budget)

    /** 已经拿到 Open 的会话：后续只测 shown/committed/cleaned 的分支。 */
    private fun opened(id: String = REQUEST, budget: Long = 100L): MorePanelSession =
        session(id, budget).apply {
            assertSame(Effect.Open, ready(id, 10L, budget + 100L))
        }

    @Test
    fun `冷启动握手不占用面板打开预算`() {
        val startedAt = 1_000L
        val readyAt = startedAt + 6_000L
        val panel = MorePanelSession("cold", startedAt + SidebarProtocol.PREPARE_TIMEOUT_MS)

        assertSame(Effect.Open, panel.ready("cold", readyAt, readyAt + SidebarProtocol.OPEN_TIMEOUT_MS))
        assertSame(Effect.Confirm, panel.shown("cold", readyAt + 2_000L))
        assertSame(Effect.Shown, panel.committed("cold"))
    }

    @Test
    fun `取消之后迟到的冷启动回复不能再打开面板`() {
        val panel = MorePanelSession("cold", SidebarProtocol.PREPARE_TIMEOUT_MS)
        assertSame(Effect.Abandon, panel.cancel(allowFallback = false))
        assertSame(Effect.None, panel.ready("cold", 6_000L, 9_000L))
        assertSame(Effect.None, panel.shown("cold", 6_500L))
    }

    @Test
    fun `原生面板要等到显示与提交两个确认`() {
        val panel = session(id = "request")
        assertSame(Effect.Open, panel.ready("request", 10L, 200L))
        assertSame(Effect.Confirm, panel.shown("request", 50L))
        assertSame(MorePanelSession.Phase.Confirming, panel.phase)
        assertSame(Effect.Shown, panel.committed("request"))
        assertSame(Effect.None, panel.cleaned("request"))
    }

    @Test
    fun `重复的打开与确认消息只生效一次`() {
        val panel = session(id = "request")
        assertSame(Effect.Open, panel.ready("request", 10L, 200L))
        assertSame(Effect.None, panel.ready("request", 11L, 201L))
        assertSame(Effect.Confirm, panel.shown("request", 20L))
        assertSame(Effect.None, panel.shown("request", 21L))
        assertSame(Effect.Shown, panel.committed("request"))
        assertSame(Effect.None, panel.committed("request"))
    }

    @Test
    fun `准备超时可以不经原生界面直接回退`() {
        val panel = session(id = "request")
        assertSame(Effect.Fallback, panel.ready("request", 100L, 200L))
        assertSame(Effect.None, panel.ready("request", 101L, 201L))
    }

    @Test
    fun `准备阶段能力不可用清理后直接回退内建面板`() {
        val panel = session(id = "request")
        assertSame(Effect.Fallback, panel.cleaned("request"))
        assertSame(Effect.None, panel.cleaned("request"))
        assertSame(MorePanelSession.Phase.Finished, panel.phase)
    }

    @Test
    fun `打开超时先取消并清理后才允许回退`() {
        val panel = opened()
        assertSame(Effect.Cancel, panel.timeout())
        assertSame(MorePanelSession.Phase.Cancelling, panel.phase)
        assertSame(Effect.None, panel.shown("request", 220L))
        assertSame(Effect.Fallback, panel.cleaned("request"))
        assertSame(Effect.None, panel.cleaned("request"))
    }

    @Test
    fun `清理结果不明时不会再开第二个面板`() {
        val panel = opened()
        assertSame(Effect.Cancel, panel.timeout())
        assertSame(Effect.Abandon, panel.timeout())
        assertSame(Effect.None, panel.cleaned("request"))
    }

    @Test
    fun `迟到的显示消息按取消处理`() {
        val panel = opened()
        assertSame(Effect.Cancel, panel.shown("request", 200L))
        assertSame(Effect.Fallback, panel.cleaned("request"))
    }

    @Test
    fun `模式切换或环境变化取消时不回退`() {
        val preparing = session(id = "preparing")
        assertSame(Effect.Abandon, preparing.cancel(allowFallback = false))

        val opening = opened(id = "opening")
        assertSame(Effect.Cancel, opening.cancel(allowFallback = false))
        assertSame(Effect.Abandon, opening.cleaned("opening"))
    }

    @Test
    fun `超时清理期间的环境变化会压掉回退`() {
        val panel = opened()
        panel.timeout()
        assertSame(Effect.None, panel.cancel(allowFallback = false))
        assertSame(Effect.Abandon, panel.cleaned("request"))
    }

    @Test
    fun `已提交的原生面板赢得取消竞争`() {
        val panel = opened()
        panel.shown("request", 20L)
        panel.cancel(allowFallback = true)
        assertSame(Effect.Shown, panel.committed("request"))
        assertSame(Effect.None, panel.cleaned("request"))
    }

    @Test
    fun `旧请求的迟到消息影响不了新请求`() {
        val panel = session(id = "new")
        assertSame(Effect.None, panel.ready("old", 10L, 200L))
        assertSame(Effect.None, panel.shown("old", 20L))
        assertSame(Effect.None, panel.committed("old"))
        assertSame(Effect.None, panel.cleaned("old"))
        assertSame(Effect.None, panel.abort("old"))
        assertSame(MorePanelSession.Phase.Preparing, panel.phase)
    }

    private companion object {
        const val REQUEST = "request"
    }
}
