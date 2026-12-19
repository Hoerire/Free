package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.FavoriteItemSpec
import io.github.hoerire.free.logic.sidebar.PanelFavoriteEntryPolicy
import io.github.hoerire.free.logic.sidebar.PanelListPolicy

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
