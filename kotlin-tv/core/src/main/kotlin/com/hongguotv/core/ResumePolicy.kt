// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 续播起算口径：给定一条本地观看进度，算出应该从第几集、第几毫秒开始播。
 *
 * 放映刷剧切到「已看过/已看完」的剧、首页「接着看」、详情页续播都走这一套，
 * 保证同一个进度在不同入口得到同一个起点，不会出现「这里从第 2 集、那里从头播」的漂移。
 *
 * 规则：
 * - 该集已看完（[completed]）且后面还有集 → 从下一集开头播，避免从片尾进入立刻触发本集结束；
 * - 否则停在原集原位置（看一半的剧从这里续）；
 * - 集号越界夹到合法范围，位置不为负；无总集数时落到第 1 集 0 秒。
 */
object ResumePolicy {
    fun pointOf(
        completed: Boolean,
        episodeIndex: Int,
        position: Long,
        episodeCount: Int,
    ): Pair<Int, Long> {
        val last = (episodeCount - 1).coerceAtLeast(0)
        if (completed && episodeIndex < last) return (episodeIndex + 1) to 0L
        return episodeIndex.coerceIn(0, last) to position.coerceAtLeast(0L)
    }
}
