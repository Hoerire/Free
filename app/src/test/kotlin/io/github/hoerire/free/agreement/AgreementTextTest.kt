package io.github.hoerire.free.agreement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 协议正文解析：空行分段、章节标题识别与空白清理。 */
class AgreementTextTest {
    @Test
    fun `按空行分段并识别章节标题`() {
        val raw =
            "\r\n开头说明第一段。\r\n\r\n## 一、章节标题\r\n\r\n正文第一段。\n\n正文第二段。\n"
        val blocks = AgreementText.parse(raw)
        assertEquals(4, blocks.size)
        assertFalse(blocks[0].heading)
        assertEquals("开头说明第一段。", blocks[0].text)
        assertTrue(blocks[1].heading)
        assertEquals("一、章节标题", blocks[1].text)
        assertFalse(blocks[2].heading)
        assertEquals("正文第一段。", blocks[2].text)
        assertEquals("正文第二段。", blocks[3].text)
    }

    @Test
    fun `只有空白的文本解析为空列表`() {
        assertTrue(AgreementText.parse("").isEmpty())
        assertTrue(AgreementText.parse(" \n\n\t\n").isEmpty())
    }

    @Test
    fun `普通段落中的井号不当作标题`() {
        val blocks = AgreementText.parse("# 不是二级标题\n正文")
        assertEquals(1, blocks.size)
        assertFalse(blocks[0].heading)
        assertEquals("# 不是二级标题\n正文", blocks[0].text)
    }
}
