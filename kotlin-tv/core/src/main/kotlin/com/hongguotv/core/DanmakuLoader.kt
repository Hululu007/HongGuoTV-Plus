// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Buffers official comments for one episode ahead of the playback position. Call [loadUpTo]
 * from a background thread as playback advances (it is cheap and re-entrant); read visible
 * comments with [between] from the UI thread. Failures back off silently — comments are a
 * decoration and must never interrupt playback.
 *
 * 窗口数据来自 [DanmakuWindowSource]（热更新 JS 门面）；本类只保留缓冲/去重/退避逻辑。
 */
class DanmakuLoader(
    private val source: DanmakuWindowSource,
    private val seriesId: String,
    private val vid: String,
    @Volatile var durationMs: Long,
    // 预取提前量：与渲染层的 SCHEDULE_AHEAD_MS(120s) 对齐。电视 CPU 弱、JS 4 路并发闸门
    // 常被首屏/切剧/切标签的 detail 抢占，弹幕窗口调用会排队；把缓冲从 60s 加厚到 120s，
    // 让播放位置前方始终有足够弹幕，扛得住较长的 runtime 争抢，避免「播一段就没弹幕」。
    private val leadMs: Long = 120_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val comments = ArrayList<Danmaku>()
    private val seen = HashSet<String>()
    private val loading = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private var frontier = 0L
    /**
     * 单调递增的"数据代数"：每次真的有新弹幕入库就 +1。渲染层用它判断是否需要重排，
     * 不能用 buffered（净条数）——缓冲触顶后每批加进来又会等量淘汰旧的，净数不变，
     * 会导致新弹幕永远不触发重排。
     */
    @Volatile var loadGeneration: Long = 0L
        private set
    /** 上一次 loadUpTo 看到的播放位置，用来识别真正的向后 seek（位置突降）。 */
    private var lastPositionMs = 0L
    private var exhausted = false
    private var failures = 0
    private var retryAfter = 0L

    private fun keyOf(comment: Danmaku): String = if (comment.id.isNotEmpty()) "id:${comment.id}" else "anonymous:${comment.offsetMs}:${comment.text}"

    /** Keep a rolling history and hard cap; older ranges are fetched again after a backward seek. */
    private fun trimCache(positionMs: Long) {
        val cutoff = (positionMs - HISTORY_RETENTION_MS).coerceAtLeast(0L)
        val removeUntil = comments.indexOfFirst { it.offsetMs >= cutoff }.let { if (it < 0) comments.size else it }
        if (removeUntil > 0) {
            for (i in 0 until removeUntil) seen.remove(keyOf(comments[i]))
            comments.subList(0, removeUntil).clear()
        }
        while (comments.size > MAX_BUFFERED_COMMENTS) {
            seen.remove(keyOf(comments.removeAt(0)))
        }
    }

    /** Stop this episode's loader. An in-flight source call may finish, but its result is discarded. */
    fun cancel() {
        cancelled.set(true)
    }

    /** Fetch windows until buffered past [positionMs] + lead. No-op while another load runs. */
    fun loadUpTo(positionMs: Long) {
        if (cancelled.get() || durationMs <= 0 || !loading.compareAndSet(false, true)) return
        try {
            // 真正的向后 seek 只在「位置倒退」时发生。必须拿本次位置与上次位置比较，
            // 不能用 positionMs + leadMs < frontier：frontier 本就领先 position 一个预加载
            // 窗口，那样会把正常加载误判成回退，把 frontier 反复拉回起点 → 死循环，
            // 表现就是「只有开头约 90 秒有弹幕，后面全无」。检测只做一次，不放在 while 里。
            synchronized(this) {
                if (lastPositionMs > 0L && positionMs + leadMs < lastPositionMs) {
                    frontier = (positionMs / WINDOW_MS) * WINDOW_MS
                    exhausted = false
                    failures = 0
                    retryAfter = 0L
                }
                lastPositionMs = positionMs
            }
            while (!cancelled.get()) {
                val start = synchronized(this) {
                    trimCache(positionMs)
                    when {
                        exhausted || clock() < retryAfter -> return
                        frontier >= durationMs -> { exhausted = true; return }
                        positionMs > frontier -> {
                            // A forward seek skips windows that will never be watched.
                            frontier = positionMs / WINDOW_MS * WINDOW_MS
                            if (frontier > positionMs + leadMs) return
                            frontier
                        }
                        frontier > positionMs + leadMs -> return
                        else -> frontier
                    }
                }
                val window = try {
                    source.window(seriesId, vid, durationMs, start)
                } catch (failed: Exception) {
                    synchronized(this) {
                        failures++
                        // 退避递增（8s → 16s → 32s → 60s 封顶），把放弃前的窗口拉到十几分钟。
                        // 原来固定 8 秒、6 次就永久 exhausted，一次长一点的网络抖动整集就再也没弹幕。
                        val backoff = (RETRY_BACKOFF_MS shl (failures - 1).coerceAtMost(3))
                            .coerceAtMost(MAX_BACKOFF_MS)
                        retryAfter = clock() + backoff
                        if (failures >= MAX_FAILURES) exhausted = true
                    }
                    return
                }
                if (cancelled.get()) return
                synchronized(this) {
                    if (cancelled.get()) return
                    failures = 0
                    var added = false
                    for (comment in window.comments) {
                        val key = keyOf(comment)
                        if (seen.add(key)) { comments.add(comment); added = true }
                    }
                    if (added) loadGeneration++
                    // A source may return overlapping or out-of-order windows. Checking only the
                    // final two entries is insufficient (e.g. 0, 3000, 1000, 4000 remains unsorted).
                    // Keep the invariant required by between()'s binary search and trimCache().
                    if (window.comments.isNotEmpty()) comments.sortBy { it.offsetMs }
                    frontier = if (window.nextStartMs > start) window.nextStartMs else start + WINDOW_MS
                    trimCache(positionMs)
                    if (frontier >= durationMs) exhausted = true
                }
            }
        } finally {
            loading.set(false)
        }
    }

    /** Comments anchored in [fromMs, [toMs]); the list is sorted by offset. UI-thread safe. */
    fun between(fromMs: Long, toMs: Long): List<Danmaku> = synchronized(this) {
        if (fromMs >= toMs || comments.isEmpty()) return@synchronized emptyList()
        // 每帧都会调用：二分定位起点的开销是 log(n)，比整表 filter 稳得多。
        // 两小时电影缓存上万条时，原来的 O(n) 扫描 + 分配会直接顶到主线程预算。
        var low = 0
        var high = comments.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (comments[mid].offsetMs < fromMs) low = mid + 1 else high = mid
        }
        if (low >= comments.size) return@synchronized emptyList()
        val out = ArrayList<Danmaku>(4)
        var index = low
        while (index < comments.size) {
            val comment = comments[index]
            if (comment.offsetMs >= toMs) break
            out.add(comment)
            index++
        }
        out
    }

    /** Total distinct comments buffered so far; mainly for diagnostics and tests. */
    val buffered: Int get() = synchronized(this) { comments.size }

    companion object {
        const val WINDOW_MS = 30_000L
        /**
         * 网络抖一下就永久放弃整集弹幕，用户看到的就是「这集有时有弹幕、有时一条都没有」。
         * 退避 8 秒起、逐次翻倍，给 10 次机会（约 8 分钟窗口），长时间断网恢复后还能自己接上。
         */
        private const val MAX_FAILURES = 10
        private const val RETRY_BACKOFF_MS = 8_000L
        private const val MAX_BACKOFF_MS = 60_000L
        private const val HISTORY_RETENTION_MS = 8 * 60_000L
        private const val MAX_BUFFERED_COMMENTS = 4_000
    }
}
