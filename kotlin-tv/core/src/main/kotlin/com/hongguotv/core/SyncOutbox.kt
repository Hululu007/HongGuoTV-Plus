// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 一次待上行的云端写入动作。
 *
 * [key] 是合并键：同一个键的多个动作只保留最后一次。这是「本机写云端」从
 * fire-and-forget 变成「落盘 + 重试」的基础 —— 进程被杀、断网、接口风控都在队列里等着，
 * 下次触发时按顺序重放，而不是悄悄丢掉。
 *
 * 为什么按 key 合并而不是逐条排队：
 * - 收藏是幂等状态（follow=1/0），连点十次只需要最后那一次；
 * - 进度是覆盖写，旧的进度上传到云端只会让「接着看」倒退；
 * - 历史删除同理，同一部剧删两次没有意义。
 */
sealed class SyncOp {
    /** 合并键。同键只保留最后一次动作。 */
    abstract val key: String

    /** 入队时间，用于淘汰与排序。 */
    abstract val at: Long

    /** 收藏 / 取消收藏。云端接口 favoriteUpdate(follow=1/0)。 */
    data class Favorite(
        val seriesId: String,
        val add: Boolean,
        override val at: Long,
    ) : SyncOp() {
        override val key: String get() = "f:$seriesId"
    }

    /** 播放进度。云端接口 progressUpdate。 */
    data class Progress(
        val seriesId: String,
        val episodeId: String,
        val episodeIndex: Int,
        val position: Long,
        val duration: Long,
        val updatedAt: Long,
        /** 总集数。播放时拿得到，随队列一起走，避免上传时只能拿「当前集 + 1」凑数。 */
        val episodeCount: Int = 0,
    ) : SyncOp() {
        override val key: String get() = "p:$seriesId"
        override val at: Long get() = updatedAt
    }

    /** 删除观看记录。云端接口 historyDelete（软删除）。 */
    data class HistoryDelete(
        val seriesId: String,
        val videoId: String,
        val updatedAt: Long,
    ) : SyncOp() {
        override val key: String get() = "h:$seriesId"
        override val at: Long get() = updatedAt
    }

    fun toJson(): JSONObject = when (this) {
        is Favorite -> JSONObject()
            .put("t", "favorite")
            .put("id", seriesId)
            .put("add", add)
            .put("at", at)

        is Progress -> JSONObject()
            .put("t", "progress")
            .put("id", seriesId)
            .put("ep", episodeId)
            .put("idx", episodeIndex)
            .put("pos", position)
            .put("dur", duration)
            .put("cnt", episodeCount)
            .put("at", updatedAt)

        is HistoryDelete -> JSONObject()
            .put("t", "history_delete")
            .put("id", seriesId)
            .put("vid", videoId)
            .put("at", updatedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): SyncOp? {
            val id = obj.optString("id")
            if (id.isBlank()) return null
            return when (obj.optString("t")) {
                "favorite" -> Favorite(id, obj.optBoolean("add"), obj.optLong("at"))
                "progress" -> Progress(
                    seriesId = id,
                    episodeId = obj.optString("ep"),
                    episodeIndex = obj.optInt("idx"),
                    position = obj.optLong("pos"),
                    duration = obj.optLong("dur"),
                    updatedAt = obj.optLong("at"),
                    episodeCount = obj.optInt("cnt"),
                )
                "history_delete" -> HistoryDelete(id, obj.optString("vid"), obj.optLong("at"))
                else -> null
            }
        }
    }
}

/**
 * 待上行队列（内存 + 可序列化落盘）。纯逻辑，无 IO、无 Android 依赖。
 *
 * 淘汰策略：超过 [limit] 时只丢最旧的进度项 —— 收藏与删除是「用户意图」，丢了就丢了语义；
 * 进度有 [SyncEngine] 的全量合并兜底（本机有、云端无时下一轮 runSync 会补传），
 * 所以它是三者里唯一可以牺牲的。
 */
class SyncOutbox private constructor(private val limit: Int) {

    private val items = LinkedHashMap<String, SyncOp>()

    @Synchronized
    fun enqueue(op: SyncOp) {
        val prev = items[op.key]
        // 按时间单调：旧动作晚到（重试重放、两线程竞争、连点乱序）不能覆盖新动作。
        // 对进度这是「不能让接着看倒退」；对收藏/删除是「云端最终状态必须是用户最后一次操作」。
        // 时间戳相等时后来者胜 —— 同一毫秒内的连点，语义上就是最后一次点击说了算。
        if (prev != null && prev.at > op.at) return
        items.remove(op.key)
        items[op.key] = op
        trimLocked()
    }

    /** 取当前全部待上行项（按入队顺序）。 */
    @Synchronized
    fun snapshot(): List<SyncOp> = items.values.toList()

    /**
     * 成功后移除。只有「队列里还是这一份」才删 —— 如果上传期间同一部剧又产生了新进度，
     * 新那份必须留下，不能被这次的成功回调顺手清掉。
     */
    @Synchronized
    fun remove(op: SyncOp) {
        if (items[op.key] == op) items.remove(op.key)
    }

    @Synchronized
    fun clear() {
        items.clear()
    }

    @Synchronized
    fun size(): Int = items.size

    @Synchronized
    fun isEmpty(): Boolean = items.isEmpty()

    @Synchronized
    fun encode(): String {
        val arr = JSONArray(items.values.map { it.toJson() })
        return arr.toString()
    }

    /**
     * 溢出裁剪。优先丢最旧的进度；进度不够丢时退到「按时间丢最旧的一条」。
     *
     * 这个兜底是必要的：队列上限 400，但一只长期离线、只收藏不看的账号完全可能攒到 400 条
     * 收藏/删除而一条进度都没有 —— 旧实现此时 `take(overflow)` 取不到东西，队列就永久超限，
     * prefs 里那份 JSON 会跟着用户刷剧一路涨。宁可丢一条已经存在云端的收藏意图，
     * 也不能让「待上行队列」变成无上限的增长点。
     */
    private fun trimLocked() {
        if (items.size <= limit) return
        var overflow = items.size - limit
        val stale = items.values
            .filterIsInstance<SyncOp.Progress>()
            .sortedBy { it.at }
        for (p in stale) {
            if (overflow <= 0) return
            items.remove(p.key)
            overflow--
        }
        if (overflow <= 0) return
        // 没有进度可丢了，按 at 从旧到新丢（保底，避免无限增长）。
        items.values
            .sortedBy { it.at }
            .take(overflow)
            .forEach { items.remove(it.key) }
    }

    companion object {
        /** 队列上限。正常使用远到不了，只防「长期离线 + 刷剧」把 prefs 撑爆。 */
        const val DEFAULT_LIMIT = 400

        fun empty(limit: Int = DEFAULT_LIMIT) = SyncOutbox(limit)

        fun decode(raw: String?, limit: Int = DEFAULT_LIMIT): SyncOutbox {
            val box = SyncOutbox(limit)
            if (raw.isNullOrBlank()) return box
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(SyncOp::fromJson)?.let { box.enqueue(it) }
                }
            }
            return box
        }
    }
}
