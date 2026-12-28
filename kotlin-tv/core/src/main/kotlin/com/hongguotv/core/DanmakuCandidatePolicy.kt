// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 「一键生成」官方弹幕候选的时效与分层策略（纯 JVM，供电视端采集与手机端筛选共用）。
 *
 * 电视端排轨时会预排播放位置未来 120 秒的弹幕，若直接把所有排轨失败的条目都当作
 * 「此刻没显示」上报，手机端按时间就近发出后，用户会看到弹幕比剧情提前 30 秒甚至更多。
 * 因此采集与选用都必须落在播放点附近的窄窗口内：
 *  - 过去 [PAST_MS]：刚过去但确实没挤进屏幕的；
 *  - 未来 [FUTURE_MS]：即将到达、此刻还排不下的，不允许提前太多。
 */
object DanmakuCandidatePolicy {
    /** 允许被视作「此刻丢弃」的过去时间窗。 */
    const val PAST_MS = 10_000L
    /** 允许被视作「此刻丢弃」的未来时间窗（与官方弹幕 30s 拉窗相比足够窄，不会提前 30s）。 */
    const val FUTURE_MS = 5_000L

    /** 手机端兜底放宽的过去窗口，用于抵消 1.5s 心跳与网络延迟。 */
    const val MOBILE_PAST_MS = 15_000L
    /** 手机端兜底放宽的未来窗口。 */
    const val MOBILE_FUTURE_MS = 8_000L

    /** 未来的弹幕在排序时追加的惩罚，避免「未来 3s」排在「过去 1s」前面而显得提前。 */
    private const val FUTURE_PENALTY_MS = 60_000L

    fun inWindow(at: Long, anchor: Long, pastMs: Long = PAST_MS, futureMs: Long = FUTURE_MS): Boolean =
        at >= anchor - pastMs && at <= anchor + futureMs

    /** 距「此刻」的排序键：越小越优先；已过去的优先于未来的。 */
    fun recencyKey(at: Long, nowPos: Long): Long =
        if (at <= nowPos) nowPos - at else (at - nowPos) + FUTURE_PENALTY_MS

    fun <T> sortByRecency(items: List<T>, nowPos: Long, offsetOf: (T) -> Long): List<T> =
        items.sortedBy { recencyKey(offsetOf(it), nowPos) }

    /**
     * 分层抽样：每一层最多取 1 条，按层顺序轮转补足 [limit]，
     * 避免同一来源把 3 个候选位全占满（方案 4：候选分层 + 标签化展示）。
     */
    fun <T> pickLayered(groups: List<List<T>>, limit: Int): List<T> {
        if (limit <= 0) return emptyList()
        val nonEmpty = groups.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val out = ArrayList<T>(limit)
        var round = 0
        while (out.size < limit) {
            var added = false
            for (group in nonEmpty) {
                val item = group.getOrNull(round) ?: continue
                if (item in out) continue
                out.add(item)
                added = true
                if (out.size >= limit) break
            }
            if (!added) break
            round++
        }
        return out
    }
}
