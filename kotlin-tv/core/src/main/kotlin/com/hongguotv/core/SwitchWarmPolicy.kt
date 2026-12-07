package com.hongguotv.core

/**
 * 切剧预热策略：决定「切到某部剧之后，应该预热哪几部、预热到什么程度」。
 *
 * 背景：第一层的上下键切剧复用了同一个播放器，切过去时仍要「解析地址 + 读片头」，
 * 冷的路径一次要 1~2 秒。预热分两档：
 *  - 批量 model 预热（一次脚本调用、一次网络，覆盖多部）——便宜，覆盖面广；
 *  - 完整地址预取（每部一次脚本调用 + 签名）——贵，但切过去能直接命中缓存、零解析。
 *
 * 所以只给**最近的两部**做完整预取，其余只做 model 预热。顺序也有讲究：
 * 遥控器下键最常按，所以「下一部」排第一，其次「上一部」（用户常常切过头往回调），
 * 最后才继续往后铺。
 */
object SwitchWarmPolicy {

    /** 默认往下看几部（不含当前部）。 */
    const val DEFAULT_FORWARD = 4

    /** 默认回头几部。 */
    const val DEFAULT_BACKWARD = 2

    /** 完整地址预取的默认部数：再多就是拿 CPU 换用不上的缓存。 */
    const val DEFAULT_FULL_WARM = 2

    /**
     * 按优先级排出预热候选：下一部 → 上一部 → 再往后。
     *
     * 越界与重复（池里偶有同 ID）都被剔掉，调用方可以无脑拿去预热。
     */
    fun candidates(
        pool: List<Series>,
        current: Int,
        forward: Int = DEFAULT_FORWARD,
        backward: Int = DEFAULT_BACKWARD,
    ): List<Series> {
        if (pool.isEmpty() || forward <= 0 && backward <= 0) return emptyList()
        val out = ArrayList<Series>(forward + backward)
        val seen = HashSet<String>()
        fun take(index: Int) {
            val series = pool.getOrNull(index) ?: return
            if (series.id.isBlank() || !seen.add(series.id)) return
            out.add(series)
        }
        for (offset in 1..forward) take(current + offset)
        for (offset in 1..backward) take(current - offset)
        return out
    }

    /**
     * 从候选里挑出真正值得「完整预取」的几部：必须已有分集，按原优先序取前 [limit] 部。
     *
     * 没有分集的剧连 `stream()` 都发不出去（拿不到 episodeId），预热只会白占一个脚本 runtime。
     */
    fun fullWarm(candidates: List<Series>, limit: Int = DEFAULT_FULL_WARM): List<Series> {
        if (limit <= 0) return emptyList()
        return candidates.asSequence()
            .filter { it.episodes.isNotEmpty() }
            .distinctBy { it.id }
            .take(limit)
            .toList()
    }
}
