package io.github.hoerire.free.logic.sidebar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.apps.automap.DexAutoMapConstants
import io.github.hoerire.free.config.KnownPackages
import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.logic.sidebar.AllAppsCallArguments
import io.github.hoerire.free.logic.sidebar.AllAppsClickPolicy
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointAdapterSchedule
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointGate
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointGate.Pulse
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointNativeState
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase.Live
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointPhase.Loading
import io.github.hoerire.free.logic.sidebar.AllAppsEndpointSessionRules
import io.github.hoerire.free.logic.sidebar.AllAppsEntryLaunchPolicy
import io.github.hoerire.free.logic.sidebar.AllAppsGroupTitles
import io.github.hoerire.free.logic.sidebar.AllAppsHostPanelProbe
import io.github.hoerire.free.logic.sidebar.AllAppsLabelKey
import io.github.hoerire.free.logic.sidebar.AllAppsMutationGate
import io.github.hoerire.free.logic.sidebar.AllAppsNotifyGate
import io.github.hoerire.free.logic.sidebar.AllAppsPanelPosture
import io.github.hoerire.free.logic.sidebar.AllAppsPanelPosture.Posture
import io.github.hoerire.free.logic.sidebar.AllAppsSearchQuery
import io.github.hoerire.free.logic.sidebar.AllAppsSidebarState
import io.github.hoerire.free.logic.sidebar.AutoMapException
import io.github.hoerire.free.logic.sidebar.FavoriteBuildVerdict
import io.github.hoerire.free.logic.sidebar.FavoriteGroupDefaultListCollector
import io.github.hoerire.free.logic.sidebar.FavoriteGroupFavoriteOrder
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRecentRefs
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRowCache
import io.github.hoerire.free.logic.sidebar.FavoriteGroupRowRules
import io.github.hoerire.free.logic.sidebar.FavoriteGroupStaleCheck
import io.github.hoerire.free.logic.sidebar.FavoriteGroupTitles
import io.github.hoerire.free.logic.sidebar.FavoriteGroupUsagePolicy
import io.github.hoerire.free.logic.sidebar.FavoriteItemSpec
import io.github.hoerire.free.logic.sidebar.FavoriteRowLine.Entry
import io.github.hoerire.free.logic.sidebar.FavoriteRowLine.Title
import io.github.hoerire.free.logic.sidebar.FavoriteRowsDecode
import io.github.hoerire.free.logic.sidebar.FavoriteRowsEncoder
import io.github.hoerire.free.logic.sidebar.MorePanelFallbackPolicy
import io.github.hoerire.free.logic.sidebar.MorePanelNativeAvailability
import io.github.hoerire.free.logic.sidebar.MorePanelRetryPolicy
import io.github.hoerire.free.logic.sidebar.PanelAutoMapCode
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDex
import io.github.hoerire.free.logic.sidebar.PanelAutoMapDexFormat
import io.github.hoerire.free.logic.sidebar.PanelAutoMapRules
import io.github.hoerire.free.logic.sidebar.PanelDex
import io.github.hoerire.free.logic.sidebar.PanelDexBody
import io.github.hoerire.free.logic.sidebar.PanelDexClass
import io.github.hoerire.free.logic.sidebar.PanelDexCursor
import io.github.hoerire.free.logic.sidebar.PanelDexFieldAccess
import io.github.hoerire.free.logic.sidebar.PanelDexFieldRef
import io.github.hoerire.free.logic.sidebar.PanelDexInsn
import io.github.hoerire.free.logic.sidebar.PanelDexMethodInfo
import io.github.hoerire.free.logic.sidebar.PanelDexMethodRef
import io.github.hoerire.free.logic.sidebar.PanelEntryLaunchPolicy
import io.github.hoerire.free.logic.sidebar.PanelFavoriteEntryPolicy
import io.github.hoerire.free.logic.sidebar.PanelListPolicy
import io.github.hoerire.free.logic.sidebar.RecentRef
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapCode
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDex
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.ABSTRACT
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.Clazz
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.CONSTRUCTOR
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.CONTEXT
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.INTENT
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.ITERATOR
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.LIST
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.Method
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.OBJECT
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.PARCEL
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.PUBLIC
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.STATIC
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFixture.STRING
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapDexFormat
import io.github.hoerire.free.logic.sidebar.SidebarAutoMapStructure
import io.github.hoerire.free.logic.sidebar.SidebarClientBindGate
import io.github.hoerire.free.logic.sidebar.SidebarClientBindGate.Handshake
import io.github.hoerire.free.logic.sidebar.SidebarClientNativeStamp
import io.github.hoerire.free.logic.sidebar.SidebarClientReplyRules
import io.github.hoerire.free.logic.sidebar.SidebarClientReplyRules.Kind
import io.github.hoerire.free.logic.sidebar.SidebarClientReplyRules.Route
import io.github.hoerire.free.logic.sidebar.SidebarClientRetryRules
import io.github.hoerire.free.logic.sidebar.SidebarDexClass
import io.github.hoerire.free.logic.sidebar.SidebarDexCursor
import io.github.hoerire.free.logic.sidebar.SidebarDexMethodInfo
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.descriptorOf
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.isCatalogProxy
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.isEntryBean
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.preloadNameOf
import io.github.hoerire.free.logic.sidebar.SidebarToolCatalogRules.proxyKindOf
import io.github.hoerire.free.logic.sidebar.SidebarToolEntryRules
import io.github.hoerire.free.logic.sidebar.SidebarToolEntryRules.decode
import io.github.hoerire.free.logic.sidebar.SidebarToolEntryRules.kindOf
import io.github.hoerire.free.logic.sidebar.SidebarToolIconRules.isDecodableSize
import io.github.hoerire.free.logic.sidebar.SidebarToolIconRules.MAX_ICON_BYTES
import io.github.hoerire.free.logic.sidebar.SidebarToolIconRules.sampleSize
import io.github.hoerire.free.logic.sidebar.SidebarToolLaunchRules.addDeclaredPackages
import io.github.hoerire.free.logic.sidebar.SidebarToolLaunchRules.coldStart
import io.github.hoerire.free.logic.sidebar.SidebarToolProxyKind
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds.isCloneUserId
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds.MAX_USER_ID
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds.uidOfUserId
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds.userIdOfUid
import io.github.hoerire.free.logic.sidebar.UsageCacheChoice
import io.github.hoerire.free.logic.sidebar.UsageSnapshot
import io.github.hoerire.free.logic.sidebar.UsageStatRow

// ==== 来源：logic/AllAppsCallArgumentsTest.kt ====
/** 调用宿主成员时的占位实参：描述符零值与宿主内联工厂的实参。 */
class AllAppsCallArgumentsTest {
    @Test
    fun `基本类型描述符对应各自的零值`() {
        assertEquals(false, AllAppsCallArguments.zeroValue("Z"))
        assertEquals(0.toByte(), AllAppsCallArguments.zeroValue("B"))
        assertEquals('\u0000', AllAppsCallArguments.zeroValue("C"))
        assertEquals(0.toShort(), AllAppsCallArguments.zeroValue("S"))
        assertEquals(0, AllAppsCallArguments.zeroValue("I"))
        assertEquals(0L, AllAppsCallArguments.zeroValue("J"))
        assertEquals(0f, AllAppsCallArguments.zeroValue("F"))
        assertEquals(0.0, AllAppsCallArguments.zeroValue("D"))
    }

    @Test
    fun `对象 数组与 Void 描述符没有零值`() {
        assertNull(AllAppsCallArguments.zeroValue("Ljava/lang/Object;"))
        assertNull(AllAppsCallArguments.zeroValue("Landroid/content/Context;"))
        assertNull(AllAppsCallArguments.zeroValue("[I"))
        assertNull(AllAppsCallArguments.zeroValue("V"))
        assertNull(AllAppsCallArguments.zeroValue(""))
    }

    @Test
    fun `宿主内联工厂的 boolean 位只有第二个为 true`() {
        assertEquals(false, AllAppsCallArguments.hostFactory("Z", 0) { null })
        assertEquals(true, AllAppsCallArguments.hostFactory("Z", 1) { null })
        assertEquals("第三个 boolean 沿用 false", false, AllAppsCallArguments.hostFactory("Z", 2) { null })
    }

    @Test
    fun `宿主内联工厂的其余基本类型取零值`() {
        assertEquals(0, AllAppsCallArguments.hostFactory("I", 0) { null })
        assertEquals(0L, AllAppsCallArguments.hostFactory("J", 0) { null })
        assertEquals(0f, AllAppsCallArguments.hostFactory("F", 0) { null })
        assertEquals(0.0, AllAppsCallArguments.hostFactory("D", 0) { null })
        assertEquals(0.toByte(), AllAppsCallArguments.hostFactory("B", 0) { null })
        assertEquals('\u0000', AllAppsCallArguments.hostFactory("C", 0) { null })
        assertEquals(0.toShort(), AllAppsCallArguments.hostFactory("S", 0) { null })
    }

    @Test
    fun `以 L 开头的描述符的实参由调用方提供 其它描述符不调用`() {
        val proxy = Any()
        val requested = ArrayList<String>()
        val argument = AllAppsCallArguments.hostFactory("Lcom/demo/Callback;", 0) { descriptor ->
            requested.add(descriptor)
            proxy
        }
        assertSame(proxy, argument)
        assertEquals(listOf("Lcom/demo/Callback;"), requested)
        var requestedFor: String? = null
        assertNull(AllAppsCallArguments.hostFactory("Ljava/lang/Object;", 0) { descriptor ->
            requestedFor = descriptor
            null
        })
        assertEquals("以 L 开头的描述符都交给调用方判断是否为接口", "Ljava/lang/Object;", requestedFor)
    }
}

// ==== 来源：logic/AllAppsClickPolicyTest.kt ====
/** 更多面板条目点击的纯逻辑：行对齐、点击目标回查、当前前台应用判定与标签键解析。 */
class AllAppsClickPolicyTest {
    @Test
    fun `行与宿主列表同一索引是同一个对象才算对齐`() {
        val first = Any()
        val second = Any()
        val list = listOf(first, second)
        assertTrue(AllAppsClickPolicy.isRowAligned(0, first, list))
        assertTrue(AllAppsClickPolicy.isRowAligned(1, second, list))
        assertFalse("同一索引是另一个对象时不算对齐", AllAppsClickPolicy.isRowAligned(0, second, list))
        assertFalse("索引超出列表范围时不算对齐", AllAppsClickPolicy.isRowAligned(2, second, list))
        assertFalse("负索引不算对齐", AllAppsClickPolicy.isRowAligned(-1, second, list))
    }

    @Test
    fun `索引 条目 列表任一缺失都不算对齐`() {
        val item = Any()
        assertFalse(AllAppsClickPolicy.isRowAligned(null, item, listOf(item)))
        assertFalse(AllAppsClickPolicy.isRowAligned(0, null, listOf(item)))
        assertFalse(AllAppsClickPolicy.isRowAligned(0, item, null))
    }

    @Test
    fun `对齐时点击目标就是被点的行 且不按 alias 回查`() {
        val item = Any()
        var lookups = 0
        val data =
            AllAppsClickPolicy.clickedRow(aligned = true, item = item, alias = "calc", list = listOf(Any())) { _, _ ->
                lookups++
                true
            }
        assertSame(item, data)
        assertEquals(0, lookups)
    }

    @Test
    fun `不对齐时按 alias 回查宿主列表里的第一个同 alias 条目`() {
        val hit = Any()
        val list = listOf(Any(), hit, Any())
        var checked = 0
        val data =
            AllAppsClickPolicy.clickedRow(aligned = false, item = Any(), alias = "calc", list = list) { row, alias ->
                checked++
                alias == "calc" && row === hit
            }
        assertSame(hit, data)
        assertEquals("命中之后不再继续查找", 2, checked)
    }

    @Test
    fun `不对齐且没有 alias 或列表时没有点击目标`() {
        assertNull(
            AllAppsClickPolicy.clickedRow(aligned = false, item = Any(), alias = null, list = listOf(Any())) { _, _ ->
                throw AssertionError("没有 alias 时不回查")
            },
        )
        assertNull(
            AllAppsClickPolicy.clickedRow(aligned = false, item = Any(), alias = "calc", list = null) { _, _ ->
                throw AssertionError("没有列表时不回查")
            },
        )
        assertNull(AllAppsClickPolicy.clickedRow(aligned = false, item = null, alias = "calc", list = emptyList<Any>()) { _, _ -> true })
    }

    @Test
    fun `点中当前前台应用要求包名与用户都相同`() {
        val entry = AllAppsLabelKey("com.demo.app", 10)
        assertTrue(AllAppsClickPolicy.isFocusedApp(isTool = false, entry = entry, focusedPackage = { "com.demo.app" }, focusedUserId = { 10 }))
        assertFalse("用户不同（分身与主应用）不算当前应用", AllAppsClickPolicy.isFocusedApp(false, entry, { "com.demo.app" }, { 0 }))
        assertFalse("包名不同不算当前应用", AllAppsClickPolicy.isFocusedApp(false, entry, { "com.other.app" }, { 10 }))
        assertFalse("没有前台应用不算当前应用", AllAppsClickPolicy.isFocusedApp(false, entry, { null }, { 10 }))
    }

    @Test
    fun `工具条目或没有包名时不切换为普通小窗 且不读取前台应用`() {
        var reads = 0
        val focusedPackage = { reads++; "com.demo.app" }
        assertFalse(AllAppsClickPolicy.isFocusedApp(true, AllAppsLabelKey("com.demo.app", 0), focusedPackage, { 0 }))
        assertFalse(AllAppsClickPolicy.isFocusedApp(false, AllAppsLabelKey(null, 0), focusedPackage, { 0 }))
        assertEquals(0, reads)
    }

    @Test
    fun `包名不同时不读取前台用户`() {
        var userReads = 0
        val focused =
            AllAppsClickPolicy.isFocusedApp(
                isTool = false,
                entry = AllAppsLabelKey("com.demo.app", 10),
                focusedPackage = { "com.other.app" },
                focusedUserId = { userReads++; 10 },
            )
        assertFalse(focused)
        assertEquals(0, userReads)
    }

    @Test
    fun `标签键按井号分段 首段是包名 末段是用户编号`() {
        assertEquals(AllAppsLabelKey("com.demo.app", 10), AllAppsLabelKey.parse("com.demo.app#com.demo.app.Main#10"))
        assertEquals(AllAppsLabelKey("com.demo.app", 0), AllAppsLabelKey.parse("com.demo.app#com.demo.app.Main#0"))
        assertEquals(AllAppsLabelKey("com.demo.app", 7), AllAppsLabelKey.parse("com.demo.app#a#b#7"))
    }

    @Test
    fun `键不足三段或末段不是数字时按主用户处理`() {
        assertEquals(AllAppsLabelKey("com.demo.app", 0), AllAppsLabelKey.parse("com.demo.app#com.demo.app.Main"))
        assertEquals(AllAppsLabelKey("com.demo.app", 0), AllAppsLabelKey.parse("com.demo.app#Main#abc"))
        assertEquals(AllAppsLabelKey("com.demo.app", 0), AllAppsLabelKey.parse("com.demo.app"))
    }

    @Test
    fun `首段为空或键没有内容时没有包名`() {
        assertEquals(AllAppsLabelKey(null, 5), AllAppsLabelKey.parse("#Main#5"))
        assertEquals(AllAppsLabelKey(null, 0), AllAppsLabelKey.parse(null))
        assertEquals(AllAppsLabelKey(null, 0), AllAppsLabelKey.parse(""))
    }

    @Test
    fun `工具条目的 type 固定为 0`() {
        assertEquals(0, AllAppsClickPolicy.TOOL_TYPE)
    }
}

// ==== 来源：logic/AllAppsEndpointAdapterScheduleTest.kt ====
/** 更多面板适配器补绑的轮询间隔。 */
class AllAppsEndpointAdapterScheduleTest {
    @Test
    fun `轮询间隔逐次加长`() {
        val delays =
            (0 until DELAY_COUNT).map { attempt ->
                requireNotNull(AllAppsEndpointAdapterSchedule.fallbackDelayMs(attempt))
            }
        assertEquals(listOf(60L, 150L, 350L, 700L, 1300L, 2200L), delays)
        assertEquals(delays.sorted(), delays)
    }

    @Test
    fun `间隔用尽后不再等待`() {
        assertNull(AllAppsEndpointAdapterSchedule.fallbackDelayMs(DELAY_COUNT))
        assertNull(AllAppsEndpointAdapterSchedule.fallbackDelayMs(DELAY_COUNT + 1))
    }

    @Test
    fun `每一次轮询都有间隔`() {
        for (attempt in 0 until DELAY_COUNT) {
            assertTrue(AllAppsEndpointAdapterSchedule.fallbackDelayMs(attempt) != null)
        }
    }

    private companion object {
        const val DELAY_COUNT = 6
    }
}

// ==== 来源：logic/AllAppsEndpointGateTest.kt ====
/** 更多面板会话准入判定的纯逻辑：开窗与提交的前置条件、脉冲的处置顺序与环境许可的组成。 */
class AllAppsEndpointGateTest {
    private val calls = ArrayList<String>()

    private fun trace(name: String, value: Boolean): Boolean {
        calls.add(name)
        return value
    }

    private fun open(
        sessionDeadline: Long = SESSION_DEADLINE_MS,
        now: Long = NOW_MS,
        requestDeadlineValid: Boolean = true,
        environmentAllowed: Boolean = true,
        sidebarHidden: Boolean = true,
    ): Boolean =
        AllAppsEndpointGate.canOpen(
            sessionDeadline = sessionDeadline,
            now = now,
            requestDeadlineValid = { trace("requestDeadline", requestDeadlineValid) },
            environmentAllowed = { trace("environment", environmentAllowed) },
            sidebarHidden = { trace("sidebar", sidebarHidden) },
        )

    private fun commit(
        sessionDeadline: Long = SESSION_DEADLINE_MS,
        now: Long = NOW_MS,
        environmentAllowed: Boolean = true,
        windowShown: Boolean = true,
    ): Boolean =
        AllAppsEndpointGate.canCommit(
            sessionDeadline = sessionDeadline,
            now = now,
            environmentAllowed = { trace("environment", environmentAllowed) },
            windowShown = { trace("window", windowShown) },
        )

    private fun pulse(environmentAllowed: Boolean = true, live: Boolean = false, expired: Boolean = false): Pulse =
        AllAppsEndpointGate.pulse(
            environmentAllowed = { trace("environment", environmentAllowed) },
            live = { trace("live", live) },
            expired = { trace("expired", expired) },
        )

    private fun environmentAllowed(
        gestureAllowed: Boolean = true,
        userForeground: Boolean = true,
        unlocked: Boolean = true,
        sidebarEnabled: Boolean = true,
    ): Boolean =
        AllAppsEndpointGate.environmentAllowed(
            gestureAllowed = { trace("gesture", gestureAllowed) },
            userForeground = { trace("user", userForeground) },
            unlocked = { trace("unlocked", unlocked) },
            sidebarEnabled = { trace("sidebar", sidebarEnabled) },
        )

    @Test
    fun `四项前置条件都成立才能开窗`() {
        assertTrue(open())
        assertEquals(listOf("requestDeadline", "environment", "sidebar"), calls)
    }

    @Test
    fun `会话已到期时不开窗 其余三项都不读取`() {
        assertFalse(open(now = SESSION_DEADLINE_MS))
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `会话期限未过才读取请求期限 请求期限无效时不读取环境与侧栏状态`() {
        assertTrue(open(now = SESSION_DEADLINE_MS - 1))
        assertEquals(listOf("requestDeadline", "environment", "sidebar"), calls)
        calls.clear()
        assertFalse(open(requestDeadlineValid = false))
        assertEquals(listOf("requestDeadline"), calls)
    }

    @Test
    fun `环境不允许时开窗被拒 且不读取侧栏状态`() {
        assertFalse(open(environmentAllowed = false))
        assertEquals(listOf("requestDeadline", "environment"), calls)
    }

    @Test
    fun `原生侧栏未收起时开窗被拒`() {
        assertFalse(open(sidebarHidden = false))
        assertEquals(listOf("requestDeadline", "environment", "sidebar"), calls)
    }

    @Test
    fun `提交要求会话未到期 环境允许且窗口在显示 读取保持短路`() {
        assertTrue(commit())
        assertEquals(listOf("environment", "window"), calls)
        calls.clear()
        assertFalse(commit(now = SESSION_DEADLINE_MS))
        assertEquals(emptyList<String>(), calls)
        calls.clear()
        assertFalse(commit(environmentAllowed = false))
        assertEquals(listOf("environment"), calls)
        calls.clear()
        assertFalse(commit(windowShown = false))
        assertEquals(listOf("environment", "window"), calls)
    }

    @Test
    fun `环境不允许时脉冲按中止处置 且不读取会话阶段与时钟`() {
        assertEquals(Pulse.Abort, pulse(environmentAllowed = false))
        assertEquals(listOf("environment"), calls)
    }

    @Test
    fun `已提交的会话不再推进 且不读取时钟`() {
        assertEquals(Pulse.Hold, pulse(live = true, expired = true))
        assertEquals(listOf("environment", "live"), calls)
    }

    @Test
    fun `会话超过期限时脉冲按已清理处置`() {
        assertEquals(Pulse.Clean, pulse(expired = true))
        assertEquals(listOf("environment", "live", "expired"), calls)
    }

    @Test
    fun `其余会话继续推进`() {
        assertEquals(Pulse.Promote, pulse())
        assertEquals(listOf("environment", "live", "expired"), calls)
    }

    @Test
    fun `环境许可由手势环境 前台用户 未锁屏与侧边栏开关依次组成`() {
        assertTrue(environmentAllowed())
        assertEquals(listOf("gesture", "user", "unlocked", "sidebar"), calls)
    }

    @Test
    fun `环境许可的前一项不成立时后一项不读取`() {
        assertFalse(environmentAllowed(gestureAllowed = false))
        assertEquals(listOf("gesture"), calls)
        calls.clear()
        assertFalse(environmentAllowed(userForeground = false))
        assertEquals(listOf("gesture", "user"), calls)
        calls.clear()
        assertFalse(environmentAllowed(unlocked = false))
        assertEquals(listOf("gesture", "user", "unlocked"), calls)
        calls.clear()
        assertFalse(environmentAllowed(sidebarEnabled = false))
        assertEquals(listOf("gesture", "user", "unlocked", "sidebar"), calls)
    }

    private companion object {
        const val NOW_MS = 1_000L
        const val SESSION_DEADLINE_MS = 2_000L
    }
}

// ==== 来源：logic/AllAppsEndpointNativeStateTest.kt ====
/** 宿主原生侧栏状态变化的判定：状态写入的拦截条件、中止会话的条件与日志码的组成。 */
class AllAppsEndpointNativeStateTest {
    private val calls = ArrayList<String>()

    @Test
    fun `会话进行中且状态名等于结构解析给出的全部应用面板状态时才拦截`() {
        assertTrue(shouldSuppress(ALL_APPS_STATE, sessionActive = true, expected = ALL_APPS_STATE))
        assertFalse(shouldSuppress(ALL_APPS_STATE, sessionActive = true, expected = "SIDE_BAR_SHOWING"))
        assertFalse(shouldSuppress(ALL_APPS_STATE, sessionActive = true, expected = null))
    }

