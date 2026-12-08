package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.TitleTextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话自动标题归一化测试，与 iOS 侧同规则的对照样例。
 */
class TitleTextNormalizerTest {

    @Test
    fun `纯标题原样保留`() {
        assertEquals("黄金走势分析", TitleTextNormalizer.normalize("黄金走势分析"))
    }

    @Test
    fun `剥离标签前缀和引号`() {
        assertEquals("黄金走势分析", TitleTextNormalizer.normalize("标题：黄金走势分析"))
        assertEquals("黄金走势分析", TitleTextNormalizer.normalize("\"黄金走势分析\""))
    }

    @Test
    fun `能力声明后跟标题时取声明后的分句`() {
        val input = "需要说明，我没有联网能力，无法获取实时数据。黄金走势分析"
        assertEquals("黄金走势分析", TitleTextNormalizer.normalize(input))
    }

    @Test
    fun `整段能力声明返回空触发回退`() {
        val input = "需要说明，我没有联网能力，无法提供实时的黄金价格分析。"
        assertEquals("", TitleTextNormalizer.normalize(input))
    }

    @Test
    fun `换行替换为空格并截断到30字符`() {
        val long = "这是一个特别特别特别特别长的标题".repeat(4)
        assertTrue(TitleTextNormalizer.normalize(long).length <= 30)
        assertEquals("短标题 补充", TitleTextNormalizer.normalize("短标题\n补充"))
    }

    @Test
    fun `不含声明标志词的正常长句不被误判`() {
        assertTrue(!TitleTextNormalizer.looksLikeDisclaimer("帮我分析最近的黄金走势"))
        assertTrue(TitleTextNormalizer.looksLikeDisclaimer("我没有联网能力"))
    }
}
