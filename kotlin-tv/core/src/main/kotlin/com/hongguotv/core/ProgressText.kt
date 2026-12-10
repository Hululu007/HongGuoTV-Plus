// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.util.Locale

/**
 * 海报卡副标题的进度文案，全站唯一实现。
 *
 * 统一之前这里有三种说法（追剧页「看到第 3 集」、账户页「看至第 3 集」、详情页「上次看到第 3 集」），
 * 还有两个时长格式化函数（`formatSeconds` 与 `formatClock`），改一处就漂移一处。
 *
 * 格式约定（由界面评审确定，别再各自拼字符串）：
 *  - 未看完：`看至第 3 集/共 24 集 · 12:34`
 *  - 总集数未知：`看至第 3 集 · 12:34`
 *  - 已看完：`已看完 · 共 24 集`（看完了就没有「看到哪」，省略时长）
 *  - 刚点开还没播：`看至第 1 集`（不写 0:00）
 */
object ProgressText {

    /** 已看完的统一说法：角落徽标、首屏文案都用这一句，别再各自拼「已看完」三个字。 */
    const val FINISHED = "已看完"

    /** `已看完 · 共 24 集`；总集数未知时只写「已看完」。 */
    fun finished(episodeTotal: Int): String =
        if (episodeTotal > 0) "$FINISHED · 共 $episodeTotal 集" else FINISHED

    /** 时长 `12:34`；超过一小时按分钟累计（`75:30`），短剧单集不会到这个量级。 */
    fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        // 固定 Locale：默认 locale 在阿拉伯语等环境会把数字换成非 ASCII 字形，与中文文案混排会错位。
        return String.format(Locale.CHINA, "%02d:%02d", total / 60, total % 60)
    }

    /**
     * @param episodeIndex 0 起的集索引，与 [BackupProgress.episodeIndex] 同口径
     * @param episodeTotal 总集数，0 表示未知（旧备份、云端未回填、从未在本机播过）
     */
    fun line(episodeIndex: Int, episodeTotal: Int, positionMs: Long, completed: Boolean): String {
        val episode = (episodeIndex + 1).coerceAtLeast(1)
        val counted = if (episodeTotal > 0) "看至第 $episode 集/共 $episodeTotal 集" else "看至第 $episode 集"
        // [completed] 的语义是「这一集播完了」，不是「整部剧看完了」：看完第 5 集、后面还有 19 集，
        // 这时写成「已看完」会让「接着看」里整排剧看起来都追完了。只有最后一集播完才报状态。
        val seriesDone = completed && (episodeTotal <= 0 || episodeIndex >= episodeTotal - 1)
        return when {
            // 已看完就不再是「看到哪」，否则一条看完整的剧在首页仍写着「看至第 24 集」，
            // 用户会以为还有一集没看。
            seriesDone -> finished(episodeTotal)
            positionMs <= 0L -> counted
            else -> "$counted · ${clock(positionMs)}"
        }
    }

    /**
     * 海报内嵌版式专用：只讲「看到哪」，不再重复总集数。
     *
     * 总集数已经固定出现在剧名下方那一行（`共 24 集`），这句话再写一遍就是一张卡上说两次同一件事。
     *  - 未看完：`看至第 3 集 · 12:34`
     *  - 已看完 / 还没开始：只留 `看至第 3 集`
     */
    fun position(episodeIndex: Int, positionMs: Long, completed: Boolean): String {
        val episode = (episodeIndex + 1).coerceAtLeast(1)
        val where = "看至第 $episode 集"
        return if (completed || positionMs <= 0L) where else "$where · ${clock(positionMs)}"
    }

    /** 剧名下方那一行的固定部分：`共 24 集`；总集数未知（旧数据/未播过）返回 null，整段不画。 */
    fun total(episodeTotal: Int): String? = if (episodeTotal > 0) "共 $episodeTotal 集" else null
}
