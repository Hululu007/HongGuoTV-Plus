// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import com.hongguotv.core.Series
import com.hongguotv.core.StartupFeedSnapshot

/**
 * 「下一次冷启动的首屏」预取缓存。
 *
 * 为什么需要它：feed 游标指向的是**还没消费**的下一页，但普通缓存里存的是
 * 「本次已经拉进池、用户可能已经滑过」的那批。冷启动直接用它，第一屏就必然是旧的。
 *
 * 这里在起播后额外读一页（游标之后、尚未进池的一页）存下来，下次冷启动优先用它起播，
 * 起播后再去预取新的下一页。效果：**每次开机的第一屏都是上次没看过的那一页**，
 * 同时不牺牲启动速度——它已经在本地，零网络。
 *
 * TTL 必须与 [FeedCursorStore] 一致（2 小时）：游标过期会回到第 1 页重建会话，
 * 此时预取页与游标不再连贯，必须一起作废，否则会跳过一段内容。
 */
class NextScreenStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("startup-next-screen-v1", Context.MODE_PRIVATE)

    /** 读预取首屏；过期、损坏或为空都返回空列表。 */
    fun load(): List<Series> {
        val at = prefs.getLong(KEY_AT, 0L)
        if (at <= 0L || System.currentTimeMillis() - at > TTL_MS) {
            if (at > 0L) clear()
            return emptyList()
        }
        val raw = prefs.getString(KEY_DATA, null) ?: return emptyList()
        // 解码时用「写入时刻」当基准，避免 Snapshot 内部 7 天窗口把过期数据放进来。
        return StartupFeedSnapshot.decode(raw, at)
    }

    fun save(items: List<Series>) {
        if (items.isEmpty()) return
        prefs.edit()
            .putString(KEY_DATA, StartupFeedSnapshot.encode(items, System.currentTimeMillis()))
            .putLong(KEY_AT, System.currentTimeMillis())
            .apply()
    }

    fun clear() = prefs.edit().clear().apply()

    companion object {
        private const val KEY_DATA = "screen"
        private const val KEY_AT = "saved_at"

        /** 与 feed 游标同一个窗口。 */
        private const val TTL_MS = 2L * 60 * 60 * 1000
    }
}