    @Test
    fun `状态名缺失或没有会话时不拦截 且不读取期望状态`() {
        assertFalse(shouldSuppress(null, sessionActive = true, expected = ALL_APPS_STATE))
        assertFalse(shouldSuppress(ALL_APPS_STATE, sessionActive = false, expected = ALL_APPS_STATE))
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `贴边浮标显示与 Loading 阶段的状态变化不中止会话`() {
        assertFalse(AllAppsEndpointNativeState.cancelsSession("FLOAT_BAR_SHOWING", Live))
        assertFalse(AllAppsEndpointNativeState.cancelsSession(ALL_APPS_STATE, Loading))
    }

    @Test
    fun `Loading 之外的阶段收到全部应用面板状态即中止会话`() {
        for (phase in AllAppsEndpointPhase.values()) {
            if (phase == Loading) continue
            assertTrue(phase.name, AllAppsEndpointNativeState.cancelsSession(ALL_APPS_STATE, phase))
        }
    }

    @Test
    fun `拦截日志码由状态名 阶段与主面板状态组成`() {
        assertEquals(
            "ALL_APPS_NATIVE_STATE_SUPPRESSED_ALL_APP_DIALOG_SHOWING_PHASE_Live_MAIN_FLOAT_BAR_SHOWING",
            AllAppsEndpointNativeState.suppressedCode(ALL_APPS_STATE, Live, "FLOAT_BAR_SHOWING"),
        )
        assertEquals(
            "ALL_APPS_NATIVE_STATE_SUPPRESSED_NULL_PHASE_Loading_MAIN_UNSET",
            AllAppsEndpointNativeState.suppressedCode(null, Loading, null),
        )
    }

    @Test
    fun `状态变化日志码由状态名 阶段 主面板状态 期望状态与挂载情况组成`() {
        assertEquals(
            "ALL_APPS_NATIVE_STATE_FLOAT_BAR_SHOWING_PHASE_Loaded_MAIN_FLOAT_BAR_SHOWING" +
                "_EXPECT_ALL_APP_DIALOG_SHOWING_ATTACHED_true",
            AllAppsEndpointNativeState.observedCode(
                "FLOAT_BAR_SHOWING",
                AllAppsEndpointPhase.Loaded,
                "FLOAT_BAR_SHOWING",
                ALL_APPS_STATE,
                true,
            ),
        )
    }

    @Test
    fun `没有会话时阶段记为 NONE 状态名缺失记为 NULL`() {
        assertEquals(
            "ALL_APPS_NATIVE_STATE_NULL_PHASE_NONE_MAIN_UNSET_EXPECT_-_ATTACHED_false",
            AllAppsEndpointNativeState.observedCode(null, null, null, null, false),
        )
    }

    @Test
    fun `中止日志码在状态名之后沿用状态变化日志码的上下文`() {
        val observed =
            AllAppsEndpointNativeState.observedCode(ALL_APPS_STATE, Live, ALL_APPS_STATE, ALL_APPS_STATE, false)
        val cancelled =
            AllAppsEndpointNativeState.cancelCode(ALL_APPS_STATE, Live, ALL_APPS_STATE, ALL_APPS_STATE, false)
        val prefix = "ALL_APPS_NATIVE_STATE_" + ALL_APPS_STATE
        assertEquals(prefix, observed.substring(0, prefix.length))
        assertEquals(
            observed.substring(prefix.length),
            cancelled.substring(("ALL_APPS_NATIVE_STATE_CANCEL_" + ALL_APPS_STATE).length),
        )
    }

    private fun shouldSuppress(state: String?, sessionActive: Boolean, expected: String?): Boolean =
        AllAppsEndpointNativeState.shouldSuppress(state, sessionActive) {
            calls.add("expected")
            expected
        }

    private companion object {
        const val ALL_APPS_STATE = "ALL_APP_DIALOG_SHOWING"
    }
}

// ==== 来源：logic/AllAppsEndpointPhaseTest.kt ====
/** 更多面板会话阶段：名称会写进日志码，声明顺序即推进顺序。 */
class AllAppsEndpointPhaseTest {
    @Test
    fun `阶段名与声明顺序保持固定`() {
        assertEquals(
            listOf("Loading", "Loaded", "Revealing", "OnScreen", "Live"),
            AllAppsEndpointPhase.values().map { it.name },
        )
    }
}

// ==== 来源：logic/AllAppsEndpointSessionRulesTest.kt ====
/** 更多面板会话的接纳与终结规则：新请求何时取代现有会话，会话结束时的终结结果与日志码。 */
class AllAppsEndpointSessionRulesTest {
    @Test
    fun `仍在 Loading 的会话即使未到期限也可以被新请求取代`() {
        assertTrue(AllAppsEndpointSessionRules.isStale(Loading, now = 0L, existingDeadline = Long.MAX_VALUE))
    }

    @Test
    fun `已到期限的会话可以被新请求取代`() {
        for (phase in AllAppsEndpointPhase.values()) {
            assertTrue(phase.name, AllAppsEndpointSessionRules.isStale(phase, now = 100L, existingDeadline = 100L))
        }
    }

    @Test
    fun `未到期限的 Loading 之外的会话不被取代`() {
        for (phase in AllAppsEndpointPhase.values()) {
            if (phase == Loading) continue
            assertFalse(phase.name, AllAppsEndpointSessionRules.isStale(phase, now = 99L, existingDeadline = 100L))
        }
    }

    @Test
    fun `已提交或已回复退场开始的会话在窗口关闭时按中止回复`() {
        assertTrue(AllAppsEndpointSessionRules.closesAsAborted(live = true, exitStarted = false))
        assertTrue(AllAppsEndpointSessionRules.closesAsAborted(live = false, exitStarted = true))
        assertFalse(AllAppsEndpointSessionRules.closesAsAborted(live = false, exitStarted = false))
    }

    @Test
    fun `清理正常时沿用请求的终结结果`() {
        assertTrue(AllAppsEndpointSessionRules.keepsResult(clean = true, exitStarted = false, requestedCleaned = true))
        assertTrue(AllAppsEndpointSessionRules.keepsResult(clean = true, exitStarted = true, requestedCleaned = false))
    }

    @Test
    fun `清理过程中有异常时一律改为中止`() {
        assertFalse(AllAppsEndpointSessionRules.keepsResult(clean = false, exitStarted = false, requestedCleaned = true))
        assertFalse(AllAppsEndpointSessionRules.keepsResult(clean = false, exitStarted = false, requestedCleaned = false))
    }

    @Test
    fun `已回复退场开始之后不再回复已清理`() {
        assertFalse(AllAppsEndpointSessionRules.keepsResult(clean = true, exitStarted = true, requestedCleaned = true))
    }

    @Test
    fun `侧栏未收起的日志码由主面板状态与期望状态组成`() {
        assertEquals("ALL_APPS_PROMOTE_STATE_UNSET_EXPECT_-", AllAppsEndpointSessionRules.sidebarPendingCode(null, null))
        assertEquals(
            "ALL_APPS_PROMOTE_STATE_SIDE_BAR_SHOWING_EXPECT_ALL_APP_DIALOG_SHOWING",
            AllAppsEndpointSessionRules.sidebarPendingCode("SIDE_BAR_SHOWING", "ALL_APP_DIALOG_SHOWING"),
        )
    }
}

// ==== 来源：logic/AllAppsEntryLaunchPolicyTest.kt ====
/** 更多面板条目启动顺序的纯逻辑：工具通道与 EntryBean 启动的先后、旧布局下的分身识别。 */
class AllAppsEntryLaunchPolicyTest {
    private val calls = ArrayList<String>()

    private fun tool(result: Boolean = true): (String) -> Boolean = { alias ->
        calls.add("tool:" + alias)
        result
    }

    private fun bean(result: Boolean = true): () -> Boolean = {
        calls.add("bean")
        result
    }

    @Test
    fun `显示行分发兜底时工具先走工具通道`() {
        assertTrue(AllAppsEntryLaunchPolicy.dispatchFallback("scan", isTool = true, tool(), bean()))
        assertEquals(listOf("tool:scan"), calls)
    }

    @Test
    fun `工具通道没有执行成功时再按 EntryBean 启动`() {
        assertTrue(AllAppsEntryLaunchPolicy.dispatchFallback("scan", isTool = true, tool(false), bean()))
        assertEquals(listOf("tool:scan", "bean"), calls)
    }

    @Test
    fun `非工具条目先按 EntryBean 启动 成功后不再走工具通道`() {
        assertTrue(AllAppsEntryLaunchPolicy.dispatchFallback("alias", isTool = false, tool(), bean()))
        assertEquals(listOf("bean"), calls)
    }

    @Test
    fun `非工具条目按 EntryBean 启动失败后才走工具通道`() {
        assertTrue(AllAppsEntryLaunchPolicy.dispatchFallback("alias", isTool = false, tool(), bean(false)))
        assertEquals(listOf("bean", "tool:alias"), calls)
    }

    @Test
    fun `没有别名时不走工具通道`() {
        assertFalse(AllAppsEntryLaunchPolicy.dispatchFallback(null, isTool = true, tool(), bean(false)))
        assertEquals(listOf("bean"), calls)
        calls.clear()
        assertFalse(AllAppsEntryLaunchPolicy.dispatchFallback("", isTool = false, tool(), bean(false)))
        assertEquals(listOf("bean"), calls)
    }

    @Test
    fun `所有入口都没有执行成功时返回 false`() {
        assertFalse(AllAppsEntryLaunchPolicy.dispatchFallback("scan", isTool = true, tool(false), bean(false)))
        assertFalse(AllAppsEntryLaunchPolicy.launchEntry("scan", {}, tool(false), bean(false)))
    }

    @Test
    fun `直接拉起时工具通道成功则不输出诊断也不按 EntryBean 启动`() {
        var diagnostics = 0
        val launched = AllAppsEntryLaunchPolicy.launchEntry("scan", { diagnostics++ }, tool(), bean())
        assertTrue(launched)
        assertEquals(0, diagnostics)
        assertEquals(listOf("tool:scan"), calls)
    }

    @Test
    fun `工具通道没有承接时先输出一次诊断再按 EntryBean 启动`() {
        val order = ArrayList<String>()
        val launched =
            AllAppsEntryLaunchPolicy.launchEntry(
                alias = "scan",
                onToolMissed = { order.add("diagnostic") },
                launchTool = { alias ->
                    order.add("tool:" + alias)
                    false
                },
                launchBean = {
                    order.add("bean")
                    true
                },
            )
        assertTrue(launched)
        assertEquals(listOf("tool:scan", "diagnostic", "bean"), order)
    }

    @Test
    fun `没有别名时同样先输出诊断再按 EntryBean 启动`() {
        var diagnostics = 0
        val launched = AllAppsEntryLaunchPolicy.launchEntry(null, { diagnostics++ }, tool(), bean(false))
        assertFalse(launched)
        assertEquals(1, diagnostics)
        assertEquals(listOf("bean"), calls)
    }

    @Test
    fun `现代布局不由模块侧拉起 且不读取分身字段`() {
        var reads = 0
        val decision =
            AllAppsEntryLaunchPolicy.legacyDecision(
                legacyLayout = false,
                isTool = false,
                isCloned = { reads++; true },
                hasEntry = true,
            )
        assertFalse(decision.launchSelf)
        assertFalse(decision.clone)
        assertFalse(decision.cloneUsesHostClick)
        assertEquals(0, reads)
    }

    @Test
    fun `旧布局下普通应用由模块侧显式拉起`() {
        val decision = AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = false, isCloned = { false }, hasEntry = true)
        assertTrue(decision.launchSelf)
        assertFalse(decision.clone)
        assertFalse(decision.cloneUsesHostClick)
    }

    @Test
    fun `旧布局下分身保留宿主点击并输出诊断`() {
        val decision = AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = false, isCloned = { true }, hasEntry = true)
        assertFalse(decision.launchSelf)
        assertTrue(decision.clone)
        assertTrue(decision.cloneUsesHostClick)
    }

    @Test
    fun `旧布局下工具或没有 EntryBean 时不由模块侧拉起`() {
        val tool = AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = true, isCloned = { false }, hasEntry = true)
        assertFalse(tool.launchSelf)
        assertFalse(tool.cloneUsesHostClick)
        val missing = AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = false, isCloned = { false }, hasEntry = false)
        assertFalse(missing.launchSelf)
        assertFalse(missing.cloneUsesHostClick)
    }

    @Test
    fun `分身字段缺失时不是分身`() {
        assertFalse(AllAppsEntryLaunchPolicy.legacyDecision(true, isTool = false, isCloned = { null }, hasEntry = true).clone)
    }
}

// ==== 来源：logic/AllAppsGroupTitlesTest.kt ====
/** 更多面板分组标题改写的纯逻辑：哪一段改写、何时停止重试。 */
class AllAppsGroupTitlesTest {
    private val pinned = AllAppsGroupTitles.PINNED_TITLE
    private val recent = AllAppsGroupTitles.RECENT_TITLE

    @Test
    fun `没有标题时不改写`() {
        assertNull(AllAppsGroupTitles.plan(emptyList()))
    }

