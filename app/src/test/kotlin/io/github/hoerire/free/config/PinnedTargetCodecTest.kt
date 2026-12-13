package io.github.hoerire.free.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PinnedTargetCodecTest {
    private val mixedTargets = listOf(
        PinnedTarget.Sidebar(PinnedTarget.Kind.CloneApp, "com.example#com.example.Main#999", 0),
        PinnedTarget.Sidebar(PinnedTarget.Kind.AppEntry, "com.example#com.example.Note", 0),
        PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "capture", 0),
        PinnedTarget.App("com.example", "com.example.Main"),
        PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "com.example_记事|a/b#999", 10),
    )

    @Test
    fun `混合目标往返后顺序与别名里的分隔符都不丢`() {
        val encoded = PinnedTargetCodec.encodeList(mixedTargets)
        assertEquals(mixedTargets, PinnedTargetCodec.decodeList(encoded))
    }

    @Test
    fun `旧格式迁移会规范化等价写法并只保留七项`() {
        val legacy = buildString {
            append("com.example/.Main\n")
            append("invalid\n")
            append("com.example/com.example.Main\n")
            append((1..8).joinToString("\n") { "com.app$it/.Main" })
        }
        val migrated = PinnedTargetCodec.decodeLegacy(legacy)
        // 重复目标去重后仍占一格，余下按原顺序补满 7 格。
        assertEquals(7, migrated.size)
        assertEquals(PinnedTarget.App("com.example", "com.example.Main"), migrated.first())
        assertEquals(PinnedTarget.App("com.app6", "com.app6.Main"), migrated.last())
    }

    @Test
    fun `身份区分类型与用户并去重`() {
        val targets = listOf(
            PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "same", 10),
            PinnedTarget.Sidebar(PinnedTarget.Kind.CloneApp, "same", 0),
            PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "same", 0),
            PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "same", 0),
        )
        assertEquals(targets, PinnedTargetCodec.normalize(targets + targets))
    }

    @Test
    fun `畸形未知与非规范写法一律拒绝`() {
        val malformed = listOf(
            "T|-1|YQ",
            "T|0|",
            "T|00|YQ",
            "T|0|YQ==",
            "T|0|Cg",
            "S|0|***",
            "X|0|YQ",
            "A|bad pkg/.A",
            "A|com.example/",
            "A|com.example/.A/extra",
        )
        malformed.forEach { raw -> assertNull(raw, PinnedTargetCodec.decode(raw)) }
        val longAlias = PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "a".repeat(1_025), 0)
        assertNull(PinnedTargetCodec.decode(PinnedTargetCodec.encode(longAlias)))
        assertEquals(emptyList<PinnedTarget>(), PinnedTargetCodec.decodeList("A|com.example/.A\n".repeat(2_000)))
    }

    @Test
    fun `空列表与脏列表不会凭空补一个应用`() {
        assertEquals(emptyList<PinnedTarget>(), PinnedTargetCodec.decodeList(""))
        assertEquals(emptyList<PinnedTarget>(), PinnedTargetCodec.decodeList("unknown"))
    }
}
