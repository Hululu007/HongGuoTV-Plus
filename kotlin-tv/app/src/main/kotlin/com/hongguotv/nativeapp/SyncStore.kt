// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.content.Context
import android.content.SharedPreferences
import com.hongguotv.core.SyncMode
import com.hongguotv.core.SyncRecord
import com.hongguotv.core.SyncTombstone

/**
 * 同步状态的持久化仓库。按账号 id 分命名空间：换账号自动重置为默认关闭，
 * 退出登录不清（下次登录同一账号仍记得开关）。
 *
 * 用 SharedPreferences 而非 Library 的 serial writer：同步状态读写都在主线程/IO 轻量发生，
 * 且需要与 Library 备份完全隔离（不进导出备份，避免把 A 账号的墓碑带到 B 账号）。
 */
class SyncStore(context: Context) {
    private val app = context.applicationContext
    private val prefs: SharedPreferences = app.getSharedPreferences("cloud-sync-v1", Context.MODE_PRIVATE)

    /** 当前活跃账号的 id；未登录时为空。所有读写都针对这个账号。 */
    @Volatile
    var accountKey: String = ""
        private set

    fun bindAccount(key: String) {
        accountKey = key
    }

    private fun keyOf(suffix: String) = "sync:$accountKey:$suffix"

    fun record(): SyncRecord {
        if (accountKey.isBlank()) return SyncRecord()
        return SyncRecord.decode(prefs.getString(keyOf("record"), null))
    }

    fun save(record: SyncRecord) {
        if (accountKey.isBlank()) return
        prefs.edit().putString(keyOf("record"), record.encode()).apply()
    }

    /** 追加墓碑；同一 seriesId + kind 只保留最新一条。reservationId 仅预约墓碑使用。 */
    fun addTombstone(
        seriesId: String,
        kind: SyncTombstone.Kind,
        deletedAt: Long = System.currentTimeMillis(),
        reservationId: String = "",
    ) {
        if (accountKey.isBlank() || seriesId.isBlank()) return
        val current = record()
        val kept = current.tombstones.filterNot { it.seriesId == seriesId && it.kind == kind } +
            SyncTombstone(seriesId, deletedAt, kind, reservationId)
        save(current.copy(tombstones = kept))
    }

    /** 墓碑推云端成功后移除（收藏走取消收藏、历史走软删除）。 */
    fun clearTombstone(seriesId: String, kind: SyncTombstone.Kind) {
        if (accountKey.isBlank()) return
        val current = record()
        val kept = current.tombstones.filterNot { it.seriesId == seriesId && it.kind == kind }
        save(current.copy(tombstones = kept))
    }

    /**
     * 清理超过宽限期的 RESERVATION 墓碑。预约取消不能像收藏/历史那样「推云端成功即清墓碑」：
     * 官方 uncover_subscribe 接口存在「返回 code=0 但延迟生效」的情况，太早清会让服务端数据
     * 稳定后把预约带回来。因此预约墓碑至少保留 [graceMs] 才失效；期间拉取、校验都按墓碑过滤。
     * 过期的墓碑已无防复活价值，清掉避免长期堆积。收藏/历史墓碑有自己的云端确认链路，不受此影响。
     */
    fun pruneExpiredTombstones(graceMs: Long, now: Long = System.currentTimeMillis()) {
        if (accountKey.isBlank() || graceMs <= 0L) return
        val current = record()
        val kept = current.tombstones.filterNot {
            it.kind == SyncTombstone.Kind.RESERVATION && now - it.deletedAt >= graceMs
        }
        if (kept.size != current.tombstones.size) save(current.copy(tombstones = kept))
    }

    /** CLOUD_WINS 以账号为准时，本机此前的删除意图全部作废。 */
    fun clearAllTombstones() {
        if (accountKey.isBlank()) return
        save(record().copy(tombstones = emptyList()))
    }

    fun setMode(mode: SyncMode) {
        if (accountKey.isBlank()) return
        save(record().copy(mode = mode))
    }

    fun setLastSyncAt(time: Long) {
        if (accountKey.isBlank()) return
        save(record().copy(lastSyncAt = time))
    }

    /** 账号退出时只解绑，不删数据——重新登录同一账号要记得开关与墓碑。 */
    fun unbind() {
        accountKey = ""
    }
}