    @Test
    fun `两段原生标题都改写并停止重试`() {
        val plan = AllAppsGroupTitles.plan(listOf("工具", "工具"))!!
        assertTrue(plan.renameFirstToPinned)
        assertTrue(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `两段都已改写时不再改写但停止重试`() {
        val plan = AllAppsGroupTitles.plan(listOf(pinned, recent))!!
        assertFalse(plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `第二段已到位时只改写第一段`() {
        val plan = AllAppsGroupTitles.plan(listOf("应用", recent))!!
        assertTrue(plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `只找到一段时先改写为收藏并继续重试`() {
        val plan = AllAppsGroupTitles.plan(listOf("工具"))!!
        assertTrue(plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertFalse(plan.done)
    }

    @Test
    fun `只有最近一段时保持原样并停止重试`() {
        val plan = AllAppsGroupTitles.plan(listOf("最近"))!!
        assertFalse("唯一的标题改成收藏会让最近分组顶着错误的标题", plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `单段已是收藏时不重复改写也不停止重试`() {
        val plan = AllAppsGroupTitles.plan(listOf(pinned))!!
        assertFalse(plan.renameFirstToPinned)
        assertFalse(plan.done)
    }

    @Test
    fun `识别只有最近一段时忽略首尾空白 其它比较不去除空白`() {
        assertTrue(AllAppsGroupTitles.plan(listOf("  最近  "))!!.done)
        assertFalse(AllAppsGroupTitles.plan(listOf("  最近  "))!!.renameFirstToPinned)
        assertTrue("带空白的收藏文案与目标文案不同，会被改写", AllAppsGroupTitles.plan(listOf(" 收藏 "))!!.renameFirstToPinned)
    }

    @Test
    fun `第三段标题不参与改写`() {
        val plan = AllAppsGroupTitles.plan(listOf("收藏", "最近", "工具"))!!
        assertFalse(plan.renameFirstToPinned)
        assertFalse(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }

    @Test
    fun `识别为分组标题的原生文案包含固定条目与最近条目改写后的文案`() {
        assertEquals(hashSetOf("工具", "应用", "收藏", "最近"), AllAppsGroupTitles.HOST_TITLE_LABELS)
        assertEquals("收藏", pinned)
        assertEquals("最近", recent)
    }

    @Test
    fun `文案为空的标题按需要改写处理`() {
        val plan = AllAppsGroupTitles.plan(listOf(null, null))!!
        assertTrue(plan.renameFirstToPinned)
        assertTrue(plan.renameSecondToRecent)
        assertTrue(plan.done)
    }
}

// ==== 来源：logic/AllAppsHostPanelProbeTest.kt ====
/** 宿主全部视图按全屏规格测量后，内层卡片矩形与直接子视图选取的纯逻辑。 */
class AllAppsHostPanelProbeTest {
    @Test
    fun `宽高都大于 0 才是可用尺寸`() {
        assertTrue(AllAppsHostPanelProbe.hasSize(1, 1))
        assertFalse(AllAppsHostPanelProbe.hasSize(0, 10))
        assertFalse(AllAppsHostPanelProbe.hasSize(10, 0))
        assertFalse(AllAppsHostPanelProbe.hasSize(-1, 10))
    }

    @Test
    fun `内层卡片有偏移或小于全屏容器时返回它的矩形`() {
        val card = AllAppsHostPanelProbe.innerCard(1264, 2778, 30, 500, 1204, 1778)!!
        assertEquals(AllAppsHostPanelProbe.InnerCard(1264, 2778, 30, 500, 1204, 1778), card)
    }

    @Test
    fun `内层卡片铺满容器时返回 null 保持原路径`() {
        assertNull(AllAppsHostPanelProbe.innerCard(1264, 2778, 0, 0, 1264, 2778))
        assertNotNull("位置为 0 但尺寸小于容器时仍需要对齐", AllAppsHostPanelProbe.innerCard(1264, 2778, 0, 0, 1204, 2778))
    }

    @Test
    fun `容器或卡片尺寸无效时返回 null`() {
        assertNull(AllAppsHostPanelProbe.innerCard(0, 2778, 30, 500, 1204, 1778))
        assertNull(AllAppsHostPanelProbe.innerCard(1264, 0, 30, 500, 1204, 1778))
        assertNull(AllAppsHostPanelProbe.innerCard(1264, 2778, 30, 500, 0, 1778))
        assertNull(AllAppsHostPanelProbe.innerCard(1264, 2778, 30, 500, 1204, 0))
    }

    @Test
    fun `优先取卡片类型的子视图 找到后不再判断后面的子视图`() {
        val checked = ArrayList<Int>()
        val index = AllAppsHostPanelProbe.directChildIndex(4) { candidate ->
            checked.add(candidate)
            candidate == 2
        }
        assertEquals(2, index)
        assertEquals(listOf(0, 1, 2), checked)
    }

    @Test
    fun `没有卡片类型的子视图时只有恰好一个子视图才取它`() {
        assertEquals(0, AllAppsHostPanelProbe.directChildIndex(1) { false })
        assertNull(AllAppsHostPanelProbe.directChildIndex(3) { false })
        assertNull(AllAppsHostPanelProbe.directChildIndex(0) { throw AssertionError("没有子视图时不判断") })
    }
}

// ==== 来源：logic/AllAppsMutationGateTest.kt ====
/** 适配器数据变化通知的合并状态。 */
class AllAppsMutationGateTest {
    @Test
    fun `首次通知需要投递 等待期间的其余通知只更新来源`() {
        val gate = AllAppsMutationGate()
        assertTrue(gate.offer("NOTIFY"))
        assertFalse(gate.offer("OBS_onChanged"))
        assertFalse(gate.offer("OBS_onItemRangeInserted"))
        assertTrue(gate.pending)
        assertEquals("OBS_onItemRangeInserted", gate.source)
    }

    @Test
    fun `处理开始时清除等待标志并返回最近一次通知的来源`() {
        val gate = AllAppsMutationGate()
        gate.offer("NOTIFY")
        gate.offer("OBS_onChanged")
        assertEquals("OBS_onChanged", gate.take())
        assertFalse(gate.pending)
        assertTrue("处理期间到达的通知重新投递", gate.offer("NOTIFY"))
    }

    @Test
    fun `还没有任何通知时来源为默认值`() {
        val gate = AllAppsMutationGate()
        assertEquals("NOTIFY", gate.source)
        assertEquals("NOTIFY", gate.take())
    }

    @Test
    fun `面板关闭时丢弃未处理的数据变化`() {
        val gate = AllAppsMutationGate()
        gate.offer("OBS_onChanged")
        gate.reset()
        assertFalse(gate.pending)
        assertTrue(gate.offer("NOTIFY"))
    }
}

// ==== 来源：logic/AllAppsNotifyGateTest.kt ====
/** 适配器刷新请求的合并状态。 */
class AllAppsNotifyGateTest {
    @Test
    fun `首次请求需要投递 刷新执行前的其余请求只记录`() {
        val gate = AllAppsNotifyGate()
        assertTrue(gate.request())
        assertFalse(gate.request())
        assertFalse(gate.request())
        assertTrue(gate.pending)
        assertTrue(gate.posting)
    }

    @Test
    fun `刷新开始执行后的请求可以再次投递 一次刷新消费全部请求`() {
        val gate = AllAppsNotifyGate()
        gate.request()
        gate.request()
        gate.beginFlush()
        assertFalse(gate.posting)
        assertTrue(gate.pending)
        gate.consume()
        assertFalse(gate.pending)
        assertTrue("上一轮刷新已结束，新请求重新投递", gate.request())
    }

    @Test
    fun `刷新没有执行时待处理请求保留 下一次请求重新投递`() {
        val gate = AllAppsNotifyGate()
        gate.request()
        gate.beginFlush()
        assertTrue("没有调用 consume，请求仍在", gate.pending)
        assertFalse(gate.posting)
        assertTrue("上一轮刷新没有执行，新的请求重新投递", gate.request())
        assertTrue(gate.posting)
    }

    @Test
    fun `面板关闭时丢弃未执行的刷新请求`() {
        val gate = AllAppsNotifyGate()
        gate.request()
        gate.reset()
        assertFalse(gate.pending)
        assertFalse(gate.posting)
        assertTrue(gate.request())
    }
}

// ==== 来源：logic/AllAppsPanelPostureTest.kt ====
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

// ==== 来源：logic/AllAppsSearchQueryTest.kt ====
/** 面板搜索框当前查询词的纯逻辑。 */
class AllAppsSearchQueryTest {
    @Test
    fun `取第一个非空输入 空格记为下划线`() {
        val query = AllAppsSearchQuery.current(2) { index -> if (index == 1) "文件 管理" else "" }
        assertEquals("文件_管理", query)
    }

    @Test
    fun `找到第一个非空输入后不再读取后面的输入框`() {
        val read = ArrayList<Int>()
        val query = AllAppsSearchQuery.current(3) { index ->
            read.add(index)
            if (index == 1) "calc" else null
        }
        assertEquals("calc", query)
        assertEquals(listOf(0, 1), read)
    }

    @Test
    fun `全部为空 没有输入框或读取失败时为空串`() {
        assertEquals("", AllAppsSearchQuery.current(2) { "   " })
        assertEquals("", AllAppsSearchQuery.current(0) { throw AssertionError("没有输入框时不读取") })
        assertEquals("", AllAppsSearchQuery.current(1) { null })
        assertEquals("", AllAppsSearchQuery.current(1) { "" })
    }
}

// ==== 来源：logic/AllAppsSidebarStateTest.kt ====
/** 宿主主面板状态名的纯逻辑判定。 */
class AllAppsSidebarStateTest {
    @Test
    fun `只有贴边浮标显示态算作原生侧栏已收起`() {
        assertTrue(AllAppsSidebarState.isHidden("FLOAT_BAR_SHOWING"))
    }

    @Test
    fun `其它状态与取不到状态名都不算收起`() {
        assertFalse(AllAppsSidebarState.isHidden("ALL_APP_DIALOG_SHOWING"))
        assertFalse(AllAppsSidebarState.isHidden(""))
        assertFalse(AllAppsSidebarState.isHidden(null))
    }
}

// ==== 来源：logic/FavoriteGroupDefaultListTest.kt ====
class FavoriteGroupDefaultListTest {

    private fun attrs(vararg pairs: Pair<String, String>): HashMap<String, String> = HashMap(pairs.toMap())

    private fun item(collector: FavoriteGroupDefaultListCollector, type: String, body: String) {
        collector.onItemStart(attrs("type" to type))
        collector.onText(body)
        collector.onItemEnd()
    }

    @Test
    fun normalListIsPreferredOverTheOthers() {
        val collector = FavoriteGroupDefaultListCollector()
        collector.onListStart("exp")
        item(collector, "0", "exp_tool")
        collector.onListEnd()
        collector.onListStart("normal")
        item(collector, "0", "screen_shot")
        collector.onListEnd()
        assertEquals(listOf("screen_shot"), collector.result()?.map { it.alias })
        assertEquals(setOf("exp", "normal"), collector.keys())
        assertEquals(mapOf("exp" to 1, "normal" to 1), collector.sizes())
    }

    @Test
    fun firstNonEmptyListIsUsedWhenNormalIsMissing() {
        val collector = FavoriteGroupDefaultListCollector()
        collector.onListStart("exp")
        item(collector, "0", "a")
        item(collector, "0", "b")
        collector.onListEnd()
        collector.onListStart("light")
        item(collector, "0", "c")
        collector.onListEnd()
        assertEquals(listOf("a", "b"), collector.result()?.map { it.alias })
    }

    @Test
    fun textOutsideItemIsIgnored() {
        val collector = FavoriteGroupDefaultListCollector()
        collector.onListStart("normal")
        collector.onText("ignored")
        item(collector, "0", "screen_shot")
        collector.onListEnd()
        assertEquals("screen_shot", collector.result()?.single()?.alias)
    }

    @Test
    fun itemsOutsideAnyListGoToTheEmptyKey() {
        val collector = FavoriteGroupDefaultListCollector()
        item(collector, "0", "screen_shot")
        assertEquals(setOf(""), collector.keys())
        assertEquals("screen_shot", collector.result()?.single()?.alias)
    }

    @Test
    fun listTypeIsResetAfterTheListEnds() {
        val collector = FavoriteGroupDefaultListCollector()
        collector.onListStart("normal")
        collector.onListEnd()
        item(collector, "0", "screen_shot")
        assertEquals(setOf(""), collector.keys())
    }

    @Test
    fun itemsWithUnsupportedTypeAreDropped() {
        val collector = FavoriteGroupDefaultListCollector()
        item(collector, "7", "screen_shot")
        assertNull(collector.result())
    }
}

// ==== 来源：logic/FavoriteGroupFavoriteOrderTest.kt ====
class FavoriteGroupFavoriteOrderTest {

    private fun spec(alias: String) = FavoriteItemSpec(alias, 2, false, 0, null, null)

    @Test
    fun sourcesAreReadOnceEachInPriorityOrder() {
        val calls = ArrayList<String>()
        val orders = FavoriteGroupFavoriteOrder.candidates(
            userXml = { calls.add("userXml"); listOf(spec("a")) },
            defaultResource = { calls.add("defaultResource"); listOf(spec("b")) },
            modulePinned = { calls.add("modulePinned"); listOf(spec("c")) },
        )
        assertEquals(listOf("userXml", "defaultResource", "modulePinned"), calls)
        assertEquals(listOf("userXml", "defaultResource", "modulePinned"), orders.map { it.source })
        assertEquals(listOf(true, false, false), orders.map { it.strictToolCheck })
        assertEquals(listOf("a", "b", "c"), orders.map { it.specs.single().alias })
    }

    @Test
    fun missingSourcesAreLeftOut() {
        val orders = FavoriteGroupFavoriteOrder.candidates(
            userXml = { null },
            defaultResource = { null },
            modulePinned = { listOf(spec("c")) },
        )
        assertEquals(listOf("modulePinned"), orders.map { it.source })
    }

    @Test
    fun incompleteToolsRejectOnlyTheStrictSource() {
        assertEquals(FavoriteBuildVerdict.REJECT, FavoriteGroupFavoriteOrder.verdict(missingTools = 1, builtCount = 3, strictToolCheck = true))
        assertEquals(FavoriteBuildVerdict.ACCEPT, FavoriteGroupFavoriteOrder.verdict(missingTools = 1, builtCount = 3, strictToolCheck = false))
    }

    @Test
    fun nothingBuiltMovesToTheNextSource() {
        assertEquals(FavoriteBuildVerdict.EMPTY, FavoriteGroupFavoriteOrder.verdict(missingTools = 2, builtCount = 0, strictToolCheck = false))
        assertEquals(FavoriteBuildVerdict.EMPTY, FavoriteGroupFavoriteOrder.verdict(missingTools = 0, builtCount = 0, strictToolCheck = true))
    }

    @Test
    fun completeBuildIsAccepted() {
        assertEquals(FavoriteBuildVerdict.ACCEPT, FavoriteGroupFavoriteOrder.verdict(missingTools = 0, builtCount = 2, strictToolCheck = true))
    }
}

// ==== 来源：logic/FavoriteGroupRecentRefTest.kt ====
class FavoriteGroupRecentRefTest {

    @Test
    fun barePackageIsMainUser() {
        val ref = requireNotNull(FavoriteGroupRecentRefs.parse("com.tencent.mm"))
        assertEquals("com.tencent.mm", ref.packageName)
        assertEquals(0, ref.userId)
        assertNull(ref.activity)
        assertEquals("com.tencent.mm#0", ref.key)
    }

    @Test
    fun packageWithPositiveUserIdIsClone() {
        val ref = requireNotNull(FavoriteGroupRecentRefs.parse("com.tencent.mm#999"))
        assertEquals(999, ref.userId)
        assertNull(ref.activity)
        assertEquals("com.tencent.mm#999", ref.key)
    }

    @Test
    fun packageWithUserIdAndActivityKeepsActivityHint() {
        val ref = requireNotNull(FavoriteGroupRecentRefs.parse("com.tencent.mm#999#com.tencent.mm.ui.LauncherUI"))
        assertEquals(999, ref.userId)
        assertEquals("com.tencent.mm.ui.LauncherUI", ref.activity)
    }

    @Test
    fun userIdThatIsNotPositiveFallsBackToMainUser() {
        assertEquals(0, requireNotNull(FavoriteGroupRecentRefs.parse("com.a#0")).userId)
        assertEquals(0, requireNotNull(FavoriteGroupRecentRefs.parse("com.a#-5")).userId)
        assertEquals(0, requireNotNull(FavoriteGroupRecentRefs.parse("com.a#abc")).userId)
    }

    @Test
    fun emptyPackageIsRejected() {
        assertNull(FavoriteGroupRecentRefs.parse(""))
        assertNull(FavoriteGroupRecentRefs.parse("#999"))
    }

    @Test
    fun pushedEntriesComeFirstAndWinOnDuplicateKey() {
        val merged = FavoriteGroupRecentRefs.merge(
            pushed = listOf("com.game", "com.b#999"),
            usage = listOf(RecentRef("com.game", 0, null), RecentRef("com.c", 0, null)),
        )
        assertEquals(listOf("com.game#0", "com.b#999", "com.c#0"), merged.map { it.key })
    }

    @Test
    fun sidebarHostAndFrameworkAreRemoved() {
        val merged = FavoriteGroupRecentRefs.merge(
            pushed = listOf("android", "com.coloros.smartsidebar", "com.a"),
            usage = emptyList(),
        )
        assertEquals(listOf("com.a#0"), merged.map { it.key })
    }

    @Test
    fun cloneAndMainAppWithSamePackageStaySeparate() {
        val merged = FavoriteGroupRecentRefs.merge(pushed = listOf("com.a", "com.a#999"), usage = emptyList())
        assertEquals(listOf("com.a#0", "com.a#999"), merged.map { it.key })
    }
}

// ==== 来源：logic/FavoriteGroupRowCacheTest.kt ====
class FavoriteGroupRowCacheTest {

    private fun decode(vararg lines: String, now: Long = 2000L): FavoriteRowsDecode? =
        FavoriteGroupRowCache.decode(lines.toList(), now)

    @Test
    fun entriesBelongToTheSectionStartedByThePreviousTitle() {
        val encoder = FavoriteRowsEncoder()
        encoder.addTitle("收藏", "ALL_APP_TABLE_TOOL")
        encoder.addEntry("screen_shot")
        encoder.addEntry("com.a#com.a.Main")
        encoder.addTitle("最近", "")
        encoder.addEntry("com.b#com.b.Main")
        val body = encoder.encode()
        assertEquals(
            "T\t收藏\tALL_APP_TABLE_TOOL\nF\tscreen_shot\nF\tcom.a#com.a.Main\nT\t最近\t\nR\tcom.b#com.b.Main",
            body,
        )
        val decoded =
            decode(*FavoriteGroupRowCache.fileContent(1000L, body).split('\n').toTypedArray()) as FavoriteRowsDecode.Valid
        assertEquals(
            listOf(
                Title("收藏", "ALL_APP_TABLE_TOOL"),
                Entry("screen_shot", favorite = true),
                Entry("com.a#com.a.Main", favorite = true),
                Title("最近", ""),
                Entry("com.b#com.b.Main", favorite = false),
            ),
            decoded.lines,
        )
    }

    @Test
    fun entriesBeforeAnyTitleAreFavorites() {
        val encoder = FavoriteRowsEncoder()
        encoder.addEntry("screen_shot")
        val decoded =
            decode(*FavoriteGroupRowCache.fileContent(1000L, encoder.encode()).split('\n').toTypedArray()) as
                FavoriteRowsDecode.Valid
        assertEquals(listOf(Entry("screen_shot", favorite = true)), decoded.lines)
    }

    @Test
    fun fileContentPutsHeaderAndTimeFirst() {
        assertEquals("free-panel-rows-v1\n42\nF\ta", FavoriteGroupRowCache.fileContent(42L, "F\ta"))
    }

    @Test
    fun contentAtTheTtlBoundaryIsStillValid() {
        val savedAt = 1000L
        val decoded = decode("free-panel-rows-v1", savedAt.toString(), "F\ta", now = savedAt + FavoriteGroupRowCache.TTL_MS)
        assertTrue(decoded is FavoriteRowsDecode.Valid)
    }

    @Test
    fun expiredContentReportsItsAge() {
        val savedAt = 1000L
        val expiredAt = savedAt + FavoriteGroupRowCache.TTL_MS + 1
        val decoded = decode("free-panel-rows-v1", savedAt.toString(), "F\ta", now = expiredAt)
        assertEquals(FavoriteRowsDecode.Expired(expiredAt - savedAt), decoded)
    }

    @Test
    fun decodingRejectsForeignHeaderShortContentAndBrokenTime() {
        assertNull(decode("other", "1", "F\ta"))
        assertNull(decode("free-panel-rows-v1", "1"))
        assertNull(decode("free-panel-rows-v1", "x", "F\ta"))
    }

    @Test
    fun unrecognizedLinesAreSkipped() {
        val decoded = decode(
            "free-panel-rows-v1", "1000", "X\tfoo", "noTab", "\tmissingKind", "F\tcom.a",
        ) as FavoriteRowsDecode.Valid
        assertEquals(listOf(Entry("com.a", favorite = true)), decoded.lines)
    }

    @Test
    fun minimumRowCountIsThree() {
        assertEquals(3, FavoriteGroupRowCache.MIN_ROWS)
    }
}

// ==== 来源：logic/FavoriteGroupRowRulesTest.kt ====
class FavoriteGroupRowRulesTest {

    private class Row(val alias: String?, val pkg: String?, val title: Boolean = false, val app: Boolean = true)

    private val rows = listOf(Row("a", "com.a"), Row("b", "com.b"), Row(null, null, title = true))

    @Test
    fun emptyHiddenListReturnsSameInstanceWithoutReadingPackages() {
        var reads = 0
        val kept = FavoriteGroupRowRules.dropHidden(rows, emptyList()) { reads++; (it as Row?)?.pkg }
        assertSame(rows, kept.rows)
        assertEquals(0, reads)
        assertEquals(0, kept.dropped)
    }

    @Test
    fun hiddenPackagesAreDroppedAndCounted() {
        val kept = FavoriteGroupRowRules.dropHidden(rows, listOf("com.b")) { (it as Row?)?.pkg }
        assertEquals(listOf("a", null), kept.rows.map { (it as Row?)?.alias })
        assertEquals(1, kept.dropped)
    }

    @Test
    fun rowsWithoutPackageAreKept() {
        val titleOnly = listOf(Row(null, null, title = true))
        val kept = FavoriteGroupRowRules.dropHidden(titleOnly, listOf("com.b")) { (it as Row?)?.pkg }
        assertEquals(1, kept.rows.size)
    }

    @Test
    fun emptyWhitelistDropsEverythingWithoutReadingAliases() {
        var reads = 0
        val kept = FavoriteGroupRowRules.keepByAlias(rows, emptyList()) { reads++; (it as Row?)?.alias }
        assertTrue(kept.isEmpty())
        assertEquals(0, reads)
    }

    @Test
    fun whitelistKeepsOriginalOrderAndRowsWithoutAlias() {
        val kept = FavoriteGroupRowRules.keepByAlias(rows, listOf("a", "b")) { (it as Row?)?.alias }
        assertEquals(listOf("a", "b", null), kept.map { (it as Row?)?.alias })
        val narrower = FavoriteGroupRowRules.keepByAlias(rows, listOf("a")) { (it as Row?)?.alias }
        assertEquals(listOf("a", null), narrower.map { (it as Row?)?.alias })
    }

    @Test
    fun titlesWithoutFollowingAppRowAreDropped() {
        val drop = { items: List<Row> ->
            FavoriteGroupRowRules.dropEmptyTitles(items, isTitle = { it.title }, isApp = { it?.app == true })
        }
        val title = Row(null, null, title = true, app = false)
        val tool = Row("tool", null, app = false)
        val app = Row("a", "com.a")
        assertEquals(listOf(title, app), drop(listOf(title, title, app)))
        assertEquals(listOf(title, app), drop(listOf(title, app)))
        assertEquals(listOf(tool), drop(listOf(title, tool)))
        assertTrue(drop(listOf(title)).isEmpty())
        assertTrue(drop(listOf(title, title)).isEmpty())
        assertEquals(listOf(app, title, app), drop(listOf(app, title, app)))
    }

    @Test
    fun contentComparisonStopsAtFirstDifference() {
        var signatures = 0
        val signature: (Any?) -> String = { signatures++; it.toString() }
        assertFalse(FavoriteGroupRowRules.contentMatches(listOf("a", "b", "c"), listOf("a", "x", "c"), signature))
        // 前两项各比对一次（4 次读取），第二项不等即返回，第三项不再读取。
        assertEquals(4, signatures)
        assertFalse(FavoriteGroupRowRules.contentMatches(listOf("a"), listOf("a", "b"), signature))
        // 长度不等时不读取任何签名。
        assertEquals(4, signatures)
        assertTrue(FavoriteGroupRowRules.contentMatches(listOf("a", "b"), listOf("a", "b"), signature))
        assertEquals(8, signatures)
    }

    @Test
    fun systemRowsNeedMoreThanOneRowAndTwoTitles() {
        assertTrue(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 2, titleCount = 2))
        assertTrue(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 6, titleCount = 3))
        assertFalse(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 1, titleCount = 2))
        assertFalse(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 6, titleCount = 1))
        assertFalse(FavoriteGroupRowRules.adoptsSystemRows(rowCount = 6, titleCount = 0))
    }

    @Test
    fun titleRenamesDependOnWhetherAFavoriteSectionExists() {
        assertEquals(
            listOf(0 to "收藏", 1 to "最近"),
            FavoriteGroupRowRules.titleRenames(hasFavoriteSection = true),
        )
        assertEquals(listOf(0 to "最近"), FavoriteGroupRowRules.titleRenames(hasFavoriteSection = false))
    }

    @Test
    fun recentSectionIsDetectedFromTitleText() {
        assertTrue(FavoriteGroupTitles.startsRecent("最近"))
        assertTrue(FavoriteGroupTitles.startsRecent("我的最近"))
        assertFalse(FavoriteGroupTitles.startsRecent(FavoriteGroupTitles.FAVORITE))
    }
}

// ==== 来源：logic/FavoriteGroupStaleCheckTest.kt ====
class FavoriteGroupStaleCheckTest {

    @Test
    fun itemCountMatchesWhenEqualOrWhenEitherSideIsUnknown() {
        assertTrue(FavoriteGroupStaleCheck.countMatches(expected = 5, actual = 5))
        assertTrue(FavoriteGroupStaleCheck.countMatches(expected = null, actual = 5))
        assertTrue(FavoriteGroupStaleCheck.countMatches(expected = 5, actual = null))
        assertFalse(FavoriteGroupStaleCheck.countMatches(expected = 5, actual = 4))
    }

    @Test
    fun listIsSettledOnlyWhenContentAndCountBothMatch() {
        assertTrue(FavoriteGroupStaleCheck.isSettled(contentSame = true, countOk = true))
        assertFalse(FavoriteGroupStaleCheck.isSettled(contentSame = false, countOk = true))
        assertFalse(FavoriteGroupStaleCheck.isSettled(contentSame = true, countOk = false))
    }

    @Test
    fun notifyIsRequiredWhenAnythingChangedOrStillDiffers() {
        assertTrue(FavoriteGroupStaleCheck.needsNotify(applied = true, contentSame = true, countOk = true, afterSame = true))
        assertTrue(FavoriteGroupStaleCheck.needsNotify(applied = false, contentSame = false, countOk = true, afterSame = true))
        assertTrue(FavoriteGroupStaleCheck.needsNotify(applied = false, contentSame = true, countOk = false, afterSame = true))
        assertTrue(FavoriteGroupStaleCheck.needsNotify(applied = false, contentSame = true, countOk = true, afterSame = false))
        assertFalse(FavoriteGroupStaleCheck.needsNotify(applied = false, contentSame = true, countOk = true, afterSame = true))
    }
}

// ==== 来源：logic/FavoriteGroupUsagePolicyTest.kt ====
class FavoriteGroupUsagePolicyTest {

    private fun ref(pkg: String) = RecentRef(pkg, 0, null)

    @Test
    fun cacheChoiceFollowsForceAndFreshness() {
        assertEquals(UsageCacheChoice.HIT, FavoriteGroupUsagePolicy.choose(force = false, cacheFresh = true))
        assertEquals(UsageCacheChoice.STALE, FavoriteGroupUsagePolicy.choose(force = false, cacheFresh = false))
        assertEquals(UsageCacheChoice.QUERY, FavoriteGroupUsagePolicy.choose(force = true, cacheFresh = true))
        assertEquals(UsageCacheChoice.QUERY, FavoriteGroupUsagePolicy.choose(force = true, cacheFresh = false))
    }

    @Test
    fun eventsAreOrderedByTimeDescendingAndDeduped() {
        val ordered = FavoriteGroupUsagePolicy.order(
            eventHits = listOf(100L to ref("com.a"), 300L to ref("com.b"), 200L to ref("com.a")),
            aggregated = { emptyList() },
        )
        assertEquals(listOf("com.b#0", "com.a#0"), ordered.map { it.key })
    }

    @Test
    fun aggregatedStatsAreNotReadWhenEventsAlreadyCoverEnoughApps() {
        var queries = 0
        val ordered = FavoriteGroupUsagePolicy.order(
            eventHits = listOf(3L to ref("com.a"), 2L to ref("com.b"), 1L to ref("com.c")),
            aggregated = { queries++; emptyList() },
        )
        assertEquals(0, queries)
        assertEquals(3, ordered.size)
    }

    @Test
    fun aggregatedStatsFillAppsMissingFromEvents() {
        val ordered = FavoriteGroupUsagePolicy.order(
            eventHits = listOf(3L to ref("com.a")),
            aggregated = {
                listOf(
                    UsageStatRow("com.b", lastTimeUsed = 50, totalTimeInForeground = 10),
                    UsageStatRow("com.a", lastTimeUsed = 99, totalTimeInForeground = 10),
                    UsageStatRow("com.never", lastTimeUsed = 0, totalTimeInForeground = 10),
                    UsageStatRow("com.zero", lastTimeUsed = 50, totalTimeInForeground = 0),
                    UsageStatRow("com.c", lastTimeUsed = 60, totalTimeInForeground = 5),
                )
            },
        )
        assertEquals(listOf("com.a#0", "com.c#0", "com.b#0"), ordered.map { it.key })
    }

    @Test
    fun aggregatedStatsAreUsedWhenThereIsNoEvent() {
        val ordered = FavoriteGroupUsagePolicy.order(
            eventHits = emptyList(),
            aggregated = { listOf(UsageStatRow("com.b", 50, 10)) },
        )
        assertEquals(listOf("com.b#0"), ordered.map { it.key })
    }

    @Test
    fun encodedLayoutIsHeaderTimeThenRefs() {
        val text = FavoriteGroupUsagePolicy.encode(
            UsageSnapshot(1000L, listOf(RecentRef("com.a", 0, null), RecentRef("com.b", 999, "com.b.Main"))),
        )
        assertEquals("free-panel-usage-v1\n1000\ncom.a#0#\ncom.b#999#com.b.Main", text)
    }

    @Test
    fun encodedSnapshotSurvivesDecoding() {
        val snapshot = UsageSnapshot(1234L, listOf(RecentRef("com.a", 0, null), RecentRef("com.b", 999, "com.b.Main")))
        assertEquals(snapshot, FavoriteGroupUsagePolicy.decode(FavoriteGroupUsagePolicy.encode(snapshot).split('\n')))
    }

    @Test
    fun decodingRejectsForeignHeaderShortContentAndBrokenTime() {
        assertNull(FavoriteGroupUsagePolicy.decode(listOf("other", "1", "com.a")))
        assertNull(FavoriteGroupUsagePolicy.decode(listOf(FavoriteGroupUsagePolicy.CACHE_HEADER, "1")))
        assertNull(FavoriteGroupUsagePolicy.decode(listOf(FavoriteGroupUsagePolicy.CACHE_HEADER, "x", "com.a")))
        assertNull(FavoriteGroupUsagePolicy.decode(listOf(FavoriteGroupUsagePolicy.CACHE_HEADER, "1", "")))
    }
}

// ==== 来源：logic/MorePanelFallbackPolicyTest.kt ====
class MorePanelFallbackPolicyTest {

    @Test
    fun `主通道失败后的冷却期内稳定使用内建自绘面板`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 20_000L)
        assertFalse(policy.preferBuiltIn(1_000L))

        policy.onFallbackToBuiltIn(1_000L)

        assertTrue(policy.preferBuiltIn(1_000L))
        assertTrue(policy.preferBuiltIn(20_999L))
        assertFalse(policy.preferBuiltIn(21_000L))
        assertFalse(policy.preferBuiltIn(60_000L))
    }

    @Test
    fun `原生面板成功显示后立即解除冷却`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 20_000L)
        policy.onFallbackToBuiltIn(5_000L)
        assertTrue(policy.preferBuiltIn(6_000L))

        policy.onNativeShown()

        assertFalse(policy.preferBuiltIn(6_000L))
        assertFalse(policy.preferBuiltIn(5_000L))
    }

    @Test
    fun `冷却期内再次失败会从当前时刻续期`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 10_000L)
        policy.onFallbackToBuiltIn(1_000L)
        assertTrue(policy.preferBuiltIn(9_000L))

        policy.onFallbackToBuiltIn(9_000L)

        assertTrue(policy.preferBuiltIn(18_999L))
        assertFalse(policy.preferBuiltIn(19_000L))
    }

    @Test
    fun `重置会清除冷却`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 20_000L)
        policy.onFallbackToBuiltIn(1_000L)
        assertTrue(policy.preferBuiltIn(2_000L))

        policy.reset()

        assertFalse(policy.preferBuiltIn(2_000L))
    }

    @Test
    fun `关闭冷却时不阻止下一次尝试原生`() {
        val policy = MorePanelFallbackPolicy(cooldownMs = 0L)
        policy.onFallbackToBuiltIn(1_000L)
        assertFalse(policy.preferBuiltIn(1_000L))
        assertFalse(policy.preferBuiltIn(2_000L))
    }

    @Test
    fun `原生已确认可用后重试耗尽也不回退自绘`() {
        // 模拟：原生成功一次并持久化确认，之后即使接连瞬时失败，重试耗尽也只能放弃本次显示。
        val storage = HashMap<String, String>()
        val availability = MorePanelNativeAvailability(
            load = { storage["stamp"] },
            save = { storage["stamp"] = it },
        )
        availability.confirm("stamp-a")
        assertTrue(availability.isConfirmed("stamp-a"))
        assertEquals(
            MorePanelFallbackPolicy.ExhaustedAction.Abandon,
            MorePanelFallbackPolicy.onRetriesExhausted(nativeConfirmed = true),
        )
        // 从未成功过原生的设备才允许回退自绘兜底。
        assertEquals(
            MorePanelFallbackPolicy.ExhaustedAction.BuiltInFallback,
            MorePanelFallbackPolicy.onRetriesExhausted(nativeConfirmed = false),
        )
    }

    @Test
    fun `原生已确认可用时忽略旧冷却不再显示自绘`() {
        assertFalse(MorePanelFallbackPolicy.canUseStickyBuiltIn(nativeConfirmed = true, cooldownActive = true))
        assertTrue(MorePanelFallbackPolicy.canUseStickyBuiltIn(nativeConfirmed = false, cooldownActive = true))
        assertFalse(MorePanelFallbackPolicy.canUseStickyBuiltIn(nativeConfirmed = false, cooldownActive = false))
    }

    @Test
    fun `视觉目标解析未结束时等待而不是直接回退`() {
        assertEquals(
            MorePanelFallbackPolicy.TargetState.Ready,
            MorePanelFallbackPolicy.targetState(targetAvailable = true, resolutionPending = false),
        )
        assertEquals(
            MorePanelFallbackPolicy.TargetState.Pending,
            MorePanelFallbackPolicy.targetState(targetAvailable = false, resolutionPending = true),
        )
        assertEquals(
            MorePanelFallbackPolicy.TargetState.Unavailable,
            MorePanelFallbackPolicy.targetState(targetAvailable = false, resolutionPending = false),
        )
    }
}

