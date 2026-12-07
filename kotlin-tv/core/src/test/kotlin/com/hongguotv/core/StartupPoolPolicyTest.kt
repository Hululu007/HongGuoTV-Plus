package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 第一层候选池策略的回归测试。
 *
 * 对应线上实测过的两个问题：
 *  - 「5/5 一加载成功就变成 17/24」：合并时新池插到前面，当前剧索引被推到第 17 位；
 *  - 「一直等不到新的加载」：整池拉了 1~3 页，翻页游标却还是 2，重复拉 2/3 页后
 *    连续空页把 hasMore 判死。
 */
class StartupPoolPolicyTest {

    private fun series(id: String) = Series(id = id, title = "剧 $id")

    @Test
    fun `merge keeps current index when pool grows`() {
        // 用户已经滑到第 5 部（索引 4），此时整池补全返回 24 部（前 5 部相同 + 19 部新）
        val existing = (1..5).map { series("a$it") }
        val incoming = (1..5).map { series("a$it") } + (1..19).map { series("b$it") }

        val merged = StartupPoolPolicy.mergeKeepingOrder(existing, incoming)

        assertEquals(24, merged.size)
        // 关键断言：当前剧仍在索引 4 → 显示 5/24，而不是 17/24
        assertEquals(4, merged.indexOfFirst { it.id == "a5" })
        assertEquals("a1", merged.first().id)
        assertEquals("b19", merged.last().id)
    }

    @Test
    fun `merge dedupes by id and never reorders existing`() {
        val existing = listOf(series("x"), series("y"))
        val incoming = listOf(series("y"), series("z"), series("x"), series("w"))

        val merged = StartupPoolPolicy.mergeKeepingOrder(existing, incoming)

        assertEquals(listOf("x", "y", "z", "w"), merged.map { it.id })
    }

    @Test
    fun `merge handles empty sides`() {
        assertEquals(emptyList<Series>(), StartupPoolPolicy.mergeKeepingOrder(emptyList(), emptyList()))
        val incoming = listOf(series("a"))
        assertEquals(incoming, StartupPoolPolicy.mergeKeepingOrder(emptyList(), incoming))
        val existing = listOf(series("b"))
        assertEquals(existing, StartupPoolPolicy.mergeKeepingOrder(existing, emptyList()))
    }

    @Test
    fun `pager starts after pages already consumed`() {
        // 整池补全消费了 1~3 页，游标默认 2 → 必须推到 4，否则重复拉 2/3 页
        assertEquals(4, StartupPoolPolicy.nextPageAfterConsumed(current = 2, consumedPage = 3))
        // 用户已经滑到第 10 页，整池补全又拉了 1~3 页：游标绝不能回退
        assertEquals(10, StartupPoolPolicy.nextPageAfterConsumed(current = 10, consumedPage = 3))
        // 只消费了第 1 页：下一页就是 2
        assertEquals(2, StartupPoolPolicy.nextPageAfterConsumed(current = 2, consumedPage = 1))
    }

    @Test
    fun `empty streak only stops when server says no more`() {
        assertTrue(StartupPoolPolicy.hasMoreAfterEmptyStreak(serverHasMore = true, emptyStreak = 5))
        assertFalse(StartupPoolPolicy.hasMoreAfterEmptyStreak(serverHasMore = true, emptyStreak = 6))
        assertFalse(StartupPoolPolicy.hasMoreAfterEmptyStreak(serverHasMore = false, emptyStreak = 0))
    }

    /**
     * 端到端模拟一轮真实操作序列：首部 2 部 → 整池补全 → 下滑触发翻页。
     * 断言「序号不动、总数只增、游标不回退」这三条不变量始终成立。
     */
    @Test
    fun `simulated session keeps cursor and position stable`() {
        var pool = listOf(series("a1"), series("a2"))   // 首部池
        var pager = 2                                    // FeedPager 默认游标

        // ① 整池补全：消费第 1~3 页，拿到 8 部（a1..a8）
        val firstFill = (1..8).map { series("a$it") }
        pool = StartupPoolPolicy.mergeKeepingOrder(pool, firstFill)
        pager = StartupPoolPolicy.nextPageAfterConsumed(pager, consumedPage = 3)
        assertEquals(8, pool.size)
        assertEquals(4, pager)

        // ② 用户滑到第 5 部，再下滑触发翻页：从第 4 页拿到 4 部新剧
        val playing = "a5"
        val playingIndexBefore = pool.indexOfFirst { it.id == playing }
        val nextPage = (9..12).map { series("a$it") }
        pool = StartupPoolPolicy.mergeKeepingOrder(pool, nextPage)
        pager = StartupPoolPolicy.nextPageAfterConsumed(pager, consumedPage = 4)

        // 序号不动（仍是第 5 部），总数从 8 增到 12，游标推进到 5
        assertEquals(playingIndexBefore, pool.indexOfFirst { it.id == playing })
        assertEquals(4, pool.indexOfFirst { it.id == playing })
        assertEquals(12, pool.size)
        assertEquals(5, pager)
    }
}
