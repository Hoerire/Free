package io.github.hoerire.free.logic

import io.github.hoerire.free.config.PinnedTarget
import io.github.hoerire.free.logic.sidebar.SidebarToolEntryRules.decode
import io.github.hoerire.free.logic.sidebar.SidebarToolEntryRules.kindOf
import io.github.hoerire.free.logic.sidebar.SidebarToolUserIds.MAX_USER_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.hoerire.free.logic.sidebar.SidebarToolEntryRules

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
