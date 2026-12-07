package com.xyq.livetranslate

import org.junit.Assert.*
import org.junit.Test

class QwenSessionHintsTest {
    @Test fun onlyExplicitSingleEqualsPairsBecomeSessionHints() {
        val parsed = QwenSessionHints.parse("""
            这是日语游戏直播，主播周防帕特拉。
            エペ = APEX
            パトラ=帕特拉
            无来源 =
            = 无译词
            first = second = third
            全角＝不是有效格式
        """.trimIndent())
        assertEquals(mapOf("エペ" to "APEX", "パトラ" to "帕特拉"), parsed)
    }

    @Test fun limitsEachWordAndKeepsAtMostTwelveUniquePairs() {
        val oversized = "a".repeat(81)
        val text = "$oversized = 译词\n原词 = $oversized\n" + (1..15).joinToString("\n") { "原词$it = 译词$it" }
        val parsed = QwenSessionHints.parse(text)
        assertEquals(12, parsed.size)
        assertEquals("译词12", parsed["原词12"])
        assertNull(parsed["原词13"])
    }

    @Test fun repeatedSourceUsesLatestExplicitTranslationBeforeLimit() {
        assertEquals(mapOf("エペ" to "APEX"), QwenSessionHints.parse("エペ = apex\nエペ = APEX"))
    }
}
