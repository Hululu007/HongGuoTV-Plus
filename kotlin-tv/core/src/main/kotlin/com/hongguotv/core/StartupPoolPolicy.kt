package com.hongguotv.core

/**
 * 第一层候选池的合并与翻页游标策略。
 *
 * 抽成纯函数的原因：这两条规则直接决定用户看到的「1/5」「5/24」「17/24」，
 * 早前在 VM 里内联实现时反复改错（新池插到前面导致序号跳、游标回退导致翻页空转）。
 * 现在集中在这里，并由 `StartupPoolPolicyTest` 用真实数据做回归。
 */
object StartupPoolPolicy {

    /**
     * 已有池在前、新剧追加在后，保持已有项原顺序。
     *
     * 关键：**当前播放剧在池中的索引不变**。比如用户滑到 `5/5` 时整池补全，
     * 结果必须是 `5/24`（当前位置不动、分母变大），不能是 `17/24`
     * （新池插到前面，当前剧被推到第 17 位，画面没动但序号乱跳）。
     */
    fun mergeKeepingOrder(existing: List<Series>, incoming: List<Series>): List<Series> {
        if (existing.isEmpty()) return incoming
        if (incoming.isEmpty()) return existing
        val ids = existing.mapTo(HashSet()) { it.id }
        return existing + incoming.filter { it.id !in ids }
    }

    /**
     * 翻页游标：至少落在「本次已消费页」的下一页，绝不回退。
     *
     * 早前整池补全拉了 1~3 页，游标却还是默认的 2，于是无限滑先重复拉 2、3 页
     * （整页都在池里 → 连续空页 → hasMore 被判死），表现就是「一直等不到新的加载」。
     */
    fun nextPageAfterConsumed(current: Int, consumedPage: Int): Int =
        maxOf(current, consumedPage + 1)

    /**
     * 连续空页是否应当判定「到底」。
     *
     * 只有官方明确 `hasMore=false`，或**原始页**连续为空达到阈值时才停。
     * 绝不能因为「这一页的剧都被去重过滤掉了」就判到底——那会让无限滑在
     * 用户看过的那一段永久卡死。
     */
    fun hasMoreAfterEmptyStreak(serverHasMore: Boolean, emptyStreak: Int, threshold: Int = 6): Boolean =
        serverHasMore && emptyStreak < threshold
}