// ==== 来源：logic/MorePanelNativeAvailabilityTest.kt ====
class MorePanelNativeAvailabilityTest {

    @Test
    fun `从未成功过原生时未确认`() {
        val availability = MorePanelNativeAvailability(load = { null }, save = {})
        assertFalse(availability.isConfirmed("stamp-a"))
    }

    @Test
    fun `原生成功后跨持久化实例仍保持确认`() {
        val storage = HashMap<String, String>()
        val first = MorePanelNativeAvailability(load = { storage["stamp"] }, save = { storage["stamp"] = it })
        first.confirm("stamp-a")
        assertEquals("stamp-a", storage["stamp"])

        // 模拟 system_server 重启/侧栏 :ui 进程重建后重新构造：仍读到已确认。
        val second = MorePanelNativeAvailability(load = { storage["stamp"] }, save = { storage["stamp"] = it })
        assertTrue(second.isConfirmed("stamp-a"))
    }

    @Test
    fun `侧栏更新或系统升级导致指纹变化后自动作废旧确认`() {
        val storage = HashMap<String, String>()
        val availability = MorePanelNativeAvailability(
            load = { storage["stamp"] },
            save = { storage["stamp"] = it },
        )
        availability.confirm("sidebar-17.11.2")

        // 系统侧栏更新/OTA 后指纹变了：不再算已确认，并清掉旧值，允许重新探测。
        assertFalse(availability.isConfirmed("sidebar-17.13.0"))
        assertEquals("", storage["stamp"])
        // 清掉后即使旧指纹回来也要重新成功一次，不能凭陈旧值直接确认。
        assertFalse(availability.isConfirmed("sidebar-17.11.2"))
    }

    @Test
    fun `空指纹不会被记录为已确认`() {
        val storage = HashMap<String, String>()
        val availability = MorePanelNativeAvailability(
            load = { storage["stamp"] },
            save = { storage["stamp"] = it },
        )
        availability.confirm("")
        assertFalse(availability.isConfirmed(""))
    }
}

// ==== 来源：logic/MorePanelRetryPolicyTest.kt ====
class MorePanelRetryPolicyTest {

    @Test
    fun `瞬时失败在次数和总时限内允许重试`() {
        val policy = MorePanelRetryPolicy(maxAttempts = 3, minRemainingMs = 400L)
        val deadline = 10_000L
        assertTrue(policy.canRetry(attempt = 0, now = 1_000L, overallDeadline = deadline))
        assertTrue(policy.canRetry(attempt = 1, now = 5_000L, overallDeadline = deadline))
    }

    @Test
    fun `达到最大尝试次数后不再重试`() {
        val policy = MorePanelRetryPolicy(maxAttempts = 3, minRemainingMs = 400L)
        assertFalse(policy.canRetry(attempt = 2, now = 1_000L, overallDeadline = 10_000L))
        assertFalse(policy.canRetry(attempt = 3, now = 1_000L, overallDeadline = 10_000L))
    }

    @Test
    fun `剩余预算不足时不再重试`() {
        val policy = MorePanelRetryPolicy(maxAttempts = 3, minRemainingMs = 400L)
        assertFalse(policy.canRetry(attempt = 0, now = 9_700L, overallDeadline = 10_000L))
        assertTrue(policy.canRetry(attempt = 0, now = 9_600L, overallDeadline = 10_000L))
    }

    @Test
    fun `重试带退避且退避不超过准备预算`() {
        val policy = MorePanelRetryPolicy()
        assertEquals(0L, policy.retryDelayMs(0))
        assertEquals(120L, policy.retryDelayMs(1))
        assertEquals(300L, policy.retryDelayMs(2))
        assertEquals(700L, policy.retryDelayMs(3))
        assertEquals(1200L, policy.retryDelayMs(4))
        assertEquals(1200L, policy.retryDelayMs(9))
        assertTrue(policy.retryDelayMs(1) > 0L)
    }

    @Test
    fun `单次尝试配置时不重试`() {
        val policy = MorePanelRetryPolicy(maxAttempts = 1)
        assertFalse(policy.canRetry(attempt = 0, now = 1_000L, overallDeadline = 10_000L))
    }
}

// ==== 来源：logic/PanelAutoMapCodeTest.kt ====
class PanelAutoMapCodeTest {
    private val s = "Ljava/lang/String;"
    private val owner = "Ltest/A;"
    private val format =
        PanelAutoMapDexFormat(DexAutoMapConstants.INSN_WIDTH, s, "Ljava/lang/Object;", emptySet())

    /**
     * 只含一个 code item 的 dex 映像：类型 0=String 1=Ltest/A; 2=I，
     * 字段 0=mName(String) 1=mCount(I)，方法 0=getName()String 1=cmp(String,String)I。
     */
    private class Image(insns: IntArray, registers: Int, ins: Int) {
        val data = ByteArray(128 + insns.size * 2 + 2)
        val dex =
            PanelDex(
                data,
                arrayOf("", "s", "mName", "mCount", "getName", "cmp"),
                arrayOf("Ljava/lang/String;", "Ltest/A;", "I"),
                intArrayOf(1, 1),
                intArrayOf(0, 2),
                intArrayOf(2, 3),
                intArrayOf(0, 2),
                arrayOf(intArrayOf(), intArrayOf(0, 0)),
                intArrayOf(1, 1),
                intArrayOf(0, 1),
                intArrayOf(4, 5),
            )
        val cls = PanelDexClass("Ltest/A;", null, dex, 0)

        init {
            u16(112, registers)
            u16(114, ins)
            u32(124, insns.size)
            insns.forEachIndexed { i, unit -> u16(128 + i * 2, unit) }
        }

        fun method(params: List<String> = emptyList(), isStatic: Boolean = false, codeOff: Long = 112): PanelDexMethodInfo =
            PanelDexMethodInfo("run", params, "V", isStatic, 0x1, codeOff)

        private fun u16(at: Int, v: Int) {
            data[at] = v.toByte()
            data[at + 1] = (v ushr 8).toByte()
        }

        private fun u32(at: Int, v: Int) {
            for (i in 0 until 4) data[at + i] = (v ushr (8 * i)).toByte()
        }
    }

    private fun fieldAccess(op: Int, dst: Int, src: Int, field: Int): IntArray =
        intArrayOf(op or (dst shl 8) or (src shl 12), field)

    private fun invoke(op: Int, count: Int, regs: List<Int>, method: Int): IntArray {
        val unit = regs.getOrElse(0) { 0 } or (regs.getOrElse(1) { 0 } shl 4) or
            (regs.getOrElse(2) { 0 } shl 8) or (regs.getOrElse(3) { 0 } shl 12)
        return intArrayOf(op or (count shl 12), method, unit)
    }

    @Test
    fun `参数寄存器来源按参数类型宽度计算且 this 记为 -1`() {
        val image = Image(IntArray(0), registers = 7, ins = 4)
        val wide = image.method(listOf(s, "J", "I"), isStatic = true)
        assertEquals(mapOf(3 to 0, 4 to 1, 6 to 2), PanelAutoMapCode.paramOrigins(image.cls, wide))
        val small = Image(IntArray(0), registers = 3, ins = 2)
        val instance = small.method(listOf(s), isStatic = false)
        assertEquals(mapOf(1 to -1, 2 to 0), PanelAutoMapCode.paramOrigins(small.cls, instance))
    }

    @Test
    fun `寄存器数小于参数数或没有方法体时来源表为空`() {
        val image = Image(IntArray(0), registers = 2, ins = 3)
        assertEquals(emptyMap<Int, Int>(), PanelAutoMapCode.paramOrigins(image.cls, image.method(listOf(s), isStatic = false)))
        assertEquals(emptyMap<Int, Int>(), PanelAutoMapCode.paramOrigins(image.cls, image.method(listOf(s), codeOff = 0)))
    }

    @Test
    fun `方法体解出字段访问、调用、new-instance 与字符串常量并跳过 payload`() {
        val packedSwitch = intArrayOf(0x0100, 0x0001, 0x0022, 0x0001, 0x0022, 0x0001)
        val sparseSwitch = intArrayOf(0x0200, 0x0001, 0x0022, 0x0001, 0x0022, 0x0001)
        val fillArray = intArrayOf(0x0300, 0x0004, 0x0001, 0x0000, 0x0022, 0x0000)
        val insns =
            fieldAccess(0x54, 0, 1, 0) + fieldAccess(0x59, 2, 1, 1) + fieldAccess(0x62, 0, 0, 0) +
                fieldAccess(0x69, 3, 0, 1) + invoke(0x6e, 2, listOf(1, 2), 0) +
                intArrayOf(0x22, 1) + packedSwitch + intArrayOf(0x1a, 1) + sparseSwitch + fillArray +
                intArrayOf(0x22 or (3 shl 8), 0)
        val image = Image(insns, registers = 6, ins = 2)
        val body = PanelAutoMapCode.decodeBody(image.cls, image.method(), format)
        assertEquals(listOf("mName", "mCount", "mName", "mCount"), body.fields.map { it.name })
        assertEquals(listOf(true, false, true, false), body.fields.map { it.read })
        assertEquals(listOf(false, false, true, true), body.fields.map { it.isStatic })
        assertEquals(listOf("getName"), body.calls.map { it.name })
        // payload 内刻意放置形似 new-instance 的单元：跳过偏移正确时不会多出类型。
        assertEquals(listOf(owner, s), body.news)
        assertEquals(listOf("s"), body.constStrings)
    }

    @Test
    fun `指令流解出寄存器、字段与方法引用`() {
        val insns =
            intArrayOf(0x01 or (1 shl 12), 0x02, 20, 0x12 or (2 shl 8), 0x1a or (3 shl 8), 1) +
                fieldAccess(0x54, 0, 1, 0) + invoke(0x71, 4, listOf(1, 2, 3, 0), 1) +
                intArrayOf(0x77 or (3 shl 8), 1, 2)
        val image = Image(insns, registers = 8, ins = 0)
        val out = PanelAutoMapCode.decodeInsns(image.cls, image.method(), format)
        assertEquals(7, out.size)
        assertEquals(0x01, out[0].op)
        assertEquals(0, out[0].dst)
        assertEquals(1, out[0].srcReg)
        assertEquals(0x02, out[1].op)
        assertEquals(20, out[1].srcReg)
        assertEquals(0x12, out[2].op)
        assertEquals(2, out[2].dst)
        assertEquals(0x1a, out[3].op)
        assertEquals(3, out[3].dst)
        assertEquals(0x54, out[4].op)
        assertEquals("mName", out[4].field!!.name)
        assertEquals(0, out[4].dst)
        assertEquals(1, out[4].srcReg)
        assertEquals("cmp", out[5].ref!!.name)
        assertEquals(listOf(1, 2, 3, 0), out[5].argRegs)
        assertEquals(0x77, out[6].op)
        assertEquals(listOf(2, 3, 4), out[6].argRegs)
    }

    @Test
    fun `操作码宽度非正时解码在该处停止`() {
        val widths = IntArray(256) { 1 }.also { it[0x1a] = 0 }
        val stopping = PanelAutoMapDexFormat(widths, s, "Ljava/lang/Object;", emptySet())
        val insns = intArrayOf(0x1a, 1, 0x22 or (3 shl 8), 0)
        val image = Image(insns, registers = 4, ins = 0)
        assertEquals(1, PanelAutoMapCode.decodeInsns(image.cls, image.method(), stopping).size)
        val body = PanelAutoMapCode.decodeBody(image.cls, image.method(), stopping)
        assertEquals(listOf("s"), body.constStrings)
        assertTrue(body.news.isEmpty())
    }

    @Test
    fun `没有方法体的方法解码结果为空`() {
        val image = Image(IntArray(0), registers = 1, ins = 0)
        assertTrue(PanelAutoMapCode.decodeInsns(image.cls, image.method(codeOff = 0), format).isEmpty())
        assertTrue(PanelAutoMapCode.decodeBody(image.cls, image.method(codeOff = 0), format).fields.isEmpty())
    }
}

// ==== 来源：logic/PanelAutoMapDexTest.kt ====
/** 合成 dex 夹具：按 dex 格式排布各表、类数据与 code item，供解码与规则的 JVM 测试使用，不依赖真机 APK。 */
internal object PanelAutoMapDexFixture {
    const val STRING = "Ljava/lang/String;"
    const val OBJECT = "Ljava/lang/Object;"
    const val PARCEL = "Landroid/os/Parcel;"

    class Method(
        val name: String,
        val params: List<String>,
        val ret: String,
        val flags: Int,
        val registers: Int = 0,
        val ins: Int = 0,
        /** 方法体的 16-bit 指令单元；为空表示没有 code item。 */
        val insns: IntArray = IntArray(0),
    )

    /** staticFields / instanceFields 的元素为（类型描述符, 字段名）。 */
    class Clazz(
        val name: String,
        val superName: String?,
        val staticFields: List<Pair<String, String>> = emptyList(),
        val instanceFields: List<Pair<String, String>> = emptyList(),
        val directMethods: List<Method> = emptyList(),
        val virtualMethods: List<Method> = emptyList(),
    )

    private data class MethodId(val owner: String, val name: String, val params: List<String>, val ret: String)

    /** 追加式缓冲，支持按偏移回写表头与表项。 */
    private class Buf {
        var data = ByteArray(4096)
        var size = 0

        fun u8(v: Int) {
            if (size + 1 > data.size) data = data.copyOf(data.size * 2)
            data[size++] = v.toByte()
        }

        fun u16(v: Int) { u8(v); u8(v ushr 8) }

        fun u32(v: Int) { u8(v); u8(v ushr 8); u8(v ushr 16); u8(v ushr 24) }

        fun uleb(v: Int) {
            var rest = v
            while (true) {
                val low = rest and 0x7f
                rest = rest ushr 7
                u8(if (rest == 0) low else low or 0x80)
                if (rest == 0) break
            }
        }

        fun u32At(at: Int, v: Int) {
            for (i in 0 until 4) data[at + i] = (v ushr (8 * i)).toByte()
        }

        fun align4() { while (size % 4 != 0) u8(0) }
    }

    class Builder {
        private val strings = mutableListOf("")
        private val types = mutableListOf<String>()
        private val protos = mutableListOf<List<String>>()
        private val fieldIds = mutableListOf<Triple<String, String, String>>()
        private val methodIds = mutableListOf<MethodId>()
        val classes = mutableListOf<Clazz>()

        private fun <T> intern(list: MutableList<T>, item: T): Int {
            val hit = list.indexOf(item)
            if (hit >= 0) return hit
            list.add(item)
            return list.size - 1
        }

        private fun typeIdx(descriptor: String): Int = types.indexOf(descriptor)

        private fun stringIdx(value: String): Int = strings.indexOf(value)

        private fun protoIdx(ret: String, params: List<String>): Int = protos.indexOf(listOf(ret) + params)

        private fun fieldIdx(owner: String, type: String, name: String): Int = fieldIds.indexOf(Triple(owner, type, name))

        private fun methodIdx(owner: String, method: Method): Int = methodIds.indexOf(MethodId(owner, method.name, method.params, method.ret))

        fun build(): ByteArray {
            // 先登记全部字符串、类型、原型、字段与方法，各表的下标由此确定。
            for (c in classes) {
                intern(types, c.name)
                c.superName?.let { intern(types, it) }
                (c.staticFields + c.instanceFields).forEach { (type, name) ->
                    intern(types, type)
                    intern(strings, name)
                    intern(fieldIds, Triple(c.name, type, name))
                }
                (c.directMethods + c.virtualMethods).forEach { m ->
                    intern(strings, m.name)
                    intern(types, m.ret)
                    m.params.forEach { intern(types, it) }
                    intern(protos, listOf(m.ret) + m.params)
                    intern(methodIds, MethodId(c.name, m.name, m.params, m.ret))
                }
            }
            // 类型表经字符串下标引用描述符，描述符本身也要登记为字符串。
            types.forEach { intern(strings, it) }
            val buf = Buf()
            "dex\n035\u0000".toByteArray().forEach { buf.u8(it.toInt()) }
            repeat(112 - 8) { buf.u8(0) }
            val stringOff = IntArray(strings.size)
            strings.forEachIndexed { i, s ->
                stringOff[i] = buf.size
                val bytes = s.toByteArray(Charsets.UTF_8)
                buf.uleb(bytes.size)
                bytes.forEach { buf.u8(it.toInt()) }
                buf.u8(0)
            }
            buf.u32At(56, strings.size)
            buf.u32At(60, buf.size)
            stringOff.forEach { buf.u32(it) }
            buf.u32At(64, types.size)
            buf.u32At(68, buf.size)
            types.forEach { buf.u32(stringIdx(it)) }
            buf.u32At(72, protos.size)
            val protoIdsOff = buf.size
            buf.u32At(76, protoIdsOff)
            repeat(protos.size * 12) { buf.u8(0) }
            protos.forEachIndexed { i, proto ->
                buf.u32At(protoIdsOff + i * 12 + 4, typeIdx(proto[0]))
                if (proto.size > 1) {
                    buf.u32At(protoIdsOff + i * 12 + 8, buf.size)
                    buf.u32(proto.size - 1)
                    proto.drop(1).forEach { buf.u16(typeIdx(it)) }
                }
            }
            buf.u32At(80, fieldIds.size)
            buf.u32At(84, buf.size)
            fieldIds.forEach { (owner, type, name) -> buf.u16(typeIdx(owner)); buf.u16(typeIdx(type)); buf.u32(stringIdx(name)) }
            buf.u32At(88, methodIds.size)
            buf.u32At(92, buf.size)
            methodIds.forEach { buf.u16(typeIdx(it.owner)); buf.u16(protoIdx(it.ret, it.params)); buf.u32(stringIdx(it.name)) }
            buf.u32At(96, classes.size)
            val classDefsOff = buf.size
            buf.u32At(100, classDefsOff)
            repeat(classes.size * 32) { buf.u8(0) }
            val codeRefs = mutableListOf<Pair<Int, Method>>()
            classes.forEachIndexed { i, c ->
                val def = classDefsOff + i * 32
                buf.u32At(def, typeIdx(c.name))
                buf.u32At(def + 8, c.superName?.let { typeIdx(it) } ?: -1)
                buf.u32At(def + 24, buf.size)
                buf.uleb(c.staticFields.size)
                buf.uleb(c.instanceFields.size)
                buf.uleb(c.directMethods.size)
                buf.uleb(c.virtualMethods.size)
                for (fields in listOf(c.staticFields, c.instanceFields)) {
                    var prev = 0
                    for ((type, name) in fields) {
                        val idx = fieldIdx(c.name, type, name)
                        buf.uleb(idx - prev)
                        prev = idx
                        buf.uleb(0x1)
                    }
                }
                for (methods in listOf(c.directMethods, c.virtualMethods)) {
                    var prev = 0
                    for (m in methods) {
                        val idx = methodIdx(c.name, m)
                        buf.uleb(idx - prev)
                        prev = idx
                        buf.uleb(m.flags)
                        if (m.insns.isEmpty()) {
                            buf.uleb(0)
                        } else {
                            // code 偏移先占 3 字节 uleb，code item 排好后回写。
                            codeRefs += buf.size to m
                            repeat(3) { buf.u8(0) }
                        }
                    }
                }
            }
            for ((at, m) in codeRefs) {
                buf.align4()
                val off = buf.size
                buf.data[at] = ((off and 0x7f) or 0x80).toByte()
                buf.data[at + 1] = (((off ushr 7) and 0x7f) or 0x80).toByte()
                buf.data[at + 2] = (off ushr 14).toByte()
                buf.u16(m.registers)
                buf.u16(m.ins)
                buf.u16(0)
                buf.u16(0)
                buf.u32(0)
                buf.u32(m.insns.size)
                m.insns.forEach { buf.u16(it) }
                if (m.insns.size % 2 == 1) buf.u16(0)
            }
            return buf.data.copyOf(buf.size)
        }
    }
}

class PanelAutoMapDexTest {
    private val s = PanelAutoMapDexFixture.STRING
    private val o = PanelAutoMapDexFixture.OBJECT
    private val parcel = PanelAutoMapDexFixture.PARCEL

    private fun reason(block: () -> Unit): String {
        try {
            block()
        } catch (caught: AutoMapException) {
            return caught.reason
        }
        throw AssertionError("expected AutoMapException")
    }

    private fun entryDex(): ByteArray =
        PanelAutoMapDexFixture.Builder().apply {
            classes += PanelAutoMapDexFixture.Clazz(
                "Ltest/Entry;",
                "Ltest/Base;",
                staticFields = listOf(o to "INSTANCE"),
                instanceFields = listOf(s to "mPkg", "I" to "mType"),
                directMethods = listOf(
                    PanelAutoMapDexFixture.Method("<init>", listOf(s), "V", flags = 0x10002, registers = 4, ins = 2, insns = intArrayOf(0x0000)),
                    PanelAutoMapDexFixture.Method("<clinit>", emptyList(), "V", flags = 0x10008),
                ),
                virtualMethods = listOf(
                    PanelAutoMapDexFixture.Method("getPkg", emptyList(), s, flags = 0x1, registers = 2, ins = 1, insns = intArrayOf(0x0054, 0x0000)),
                    PanelAutoMapDexFixture.Method("later", emptyList(), o, flags = 0x401),
                ),
            )
        }.build()

    private fun u32At(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8) or
            ((bytes[at + 2].toInt() and 0xff) shl 16) or ((bytes[at + 3].toInt() and 0xff) shl 24)

    private fun u32(bytes: ByteArray, at: Int, v: Int) {
        for (i in 0 until 4) bytes[at + i] = (v ushr (8 * i)).toByte()
    }

    private fun u16(bytes: ByteArray, at: Int, v: Int) {
        bytes[at] = v.toByte()
        bytes[at + 1] = (v ushr 8).toByte()
    }

    @Test
    fun `解出类定义并在访问类数据时取得字段与方法表`() {
        val classes = PanelAutoMapDex.parse(entryDex())
        assertEquals(1, classes.size)
        val entry = classes[0]
        assertEquals("Ltest/Entry;", entry.name)
        assertEquals("Ltest/Base;", entry.superName)
        val data = entry.data()!!
        assertEquals(listOf("INSTANCE", "mPkg", "mType"), data.fields.map { it.name })
        assertEquals(listOf(true, false, false), data.fields.map { it.isStatic })
        assertEquals(listOf(o, s, "I"), data.fields.map { it.type })
        assertEquals(listOf("<init>", "<clinit>", "getPkg", "later"), data.methods.map { it.name })
        assertEquals(listOf(false, true, false, false), data.methods.map { it.isStatic })
        assertEquals(listOf(s), data.methods[0].params)
        assertEquals("V", data.methods[0].ret)
        assertTrue(data.methods[0].codeOff > 0)
        assertEquals(0L, data.methods[1].codeOff)
        assertFalse(data.methods[2].isAbstract)
        assertTrue(data.methods[3].isAbstract)
    }

    @Test
    fun `没有父类的类定义父类名为空`() {
        val dex = PanelAutoMapDexFixture.Builder().apply {
            classes += PanelAutoMapDexFixture.Clazz("Ltest/Root;", null)
        }.build()
        val root = PanelAutoMapDex.parse(dex).single()
        assertNull(root.superName)
        assertEquals(0, root.data()!!.fields.size)
        assertEquals(0, root.data()!!.methods.size)
    }

