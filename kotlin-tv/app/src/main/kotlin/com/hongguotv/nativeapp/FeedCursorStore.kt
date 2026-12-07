// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context

/**
 * 推荐 feed 的**分页游标**（跨进程持久化）。
 *
 * 为什么必须落盘：脚本侧的 feed 分页会话（pages / seen / cursor）存在 host cache，
 * TTL 2 小时。App 侧如果每次冷启动都从第 1 页发起，脚本里 `page === 1` 会把整段
 * 会话重置（seen 清空、cursor 归零），于是每次开机都从流头重新给同一批剧——
 * 这也是「每次进都重复」的主因，与是否维护黑名单无关。
 *
 * 这里只记「下一页页码 + 写入时间」，必须与脚本的 TTL 对齐：
 * 超过 2 小时脚本状态已过期，此时只能回到第 1 页；否则请求第 N 页会让脚本
 * 把前 N-1 页逐页重放（一页一次网络），启动会直接卡死。
 */
class FeedCursorStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("feed-cursor-v1", Context.MODE_PRIVATE)

    /** 下一页从哪里开始；无记录或已过期返回 1（= 必须从头建立会话）。 */
    fun load(): Int {
        val page = prefs.getInt(KEY_PAGE, 0)
        val at = prefs.getLong(KEY_AT, 0L)
        if (page <= 0 || at <= 0L) return 1
        if (System.currentTimeMillis() - at > TTL_MS) {
            prefs.edit().clear().apply()
            return 1
        }
        return page
    }

    /** 记录「下一页」。每次成功消费一页都要写，写入时间同时被刷新（相当于续期）。 */
    fun save(nextPage: Int) {
        prefs.edit()
            .putInt(KEY_PAGE, nextPage.coerceAtLeast(1))
            .putLong(KEY_AT, System.currentTimeMillis())
            .apply()
    }

    fun clear() = prefs.edit().clear().apply()

    companion object {
        private const val KEY_PAGE = "next_page"
        private const val KEY_AT = "saved_at"

        /** 与脚本 FEED_STATE_TTL 一致（2 小时）。 */
        private const val TTL_MS = 2L * 60 * 60 * 1000
    }
}
