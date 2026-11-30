// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 云账号同步策略。
 *
 * - [OFF]：默认。账号数据与本机数据隔离，账号内容只读（可从账号数据播放，
 *   但播放进度只写本机）；云端收藏/历史不并入本机，本机变化也不上行。
 * 三种开启模式均为「首次登录时的首次同步方案」；首次成功后 runSync 一律降级为 [MERGE]，
 * 往后恒为双向同步。
 *
 * - [MERGE]：合并云端数据（默认）。首次把云端与本机按最新取新合并，之后本机变化增量上行。
 * - [CLOUD_WINS]：云端覆盖到本地。首次用云端全集替换本机收藏/历史，本机独有项丢弃；之后双向同步。
 * - [LOCAL_WINS]：本地覆盖到云端。首次把本机全集上传到云端，云端本机没有的项剔除；之后双向同步。
 */
enum class SyncMode(val value: String) {
    OFF("off"),
    MERGE("merge"),
    CLOUD_WINS("cloud_wins"),
    LOCAL_WINS("local_wins");

    companion object {
        fun from(value: String?): SyncMode = entries.firstOrNull { it.value == value } ?: OFF
    }
}

/**
 * 删除墓碑：本机删除某条收藏/历史时记录，避免下次合并时云端旧数据把它「复活」。
 *
 * 收藏有云端取消接口（favoriteUpdate follow=0），历史有云端软删除接口
 * （read_history/update is_delete）。两者上传成功后均可从墓碑移除；
 * 若云端接口不可用，墓碑至少在本机保留、阻止下次合并复活该项。
 */
data class SyncTombstone(
    val seriesId: String,
    val deletedAt: Long,
    /** 收藏墓碑走取消收藏接口，历史墓碑走软删除接口，均可推云端清除。 */
    val kind: Kind,
    /**
     * 预约墓碑记住取消时的预约记录 id（官方 item_id）。宽限期内若云端重新出现同一剧集，
     * 靠它区分「旧记录延迟复活」（id 相同，继续挡）与「用户重新预约」（id 变了，放行）。
     * 收藏/历史墓碑留空即可；旧版本持久化的墓碑没有此字段，decode 时默认为空。
     */
    val reservationId: String = "",
) {
    enum class Kind(val value: String) {
        FAVORITE("favorite"),
        HISTORY("history"),
        /** 预约删除墓碑：与收藏/历史同构，删除先记一笔，云端拉取时过滤，推云端真删成功才清除。 */
        RESERVATION("reservation");

        companion object {
            fun from(value: String?) = entries.firstOrNull { it.value == value } ?: HISTORY
        }
    }

    fun toJson() = JSONObject()
        .put("seriesId", seriesId)
        .put("deletedAt", deletedAt)
        .put("kind", kind.value)
        .put("reservationId", reservationId)

    companion object {
        fun fromJson(obj: JSONObject) = SyncTombstone(
            seriesId = obj.optString("seriesId"),
            deletedAt = obj.optLong("deletedAt"),
            kind = Kind.from(obj.optString("kind")),
            reservationId = obj.optString("reservationId"),
        )
    }
}

/** 一次同步结束后持久化的游标与墓碑集合。按账号隔离存储。 */
data class SyncRecord(
    val mode: SyncMode = SyncMode.OFF,
    val lastSyncAt: Long = 0L,
    val tombstones: List<SyncTombstone> = emptyList(),
) {
    fun isTombstoned(seriesId: String, kind: SyncTombstone.Kind): Boolean =
        tombstones.any { it.seriesId == seriesId && it.kind == kind }

    fun encode(): String {
        val arr = JSONArray(tombstones.map { it.toJson() })
        return JSONObject()
            .put("mode", mode.value)
            .put("lastSyncAt", lastSyncAt)
            .put("tombstones", arr)
            .toString()
    }

    companion object {
        fun decode(value: String?): SyncRecord {
            if (value.isNullOrBlank()) return SyncRecord()
            return runCatching {
                val obj = JSONObject(value)
                val arr = obj.optJSONArray("tombstones") ?: JSONArray()
                SyncRecord(
                    mode = SyncMode.from(obj.optString("mode")),
                    lastSyncAt = obj.optLong("lastSyncAt"),
                    tombstones = (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let(::fromJsonCompat)
                    },
                )
            }.getOrDefault(SyncRecord())
        }

        private fun fromJsonCompat(obj: JSONObject): SyncTombstone? {
            val t = SyncTombstone.fromJson(obj)
            return t.takeIf { it.seriesId.isNotBlank() }
        }
    }
}