    @Test
    fun `文件过短或魔数不符时按原因码结束`() {
        assertEquals("BAD_DEX", reason { PanelAutoMapDex.parse(ByteArray(111)) })
        val badMagic = entryDex().also { it[3] = 'x'.code.toByte() }
        assertEquals("BAD_MAGIC", reason { PanelAutoMapDex.parse(badMagic) })
    }

    @Test
    fun `表偏移或下标越界时以对应表的原因码结束`() {
        val base = entryDex()
        assertEquals("BAD_STRINGS", reason { PanelAutoMapDex.parse(base.copyOf().also { u32(it, 60, 0x7ffffff0) }) })
        assertEquals("BAD_STRING_OFF", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 60) + 4, 0x7fffffff) })
        })
        assertEquals("BAD_TYPE", reason { PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 68), 99) }) })
        assertEquals("BAD_PROTO_RET", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 76) + 4, 99) })
        })
        assertEquals("BAD_FIELD", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u16(it, u32At(it, 84) + 2, 99) })
        })
        assertEquals("BAD_METHOD", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u16(it, u32At(it, 92) + 2, 99) })
        })
        assertEquals("BAD_CLASS_DEF", reason { PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100), 9) }) })
        assertEquals("BAD_SUPER", reason { PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100) + 8, 9) }) })
        assertEquals("BAD_CLASS_DATA", reason {
            PanelAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100) + 24, base.size + 8) })[0].data()
        })
    }

    @Test
    fun `游标按 LEB128 解码并在越界或溢出时结束`() {
        assertEquals(624485, PanelDexCursor(byteArrayOf(0xe5.toByte(), 0x8e.toByte(), 0x26), 0, 3).uleb())
        assertEquals(0, PanelDexCursor(byteArrayOf(0), 0, 1).uleb())
        assertEquals(1, PanelDexCursor(byteArrayOf(0x01), 0, 1).uleb())
        assertEquals("BAD_DEX", reason { PanelDexCursor(byteArrayOf(0x01), 0, 0).uleb() })
        assertEquals("BAD_ULEB", reason { PanelDexCursor(byteArrayOf(0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()), 0, 5).uleb() })
    }
}

// ==== 来源：logic/PanelAutoMapRulesTest.kt ====
class PanelAutoMapRulesTest {
    private val s = "Ljava/lang/String;"
    private val format =
        PanelAutoMapDexFormat(IntArray(256) { 1 }, s, "Ljava/lang/Object;", setOf("Ljava/util/List;", "Ljava/util/ArrayList;"))
    private val emptyDex =
        PanelDex(ByteArray(0), arrayOf(), arrayOf(), IntArray(0), IntArray(0), IntArray(0), IntArray(0), arrayOf(), IntArray(0), IntArray(0), IntArray(0))

    private fun cls(name: String, superName: String? = null): PanelDexClass = PanelDexClass(name, superName, emptyDex, 0)

    private fun ctor(params: List<String>, codeOff: Long = 1): PanelDexMethodInfo =
        PanelDexMethodInfo("<init>", params, "V", isStatic = false, flags = 0x10002, codeOff = codeOff)

    private fun iput(reg: Int, name: String): PanelDexInsn =
        PanelDexInsn(0x59, dst = reg, field = PanelDexFieldRef("Ltest/Entry;", s, name))

    @Test
    fun `描述符换算为类名`() {
        assertNull(PanelAutoMapRules.classNameOf(null))
        assertEquals("foo.bar.Baz", PanelAutoMapRules.classNameOf("Lfoo/bar/Baz;"))
        assertEquals("java.util.Map\$Entry", PanelAutoMapRules.classNameOf("Ljava/util/Map\$Entry;"))
        assertEquals("I", PanelAutoMapRules.classNameOf("I"))
        assertEquals("a.b", PanelAutoMapRules.classNameOf("a/b"))
        // 长度不足 3 的描述符不按对象描述符处理。
        assertEquals("L;", PanelAutoMapRules.classNameOf("L;"))
    }

    @Test
    fun `集合类型按已知描述符与包名后缀识别`() {
        val known = listOf("Ljava/util/List;", "Ljava/util/ArrayList;", "Ljava/util/concurrent/CopyOnWriteArrayList;", "Landroid/util/SparseArray;", "Ljava/util/concurrent/Queue;")
        val unknown = listOf("Ljava/util/Map;", s, "I", "Landroid/util/Pair;", "Ljava/io/List;")
        known.forEach { assertTrue(it, PanelAutoMapRules.isCollectionType(it, format)) }
        unknown.forEach { assertFalse(it, PanelAutoMapRules.isCollectionType(it, format)) }
    }

    @Test
    fun `构造方法与类初始化方法都识别为构造`() {
        assertTrue(PanelAutoMapRules.isCtor("<init>"))
        assertTrue(PanelAutoMapRules.isCtor("<clinit>"))
        assertFalse(PanelAutoMapRules.isCtor("init"))
    }

    @Test
    fun `EntryBean 五参构造按参数集合识别而不要求顺序`() {
        val modern = PanelDexMethodInfo("<init>", listOf("I", s, s, "I", s), "V", false, 0x10002, 1)
        val legacy = PanelDexMethodInfo("<init>", listOf(s, s, "Z", s, "I"), "V", false, 0x10002, 1)
        val other = PanelDexMethodInfo("<init>", listOf(s, s, s, "Z", "Z"), "V", false, 0x10002, 1)
        assertTrue(PanelAutoMapRules.hasEntryBeanCtorShape(modern, format))
        assertTrue(PanelAutoMapRules.hasEntryBeanCtorShape(legacy, format))
        assertFalse(PanelAutoMapRules.hasEntryBeanCtorShape(other, format))
        assertFalse(PanelAutoMapRules.hasEntryBeanCtorShape(ctor(listOf(s, s, s, "I")), format))
        assertFalse(PanelAutoMapRules.hasEntryBeanCtorShape(PanelDexMethodInfo("make", listOf("I", s, s, "I", s), s, false, 0x1, 1), format))
    }

    @Test
    fun `构造参数语义由写入字段的寄存器来源推出`() {
        val params = listOf(s, s, "I", "I", s)
        val origins = mapOf(0 to -1, 1 to 0, 2 to 1, 3 to 2, 4 to 3, 5 to 4)
        val insns = listOf(
            iput(1, "mPkg"),
            iput(2, "mActivity"),
            iput(3, "mType"),
            // 经 move 转手后的寄存器仍能追溯到参数。
            PanelDexInsn(0x01, dst = 6, srcReg = 4),
            iput(6, "mMutiUserId"),
            iput(5, "mAlias"),
        )
        val result =
            PanelAutoMapRules.entryCtorParams(
                entryMethods = listOf(ctor(params)),
                entryFields = fields,
                format = format,
                readParamOrigins = { origins },
                readHierarchyNames = { setOf("Ltest/Entry;") },
                readInsns = { insns },
            )
        assertEquals(listOf("pkg", "activity", "type", "mutiUserId", "alias"), result)
    }

    @Test
    fun `ColorOS 15 的分身构造以 isCloned 为主语义`() {
        val params = listOf(s, "I", "Z", s, s)
        val origins = mapOf(0 to -1, 1 to 0, 2 to 1, 3 to 2, 4 to 3, 5 to 4)
        val insns = listOf(iput(2, "mType"), iput(3, "mIsCloned"), iput(4, "mPkg"), iput(5, "mActivity"))
        val legacyFields =
            linkedMapOf(
                "alias" to "mAlias",
                "isCloned" to "mIsCloned",
                "pkg" to "mPkg",
                "activity" to "mActivity",
                "type" to "mType",
                "isZoomCloneEnable" to "mIsCloned",
            )
        val result =
            PanelAutoMapRules.entryCtorParams(
                entryMethods = listOf(ctor(params)),
                entryFields = legacyFields,
                format = format,
                readParamOrigins = { origins },
                readHierarchyNames = { setOf("Ltest/Entry;") },
                readInsns = { insns },
            )
        assertEquals(listOf("alias", "type", "isCloned", "pkg", "activity"), result)
    }

    @Test
    fun `参数语义不完整或候选不唯一时不产出`() {
        val params = listOf(s, s, "I", "I", s)
        val origins = mapOf(0 to -1, 1 to 0, 2 to 1, 3 to 2, 4 to 3, 5 to 4)
        // 缺少 mutiUserId 的写入：对应参数没有语义。
        val incomplete = listOf(iput(1, "mPkg"), iput(2, "mActivity"), iput(3, "mType"))
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(listOf(ctor(params)), fields, format, { origins }, { setOf("Ltest/Entry;") }, { incomplete }),
        )
        // 字段不属于 EntryBean 的继承链：写入不计入。
        val outside = listOf(PanelDexInsn(0x59, dst = 1, field = PanelDexFieldRef("Ltest/Other;", s, "mPkg")))
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(listOf(ctor(params)), fields, format, { origins }, { setOf("Ltest/Entry;") }, { outside }),
        )
        var decoded = 0
        val two = listOf(ctor(params), ctor(params.reversed()))
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(two, fields, format, { origins }, { setOf("Ltest/Entry;") }, { decoded++; emptyList() }),
        )
        // 候选不唯一或没有方法体时不读取指令流。
        assertEquals(0, decoded)
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(listOf(ctor(params, codeOff = 0)), fields, format, { origins }, { setOf("Ltest/Entry;") }, { decoded++; emptyList() }),
        )
        assertEquals(0, decoded)
        assertEquals(
            emptyList<String>(),
            PanelAutoMapRules.entryCtorParams(listOf(ctor(params)), emptyMap(), format, { origins }, { setOf("Ltest/Entry;") }, { decoded++; emptyList() }),
        )
        assertEquals(0, decoded)
    }

    private fun find(params: List<String>, codeOff: Long = 1): PanelDexMethodInfo =
        PanelDexMethodInfo("find", params, "Ltest/Entry;", isStatic = false, flags = 0x1, codeOff = codeOff)

    @Test
    fun `查找方法的两个 String 参数按与 EntryBean 字段的比较推出`() {
        val origins = mapOf(1 to 0, 2 to 1, 3 to 2)
        val equals = PanelDexMethodRef("Ltest/Entry;", "equals", listOf(s, s), "Z")
        val insns = listOf(
            PanelDexInsn(0x54, dst = 5, srcReg = 0, field = PanelDexFieldRef("Ltest/Entry;", s, "mPkg")),
            PanelDexInsn(0x6e, ref = equals, argRegs = listOf(5, 1)),
            PanelDexInsn(0x54, dst = 6, srcReg = 0, field = PanelDexFieldRef("Ltest/Entry;", s, "mActivity")),
            PanelDexInsn(0x6e, ref = equals, argRegs = listOf(6, 2)),
        )
        val result =
            PanelAutoMapRules.launcherParams(
                m = find(listOf(s, s, "I")),
                entryFields = fields,
                format = format,
                entryHierarchy = { listOf(cls("Ltest/Entry;")) },
                methods = { emptyList() },
                body = { _, _ -> PanelDexBody() },
                readParamOrigins = { origins },
                readInsns = { insns },
            )
        assertEquals(listOf("pkg", "activity", "userId"), result)
    }

    @Test
    fun `经访问方法取得的字段值同样用于比对且布尔参数记为 isCloned`() {
        val origins = mapOf(1 to 0, 2 to 1, 3 to 2)
        val entry = cls("Ltest/Entry;", "Ltest/Base;")
        val getter = PanelDexMethodInfo("getPkg", emptyList(), s, isStatic = false, flags = 0x1, codeOff = 1)
        val readsPkg =
            PanelDexBody(fields = listOf(PanelDexFieldAccess(read = true, isStatic = false, owner = "Ltest/Entry;", name = "mPkg", type = s)))
        val equals = PanelDexMethodRef("Ltest/Entry;", "equals", listOf(s, s), "Z")
        val insns = listOf(
            PanelDexInsn(0x6e, ref = PanelDexMethodRef("Ltest/Entry;", "getPkg", emptyList(), s), argRegs = listOf(0)),
            PanelDexInsn(0x0c, dst = 4),
            PanelDexInsn(0x6e, ref = equals, argRegs = listOf(4, 2)),
            PanelDexInsn(0x54, dst = 6, srcReg = 0, field = PanelDexFieldRef("Ltest/Entry;", s, "mActivity")),
            PanelDexInsn(0x6e, ref = equals, argRegs = listOf(6, 1)),
        )
        val result =
            PanelAutoMapRules.launcherParams(
                m = find(listOf(s, s, "Z")),
                entryFields = fields,
                format = format,
                entryHierarchy = { listOf(entry, cls("Ltest/Base;")) },
                methods = { c -> if (c === entry) listOf(getter) else emptyList() },
                body = { _, _ -> readsPkg },
                readParamOrigins = { origins },
                readInsns = { insns },
            )
        assertEquals(listOf("activity", "pkg", "isCloned"), result)
    }

    @Test
    fun `查找方法参数形状不符或语义推不全时不产出且不读取方法体`() {
        var reads = 0
        val none = { reads++; emptyList<PanelDexInsn>() }
        val hierarchy = { reads++; emptyList<PanelDexClass>() }
        fun run(m: PanelDexMethodInfo?, entryFields: Map<String, String> = fields): List<String> =
            PanelAutoMapRules.launcherParams(
                m = m,
                entryFields = entryFields,
                format = format,
                entryHierarchy = hierarchy,
                methods = { emptyList() },
                body = { _, _ -> PanelDexBody() },
                readParamOrigins = { emptyMap() },
                readInsns = none,
            )
        assertEquals(emptyList<String>(), run(null).also { assertEquals(0, reads) })
        assertEquals(emptyList<String>(), run(find(listOf(s, s, s))).also { assertEquals(0, reads) })
        assertEquals(emptyList<String>(), run(find(listOf(s, s, "I")), emptyMap()).also { assertEquals(0, reads) })
        assertEquals(emptyList<String>(), run(find(listOf(s, s, "I")), mapOf("pkg" to "mPkg")).also { assertEquals(0, reads) })
        // 形状相符但参数来源表为空：只读取继承链，不读取指令流，结果为空。
        assertEquals(emptyList<String>(), run(find(listOf(s, s, "I")), fields).also { assertEquals(1, reads) })
    }

    private val fields =
        linkedMapOf(
            "alias" to "mAlias",
            "label" to "mLabel",
            "pkg" to "mPkg",
            "activity" to "mActivity",
            "type" to "mType",
            "mutiUserId" to "mMutiUserId",
        )
}

// ==== 来源：logic/PanelEntryLaunchPolicyTest.kt ====
class PanelEntryLaunchPolicyTest {
    @Test
    fun detectsLegacyEntryLayoutStructurally() {
        assertTrue(
            PanelEntryLaunchPolicy.usesLegacyEntryLayout(
                mapOf(
                    "alias" to "mAlias",
                    "pkg" to "mPkg",
                    "activity" to "mActivity",
                    "isCloned" to "mIsCloned",
                ),
            ),
        )
        assertFalse(
            PanelEntryLaunchPolicy.usesLegacyEntryLayout(
                mapOf(
                    "alias" to "a",
                    "pkg" to "p",
                    "activity" to "q",
                    "mutiUserId" to "A",
                ),
            ),
        )
        assertFalse(PanelEntryLaunchPolicy.usesLegacyEntryLayout(emptyMap()))
    }

    @Test
    fun legacyAppsLaunchSelfButToolsClonesAndModernStayHost() {
        assertTrue(PanelEntryLaunchPolicy.shouldLaunchSelf(true, isTool = false, isClone = false, hasEntry = true))
        assertFalse(PanelEntryLaunchPolicy.shouldLaunchSelf(true, isTool = true, isClone = false, hasEntry = true))
        assertFalse(PanelEntryLaunchPolicy.shouldLaunchSelf(true, isTool = false, isClone = true, hasEntry = true))
        assertFalse(PanelEntryLaunchPolicy.shouldLaunchSelf(true, isTool = false, isClone = false, hasEntry = false))
        assertFalse(PanelEntryLaunchPolicy.shouldLaunchSelf(false, isTool = false, isClone = false, hasEntry = true))
    }
}

// ==== 来源：logic/PanelFavoriteEntryPolicyTest.kt ====
class PanelFavoriteEntryPolicyTest {

    private fun spec(
        alias: String,
        type: Int? = 2,
        clone: Boolean = false,
        mutiUserId: Int = 0,
        pkg: String? = null,
        activity: String? = null,
    ) = FavoriteItemSpec(alias, type, clone, mutiUserId, pkg, activity)

