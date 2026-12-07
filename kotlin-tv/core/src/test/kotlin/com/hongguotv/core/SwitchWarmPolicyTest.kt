package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 切剧预热策略回归。
 *
 * 对应实测问题：「每次切剧都要解析一二秒」。原因是切剧后只预热了 model（脚本内缓存），
 * 没预热「完整播放地址」，切过去仍要走一次完整的 resolveMedia；而启动阶段又把十几部
 * 一起塞进并发闸门，用户一进来就切剧反而排在它们后面。
 */
class SwitchWarmPolicyTest {

    private fun series(id: String, episodes: List<String> = listOf("v$id")) =
        Series(id = id, title = "剧 $id", episodes = episodes)

    @Test
    fun `下一部优先 其次上一部 再往后铺`() {
        val pool = (0..6).map { series("s$it") }

        val order = SwitchWarmPolicy.candidates(pool, current = 3, forward = 2, backward = 2)

        // 索引 4（下一部）→ 5 → 2（上一部）→ 1
        assertEquals(listOf("s4", "s5", "s2", "s1"), order.map { it.id })
    }

    @Test
    fun `边界不越界也不回绕`() {
        val pool = (0..2).map { series("s$it") }

        val atHead = SwitchWarmPolicy.candidates(pool, current = 0, forward = 2, backward = 2)
        val atTail = SwitchWarmPolicy.candidates(pool, current = 2, forward = 2, backward = 2)

        assertEquals(listOf("s1", "s2"), atHead.map { it.id })
        assertEquals(listOf("s1", "s0"), atTail.map { it.id })
        assertTrue(atHead.none { it.id == "s0" })
    }

    @Test
    fun `重复 id 只保留一次`() {
        val pool = listOf(series("a"), series("b"), series("b"), series("c"))

        val order = SwitchWarmPolicy.candidates(pool, current = 0, forward = 3, backward = 0)

        assertEquals(2, order.size)
        assertEquals(listOf("b", "c"), order.map { it.id })
    }

    @Test
    fun `完整预取只取最近两部且必须有分集`() {
        val candidates = listOf(
            series("noEp", episodes = emptyList()),
            series("next"),
            series("next2"),
            series("next3"),
        )

        val full = SwitchWarmPolicy.fullWarm(candidates, limit = 2)

        assertEquals(listOf("next", "next2"), full.map { it.id })
    }

    @Test
    fun `limit 为零时不预取`() {
        val candidates = listOf(series("next"))
        assertTrue(SwitchWarmPolicy.fullWarm(candidates, limit = 0).isEmpty())
    }

    @Test
    fun `空池返回空列表`() {
        assertTrue(SwitchWarmPolicy.candidates(emptyList(), current = 0).isEmpty())
    }
}
