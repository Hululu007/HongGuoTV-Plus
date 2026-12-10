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

/**
 * 「看完了没有」的唯一判据 —— 全站（播放器落盘、历史页、详情页、首页接着看、云同步）都走这里。
 *
 * 之前只看播放器的 STATE_ENDED 事件，于是有两类收不到 ENDED 的情况会留下「99% 未看完」的脏数据：
 *  - 用户在片尾最后几秒按返回（ENDED 还没来得及回调，会话就释放了）；
 *  - 片源上报的时长比实际画面长一点（片尾黑场/多报 1–2 秒），进度永远到不了 duration。
 * 表现就是历史页挂着一截几乎满的进度条、详情页写着「继续第 24 集」，而用户明明已经看完了。
 *
 * 所以判定改成「片尾余量」：剩余时长不足 [FINISH_TAIL_MS]，或已播过总时长的 [FINISH_RATIO]，
 * 都等价于 ENDED。比例这一条是为了容忍时长被高报的片源（1–2 分钟的短剧单集，2% 也就三四秒）。
 *
 * 任何读到旧进度的地方先过一遍 [settle]，历史数据同样被纠正，不必等用户重看一遍。
 */
object WatchState {
    /** 片尾余量：剩余不足 3 秒即视为看完。 */
    const val FINISH_TAIL_MS = 3_000L

    /** 已播比例达到这个值也视为看完，给「时长被高报」的片源留容错。 */
    const val FINISH_RATIO = 0.98

    /** 时长未知（<=0）或进度为 0 时无法判断，只认显式的 completed。 */
    fun isFinished(position: Long, duration: Long): Boolean {
        if (duration <= 0L || position <= 0L) return false
        if (position >= duration) return true
        // 片尾余量按时长收敛：固定的 3 秒对 20 秒的花絮/预告就是「播到 85% 算看完」，
        // 对正片（一分钟以上）仍是完整的 3 秒。
        val tail = minOf(FINISH_TAIL_MS, duration / 8)
        if (duration - position <= tail) return true
        return position >= (duration * FINISH_RATIO).toLong()
    }

    fun isFinished(completed: Boolean, position: Long, duration: Long): Boolean =
        completed || isFinished(position, duration)

    fun isFinished(progress: BackupProgress): Boolean =
        isFinished(progress.completed, progress.position, progress.duration)

    /**
     * 整部剧都看完了：最后一集已看完。
     * 总集数未知（旧备份 / 云端没回填）时退化成「这条进度已看完」，由调用方决定文案。
     */
    fun isSeriesFinished(completed: Boolean, episodeIndex: Int, episodeCount: Int, position: Long, duration: Long): Boolean {
        if (!isFinished(completed, position, duration)) return false
        return episodeCount <= 0 || episodeIndex >= episodeCount - 1
    }

    fun isSeriesFinished(progress: BackupProgress): Boolean {
        // 旧备份没有 episodeCount（读出来是 0），但剧集对象本身常常带着集数；
        // 两处都拿不到时才退回「这条进度已看完」的乐观判定。
        val count = progress.episodeCount.takeIf { it > 0 } ?: progress.series.episodes.size
        return isSeriesFinished(progress.completed, progress.episodeIndex, count, progress.position, progress.duration)
    }

    /**
     * 把一条进度收敛成规范形态：判定为看完的记录一律 `completed = true`、位置归零。
     *
     * 位置归零是原有约定（看完就没有「看到哪」），同时也让海报上的细进度条自然消失，
     * 不会在一张「已看完」的卡下面再压一条 99% 的红线。
     */
    fun settle(progress: BackupProgress): BackupProgress {
        if (!isFinished(progress)) return progress
        if (progress.completed && progress.position <= 0L) return progress
        return progress.copy(completed = true, position = 0L)
    }
}