    @Test
    fun parsesRealFavoriteXmlFragment() {
        val xml = """
            <item type="0" alias="screenshot">截屏</item>
            <item type="2" alias="com.tencent.mm#com.tencent.mm.ui.LauncherUI">微信</item>
            <item type="2" clone="true" muti_user_id="999" pkg="com.tencent.mm" act="com.tencent.mm.ui.LauncherUI" alias="com.tencent.mm#com.tencent.mm.ui.LauncherUI#999">com.tencent.mm</item>
        """.trimIndent()
        val specs = PanelFavoriteEntryPolicy.parseUserXml(xml)
        assertEquals(3, specs.size)

        val tool = specs[0]
        assertEquals("screenshot", tool.alias)
        assertEquals(0, tool.type)
        assertFalse(tool.clone)
        val toolTarget = PanelFavoriteEntryPolicy.resolve(tool)
        assertNotNull(toolTarget)
        assertTrue(toolTarget!!.isTool)

        val host = specs[1]
        assertEquals("com.tencent.mm#com.tencent.mm.ui.LauncherUI", host.alias)
        val hostTarget = PanelFavoriteEntryPolicy.resolve(host)!!
        assertFalse(hostTarget.isTool)
        assertEquals("com.tencent.mm", hostTarget.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", hostTarget.activity)
        assertEquals(0, hostTarget.userId)
        assertFalse(hostTarget.requestedClone)

        val clone = specs[2]
        assertTrue(clone.clone)
        assertEquals(999, clone.mutiUserId)
        assertEquals("com.tencent.mm", clone.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", clone.activity)
        val cloneTarget = PanelFavoriteEntryPolicy.resolve(clone)!!
        assertFalse(cloneTarget.isTool)
        assertEquals("com.tencent.mm", cloneTarget.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", cloneTarget.activity)
        assertEquals(999, cloneTarget.userId)
        assertTrue(cloneTarget.requestedClone)
        assertEquals(
            "com.tencent.mm#com.tencent.mm.ui.LauncherUI#999",
            PanelFavoriteEntryPolicy.canonicalAlias(
                cloneTarget.pkg!!,
                cloneTarget.activity,
                cloneTarget.userId,
            ),
        )
    }

    @Test
    fun filtersUnsupportedTypeAndEmptyAlias() {
        val xml = """
            <item type="1" alias="com.example.one#A"/>
            <item type="3" alias="com.example.three#A"/>
            <item type="2" alias="com.example.two#A"/>
            <item type="0" alias="tool"/>
            <item alias="com.example.untyped#A"/>
            <item type="2" alias=""></item>
        """.trimIndent()
        val specs = PanelFavoriteEntryPolicy.parseUserXml(xml)
        assertEquals(
            listOf("com.example.two#A", "tool", "com.example.untyped#A"),
            specs.map { it.alias },
        )
    }

    @Test
    fun parsesQuotesWhitespaceEntitiesAndSelfClosing() {
        val xml = """
            <item   alias = 'com.example.app#com.example.app.Main' type = '2' />
            <item type="2" clone='true' muti_user_id='999'
                  pkg='com.example&#46;app' act='com.example.app.Main'
                  alias="com.example.app#com.example.app.Main#999"/>
            <item type="2" pkg="com.example.app" act="com.example.Act&amp;More" alias="com.example.app#com.example.Act&amp;More" />
        """.trimIndent()
        val specs = PanelFavoriteEntryPolicy.parseUserXml(xml)
        assertEquals(3, specs.size)
        assertEquals("com.example.app#com.example.app.Main", specs[0].alias)
        assertEquals("com.example.app", specs[1].pkg)
        assertEquals("com.example.app.Main", specs[1].activity)
        assertEquals(999, specs[1].mutiUserId)
        assertTrue(specs[1].clone)
        assertEquals("com.example.Act&More", specs[2].activity)
        assertEquals("com.example.app#com.example.Act&More", specs[2].alias)
    }

    @Test
    fun supportsCompatibleAttributeNames() {
        val xml = """
            <item type="2" isClone="true" userId="999" package="com.tencent.mm"
                  activity="com.tencent.mm.ui.LauncherUI" alias="com.tencent.mm#999" />
        """.trimIndent()
        val item = PanelFavoriteEntryPolicy.parseUserXml(xml).single()
        assertTrue(item.clone)
        assertEquals(999, item.mutiUserId)
        assertEquals("com.tencent.mm", item.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", item.activity)

        val target = PanelFavoriteEntryPolicy.resolve(item)!!
        assertEquals(999, target.userId)
        assertEquals("com.tencent.mm", target.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", target.activity)
        assertTrue(target.requestedClone)
    }

    @Test
    fun fallsBackToItemTextWhenAliasMissing() {
        val xml = """
            <item type="2" clone="true" muti_user_id="999" pkg="com.tencent.mm" act="com.tencent.mm.ui.LauncherUI">
                com.tencent.mm
            </item>
            <item type="2">
                not an alias
            </item>
        """.trimIndent()
        val specs = PanelFavoriteEntryPolicy.parseUserXml(xml)
        assertEquals(1, specs.size)
        assertEquals("com.tencent.mm", specs[0].alias)
        val target = PanelFavoriteEntryPolicy.resolve(specs[0])!!
        assertEquals(999, target.userId)
        assertEquals("com.tencent.mm", target.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", target.activity)
    }

    @Test
    fun parsesNativeThreeSegmentAlias() {
        val parsed = PanelFavoriteEntryPolicy.parseAlias("com.tencent.mm#com.tencent.mm.ui.LauncherUI#999")
        assertEquals("com.tencent.mm", parsed.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", parsed.activity)
        assertEquals(999, parsed.userId)
        assertTrue(parsed.hasSeparator)

        val target = PanelFavoriteEntryPolicy.resolve(
            spec("com.tencent.mm#com.tencent.mm.ui.LauncherUI#999"),
        )!!
        assertEquals("com.tencent.mm", target.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", target.activity)
        assertEquals(999, target.userId)
        assertTrue(target.requestedClone)
    }

    @Test
    fun parsesLegacyPackageUserIdAliasWithAndWithoutActAttribute() {
        val parsed = PanelFavoriteEntryPolicy.parseAlias("com.tencent.mm#999")
        assertEquals("com.tencent.mm", parsed.pkg)
        assertNull(parsed.activity)
        assertEquals(999, parsed.userId)
        assertTrue(parsed.hasSeparator)

        val withoutAct = PanelFavoriteEntryPolicy.resolve(spec("com.tencent.mm#999"))!!
        assertEquals("com.tencent.mm", withoutAct.pkg)
        assertNull(withoutAct.activity)
        assertEquals(999, withoutAct.userId)
        assertTrue(withoutAct.requestedClone)

        val withAct = PanelFavoriteEntryPolicy.resolve(
            spec(
                "com.tencent.mm#999",
                clone = true,
                mutiUserId = 999,
                pkg = "com.tencent.mm",
                activity = "com.tencent.mm.ui.LauncherUI",
            ),
        )!!
        assertEquals("com.tencent.mm", withAct.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", withAct.activity)
        assertEquals(999, withAct.userId)
        assertTrue(withAct.requestedClone)
    }

    @Test
    fun parsesPackageUserIdActivityOrderAlias() {
        val parsed = PanelFavoriteEntryPolicy.parseAlias("com.tencent.mm#999#com.tencent.mm.ui.LauncherUI")
        assertEquals("com.tencent.mm", parsed.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", parsed.activity)
        assertEquals(999, parsed.userId)

        val target = PanelFavoriteEntryPolicy.resolve(
            spec("com.tencent.mm#999#com.tencent.mm.ui.LauncherUI"),
        )!!
        assertEquals("com.tencent.mm", target.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", target.activity)
        assertEquals(999, target.userId)
        assertTrue(target.requestedClone)
    }

    @Test
    fun attributesTakePriorityOverAliasParts() {
        val target = PanelFavoriteEntryPolicy.resolve(
            spec(
                "com.alias.pkg#com.alias.pkg.Main#888",
                clone = false,
                mutiUserId = 999,
                pkg = "com.spec.pkg",
                activity = "com.spec.Act",
            ),
        )!!
        assertEquals("com.spec.pkg", target.pkg)
        assertEquals("com.spec.Act", target.activity)
        assertEquals(999, target.userId)
        assertTrue(target.requestedClone)
        assertFalse(target.isTool)

        val fallbackPkg = PanelFavoriteEntryPolicy.resolve(
            spec(
                "com.alias.pkg#com.alias.pkg.Main",
                pkg = "null",
                activity = "",
            ),
        )!!
        assertEquals("com.alias.pkg", fallbackPkg.pkg)
        assertEquals("com.alias.pkg.Main", fallbackPkg.activity)
        assertEquals(0, fallbackPkg.userId)
        assertFalse(fallbackPkg.requestedClone)
    }

    @Test
    fun mainApplicationTargetIsNotClone() {
        val target = PanelFavoriteEntryPolicy.resolve(
            spec("com.tencent.mm#com.tencent.mm.ui.LauncherUI"),
        )!!
        assertFalse(target.isTool)
        assertEquals("com.tencent.mm", target.pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", target.activity)
        assertEquals(0, target.userId)
        assertFalse(target.requestedClone)
        assertEquals(
            "com.tencent.mm#com.tencent.mm.ui.LauncherUI",
            PanelFavoriteEntryPolicy.canonicalAlias("com.tencent.mm", "com.tencent.mm.ui.LauncherUI", 0),
        )
    }

    @Test
    fun toolsStayTools() {
        val explicitTool = PanelFavoriteEntryPolicy.resolve(spec("screenshot", type = 0))!!
        assertTrue(explicitTool.isTool)
        assertEquals("screenshot", explicitTool.alias)
        assertEquals(0, explicitTool.userId)
        assertFalse(explicitTool.requestedClone)

        val untypedTool = PanelFavoriteEntryPolicy.resolve(spec("screenshot", type = null))!!
        assertTrue(untypedTool.isTool)

        val typeZeroWithHash = PanelFavoriteEntryPolicy.resolve(spec("com.foo#999", type = 0))!!
        assertTrue(typeZeroWithHash.isTool)
        assertEquals(0, typeZeroWithHash.userId)
        assertFalse(typeZeroWithHash.requestedClone)
    }

    @Test
    fun canonicalAliasFormatsHostAndClone() {
        assertEquals(
            "com.example.app#com.example.app.Main",
            PanelFavoriteEntryPolicy.canonicalAlias("com.example.app", "com.example.app.Main", 0),
        )
        assertEquals(
            "com.example.app#com.example.app.Main#999",
            PanelFavoriteEntryPolicy.canonicalAlias("com.example.app", "com.example.app.Main", 999),
        )
        assertEquals(
            "com.example.app#999",
            PanelFavoriteEntryPolicy.canonicalAlias("com.example.app", null, 999),
        )
        assertEquals(
            "com.example.app#999",
            PanelFavoriteEntryPolicy.canonicalAlias("com.example.app", "", 999),
        )
    }

    @Test
    fun invalidUserIdsAndAliasesAreHandledSafely() {
        val invalidAttr = PanelFavoriteEntryPolicy.parseUserXml(
            """
            <item type="2" muti_user_id="abc" alias="com.tencent.mm#999" />
            <item type="2" muti_user_id="-5" alias="com.tencent.mm#999" />
            """.trimIndent(),
        )
        assertEquals(2, invalidAttr.size)
        assertEquals(0, invalidAttr[0].mutiUserId)
        assertEquals(0, invalidAttr[1].mutiUserId)
        // 非法/为 0 的显式属性不覆盖 alias 里可解析出的 userId。
        assertEquals(999, PanelFavoriteEntryPolicy.resolve(invalidAttr[0])!!.userId)

        val zero = PanelFavoriteEntryPolicy.parseAlias("com.tencent.mm#0")
        assertEquals(0, zero.userId)
        assertEquals("0", zero.activity)

        val nonNumeric = PanelFavoriteEntryPolicy.parseAlias("com.tencent.mm#abc")
        assertEquals(0, nonNumeric.userId)
        assertEquals("abc", nonNumeric.activity)

        val tooMany = PanelFavoriteEntryPolicy.parseAlias("com.tencent.mm#act#extra#999")
        assertEquals("com.tencent.mm", tooMany.pkg)
        assertEquals("act#extra", tooMany.activity)
        assertEquals(999, tooMany.userId)

        val swappedTooMany = PanelFavoriteEntryPolicy.parseAlias("com.tencent.mm#999#act#extra")
        assertEquals("com.tencent.mm", swappedTooMany.pkg)
        assertEquals("act#extra", swappedTooMany.activity)
        assertEquals(999, swappedTooMany.userId)

        // 纯数字的 userId 绝不能被当成 activity。
        val legacy = PanelFavoriteEntryPolicy.resolve(spec("com.tencent.mm#999"))!!
        assertNull(legacy.activity)

        // 取不到 pkg 的 type=2 返回 null。
        assertNull(PanelFavoriteEntryPolicy.resolve(spec("", type = 2)))
        assertNull(PanelFavoriteEntryPolicy.resolve(spec("#act", type = 2)))
        assertNull(PanelFavoriteEntryPolicy.resolve(spec("#act", type = 2, pkg = "null")))
    }

    @Test
    fun parsesColorOs15DefaultResourceItems() {
        // 15.5.7 的 coloros_ep_entry_user 资源（res/So.xml normal）形态：只有 type + 文本。
        val xml = """
            <resources version="1">
              <list type="normal">
                <item type="0">screen_shot</item>
                <item type="0">screen_record</item>
                <item type="2">com.coloros.calculator</item>
                <item type="2">com.android.calculator2</item>
                <item type="2">com.coloros.gallery3d</item>
              </list>
              <list type="light">
                <item type="0">screen_record</item>
                <item type="2">com.coloros.gallery3d</item>
              </list>
            </resources>
        """.trimIndent()
        val specs = PanelFavoriteEntryPolicy.parseUserXml(xml)
        assertEquals(
            listOf("screen_shot", "screen_record", "com.coloros.calculator", "com.android.calculator2", "com.coloros.gallery3d", "screen_record", "com.coloros.gallery3d"),
            specs.map { it.alias },
        )
        assertTrue(PanelFavoriteEntryPolicy.resolve(specs[0])!!.isTool)
        val app = PanelFavoriteEntryPolicy.resolve(specs[2])!!
        assertFalse(app.isTool)
        assertEquals("com.coloros.calculator", app.pkg)
        assertNull(app.activity)
        assertEquals(0, app.userId)
    }

    @Test
    fun selectsNormalListBeforeOthers() {
        val normal = listOf(spec("normal.app#A"))
        val light = listOf(spec("light.app#A"))
        assertEquals(
            normal,
            PanelFavoriteEntryPolicy.selectDefaultList(linkedMapOf("light" to light, "normal" to normal)),
        )
        assertEquals(
            light,
            PanelFavoriteEntryPolicy.selectDefaultList(linkedMapOf("exp" to emptyList(), "light" to light)),
        )
        assertNull(PanelFavoriteEntryPolicy.selectDefaultList(mapOf("normal" to emptyList())))
    }

    @Test
    fun mapsModulePinnedTargetsToFavoriteSpecs() {
        val specs = PanelFavoriteEntryPolicy.fromPinnedTargets(
            listOf(
                PinnedTarget.App("com.example.app", "com.example.app.Main"),
                PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "screen_shot", 0),
                PinnedTarget.Sidebar(PinnedTarget.Kind.AppEntry, "com.tencent.mm#com.tencent.mm.ui.LauncherUI", 0),
                PinnedTarget.Sidebar(PinnedTarget.Kind.CloneApp, "com.tencent.mm#com.tencent.mm.ui.LauncherUI", 999),
                PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "com.example.shortcut", 0),
            ),
        )
        assertEquals(4, specs.size)
        assertEquals("com.example.app#com.example.app.Main", specs[0].alias)
        assertEquals(2, specs[0].type)
        assertEquals("com.example.app", specs[0].pkg)
        assertEquals("com.example.app.Main", specs[0].activity)

        assertEquals("screen_shot", specs[1].alias)
        assertEquals(0, specs[1].type)
        assertTrue(PanelFavoriteEntryPolicy.resolve(specs[1])!!.isTool)

        assertEquals(2, specs[2].type)
        assertEquals(0, specs[2].mutiUserId)
        assertEquals("com.tencent.mm", specs[2].pkg)
        assertEquals("com.tencent.mm.ui.LauncherUI", specs[2].activity)

        assertEquals(2, specs[3].type)
        assertTrue(specs[3].clone)
        assertEquals(999, specs[3].mutiUserId)
        val cloneTarget = PanelFavoriteEntryPolicy.resolve(specs[3])!!
        assertEquals(999, cloneTarget.userId)
        assertTrue(cloneTarget.requestedClone)
    }

    @Test
    fun dedupeRecentSupportsOldAndNewCloneAliases() {
        val main = "com.tencent.mm#com.tencent.mm.ui.LauncherUI"
        val oldClone = "com.tencent.mm#999"
        val newClone = "com.tencent.mm#com.tencent.mm.ui.LauncherUI#999"

        // 新格式分身：去掉最近里同一个新格式分身，主应用与旧格式别名保持原语义。
        assertEquals(
            listOf(main, oldClone),
            PanelListPolicy.dedupeRecent(listOf(main, oldClone, newClone), listOf(newClone)),
        )
        // 旧格式分身：仍能按旧别名去重，新格式与主应用不受影响。
        assertEquals(
            listOf(main, newClone),
            PanelListPolicy.dedupeRecent(listOf(main, newClone, oldClone), listOf(oldClone)),
        )
        // 主应用与分身不互相误删。
        assertEquals(
            listOf(main, oldClone, newClone),
            PanelListPolicy.dedupeRecent(listOf(main, oldClone, newClone), listOf("com.other#A")),
        )
    }
}

// ==== 来源：logic/PanelListPolicyTest.kt ====
class PanelListPolicyTest {

    private val hidden = listOf("com.tencent.mm", "com.example.notes")

    @Test
    fun hiddenPackageIsFiltered() {
        assertTrue(PanelListPolicy.isHidden("com.tencent.mm", hidden))
    }

    @Test
    fun otherPackageIsKept() {
        assertFalse(PanelListPolicy.isHidden("com.tencent.mobileqq", hidden))
    }

    @Test
    fun nullPackageIsNeverHidden() {
        assertFalse(PanelListPolicy.isHidden(null, hidden))
    }

    @Test
    fun emptyHiddenListHidesNothing() {
        assertFalse(PanelListPolicy.isHidden("com.tencent.mm", emptyList()))
    }

    /** 最近里与收藏重复的条目要被去掉，其余原顺序保留。 */
    @Test
    fun recentDropsFavoriteDuplicates() {
        val recent = listOf("com.a/.A", "com.b/.B", "com.c/.C")
        val favorite = listOf("com.b/.B")
        assertEquals(listOf("com.a/.A", "com.c/.C"), PanelListPolicy.dedupeRecent(recent, favorite))
    }

    @Test
    fun recentKeepsOrderWhenNoOverlap() {
        val recent = listOf("com.a/.A", "com.b/.B")
        assertEquals(recent, PanelListPolicy.dedupeRecent(recent, listOf("com.z/.Z")))
    }

    @Test
    fun emptyFavoriteKeepsEverything() {
        val recent = listOf("com.a/.A")
        assertEquals(recent, PanelListPolicy.dedupeRecent(recent, emptyList()))
    }

    /** 分身与主应用别名不同，不能互相删掉。 */
    @Test
    fun cloneAndHostDoNotDedupeEachOther() {
        val recent = listOf("com.tencent.mm/.ui.LauncherUI", "com.tencent.mm#999")
        val favorite = listOf("com.tencent.mm#999")
        assertEquals(
            listOf("com.tencent.mm/.ui.LauncherUI"),
            PanelListPolicy.dedupeRecent(recent, favorite),
        )
    }

    @Test
    fun blankAliasIsDropped() {
        assertEquals(listOf("com.a/.A"), PanelListPolicy.dedupeRecent(listOf("", "com.a/.A"), listOf("x")))
    }
}

// ==== 来源：logic/SidebarAutoMapCodeTest.kt ====
/** 侧边栏入口解析的方法体解码。 */
class SidebarAutoMapCodeTest {
    private val format = SidebarAutoMapDexFixture.format()

    /** 按夹具声明一个类并解码，返回它的类定义。 */
    private fun parse(declare: SidebarAutoMapDexFixture.Builder.() -> Unit): SidebarDexClass {
        val dex = SidebarAutoMapDexFixture.Builder().apply { declare() }.build()
        return SidebarAutoMapDex.parse(dex).classDefs.single()
    }

    @Test
    fun `方法体解出字段访问、调用、实例化与字符串常量`() {
        val owner = "Ltest/Body;"
        val cls = parse {
            classes += Clazz(
                owner,
                OBJECT,
                staticFields = listOf(STRING to "S_FIELD"),
                instanceFields = listOf(STRING to "iField"),
                virtualMethods = listOf(
                    Method(
                        "run",
                        insns = intArrayOf(
                            0x54, field(owner, STRING, "iField"),
                            0x5b, field(owner, STRING, "iField"),
                            0x60, field(owner, STRING, "S_FIELD"),
                            0x69, field(owner, STRING, "S_FIELD"),
                            0x22, type("Ltest/New;"),
                            0x6e, method(LIST, Method("add", listOf(OBJECT), "Z")), 0,
                            0x71, method(owner, Method("helper", listOf(STRING), "V", STATIC or PUBLIC)), 0,
                            0x1a, str("short"),
                            0x1b, str("jumbo"), 0,
                        ),
                    ),
                    Method("helper", listOf(STRING), "V", STATIC or PUBLIC),
                ),
            )
        }
        val run = cls.data()!!.methods.first { it.name == "run" }
        val body = SidebarAutoMapCode.decodeBody(cls, run, format)
        assertEquals(
            listOf(false to true, false to false, true to true, true to false),
            body.fields.map { it.isStatic to it.read },
        )
        assertEquals(listOf("iField", "iField", "S_FIELD", "S_FIELD"), body.fields.map { it.name })
        assertEquals(listOf(owner, owner, owner, owner), body.fields.map { it.owner })
        assertEquals(listOf(STRING, STRING, STRING, STRING), body.fields.map { it.type })
        assertEquals(listOf("add" to LIST, "helper" to owner), body.calls.map { it.name to it.owner })
        assertEquals(listOf(listOf(OBJECT), listOf(STRING)), body.calls.map { it.params })
        assertEquals(listOf("Ltest/New;"), body.news)
        assertEquals(listOf("short", "jumbo"), body.constStrings)
        assertFalse(body.isEmpty)
    }

    @Test
    fun `payload 按自身结构跳过并在截断处停止`() {
        val owner = "Ltest/Payload;"
        val cls = parse {
            val a = str("a")
            val b = str("b")
            classes += Clazz(
                owner,
                OBJECT,
                virtualMethods = listOf(
                    Method(
                        "all",
                        insns = intArrayOf(
                            0x1a, a,
                            0x0100, 0x0001, 0, 0, 0, 0,
                            0x0200, 0x0001, 0, 0, 0, 0, 0, 0,
                            0x0300, 0x0004, 0x0001, 0x0000, 0, 0,
                            0x1a, b,
                        ),
                    ),
                    Method("truncated", insns = intArrayOf(0x1a, a, 0x0100)),
                ),
            )
        }
        val methods = cls.data()!!.methods
        fun body(name: String) = SidebarAutoMapCode.decodeBody(cls, methods.first { it.name == name }, format).constStrings
        // packed-switch、sparse-switch、fill-array-data 三种 payload 的数据单元不被当作指令读取。
        assertEquals(listOf("a", "b"), body("all"))
        assertEquals(listOf("a"), body("truncated"))
    }

    @Test
    fun `没有 code item 的方法返回空证据`() {
        val owner = "Ltest/Plain;"
        val cls = parse { classes += Clazz(owner, OBJECT, virtualMethods = listOf(Method("noop"))) }
        val body = SidebarAutoMapCode.decodeBody(cls, cls.data()!!.methods.single(), format)
        assertTrue(body.isEmpty)
    }

    @Test
    fun `只把 new-instance 记作实例化证据`() {
        val owner = "Ltest/Arrays;"
        val cls = parse {
            classes += Clazz(owner, OBJECT, virtualMethods = listOf(Method("make", insns = intArrayOf(0x23, type("Ltest/New;")))))
        }
        val body = SidebarAutoMapCode.decodeBody(cls, cls.data()!!.methods.single(), format)
        // 与「更多」面板的指令解码不同：new-array（0x23）不是实例化证据。
        assertTrue(body.news.isEmpty())
        assertTrue(body.isEmpty)
    }
}

// ==== 来源：logic/SidebarAutoMapDexTest.kt ====
/**
 * 合成 dex 夹具：按 dex 格式排布各表、类数据与 code item，供侧边栏入口解析的 JVM 测试使用，不依赖真机 APK。
 *
 * 指令单元里引用的字符串、类型、字段与方法下标经登记函数取得。类数据按表下标升序写出，
 * 提前登记成员不改变差值编码的非负性。
 */
internal object SidebarAutoMapDexFixture {
    const val STRING = "Ljava/lang/String;"
    const val OBJECT = "Ljava/lang/Object;"
    const val CONTEXT = "Landroid/content/Context;"
    const val PARCEL = "Landroid/os/Parcel;"
    const val INTENT = "Landroid/content/Intent;"
    const val LIST = "Ljava/util/List;"
    const val ITERATOR = "Ljava/util/Iterator;"

    /** 访问标志：与 dex 格式一致。 */
    const val PUBLIC = 0x1
    const val STATIC = 0x8
    const val ABSTRACT = 0x400
    const val CONSTRUCTOR = 0x10000

    class Method(
        val name: String,
        val params: List<String> = emptyList(),
        val ret: String = "V",
        val flags: Int = PUBLIC,
        /** 方法体的 16-bit 指令单元；为空表示没有 code item。 */
        val insns: IntArray = IntArray(0),
    )

    class Clazz(
        val name: String,
        val superName: String? = null,
        /** 元素为（类型描述符, 字段名）。 */
        val staticFields: List<Pair<String, String>> = emptyList(),
        val instanceFields: List<Pair<String, String>> = emptyList(),
        val directMethods: List<Method> = emptyList(),
        val virtualMethods: List<Method> = emptyList(),
    )

    private data class MethodId(val owner: String, val name: String, val params: List<String>, val ret: String)

    /** 追加式缓冲，支持按偏移回写表头与表项。 */
    private class Buf {
        var data = ByteArray(4096)
        var size = 0

        fun u8(v: Int) {
            if (size + 1 > data.size) data = data.copyOf(data.size * 2)
            data[size++] = v.toByte()
        }

        fun u16(v: Int) {
            u8(v)
            u8(v ushr 8)
        }

        fun u32(v: Int) {
            u8(v)
            u8(v ushr 8)
            u8(v ushr 16)
            u8(v ushr 24)
        }

        fun uleb(v: Int) {
            var rest = v
            while (true) {
                val low = rest and 0x7f
                rest = rest ushr 7
                u8(if (rest == 0) low else low or 0x80)
                if (rest == 0) break
            }
        }

        fun u32At(at: Int, v: Int) {
            for (i in 0 until 4) data[at + i] = (v ushr (8 * i)).toByte()
        }

        fun align4() {
            while (size % 4 != 0) u8(0)
        }
    }

    class Builder {
        private val strings = mutableListOf("")
        private val types = mutableListOf<String>()
        private val protos = mutableListOf<List<String>>()
        private val fieldIds = mutableListOf<Triple<String, String, String>>()
        private val methodIds = mutableListOf<MethodId>()
        val classes = mutableListOf<Clazz>()

        private fun <T> intern(list: MutableList<T>, item: T): Int {
            val hit = list.indexOf(item)
            if (hit >= 0) return hit
            list.add(item)
            return list.size - 1
        }

        /** 登记字符串并返回字符串表下标，供 const-string 指令引用。 */
        fun str(value: String): Int = intern(strings, value)

        /** 登记类型并返回类型表下标，供 new-instance 指令引用。 */
        fun type(descriptor: String): Int = intern(types, descriptor)

        /** 登记字段并返回字段表下标，供字段访问指令引用。 */
        fun field(owner: String, type: String, name: String): Int {
            intern(types, owner)
            intern(types, type)
            intern(strings, name)
            return intern(fieldIds, Triple(owner, type, name))
        }

        /** 登记方法并返回方法表下标，供调用指令引用。 */
        fun method(owner: String, m: Method): Int {
            intern(types, owner)
            intern(strings, m.name)
            intern(types, m.ret)
            m.params.forEach { intern(types, it) }
            intern(protos, listOf(m.ret) + m.params)
            return intern(methodIds, MethodId(owner, m.name, m.params, m.ret))
        }

        fun build(): ByteArray {
            // 先登记全部字符串、类型、原型、字段与方法，各表的下标由此确定。
            for (c in classes) {
                intern(types, c.name)
                c.superName?.let { intern(types, it) }
                (c.staticFields + c.instanceFields).forEach { (type, name) ->
                    intern(types, type)
                    intern(strings, name)
                    intern(fieldIds, Triple(c.name, type, name))
                }
                (c.directMethods + c.virtualMethods).forEach { m -> method(c.name, m) }
            }
            // 类型表经字符串下标引用描述符，描述符本身也要登记为字符串。
            types.forEach { intern(strings, it) }
            val buf = Buf()
            "dex\n035\u0000".toByteArray().forEach { buf.u8(it.toInt()) }
            repeat(112 - 8) { buf.u8(0) }
            val stringOff = IntArray(strings.size)
            strings.forEachIndexed { i, s ->
                stringOff[i] = buf.size
                val bytes = s.toByteArray(Charsets.UTF_8)
                buf.uleb(bytes.size)
                bytes.forEach { buf.u8(it.toInt()) }
                buf.u8(0)
            }
            buf.u32At(56, strings.size)
            buf.u32At(60, buf.size)
            stringOff.forEach { buf.u32(it) }
            buf.u32At(64, types.size)
            buf.u32At(68, buf.size)
            types.forEach { buf.u32(strings.indexOf(it)) }
            buf.u32At(72, protos.size)
            val protoIdsOff = buf.size
            buf.u32At(76, protoIdsOff)
            repeat(protos.size * 12) { buf.u8(0) }
            protos.forEachIndexed { i, proto ->
                buf.u32At(protoIdsOff + i * 12 + 4, types.indexOf(proto[0]))
                if (proto.size > 1) {
                    buf.u32At(protoIdsOff + i * 12 + 8, buf.size)
                    buf.u32(proto.size - 1)
                    proto.drop(1).forEach { buf.u16(types.indexOf(it)) }
                }
            }
            buf.u32At(80, fieldIds.size)
            buf.u32At(84, buf.size)
            fieldIds.forEach { (owner, type, name) ->
                buf.u16(types.indexOf(owner))
                buf.u16(types.indexOf(type))
                buf.u32(strings.indexOf(name))
            }
            buf.u32At(88, methodIds.size)
            buf.u32At(92, buf.size)
            methodIds.forEach { m ->
                buf.u16(types.indexOf(m.owner))
                buf.u16(protos.indexOf(listOf(m.ret) + m.params))
                buf.u32(strings.indexOf(m.name))
            }
            buf.u32At(96, classes.size)
            val classDefsOff = buf.size
            buf.u32At(100, classDefsOff)
            repeat(classes.size * 32) { buf.u8(0) }
            val codeRefs = mutableListOf<Pair<Int, Method>>()
            classes.forEachIndexed { i, c ->
                val def = classDefsOff + i * 32
                buf.u32At(def, types.indexOf(c.name))
                buf.u32At(def + 8, c.superName?.let { types.indexOf(it) } ?: -1)
                buf.u32At(def + 24, buf.size)
                buf.uleb(c.staticFields.size)
                buf.uleb(c.instanceFields.size)
                buf.uleb(c.directMethods.size)
                buf.uleb(c.virtualMethods.size)
                for (fields in listOf(c.staticFields, c.instanceFields)) {
                    var prev = 0
                    val indexes =
                        fields.map { (type, name) -> fieldIds.indexOf(Triple(c.name, type, name)) }.sorted()
                    for (idx in indexes) {
                        buf.uleb(idx - prev)
                        prev = idx
                        buf.uleb(PUBLIC)
                    }
                }
                for (methods in listOf(c.directMethods, c.virtualMethods)) {
                    var prev = 0
                    val ordered =
                        methods.map { m -> methodIds.indexOf(MethodId(c.name, m.name, m.params, m.ret)) to m }.sortedBy { it.first }
                    for ((idx, m) in ordered) {
                        buf.uleb(idx - prev)
                        prev = idx
                        buf.uleb(m.flags)
                        if (m.insns.isEmpty()) {
                            buf.uleb(0)
                        } else {
                            // code 偏移先占 3 字节 uleb，code item 排好后回写。
                            codeRefs += buf.size to m
                            repeat(3) { buf.u8(0) }
                        }
                    }
                }
            }
            for ((at, m) in codeRefs) {
                buf.align4()
                val off = buf.size
                buf.data[at] = ((off and 0x7f) or 0x80).toByte()
                buf.data[at + 1] = (((off ushr 7) and 0x7f) or 0x80).toByte()
                buf.data[at + 2] = (off ushr 14).toByte()
                buf.u16(0)
                buf.u16(0)
                buf.u16(0)
                buf.u16(0)
                buf.u32(0)
                buf.u32(m.insns.size)
                m.insns.forEach { buf.u16(it) }
                if (m.insns.size % 2 == 1) buf.u16(0)
            }
            return buf.data.copyOf(buf.size)
        }
    }

    /** 与入口对象相同的格式常量：测试不复制常量表，经共用常量表组装。 */
    fun format(): SidebarAutoMapDexFormat =
        SidebarAutoMapDexFormat(
            insnWidth = DexAutoMapConstants.INSN_WIDTH,
            stringDescriptor = DexAutoMapConstants.DESC_STRING,
            objectDescriptor = DexAutoMapConstants.DESC_OBJECT,
            contextDescriptor = DexAutoMapConstants.DESC_CONTEXT,
            collectionTypes = DexAutoMapConstants.COLLECTION_TYPES,
            parcelSemanticsFor = { types -> DexAutoMapConstants.parcelSchemaFor(types)?.semantics },
        )
}

/** 侧边栏入口解析的 dex 表解码与类数据解码。 */
class SidebarAutoMapDexTest {
    private val s = SidebarAutoMapDexFixture.STRING
    private val o = SidebarAutoMapDexFixture.OBJECT

    private fun reason(block: () -> Unit): String {
        try {
            block()
        } catch (caught: SidebarAutoMapDex.AutoMapException) {
            return caught.reason
        }
        throw AssertionError("expected AutoMapException")
    }

    private fun entryDex(): ByteArray =
        SidebarAutoMapDexFixture.Builder().apply {
            classes += SidebarAutoMapDexFixture.Clazz(
                "Ltest/Entry;",
                "Ltest/Base;",
                staticFields = listOf(o to "INSTANCE"),
                instanceFields = listOf(s to "mPkg", "I" to "mType"),
                directMethods = listOf(
                    SidebarAutoMapDexFixture.Method("<init>", listOf(s), "V", flags = 0x10002, insns = intArrayOf(0x0000)),
                    SidebarAutoMapDexFixture.Method("<clinit>", flags = 0x10008),
                ),
                virtualMethods = listOf(
                    SidebarAutoMapDexFixture.Method("getPkg", emptyList(), s, insns = intArrayOf(0x0054, 0x0000)),
                    SidebarAutoMapDexFixture.Method("later", emptyList(), o, flags = 0x401),
                ),
            )
        }.build()

    private fun u32At(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8) or
            ((bytes[at + 2].toInt() and 0xff) shl 16) or ((bytes[at + 3].toInt() and 0xff) shl 24)

    private fun u32(bytes: ByteArray, at: Int, v: Int) {
        for (i in 0 until 4) bytes[at + i] = (v ushr (8 * i)).toByte()
    }

    private fun u16(bytes: ByteArray, at: Int, v: Int) {
        bytes[at] = v.toByte()
        bytes[at + 1] = (v ushr 8).toByte()
    }

    @Test
    fun `解出类定义并在访问类数据时取得字段与方法表`() {
        val dex = SidebarAutoMapDex.parse(entryDex())
        assertEquals(listOf("Ltest/Entry;"), dex.classDefs.map { it.name })
        val entry = dex.classDefs[0]
        assertEquals("Ltest/Base;", entry.superName)
        val data = entry.data()!!
        assertEquals(listOf("INSTANCE", "mPkg", "mType"), data.fields.map { it.name })
        assertEquals(listOf(true, false, false), data.fields.map { it.isStatic })
        assertEquals(listOf(o, s, "I"), data.fields.map { it.type })
        assertEquals(listOf("<init>", "<clinit>", "getPkg", "later"), data.methods.map { it.name })
        assertEquals(listOf(false, true, false, false), data.methods.map { it.isStatic })
        assertEquals(listOf(s), data.methods[0].params)
        assertEquals("V", data.methods[0].ret)
        assertTrue(data.methods[0].codeOff > 0)
        assertEquals(0L, data.methods[1].codeOff)
        assertFalse(data.methods[2].isAbstract)
        assertTrue(data.methods[3].isAbstract)
        // 类数据只解码一次：再次访问返回同一份结果。
        assertSame(data, entry.data())
    }

    @Test
    fun `没有父类的类定义父类名为空且成员为空`() {
        val dex =
            SidebarAutoMapDexFixture.Builder().apply {
                classes += SidebarAutoMapDexFixture.Clazz("Ltest/Root;")
            }.build()
        val root = SidebarAutoMapDex.parse(dex).classDefs.single()
        assertNull(root.superName)
        assertEquals(0, root.data()!!.fields.size)
        assertEquals(0, root.data()!!.methods.size)
        assertTrue(SidebarAutoMapCode.decodeBody(root, SidebarDexMethodInfo("m", emptyList(), "V", false, 0, 0L), SidebarAutoMapDexFixture.format()).isEmpty)
    }

    @Test
    fun `文件过短或魔数不符时按原因码结束`() {
        assertEquals("BAD_DEX", reason { SidebarAutoMapDex.parse(ByteArray(111)) })
        val badMagic = entryDex().also { it[3] = 'x'.code.toByte() }
        assertEquals("BAD_MAGIC", reason { SidebarAutoMapDex.parse(badMagic) })
    }

    @Test
    fun `表偏移或下标越界时以对应表的原因码结束`() {
        val base = entryDex()
        assertEquals("BAD_STRINGS", reason { SidebarAutoMapDex.parse(base.copyOf().also { u32(it, 60, 0x7ffffff0) }) })
        assertEquals("BAD_STRING_OFF", reason {
            SidebarAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 60) + 4, 0x7fffffff) })
        })
        assertEquals("BAD_TYPE", reason { SidebarAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 68), 99) }) })
        assertEquals("BAD_PROTO_RET", reason {
            SidebarAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 76) + 4, 99) })
        })
        assertEquals("BAD_FIELD", reason {
            SidebarAutoMapDex.parse(base.copyOf().also { u16(it, u32At(it, 84) + 2, 99) })
        })
        assertEquals("BAD_METHOD", reason {
            SidebarAutoMapDex.parse(base.copyOf().also { u16(it, u32At(it, 92) + 2, 99) })
        })
        assertEquals("BAD_CLASS_DEF", reason { SidebarAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100), 9) }) })
        assertEquals("BAD_SUPER", reason { SidebarAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100) + 8, 9) }) })
    }

    @Test
    fun `类数据偏移越界时在首次访问类数据时结束`() {
        val base = entryDex()
        val dex = SidebarAutoMapDex.parse(base.copyOf().also { u32(it, u32At(it, 100) + 24, base.size + 8) })
        assertEquals("BAD_CLASS_DATA", reason { dex.classDefs[0].data() })
    }

    @Test
    fun `游标按 LEB128 解码并在越界或溢出时结束`() {
        assertEquals(624485, SidebarDexCursor(byteArrayOf(0xe5.toByte(), 0x8e.toByte(), 0x26), 0, 3).uleb())
        assertEquals(0, SidebarDexCursor(byteArrayOf(0), 0, 1).uleb())
        assertEquals(127, SidebarDexCursor(byteArrayOf(0x7f), 0, 1).uleb())
        assertEquals("BAD_DEX", reason { SidebarDexCursor(byteArrayOf(0x01), 0, 0).uleb() })
        assertEquals(
            "BAD_ULEB",
            reason {
                SidebarDexCursor(byteArrayOf(0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()), 0, 5).uleb()
            },
        )
    }

    @Test
    fun `解析失败的异常类名保持为 AutoMapException`() {
        // 类表为空时入口对象以 simpleName 作为失败原因码，类名变化会改变日志码。
        assertEquals("AutoMapException", SidebarAutoMapDex.AutoMapException::class.java.simpleName)
        assertEquals("DEX_TOO_LARGE", SidebarAutoMapDex.AutoMapException("DEX_TOO_LARGE").reason)
    }
}

