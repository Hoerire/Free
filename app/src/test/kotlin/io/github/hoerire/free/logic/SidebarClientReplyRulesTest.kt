package io.github.hoerire.free.logic

import io.github.hoerire.free.logic.sidebar.SidebarClientReplyRules.Kind
import io.github.hoerire.free.logic.sidebar.SidebarClientReplyRules.Route
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.SidebarClientReplyRules

class SidebarClientReplyRulesTest {
    @Test
    fun `退场开始只认当前请求且与会话阶段无关`() {
        assertEquals(Route.ExitStarted, SidebarClientReplyRules.route(Kind.ExitStarted, ownsRequest = true, committed = false))
        assertEquals(Route.ExitStarted, SidebarClientReplyRules.route(Kind.ExitStarted, ownsRequest = true, committed = true))
        assertEquals(Route.Fold, SidebarClientReplyRules.route(Kind.ExitStarted, ownsRequest = false, committed = true))
    }

    @Test
    fun `隐藏背景只在面板提交后处理`() {
        assertEquals(Route.HideBackdrop, SidebarClientReplyRules.route(Kind.HideBackdrop, ownsRequest = true, committed = true))
        assertEquals(Route.Fold, SidebarClientReplyRules.route(Kind.HideBackdrop, ownsRequest = true, committed = false))
        assertEquals(Route.Fold, SidebarClientReplyRules.route(Kind.HideBackdrop, ownsRequest = false, committed = true))
    }

    @Test
    fun `已提交面板的清理与中止直接按放弃收尾`() {
        for (kind in listOf(Kind.Cleaned, Kind.Aborted)) {
            assertEquals(Route.CloseAbandoned, SidebarClientReplyRules.route(kind, ownsRequest = true, committed = true))
        }
    }

    @Test
    fun `未提交面板的清理与中止交给会话折算`() {
        for (kind in listOf(Kind.Cleaned, Kind.Aborted)) {
            assertEquals(Route.Fold, SidebarClientReplyRules.route(kind, ownsRequest = true, committed = false))
        }
    }

    @Test
    fun `请求 id 不一致的回复一律交给会话折算`() {
        for (kind in listOf(Kind.Cleaned, Kind.Aborted, Kind.ExitStarted, Kind.HideBackdrop)) {
            assertEquals(Route.Fold, SidebarClientReplyRules.route(kind, ownsRequest = false, committed = true))
        }
    }

    @Test
    fun `握手各阶段的回复与其余交易码都交给会话折算`() {
        for (kind in listOf(Kind.Ready, Kind.Shown, Kind.Committed, Kind.Cleaned, Kind.Aborted, Kind.Other)) {
            assertEquals(Route.Fold, SidebarClientReplyRules.route(kind, ownsRequest = true, committed = false))
        }
        assertEquals(Route.Fold, SidebarClientReplyRules.route(Kind.Other, ownsRequest = true, committed = true))
    }
}
