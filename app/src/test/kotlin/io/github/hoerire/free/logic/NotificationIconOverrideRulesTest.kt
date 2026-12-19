package io.github.hoerire.free.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.hoerire.free.logic.icon.NotificationIconOverrideGlyphData
import io.github.hoerire.free.logic.icon.NotificationIconOverrideGlyph
import io.github.hoerire.free.logic.icon.NotificationIconOverrideSelection
import io.github.hoerire.free.logic.icon.NotificationIconOverrideRules
import io.github.hoerire.free.logic.icon.NotificationIconPackages

/** 通知图标字形的选择规则：候选顺序、未接来电与软件更新的元数据识别、按包名匹配。 */
class NotificationIconOverrideRulesTest {

    private val rules = NotificationIconOverrideRules

    private fun handDrawnGlyph(
        pkg: String?,
        category: String? = null,
        tag: String? = null,
        channel: String? = null,
    ): NotificationIconOverrideGlyph? =
        (rules.select(pkg, category, tag, channel) as? NotificationIconOverrideSelection.HandDrawn)?.glyph

    @Test
    fun missedCallIsSelectedBeforePackageTables() {
        // 未接来电排在候选顺序最前：包名已登记手绘或描摹字形时仍然返回听筒
        assertEquals(NotificationIconOverrideGlyph.PHONE, handDrawnGlyph("com.jingdong.app.mall", "missed_call"))
        assertEquals(NotificationIconOverrideGlyph.PHONE, handDrawnGlyph("com.android.mms", category = "missed_call"))
        assertEquals(NotificationIconOverrideGlyph.PHONE, handDrawnGlyph(null, "missed_call", null, null))
        // ColorOS 的未接来电通知靠 tag 与 channel 识别，字段不分大小写
        assertEquals(
            NotificationIconOverrideGlyph.PHONE,
            handDrawnGlyph("com.android.contacts", null, "MissedCallNotifierImplExt", null),
        )
        assertEquals(
            NotificationIconOverrideGlyph.PHONE,
            handDrawnGlyph(null, null, null, "contacts_missed_call_notification_channel_id"),
        )
    }