// ==== 来源：logic/SidebarAutoMapStructureTest.kt ====
/**
 * 合成的侧边栏宿主 dex：按真机侧边栏的结构特征布置助手、代理、入口、工具、快捷方式与平台启动类，
 * 供结构推断与定位规则的 JVM 测试使用。
 */
internal object SidebarAutoMapFixture {
    const val HELPER = "Ltest/Helper;"
    const val ABS_PROXY = "Ltest/AbsProxy;"
    const val LAUNCHER_PROXY = "Ltest/LauncherProxy;"
    const val TOOL_PROXY = "Ltest/ToolProxy;"
    const val SHORTCUT_PROXY = "Ltest/ShortcutProxy;"
    const val ENTRY = "Ltest/EntryBean;"
    const val ITEM = "Ltest/ItemBean;"
    const val TOOL_HELPER = "Ltest/ToolHelper;"
    const val ABS_TOOL = "Ltest/AbsTool;"
    const val IDENTIFY_TOOL = "Ltest/Tool3;"
    const val SHORTCUT_HELPER = "Ltest/ShortcutHelper;"
    const val SHORTCUT = "Ltest/Shortcut;"
    const val APP = "Ltest/App;"
    const val PLATFORM = "Ltest/AppPlatform;"

    /** 每个工具类都覆盖的点击方法名，以及前三个工具类覆盖的长按方法名。 */
    const val HANDLE = "onClick"
    const val SECOND_HANDLE = "onLongClick"
    const val TOOL_COUNT = 8
    const val LONG_PRESS_TOOL_COUNT = 3

    /** 识屏工具的点击方法体里出现的协议串，与入口对象的常量一致。 */
    const val SCREEN_IDENTIFY_MARK = "full_screen_ocr"

