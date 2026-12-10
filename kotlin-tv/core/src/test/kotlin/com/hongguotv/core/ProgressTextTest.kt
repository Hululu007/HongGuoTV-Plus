// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressTextTest {

    @Test
    fun `完整信息包含集数、总集数与时长`() {
        assertEquals("看至第 3 集/共 24 集 · 12:34", ProgressText.line(2, 24, 754_000, false))
    }

    @Test
    fun `总集数未知时省略斜杠段`() {
        assertEquals("看至第 3 集 · 12:34", ProgressText.line(2, 0, 754_000, false))
    }

    @Test
    fun `已看完改报状态、不再写看到哪`() {
        // 看完的剧再说「看至第 24 集」会被读成「还剩一集」，统一改成状态句。
        assertEquals("已看完 · 共 24 集", ProgressText.line(23, 24, 0, true))
    }

    @Test
    fun `只看完一集不能说整部剧已看完`() {
        // completed 是「这一集播完了」；第 5 集看完还有 19 集，报「已看完」会让整排追剧卡都像追完了。
        assertEquals("看至第 5 集/共 24 集", ProgressText.line(4, 24, 0, true))
    }

    @Test
    fun `已看完但总集数未知时只报状态`() {
        assertEquals("已看完", ProgressText.line(0, 0, 0, true))
        assertEquals("已看完", ProgressText.finished(0))
    }

    @Test
    fun `刚点开没播过时不写零点`() {
        assertEquals("看至第 1 集/共 24 集", ProgressText.line(0, 24, 0, false))
    }

    @Test
    fun `集索引越界仍按第一集兜底`() {
        assertEquals("看至第 1 集", ProgressText.line(-5, 0, 0, false))
    }

    @Test
    fun `三位数集数不省略`() {
        assertEquals("看至第 103 集/共 120 集 · 05:09", ProgressText.line(102, 120, 309_000, false))
    }

    @Test
    fun `时长补零到两位`() {
        assertEquals("00:07", ProgressText.clock(7_400))
        assertEquals("75:30", ProgressText.clock(4_530_000))
        assertEquals("00:00", ProgressText.clock(-1))
    }

    // ---- 海报内嵌版式：总集数已经单独占一行，第三行不能再说一遍 ----

    @Test
    fun `position 只讲看到哪，不重复总集数`() {
        assertEquals("看至第 3 集 · 12:34", ProgressText.position(2, 754_000, false))
    }

    @Test
    fun `position 已看完或没开始时省略时长`() {
        assertEquals("看至第 24 集", ProgressText.position(23, 0, true))
        assertEquals("看至第 1 集", ProgressText.position(0, 0, false))
    }

    @Test
    fun `total 只对已知集数给文案`() {
        assertEquals("共 24 集", ProgressText.total(24))
        assertEquals(null, ProgressText.total(0))
        assertEquals(null, ProgressText.total(-3))
    }
}