    @Test
    fun missedCallIsNotMatchedByUnrelatedMetadata() {
        // 普通的来电类字段不含 missed call 字样，不触发听筒字形
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, "call", "CallNotifier", "call_channel"))
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, "msg", "tag", "channel"))
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, null, null, null))
    }

    @Test
    fun handDrawnGlyphsMatchByPackageNameInRegistryOrder() {
        val expected =
            listOf(
                "com.android.mms" to NotificationIconOverrideGlyph.CHAT,
                "com.google.android.apps.messaging" to NotificationIconOverrideGlyph.CHAT,
                "com.oneplus.community" to NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY,
                "cn.ccspeed.hw" to NotificationIconOverrideGlyph.CC,
                "com.oppo.market" to NotificationIconOverrideGlyph.APP_STORE,
                "com.android.deskclock" to NotificationIconOverrideGlyph.CLOCK,
                "com.coloros.gallery3d" to NotificationIconOverrideGlyph.GALLERY,
                "com.taobao.taobao" to NotificationIconOverrideGlyph.TAOBAO,
                "com.baidu.netdisk" to NotificationIconOverrideGlyph.BAIDU_NETDISK,
                "com.oplus.weather" to NotificationIconOverrideGlyph.WEATHER,
                "com.coloros.securitypermission" to NotificationIconOverrideGlyph.SECURITY_PERMISSION,
            )
        for ((pkg, glyph) in expected) {
            assertEquals(pkg, glyph, handDrawnGlyph(pkg))
        }
        // 登记顺序即匹配顺序
        assertEquals(
            listOf(
                NotificationIconOverrideGlyph.CHAT,
                NotificationIconOverrideGlyph.ONEPLUS_COMMUNITY,
                NotificationIconOverrideGlyph.CC,
                NotificationIconOverrideGlyph.APP_STORE,
                NotificationIconOverrideGlyph.CLOCK,
                NotificationIconOverrideGlyph.GALLERY,
                NotificationIconOverrideGlyph.TAOBAO,
                NotificationIconOverrideGlyph.BAIDU_NETDISK,
                NotificationIconOverrideGlyph.WEATHER,
                NotificationIconOverrideGlyph.SECURITY_PERMISSION,
            ),
            NotificationIconOverrideRules.HAND_DRAWN_GLYPHS.map { it.second },
        )
    }

    @Test
    fun tracedGlyphsAreSelectedByPackageName() {
        for ((pkg, data) in NotificationIconOverrideGlyphData.TRACED_GLYPHS) {
            val selection = rules.select(pkg, null, null, null)
            assertTrue(pkg, selection is NotificationIconOverrideSelection.Traced)
            assertEquals(data, (selection as NotificationIconOverrideSelection.Traced).data)
        }
    }

    @Test
    fun softwareUpdateMatchesByPackageThenByMetadata() {
        for (pkg in listOf("com.oplus.ota", "com.oplus.romupdate", "com.oplus.cota")) {
            assertEquals(pkg, NotificationIconOverrideGlyph.SOFTWARE_UPDATE, handDrawnGlyph(pkg))
        }
        // 各机型 OTA 的 channel / tag / category 不统一，关键词不分大小写
        for (channel in listOf("software_update", "SoftwareUpdate", "OTA_UPDATE", "rom_update")) {
            assertEquals(channel, NotificationIconOverrideGlyph.SOFTWARE_UPDATE, handDrawnGlyph(null, channel = channel))
        }
        assertEquals(
            NotificationIconOverrideGlyph.SOFTWARE_UPDATE,
            handDrawnGlyph(null, category = "softwareupdate"),
        )
        assertEquals(NotificationIconOverrideGlyph.SOFTWARE_UPDATE, handDrawnGlyph(null, tag = "ROM_UPDATE"))
        // 只含 ota 或 update 的字段不算软件更新，否则 rotation 一类的字段会被误判
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, null, "rotation", null))
        assertEquals(NotificationIconOverrideSelection.None, rules.select(null, "update", null, null))
    }

    @Test
    fun packageTablesWinOverSoftwareUpdateMetadata() {
        // 手绘登记表与描摹数据表都排在软件更新的元数据识别之前
        val traced = rules.select("com.jingdong.app.mall", null, null, "ota_update")
        assertTrue(traced is NotificationIconOverrideSelection.Traced)
        assertEquals(
            NotificationIconOverrideGlyph.CC,
            handDrawnGlyph("cn.ccspeed.hw", channel = "ota_update"),
        )
    }

    @Test
    fun registryIsConsistentWithGlyphKindsAndTables() {
        val handDrawnPackages = NotificationIconOverrideRules.HAND_DRAWN_GLYPHS.flatMap { it.first }
        // 同一个包名只登记一次，重复登记时后一条永远不会命中
        assertEquals(handDrawnPackages.size, handDrawnPackages.toSet().size)
        // 未接来电与软件更新只按通知元数据识别，其余字形种类都必须在登记表里有一个构造函数
        val expectedGlyphs =
            NotificationIconOverrideGlyph.values()
                .filter { it != NotificationIconOverrideGlyph.PHONE && it != NotificationIconOverrideGlyph.SOFTWARE_UPDATE }
                .toSet()
        assertEquals(expectedGlyphs, NotificationIconOverrideRules.HAND_DRAWN_GLYPHS.map { it.second }.toSet())
        // 手绘登记表与描摹数据表的包名互不重叠，两表的先后顺序因此不影响结果
        for (pkg in NotificationIconOverrideGlyphData.TRACED_GLYPHS.keys) {
            assertFalse(pkg, pkg in handDrawnPackages)
        }
        // 按包名匹配与登记表一致：没有通知元数据时每个手绘包名都返回登记的字形
        for ((packages, glyph) in NotificationIconOverrideRules.HAND_DRAWN_GLYPHS) {
            for (pkg in packages) {
                assertEquals(pkg, glyph, handDrawnGlyph(pkg))
            }
        }
    }

    @Test
    fun packageOverrideFlagsFollowTheTables() {
        val traced = NotificationIconOverrideGlyphData.TRACED_GLYPHS.keys
        assertEquals(NotificationIconPackages.TRACED_PACKAGES, traced)
        val all = NotificationIconPackages.HAND_DRAWN_PACKAGES
        for (pkg in all) {
            assertTrue(pkg, rules.hasPackageOverride(pkg))
        }
        for (pkg in traced) {
            assertTrue(pkg, rules.isTracedGlyph(pkg))
        }
        for (pkg in all - traced) {
            assertFalse(pkg, rules.isTracedGlyph(pkg))
        }
        // 没有登记的包名（含空包名与 null）不命中任何字形表
        for (pkg in listOf(null, "", "com.sankuai.meituan", "com.larus.nova", "com.tencent.mm")) {
            assertFalse("unexpected override for " + pkg, rules.hasPackageOverride(pkg))
            assertFalse("unexpected traced glyph for " + pkg, rules.isTracedGlyph(pkg))
            assertEquals(NotificationIconOverrideSelection.None, rules.select(pkg, null, null, null))
        }
    }
}