    /**
     * 生成宿主 dex。
     *
     * [concretePreload] 为 false 时代理基类没有有体的预加载方法，覆盖回退到抽象方法的分支；
     * [launcherDelegates] 为 true 时目录代理的加载方法把集合写入委托给同类里的另一个方法，覆盖间接修改集合的分支；
     * [extraClasses] 在标准类之后追加类，用于构造命中不唯一的场景。
     */
    fun dex(
        concretePreload: Boolean = true,
        launcherDelegates: Boolean = false,
        extraClasses: SidebarAutoMapDexFixture.Builder.() -> Unit = {},
    ): ByteArray {
        val b = SidebarAutoMapDexFixture.Builder()
        fun m(
            name: String,
            params: List<String> = emptyList(),
            ret: String = "V",
            flags: Int = PUBLIC,
            insns: IntArray = IntArray(0),
        ) = Method(name, params, ret, flags, insns)
        // 调用指令（35c）占 3 个单元：方法下标之后还有一个寄存器单元，夹具一律补 0。
        val listAdd = b.method(LIST, Method("add", listOf(OBJECT), "Z"))
        val listClear = b.method(LIST, Method("clear", emptyList(), "V"))
        val listIterator = b.method(LIST, Method("iterator", emptyList(), ITERATOR))
        val items = b.field(ABS_PROXY, LIST, "items")
        b.classes += Clazz(OBJECT)
        b.classes += Clazz(APP, OBJECT, staticFields = listOf(CONTEXT to "sContext"))
        b.classes += Clazz(
            HELPER,
            OBJECT,
            staticFields = listOf(HELPER to "INSTANCE"),
            instanceFields = listOf(LIST to "proxies"),
            directMethods = listOf(
                m("<init>", flags = CONSTRUCTOR or PUBLIC, insns = intArrayOf(0)),
                m(
                    "getInstance",
                    ret = HELPER,
                    flags = STATIC or PUBLIC,
                    insns = intArrayOf(0x22, b.type(HELPER), 0x69, b.field(HELPER, HELPER, "INSTANCE")),
                ),
            ),
            virtualMethods = listOf(
                m("init", listOf(CONTEXT), insns = intArrayOf(0x60, b.field(APP, CONTEXT, "sContext"))),
                m("initProxies", insns = intArrayOf(0x54, b.field(HELPER, LIST, "proxies"), 0x6e, listAdd, 0)),
                m(
                    "register",
                    insns = intArrayOf(0x22, b.type(LAUNCHER_PROXY), 0x22, b.type(TOOL_PROXY), 0x22, b.type(SHORTCUT_PROXY)),
                ),
            ),
        )
        b.classes += Clazz(
            ABS_PROXY,
            OBJECT,
            instanceFields = listOf(LIST to "items"),
            virtualMethods = listOfNotNull(
                m("getItems", ret = LIST, insns = intArrayOf(0x54, items)),
                m("clear", insns = intArrayOf(0x54, items, 0x6e, listClear, 0)),
                m("dump", insns = intArrayOf(0x54, items, 0x6e, listIterator, 0)),
                if (concretePreload) m("preload", insns = intArrayOf(0x54, items, 0x6e, listAdd, 0)) else null,
                m("abstractLoad", flags = ABSTRACT or PUBLIC),
            ),
        )
        b.classes += Clazz(
            LAUNCHER_PROXY,
            ABS_PROXY,
            staticFields = listOf("Z" to "sLoaded"),
            virtualMethods = listOfNotNull(
                m("findOrClone", listOf(STRING, STRING, "I"), ENTRY, insns = intArrayOf(0)),
                m(
                    "load",
                    insns =
                        if (launcherDelegates) {
                            intArrayOf(0x54, items, 0x6b, b.field(LAUNCHER_PROXY, "Z", "sLoaded"), 0x70, b.method(LAUNCHER_PROXY, Method("fill")), 0)
                        } else {
                            intArrayOf(0x54, items, 0x6b, b.field(LAUNCHER_PROXY, "Z", "sLoaded"), 0x6e, listAdd, 0)
                        },
                ),
                if (launcherDelegates) m("fill", insns = intArrayOf(0x54, items, 0x6e, listAdd, 0)) else null,
            ),
        )
        b.classes += Clazz(
            TOOL_PROXY,
            ABS_PROXY,
            virtualMethods = listOf(m("getTool", listOf(STRING), ENTRY, insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            SHORTCUT_PROXY,
            ABS_PROXY,
            virtualMethods = listOf(m("loadShortcut", listOf(STRING, "Z"), ENTRY, insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            ENTRY,
            ITEM,
            instanceFields = DexAutoMapConstants.PARCEL_TYPES.mapIndexed { index, type -> type to ("f" + index) },
            virtualMethods = listOf(
                m(
                    "writeToParcel",
                    listOf(PARCEL, "I"),
                    insns = DexAutoMapConstants.PARCEL_TYPES
                        .mapIndexed { index, type -> listOf(0x54, b.field(ENTRY, type, "f" + index)) }
                        .flatten()
                        .toIntArray(),
                ),
            ),
        )
        b.classes += Clazz(ITEM, OBJECT)
        b.classes += Clazz(
            TOOL_HELPER,
            OBJECT,
            staticFields = listOf(TOOL_HELPER to "INSTANCE"),
            directMethods = listOf(
                m(
                    "getInstance",
                    ret = TOOL_HELPER,
                    flags = STATIC or PUBLIC,
                    insns = intArrayOf(0x60, b.field(TOOL_HELPER, TOOL_HELPER, "INSTANCE"), 0x22, b.type(TOOL_HELPER), 0x69, b.field(TOOL_HELPER, TOOL_HELPER, "INSTANCE")),
                ),
                m("peek", ret = TOOL_HELPER, flags = STATIC or PUBLIC, insns = intArrayOf(0x60, b.field(TOOL_HELPER, TOOL_HELPER, "INSTANCE"))),
            ),
            virtualMethods = listOf(m("getToolByAlias", listOf(STRING), ABS_TOOL, insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            ABS_TOOL,
            OBJECT,
            instanceFields = listOf(CONTEXT to "mContext"),
            virtualMethods = listOf(
                m(HANDLE, flags = ABSTRACT or PUBLIC),
                m(SECOND_HANDLE, flags = ABSTRACT or PUBLIC),
            ),
        )
        for (index in 0 until TOOL_COUNT) {
            val click = if (index == 3) intArrayOf(0x1a, b.str(SCREEN_IDENTIFY_MARK)) else intArrayOf(0)
            val longPress =
                if (index < LONG_PRESS_TOOL_COUNT) listOf(m(SECOND_HANDLE, insns = intArrayOf(0))) else emptyList()
            b.classes += Clazz("Ltest/Tool" + index + ";", ABS_TOOL, virtualMethods = listOf(m(HANDLE, insns = click)) + longPress)
        }
        b.classes += Clazz(
            SHORTCUT_HELPER,
            OBJECT,
            staticFields = listOf(SHORTCUT_HELPER to "INSTANCE"),
            virtualMethods = listOf(m("get", listOf(STRING), SHORTCUT, insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            SHORTCUT,
            OBJECT,
            instanceFields = listOf("[B" to "icon", INTENT to "intent"),
            virtualMethods = listOf(m("getIcon", ret = "[B", insns = intArrayOf(0))),
        )
        b.classes += Clazz(
            PLATFORM,
            OBJECT,
            directMethods = listOf(
                m(
                    "launch",
                    listOf(INTENT),
                    "V",
                    STATIC or PUBLIC,
                    intArrayOf(0x71, b.method("Ltest/Starter;", Method("start", listOf(INTENT), "V", STATIC or PUBLIC)), 0),
                ),
            ),
        )
        b.classes += Clazz("Ltest/Starter;", OBJECT, directMethods = listOf(m("start", listOf(INTENT), "V", STATIC or PUBLIC, intArrayOf(0))))
        b.extraClasses()
        return b.build()
    }
}

/** 侧边栏入口解析的结构推断。 */
class SidebarAutoMapStructureTest {
    private val format = SidebarAutoMapDexFixture.format()

    private fun classGraph(extraClasses: SidebarAutoMapDexFixture.Builder.() -> Unit = {}): LinkedHashMap<String, SidebarDexClass> {
        val classes = LinkedHashMap<String, SidebarDexClass>()
        SidebarAutoMapDex.parse(SidebarAutoMapFixture.dex(extraClasses = extraClasses)).classDefs.forEach { classes[it.name] = it }
        return classes
    }

    @Test
    fun `按结构证据定位助手、代理基类与入口类`() {
        val structure = SidebarAutoMapStructure.resolve(classGraph(), format)!!
        assertEquals(SidebarAutoMapFixture.HELPER, structure.helper.name)
        assertEquals(SidebarAutoMapFixture.ABS_PROXY, structure.dataProxy.name)
        val entry = structure.entry!!
        assertEquals(SidebarAutoMapFixture.ENTRY, entry.bean.name)
        assertEquals(SidebarAutoMapFixture.ITEM, entry.item!!.name)
        assertEquals(DexAutoMapConstants.PARCEL_SEMANTICS, entry.semantics)
        assertEquals(DexAutoMapConstants.PARCEL_TYPES, entry.reads.map { it.type })
        assertEquals(true, entry.reads.all { it.read && !it.isStatic })
    }

    @Test
    fun `三个目录代理按方法签名区分`() {
        val structure = SidebarAutoMapStructure.resolve(classGraph(), format)!!
        assertEquals(SidebarAutoMapFixture.TOOL_PROXY, structure.toolProxy!!.name)
        assertEquals(SidebarAutoMapFixture.LAUNCHER_PROXY, structure.launcherProxy!!.name)
        assertEquals(SidebarAutoMapFixture.SHORTCUT_PROXY, structure.shortcutProxy!!.name)
    }

    @Test
    fun `工具、快捷方式与平台启动入口各自唯一命中`() {
        val structure = SidebarAutoMapStructure.resolve(classGraph(), format)!!
        assertEquals(SidebarAutoMapFixture.TOOL_HELPER, structure.toolHelper!!.name)
        assertEquals(SidebarAutoMapFixture.ABS_TOOL, structure.absTool!!.name)
        assertEquals(SidebarAutoMapFixture.SHORTCUT_HELPER, structure.shortcutHelper!!.name)
        assertEquals(SidebarAutoMapFixture.SHORTCUT, structure.shortcut!!.name)
        assertEquals(SidebarAutoMapFixture.PLATFORM, structure.appPlatformClass)
        assertEquals("launch", structure.appPlatformLaunch)
        assertEquals(SidebarAutoMapFixture.APP, structure.appContextClass)
        assertEquals("sContext", structure.appContextField)
    }

    @Test
    fun `助手候选不唯一时不产出结构`() {
        val second = "Ltest/Helper2;"
        val structure = SidebarAutoMapStructure.resolve(
            classGraph {
                classes += Clazz(
                    second,
                    OBJECT,
                    staticFields = listOf(second to "INSTANCE"),
                    instanceFields = listOf(LIST to "proxies"),
                    virtualMethods = listOf(
                        Method("init", listOf(CONTEXT)),
                        Method("register", insns = intArrayOf(0x22, type(SidebarAutoMapFixture.LAUNCHER_PROXY), 0x22, type(SidebarAutoMapFixture.TOOL_PROXY))),
                    ),
                )
            },
            format,
        )
        // 取第一个命中会让反射调用指向错误的宿主成员，命中两个候选时整体不产出结构。
        assertNull(structure)
    }

    @Test
    fun `Parcel 字段类型序列没有已知语义时不识别入口`() {
        // 查表函数没有已知形态时入口类不成立，依赖入口类名的三个代理随之不产出。
        val noSchema =
            SidebarAutoMapDexFormat(
                format.insnWidth,
                format.stringDescriptor,
                format.objectDescriptor,
                format.contextDescriptor,
                format.collectionTypes,
                { null },
            )
        val structure = SidebarAutoMapStructure.resolve(classGraph(), noSchema)!!
        assertNull(structure.entry)
        assertNull(structure.toolProxy)
        assertNull(structure.launcherProxy)
        assertNull(structure.shortcutProxy)
        assertEquals(SidebarAutoMapFixture.HELPER, structure.helper.name)
    }

    @Test
    fun `集合类型、构造方法与继承链判断`() {
        val graph = classGraph {
            classes += Clazz("Ltest/CycleA;", "Ltest/CycleB;")
            classes += Clazz("Ltest/CycleB;", "Ltest/CycleA;")
        }
        val cycleA = graph["Ltest/CycleA;"]!!
        assertTrue(SidebarAutoMapStructure.isSubclass(graph[SidebarAutoMapFixture.LAUNCHER_PROXY]!!, SidebarAutoMapFixture.ABS_PROXY, graph))
        assertFalse(SidebarAutoMapStructure.isSubclass(cycleA, "Ltest/Absent;", graph))
        assertEquals(SidebarAutoMapFixture.LAUNCHER_PROXY, SidebarAutoMapStructure.findSuffix(graph, "LauncherProxy;")!!.name)
        assertNull(SidebarAutoMapStructure.findSuffix(graph, "/Absent;"))
        assertEquals(listOf(true, true, false, false, false), listOf("<init>", "<clinit>", "init", "getInstance", "").map { SidebarAutoMapStructure.isCtor(it) })
        val collectionTypes =
            listOf(
                DexAutoMapConstants.COLLECTION_TYPES,
                listOf("Ljava/util/ArrayList;", "Ljava/util/concurrent/CopyOnWriteArraySet;", "Landroid/util/ArraySet;"),
            ).flatten()
        assertTrue(collectionTypes.all { SidebarAutoMapStructure.isCollectionType(it, format) })
        assertEquals(
            listOf(false, false, false),
            listOf(STRING, OBJECT, "Ljava/util/Map;").map { SidebarAutoMapStructure.isCollectionType(it, format) },
        )
    }
}

// ==== 来源：logic/SidebarClientBindGateTest.kt ====
class SidebarClientBindGateTest {
    private var toggleReads = 0
    private var uidReads = 0

    private val toggleOn = { toggleReads++; 1 }
    private val uid = { uidReads++; 10234 }

    @Test
    fun `握手时用户不在前台直接放弃且不读取总开关`() {
        val result = SidebarClientBindGate.handshake(uid = 10234, userForeground = false, toggle = toggleOn)

        assertSame(Handshake.UserNotForeground, result)
        assertEquals(0, toggleReads)
    }

    @Test
    fun `握手时侧边栏身份未解析出来按已清理结束`() {
        val result = SidebarClientBindGate.handshake(uid = null, userForeground = true, toggle = toggleOn)

        assertEquals(Handshake.Unavailable(toggle = 1, uid = null), result)
    }

    @Test
    fun `握手时总开关关闭按已清理结束`() {
        val result = SidebarClientBindGate.handshake(uid = 10234, userForeground = true, toggle = { 0 })

        assertEquals(Handshake.Unavailable(toggle = 0, uid = 10234), result)
    }

    @Test
    fun `握手时总开关读取失败也按关闭处理`() {
        val result = SidebarClientBindGate.handshake(uid = 10234, userForeground = true, toggle = { -1 })

        assertEquals(Handshake.Unavailable(toggle = -1, uid = 10234), result)
    }

    @Test
    fun `握手时身份与总开关都满足才继续绑定`() {
        val result = SidebarClientBindGate.handshake(uid = 10234, userForeground = true, toggle = toggleOn)

        assertEquals(Handshake.Ready(10234), result)
        assertEquals(1, toggleReads)
    }

    @Test
    fun `常驻绑定在用户不在前台时不解析身份也不读取总开关`() {
        assertNull(SidebarClientBindGate.keepAlive(userForeground = false, uid = uid, toggle = toggleOn))

        assertEquals(0, uidReads)
        assertEquals(0, toggleReads)
    }

    @Test
    fun `常驻绑定在身份未解析出来时不读取总开关`() {
        val result = SidebarClientBindGate.keepAlive(userForeground = true, uid = { null }, toggle = toggleOn)

        assertNull(result)
        assertEquals(0, toggleReads)
    }

    @Test
    fun `常驻绑定在总开关关闭时不绑定`() {
        val result = SidebarClientBindGate.keepAlive(userForeground = true, uid = uid, toggle = { 0 })

        assertNull(result)
        assertEquals(1, uidReads)
    }

    @Test
    fun `常驻绑定在环境满足时返回侧边栏身份`() {
        val result = SidebarClientBindGate.keepAlive(userForeground = true, uid = uid, toggle = toggleOn)

        assertEquals(10234, result)
        assertEquals(1, uidReads)
        assertEquals(1, toggleReads)
    }

    @Test
    fun `未解析出身份时日志码的 uid 写占位值`() {
        assertEquals("SIDEBAR_PREP_SKIP_TOGGLE0_UID-1", SidebarClientBindGate.unavailableCode(toggle = 0, uid = null))
        assertEquals(
            "SIDEBAR_PREP_SKIP_TOGGLE-1_UID10234",
            SidebarClientBindGate.unavailableCode(toggle = -1, uid = 10234),
        )
    }
}

// ==== 来源：logic/SidebarClientNativeStampTest.kt ====
class SidebarClientNativeStampTest {
    @Test
    fun `指纹按系统版本、构建标识、侧边栏版本与更新时间组成`() {
        assertEquals(
            "34|TP1A.220905.001|10234|1700000000000",
            SidebarClientNativeStamp.compose(sdkInt = 34, display = "TP1A.220905.001", versionCode = 10_234L, lastUpdateTime = 1_700_000_000_000L),
        )
    }

    @Test
    fun `包信息取不到时版本与更新时间写 -1`() {
        assertEquals(
            "34|TP1A.220905.001|-1|-1",
            SidebarClientNativeStamp.compose(sdkInt = 34, display = "TP1A.220905.001", versionCode = null, lastUpdateTime = null),
        )
    }

    @Test
    fun `侧边栏版本或系统升级都会改变指纹`() {
        val before = SidebarClientNativeStamp.compose(sdkInt = 34, display = "build-a", versionCode = 1L, lastUpdateTime = 10L)

        org.junit.Assert.assertNotEquals(before, SidebarClientNativeStamp.compose(34, "build-a", 2L, 10L))
        org.junit.Assert.assertNotEquals(before, SidebarClientNativeStamp.compose(35, "build-a", 1L, 10L))
        org.junit.Assert.assertNotEquals(before, SidebarClientNativeStamp.compose(34, "build-b", 1L, 10L))
    }
}

// ==== 来源：logic/SidebarClientReplyRulesTest.kt ====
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

// ==== 来源：logic/SidebarClientRetryRulesTest.kt ====
class SidebarClientRetryRulesTest {
    private val prepareTimeoutMs = 700L
    private val overallDeadline = 8_000L
    private val policy = MorePanelRetryPolicy(maxAttempts = 3, minRemainingMs = 400L)

    @Test
    fun `首次失败后安排第一次重试`() {
        val retry = SidebarClientRetryRules.next(retries = 0, now = 1_000L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = policy)

        assertEquals(SidebarClientRetryRules.Retry(attempt = 1, deadline = 1_700L, delayMs = 120L), retry)
    }

    @Test
    fun `重试的截止时刻不超过总时限`() {
        val retry = SidebarClientRetryRules.next(retries = 1, now = 7_500L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = policy)

        assertEquals(SidebarClientRetryRules.Retry(attempt = 2, deadline = 8_000L, delayMs = 300L), retry)
    }

    @Test
    fun `重试次数耗尽后不再安排`() {
        assertNull(SidebarClientRetryRules.next(retries = 2, now = 1_000L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = policy))
    }

    @Test
    fun `总时限剩余不足时不再安排`() {
        assertNull(SidebarClientRetryRules.next(retries = 0, now = 7_700L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = policy))
    }

    @Test
    fun `原生已确认可用时沿用放宽后的重试次数`() {
        val confirmed = MorePanelRetryPolicy(maxAttempts = 5)

        val retry = SidebarClientRetryRules.next(retries = 2, now = 1_000L, overallDeadline = overallDeadline, prepareTimeoutMs = prepareTimeoutMs, policy = confirmed)

        assertEquals(SidebarClientRetryRules.Retry(attempt = 3, deadline = 1_700L, delayMs = 700L), retry)
    }

    @Test
    fun `重试日志码带序号与等待时长`() {
        assertEquals(
            "SIDEBAR_FALLBACK_RETRY_1_120ms",
            SidebarClientRetryRules.retryCode(SidebarClientRetryRules.Retry(attempt = 1, deadline = 1_700L, delayMs = 120L)),
        )
    }
}

// ==== 来源：logic/SidebarToolCatalogRulesTest.kt ====
/** 目录读取中的纯判断：代理归类、预加载方法名取舍与目录条目对象识别。 */
class SidebarToolCatalogRulesTest {
    private val launcher = "Lcom/sb/DataProxy\$Launcher;"
    private val tool = "Lcom/sb/DataProxy\$Tool;"
    private val shortcut = "Lcom/sb/DataProxy\$Shortcut;"

    @Test
    fun descriptorUsesStructureNotation() {
        assertEquals("Lfoo/bar/Baz;", descriptorOf("foo.bar.Baz"))
    }

    @Test
    fun onlyTheThreeCatalogProxiesAreRead() {
        assertTrue(isCatalogProxy("com.sb.DataProxy\$Launcher", launcher, tool, shortcut))
        assertTrue(isCatalogProxy("com.sb.DataProxy\$Tool", launcher, tool, shortcut))
        assertTrue(isCatalogProxy("com.sb.DataProxy\$Shortcut", launcher, tool, shortcut))

        assertFalse(isCatalogProxy("com.sb.DataProxy\$UserLayout", launcher, tool, shortcut))
        assertFalse(isCatalogProxy("com.sb.DataProxy\$Launcher", null, null, null))
    }

    @Test
    fun proxyKindTakesLauncherBeforeToolBeforeShortcut() {
        assertEquals(
            SidebarToolProxyKind.LAUNCHER,
            proxyKindOf("com.sb.DataProxy\$Launcher", launcher, tool, shortcut),
        )
        assertEquals(
            SidebarToolProxyKind.TOOL,
            proxyKindOf("com.sb.DataProxy\$Tool", launcher, tool, shortcut),
        )
        assertEquals(
            SidebarToolProxyKind.SHORTCUT,
            proxyKindOf("com.sb.DataProxy\$Shortcut", launcher, tool, shortcut),
        )
        assertNull(proxyKindOf("com.sb.DataProxy\$UserLayout", launcher, tool, shortcut))
        assertNull(proxyKindOf("com.sb.DataProxy\$Tool", null, null, null))

        // 描述符重复时先命中的类别生效：同一个类同时被解析为启动器与工具代理时按启动器处理。
        assertEquals(
            SidebarToolProxyKind.LAUNCHER,
            proxyKindOf("com.sb.DataProxy\$Tool", tool, tool, tool),
        )
        assertEquals(
            SidebarToolProxyKind.TOOL,
            proxyKindOf("com.sb.DataProxy\$Shortcut", null, shortcut, shortcut),
        )
    }

    @Test
    fun preloadNameSkipsDestructiveAndEmptyNames() {
        assertEquals("load", preloadNameOf("load", listOf("clear", "destroy")))
        assertEquals("load", preloadNameOf("load", emptyList()))

        assertNull(preloadNameOf("clear", listOf("clear", "destroy")))
        assertNull(preloadNameOf("destroy", listOf("clear", "destroy")))
        assertNull(preloadNameOf(null, listOf("clear")))
    }

    @Test
    fun entryBeanIsRecognizedByResolvedClassNameOnly() {
        assertTrue(isEntryBean("com.sb.EntryBean", "Lcom/sb/EntryBean;"))

        assertFalse(isEntryBean("com.sb.EntryBean", null))
        assertFalse(isEntryBean("com.sb.EntryBean\$Sub", "Lcom/sb/EntryBean;"))
    }
}

// ==== 来源：logic/SidebarToolEntryRulesTest.kt ====
/** 目录条目的类别判定与字段整理：读取顺序、短路条件、分身固定项与展示字段的上限。 */
class SidebarToolEntryRulesTest {
    private val fields = mapOf(
        "type" to "mType",
        "category" to "mCategory",
        "mutiUserId" to "mUserId",
        "isHidden" to "mHidden",
        "alias" to "mAlias",
        "pkg" to "mPkg",
        "label" to "mLabel",
        "iconRes" to "mIcon",
    )

    /** 按实际字段名给值的读值函数，同时记录读取顺序。 */
    private class Bean(val values: Map<String, Any?>) {
        val reads = ArrayList<String>()

        fun read(field: String): Any? {
            reads += field
            return values[field]
        }
    }

    private fun bean(vararg pairs: Pair<String, Any?>) = Bean(mapOf(*pairs))

    @Test
    fun kindsFollowNativeSidebarRules() {
        assertEquals(
            PinnedTarget.Kind.Tool,
            kindOf(type = 0, category = 0, cloned = false, entryUserId = 0, ownerUserId = 0),
        )
        assertEquals(
            PinnedTarget.Kind.Shortcut,
            kindOf(type = 1, category = LAUNCHER, cloned = false, entryUserId = 0, ownerUserId = 0),
        )
        assertEquals(
            PinnedTarget.Kind.AppEntry,
            kindOf(type = 2, category = LAUNCHER, cloned = false, entryUserId = 0, ownerUserId = 0),
        )
        assertEquals(
            PinnedTarget.Kind.CloneApp,
            kindOf(type = 2, category = 0, cloned = true, entryUserId = 12, ownerUserId = 0),
        )
        assertEquals(
            PinnedTarget.Kind.CloneApp,
            kindOf(type = 2, category = 0, cloned = true, entryUserId = MAX_USER_ID, ownerUserId = 0),
        )
    }

    @Test
    fun unmatchedCombinationsAreLeftOutOfCatalog() {
        val owner = 0
        assertNull(kindOf(type = 2, category = 0, cloned = false, entryUserId = 0, ownerUserId = owner))
        assertNull(kindOf(type = 3, category = LAUNCHER, cloned = false, entryUserId = 0, ownerUserId = owner))
        assertNull(kindOf(type = 0, category = 0, cloned = true, entryUserId = 12, ownerUserId = owner))
        assertNull(kindOf(type = 1, category = LAUNCHER, cloned = true, entryUserId = 12, ownerUserId = owner))
        assertNull(kindOf(type = 2, category = LAUNCHER, cloned = true, entryUserId = 12, ownerUserId = owner))
        assertNull(kindOf(type = 2, category = 0, cloned = true, entryUserId = 0, ownerUserId = owner))
        assertNull(kindOf(type = 2, category = 0, cloned = true, entryUserId = MAX_USER_ID + 1, ownerUserId = owner))
        assertNull(kindOf(type = 2, category = 0, cloned = true, entryUserId = 12, ownerUserId = 12))
    }

    @Test
    fun decodeDropsBeanBeforeAnyReadWhenARequiredFieldNameIsMissing() {
        val required = listOf("type", "category", "isHidden", "alias", "pkg", "label", "iconRes")
        for (missing in required) {
            val bean = bean(
                "mType" to 0,
                "mCategory" to 0,
                "mUserId" to 0,
                "mHidden" to false,
                "mAlias" to "a",
                "mPkg" to "p",
                "mLabel" to "l",
                "mIcon" to 7,
            )
            assertNull(missing, decode(fields - missing, ownerUserId = 0, bean::read))
            assertEquals(missing, emptyList<String>(), bean.reads)
        }
    }

    @Test
    fun decodeNeedsEitherMutiUserIdOrIsCloned() {
        assertNull(decode(fields - "mutiUserId" - "isCloned", ownerUserId = 0) { error("不应读取") })
    }

    @Test
    fun decodeReadsFieldsInOrderAndStopsAtHiddenEntry() {
        val bean = bean("mType" to 2, "mCategory" to 0, "mUserId" to 12, "mHidden" to true)

        assertNull(decode(fields, ownerUserId = 0, bean::read))

        assertEquals(listOf("mType", "mCategory", "mUserId", "mHidden"), bean.reads)
    }

    @Test
    fun decodeStopsWhenAValueIsMissingOrHasUnexpectedType() {
        val wrongType = bean("mType" to 1, "mCategory" to "x")
        assertNull(decode(fields, ownerUserId = 0, wrongType::read))
        assertEquals(listOf("mType", "mCategory"), wrongType.reads)

        val blankAlias = bean(
            "mType" to 1,
            "mCategory" to 0,
            "mUserId" to 0,
            "mHidden" to false,
            "mAlias" to "  ",
            "mPkg" to "p",
        )
        assertNull(decode(fields, ownerUserId = 0, blankAlias::read))
        assertEquals(listOf("mType", "mCategory", "mUserId", "mHidden", "mAlias"), blankAlias.reads)
    }

    @Test
    fun legacyLayoutReadsIsClonedInsteadOfMutiUserId() {
        val legacy = fields - "mutiUserId" + ("isCloned" to "mCloned")
        val cloned = bean("mType" to 2, "mCategory" to 0, "mCloned" to true, "mHidden" to false)

        // 旧布局不带用户 id，分身条目的用户 id 记为 0，不满足分身应用对用户 id 的要求。
        assertNull(decode(legacy, ownerUserId = 0, cloned::read))

        assertEquals(listOf("mType", "mCategory", "mCloned", "mHidden"), cloned.reads)

        val plain = bean(
            "mType" to 1,
            "mCategory" to 0,
            "mCloned" to false,
            "mHidden" to false,
            "mAlias" to "a",
            "mPkg" to "p",
            "mLabel" to "l",
            "mIcon" to 0,
        )

        val entry = decode(legacy, ownerUserId = 0, plain::read)!!

        assertEquals(PinnedTarget.Kind.Shortcut, entry.kind)
        assertEquals(0, entry.entryUserId)
        assertEquals(
            listOf("mType", "mCategory", "mCloned", "mHidden", "mAlias", "mPkg", "mLabel", "mIcon"),
            plain.reads,
        )
    }

    @Test
    fun cloneEntryTargetsItsOwnUserWithPackageAlias() {
        val bean = bean(
            "mType" to 2,
            "mCategory" to 0,
            "mUserId" to 12,
            "mHidden" to false,
            "mAlias" to "clone",
            "mPkg" to "com.demo",
            "mLabel" to "Demo",
            "mIcon" to 0,
        )

        val entry = decode(fields, ownerUserId = 0, bean::read)!!

        assertEquals(PinnedTarget.Kind.CloneApp, entry.kind)
        assertEquals(12, entry.entryUserId)
        assertEquals(PinnedTarget.Sidebar(PinnedTarget.Kind.CloneApp, "com.demo#12", 12), entry.pinned)
        assertEquals("clone", entry.alias)
        assertEquals("Demo", entry.title)
        assertEquals("com.demo", entry.pkg)
    }

    @Test
    fun cloneEntryOfCatalogOwnerIsDroppedBeforeAliasIsRead() {
        val bean = bean("mType" to 2, "mCategory" to 0, "mUserId" to 12, "mHidden" to false)

        assertNull(decode(fields, ownerUserId = 12, bean::read))

        assertEquals(listOf("mType", "mCategory", "mUserId", "mHidden"), bean.reads)
    }

    @Test
    fun plainEntryUsesOwnerUserAndFallsBackToAliasWhenLabelIsBlank() {
        val bean = bean(
            "mType" to 1,
            "mCategory" to 0,
            "mUserId" to 0,
            "mHidden" to false,
            "mAlias" to " note ",
            "mPkg" to null,
            "mLabel" to "  ",
            "mIcon" to null,
        )

        val entry = decode(fields, ownerUserId = 10, bean::read)!!

        assertEquals(PinnedTarget.Kind.Shortcut, entry.kind)
        assertEquals(PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, " note ", 10), entry.pinned)
        assertEquals(" note ", entry.title)
        assertEquals("", entry.packageName)
        assertEquals(0, entry.iconRes)
    }

    @Test
    fun titleAndPackageAreTruncatedToTheirLimits() {
        val text = "x".repeat(400)
        val bean = bean(
            "mType" to 1,
            "mCategory" to 0,
            "mUserId" to 0,
            "mHidden" to false,
            "mAlias" to "a",
            "mPkg" to text,
            "mLabel" to text,
            "mIcon" to 1,
        )

        val entry = decode(fields, ownerUserId = 0, bean::read)!!

        assertEquals(400, entry.packageName.length)
        assertEquals(160, entry.title.length)
        assertEquals(256, entry.pkg.length)
    }

    private companion object {
        const val LAUNCHER = SidebarToolEntryRules.LAUNCHER_SHORTCUT_CATEGORY
    }
}

// ==== 来源：logic/SidebarToolIconRulesTest.kt ====
/** 快捷方式图标解码前的判断：字节上限与采样比例。 */
class SidebarToolIconRulesTest {
    @Test
    fun onlyNonEmptyBytesUpToTheLimitAreDecoded() {
        assertFalse(isDecodableSize(0))
        assertTrue(isDecodableSize(1))
        assertTrue(isDecodableSize(MAX_ICON_BYTES))
        assertFalse(isDecodableSize(MAX_ICON_BYTES + 1))
        assertEquals(1_048_576, MAX_ICON_BYTES)
    }

    @Test
    fun sampleSizeHalvesUntilTheLongEdgeFits() {
        assertEquals(1, sampleSize(width = 192, height = 192, maxEdge = 192))
        assertEquals(1, sampleSize(width = 100, height = 0, maxEdge = 192))
        assertEquals(2, sampleSize(width = 193, height = 10, maxEdge = 192))
        assertEquals(8, sampleSize(width = 1000, height = 100, maxEdge = 192))
        assertEquals(32, sampleSize(width = 3840, height = 2160, maxEdge = 192))
    }
}

// ==== 来源：logic/SidebarToolLaunchRulesTest.kt ====
/** 冷启动兜底：候选包的整理顺序、排除规则，以及安装查询与启动调用只按需执行。 */
class SidebarToolLaunchRulesTest {
    @Test
    fun declaredPackagesKeepFirstSeenOrderAndDropBlankOrUnsupportedValues() {
        val candidates = LinkedHashSet<String>()
        candidates += "from.entry"

        addDeclaredPackages(candidates, " a ")
        addDeclaredPackages(candidates, " a ")
        addDeclaredPackages(candidates, "")
        addDeclaredPackages(candidates, "   ")
        addDeclaredPackages(candidates, arrayOf<Any>("b", "", 1))
        addDeclaredPackages(candidates, arrayOfNulls<String>(2))
        addDeclaredPackages(candidates, listOf("list"))
        addDeclaredPackages(candidates, 42)
        addDeclaredPackages(candidates, null)

        assertEquals(listOf("from.entry", " a ", "b"), candidates.toList())
    }

    @Test
    fun coldStartTriesCandidatesInOrderAndStopsAtFirstLaunch() {
        val checked = ArrayList<String>()
        val launched = ArrayList<String>()

        val result =
            coldStart(
                candidates = listOf(
                    KnownPackages.SIDEBAR,
                    "gone",
                    KnownPackages.MODULE,
                    "fails",
                    "ok",
                    "later",
                ),
                isInstalled = {
                    checked += it
                    it != "gone"
                },
                launch = {
                    launched += it
                    it == "ok"
                },
            )

        assertEquals("ok", result)
        assertEquals(listOf("gone", "fails", "ok"), checked)
        assertEquals(listOf("fails", "ok"), launched)
    }

    @Test
    fun coldStartReturnsNullWhenNoCandidateLaunches() {
        val launched = ArrayList<String>()

        val result =
            coldStart(
                candidates = listOf(KnownPackages.SIDEBAR, KnownPackages.MODULE, "fails"),
                isInstalled = { true },
                launch = {
                    launched += it
                    false
                },
            )

        assertNull(result)
        assertEquals(listOf("fails"), launched)
        assertNull(coldStart(emptyList(), isInstalled = { error("不应查询") }, launch = { error("不应启动") }))
    }
}

// ==== 来源：logic/SidebarToolUserIdsTest.kt ====
/** 用户编号换算与分身用户 id 的有效范围。 */
class SidebarToolUserIdsTest {
    @Test
    fun uidAndUserIdRoundTripWithinAUserSegment() {
        assertEquals(0, userIdOfUid(10_123))
        assertEquals(12, userIdOfUid(1_200_000))
        assertEquals(12, userIdOfUid(uidOfUserId(12) + 10_000))
        assertEquals(1_200_000, uidOfUserId(12))
    }

    @Test
    fun cloneUserIdStartsAboveTheMainUserAndEndsAtTheLimit() {
        assertFalse(isCloneUserId(0))
        assertFalse(isCloneUserId(-1))
        assertTrue(isCloneUserId(1))
        assertTrue(isCloneUserId(21_474))
        assertFalse(isCloneUserId(21_475))
    }
}
