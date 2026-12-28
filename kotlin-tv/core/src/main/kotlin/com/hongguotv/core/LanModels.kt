// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * 局域网互动的业务数据结构与编解码（纯 JVM）。
 *
 * 覆盖：播放状态上报、视频流转、播控指令、跨端弹幕、资料同步、离线片源互传。
 * 所有字符串字段经 [LanProtocol.safeText] 截断，JSON 解析容错，任何异常报文都不应影响播放。
 */
/** PLAY_STATE 心跳中官方弹幕候选列表的编码（上限由调用方控制）。 */
private fun encodeDanmakuCandidates(items: List<LanModels.DroppedDanmaku>): JSONArray = JSONArray().also { arr ->
    items.forEach { d ->
        arr.put(JSONObject()
            .put("text", LanProtocol.safeText(d.text, 80))
            .put("offsetMs", d.offsetMs.coerceAtLeast(0L))
            .put("repeat", LanModels.danmakuRepeat(d.repeat))
            .put("focus", d.fromFocus))
    }
}

/** PLAY_STATE 心跳中官方弹幕候选列表的容错解码。 */
private fun decodeDanmakuCandidates(json: JSONObject, key: String, limit: Int): List<LanModels.DroppedDanmaku> =
    json.optJSONArray(key)?.let { arr ->
        (0 until minOf(arr.length(), limit * 2)).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val text = LanProtocol.safeText(o.optString("text"), 80).trim()
            if (text.isEmpty()) return@mapNotNull null
            LanModels.DroppedDanmaku(
                text = text,
                offsetMs = o.optLong("offsetMs").coerceAtLeast(0L),
                repeat = LanModels.danmakuRepeat(o.optInt("repeat", 1)),
                fromFocus = o.optBoolean("focus", false),
            )
        }.take(limit)
    }.orEmpty()

object LanModels {
    /** 弹幕落点区域归一化：0 全屏随机、1 上部、2 中部、3 下部（区域内随机选行）。 */
    fun danmakuPosition(value: Int) = value.coerceIn(0, 3)
    /** ×N 归一化：1..999。 */
    fun danmakuRepeat(value: Int) = value.coerceIn(1, 999)

    /** 系统音量档位 → 局域网协议使用的 0..100 百分比；max <= 0 表示无法读取。 */
    fun volumePercent(level: Int, max: Int): Int =
        if (max > 0) (level.coerceIn(0, max) * 100f / max).roundToInt().coerceIn(0, 100) else -1

    /** 协议百分比 → 系统音量档位（四舍五入），与 [volumePercent] 配合可精确往返。 */
    fun volumeLevel(percent: Int, max: Int): Int =
        if (max > 0 && percent in 0..100) (percent * max / 100f).roundToInt().coerceIn(0, max) else -1

    /** 睡眠定时在协议里的编码：模式 0 关闭 / 1 按分钟 / 2 按集数；到点动作 0 暂停 / 1 退出。 */
    object Sleep {
        const val OFF = 0
        const val MINUTES = 1
        const val EPISODES = 2
        const val ACTION_PAUSE = 0
        const val ACTION_EXIT = 1

        fun mode(value: Int) = value.coerceIn(OFF, EPISODES)
        fun action(value: Int) = if (value == ACTION_EXIT) ACTION_EXIT else ACTION_PAUSE
    }

    /** 电视端官方弹幕的一条候选：既可能是此刻排不下被丢弃的，也可能是此刻正常显示的真实弹幕。 */
    data class DroppedDanmaku(
        val text: String,
        /** 该条弹幕在片中的原始时间点（毫秒）。 */
        val offsetMs: Long,
        /** 建议的热度倍数（1..999）；焦点弹幕携带其原始 ×N，供手机端联动下方热度值。 */
        val repeat: Int = 1,
        /** true=来自焦点弹幕（因焦点槽位满/迟到未显示），false=来自滚动轨道排不下或此刻正常显示。 */
        val fromFocus: Boolean = false,
    )

    /** 一端当前播放状态；供手机副屏与回家续播使用。 */
    data class Playback(
        val seriesId: String = "",
        val title: String = "",
        val cover: String = "",
        val episodeId: String = "",
        val episodeIndex: Int = 0,
        val episodeCount: Int = 0,
        val episodeLabel: String = "",
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val playing: Boolean = false,
        val episodes: List<String> = emptyList(),
        val senderName: String = "",
        /** 对端当前媒体音量百分比 0..100，-1 表示未上报。 */
        val volume: Int = -1,
        /** 对端媒体音量当前档位（系统音量刻度），-1 表示未上报。 */
        val volumeLevel: Int = -1,
        /** 对端媒体音量最大档位，0 表示未上报。 */
        val volumeMax: Int = 0,
        /** 对端当前播放倍速；旧版未上报时按 1× 处理。 */
        val speed: Float = 1f,
        /** 睡眠定时模式：0 关闭、1 按分钟、2 按集数。 */
        val sleepMode: Int = Sleep.OFF,
        /** 已设置的分钟数或集数；未开启时为 0。 */
        val sleepValue: Int = 0,
        /** 按分钟定时剩余毫秒；按集数或未开启时为 0。 */
        val sleepRemainingMs: Long = 0L,
        /** 按集数定时剩余集数；按分钟或未开启时为 0。 */
        val sleepEpisodesLeft: Int = 0,
        /** 到点动作：0 暂停播放、1 退出应用（息屏待机）。 */
        val sleepAction: Int = Sleep.ACTION_PAUSE,
        /** 电视端此刻因轨道/焦点槽位排不下被丢弃的官方弹幕；手机端「一键生成」优先从这里选取。 */
        val droppedDanmaku: List<DroppedDanmaku> = emptyList(),
        /** 电视端此刻正常显示的真实官方弹幕（只读快照，不改动原显示）；作为通用池的本集真实候选。 */
        val visibleDanmaku: List<DroppedDanmaku> = emptyList(),
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("seriesId", seriesId).put("title", title).put("cover", cover)
            .put("episodeId", episodeId).put("episodeIndex", episodeIndex)
            .put("episodeCount", episodeCount).put("episodeLabel", episodeLabel)
            .put("positionMs", positionMs).put("durationMs", durationMs)
            .put("playing", playing)
            .put("episodes", JSONArray().also { episodes.forEach(it::put) })
            .put("senderName", senderName)
            .put("volume", volume)
            .put("volumeLevel", volumeLevel)
            .put("volumeMax", volumeMax)
            .put("speed", speed.toDouble())
            .put("sleepMode", sleepMode)
            .put("sleepValue", sleepValue)
            .put("sleepRemainingMs", sleepRemainingMs)
            .put("sleepEpisodesLeft", sleepEpisodesLeft)
            .put("sleepAction", sleepAction)
            .put("droppedDanmaku", encodeDanmakuCandidates(droppedDanmaku.take(LanModels.DROPPED_DANMAKU_MAX)))
            .put("visibleDanmaku", encodeDanmakuCandidates(visibleDanmaku.take(LanModels.VISIBLE_DANMAKU_MAX)))

        companion object {
            fun fromJson(json: JSONObject): Playback = Playback(
                seriesId = LanProtocol.safeText(json.optString("seriesId"), 120),
                title = LanProtocol.safeText(json.optString("title"), 120),
                cover = LanProtocol.safeText(json.optString("cover"), 600),
                episodeId = LanProtocol.safeText(json.optString("episodeId"), 120),
                episodeIndex = json.optInt("episodeIndex"),
                episodeCount = json.optInt("episodeCount"),
                episodeLabel = LanProtocol.safeText(json.optString("episodeLabel"), 60),
                positionMs = json.optLong("positionMs").coerceAtLeast(0L),
                durationMs = json.optLong("durationMs").coerceAtLeast(0L),
                playing = json.optBoolean("playing"),
                episodes = json.optJSONArray("episodes")?.let { arr ->
                    (0 until arr.length()).mapNotNull { runCatching { arr.optString(it) }.getOrNull() }
                        .filter { it.isNotBlank() }.take(2000)
                }.orEmpty(),
                senderName = LanProtocol.safeText(json.optString("senderName"), 40),
                volume = json.optInt("volume", -1).takeIf { it in 0..100 } ?: -1,
                volumeLevel = json.optInt("volumeLevel", -1).takeIf { it in 0..1000 } ?: -1,
                volumeMax = json.optInt("volumeMax", 0).takeIf { it in 1..1000 } ?: 0,
                // 倍速只接受有效档位，异常值回退 1×，避免遥控端显示不存在的倍率。
                speed = PlaybackSpeed.normalize(json.optDouble("speed", 1.0).toFloat()),
                sleepMode = Sleep.mode(json.optInt("sleepMode", Sleep.OFF)),
                sleepValue = json.optInt("sleepValue", 0).takeIf { it in 1..999 } ?: 0,
                sleepRemainingMs = json.optLong("sleepRemainingMs", 0L).coerceAtLeast(0L),
                sleepEpisodesLeft = json.optInt("sleepEpisodesLeft", 0).coerceIn(0, 999),
                sleepAction = Sleep.action(json.optInt("sleepAction", Sleep.ACTION_PAUSE)),
                droppedDanmaku = decodeDanmakuCandidates(json, "droppedDanmaku", DROPPED_DANMAKU_MAX),
                visibleDanmaku = decodeDanmakuCandidates(json, "visibleDanmaku", VISIBLE_DANMAKU_MAX),
            )
        }
    }

    /** 单条 PLAY_STATE 报文最多携带的丢弃弹幕条数，避免老电视心跳包过大。 */
    const val DROPPED_DANMAKU_MAX = 24
    /** 单条 PLAY_STATE 报文最多携带的此刻正常显示弹幕条数（只读快照）。 */
    const val VISIBLE_DANMAKU_MAX = 16

    /**
     * 远端播放态心跳看门狗（纯逻辑，供手机端周期 tick 使用）。
     *
     * 电视端即使退出播放也会周期上报空闲态（PLAY_IDLE）；若对端是旧版或不回空闲包，
     * 超过 [STALE_AFTER_MS] 未收到 PLAY_STATE 时按 [REQUEST_THROTTLE_MS] 节流发送 STATE_REQUEST，
     * 超过 [EXPIRE_AFTER_MS] 仍无回应则清掉残留的「正在播放」卡片，避免永久卡在最后一帧。
     */
    object PlaybackWatchdog {
        const val STALE_AFTER_MS = 4_500L
        const val REQUEST_THROTTLE_MS = 4_500L
        const val EXPIRE_AFTER_MS = 15_000L

        data class Decision(val requestState: Boolean, val clearPlayback: Boolean)

        fun evaluate(nowMs: Long, lastRemoteStateAtMs: Long, lastStateRequestAtMs: Long): Decision {
            if (lastRemoteStateAtMs <= 0L) return Decision(requestState = false, clearPlayback = false)
            val silentForMs = nowMs - lastRemoteStateAtMs
            if (silentForMs < STALE_AFTER_MS) return Decision(requestState = false, clearPlayback = false)
            val request = nowMs - lastStateRequestAtMs >= REQUEST_THROTTLE_MS
            return Decision(requestState = request, clearPlayback = silentForMs >= EXPIRE_AFTER_MS)
        }
    }

    /**
     * 文件传输超时看门狗（纯逻辑）：
     * - 发出 FILE_OFFER 后等待对方接收（未 accepted）：最长 [WAIT_ACCEPT_TIMEOUT_MS]；
     * - 传输中（或接收方收块中）：超过 [STALL_TIMEOUT_MS] 字节进度无增长即判超时。
     */
    object TransferWatchdog {
        const val WAIT_ACCEPT_TIMEOUT_MS = 60_000L
        const val STALL_TIMEOUT_MS = 45_000L

        fun isExpired(nowMs: Long, lastProgressAtMs: Long, outgoing: Boolean, accepted: Boolean): Boolean {
            if (lastProgressAtMs <= 0L) return false
            val idleMs = nowMs - lastProgressAtMs
            if (idleMs < 0L) return false // 时钟回拨不误判
            val limit = if (outgoing && !accepted) WAIT_ACCEPT_TIMEOUT_MS else STALL_TIMEOUT_MS
            return idleMs >= limit
        }
    }

    /** 视频流转：与 [Playback] 同构，额外带一次请求 id，便于回执匹配。 */
    fun handoffJson(playback: Playback, requestId: Long, includeEpisodes: Boolean = true): JSONObject =
        if (includeEpisodes) playback.toJson().put("requestId", requestId)
        else playback.copy(episodes = emptyList()).toJson().put("requestId", requestId)

    /** 视频流转回执：接收端确认已接住并开始播放，手机端据此提示，避免「假成功」。 */
    data class HandoffAck(
        val requestId: Long = 0L,
        val ok: Boolean = false,
        val title: String = "",
        val reason: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("requestId", requestId).put("ok", ok)
            .put("title", title).put("reason", reason)

        companion object {
            fun fromJson(json: JSONObject): HandoffAck = HandoffAck(
                requestId = json.optLong("requestId"),
                ok = json.optBoolean("ok"),
                title = LanProtocol.safeText(json.optString("title"), 120),
                reason = LanProtocol.safeText(json.optString("reason"), 120),
            )
        }
    }

    /** 播控指令。 */
    data class Command(
        val action: LanProtocol.Action,
        val positionMs: Long = 0L,
        val deltaMs: Long = 0L,
        val episodeIndex: Int = -1,
        val volume: Int = -1,
        /** 目标季剧 id；仅 [LanProtocol.Action.SERIES] 用于切季。 */
        val seriesId: String = "",
        /** Android KeyEvent.KEYCODE_*；仅 [LanProtocol.Action.KEY] 使用。 */
        val keyCode: Int = 0,
        /** 目标倍速；仅 [LanProtocol.Action.SPEED] 使用。 */
        val speed: Float = 0f,
        /** 睡眠定时模式 0 关闭 / 1 按分钟 / 2 按集数；仅 [LanProtocol.Action.SLEEP] 使用。 */
        val sleepMode: Int = Sleep.OFF,
        /** 分钟数或集数；仅 [LanProtocol.Action.SLEEP] 使用。 */
        val sleepValue: Int = 0,
        /** 到点动作 0 暂停 / 1 退出；仅 [LanProtocol.Action.SLEEP] 使用。 */
        val sleepAction: Int = Sleep.ACTION_PAUSE,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("action", action.wire).put("positionMs", positionMs)
            .put("deltaMs", deltaMs).put("episodeIndex", episodeIndex)
            .put("volume", volume).put("seriesId", seriesId)
            .put("keyCode", keyCode)
            .put("speed", speed.toDouble())
            .put("sleepMode", sleepMode)
            .put("sleepValue", sleepValue)
            .put("sleepAction", sleepAction)

        companion object {
            fun fromJson(json: JSONObject): Command? {
                val action = LanProtocol.Action.from(json.optString("action")) ?: return null
                return Command(
                    action = action,
                    positionMs = json.optLong("positionMs").coerceAtLeast(0L),
                    deltaMs = json.optLong("deltaMs"),
                    episodeIndex = json.optInt("episodeIndex", -1),
                    volume = json.optInt("volume", -1),
                    seriesId = LanProtocol.safeText(json.optString("seriesId"), 120),
                    keyCode = json.optInt("keyCode", 0),
                    speed = json.optDouble("speed", 0.0).toFloat().takeIf { it.isFinite() } ?: 0f,
                    sleepMode = Sleep.mode(json.optInt("sleepMode", Sleep.OFF)),
                    sleepValue = json.optInt("sleepValue", 0).coerceIn(0, 999),
                    sleepAction = Sleep.action(json.optInt("sleepAction", Sleep.ACTION_PAUSE)),
                )
            }
        }
    }

    /**
     * 一条跨端弹幕（手机发到电视/电视发到手机，实时上屏）。
     * [position] 落点区域：0=全屏随机、1=上部随机、2=中部随机、3=下部随机（均在所属区域内随机选行）；
     * [repeat] 自定义 ×N（1..999），作为这条弹幕的热度值——是否升格为焦点弹幕由接收端
     * 「全局焦点弹幕设置」（总开关 + 焦点阈值档，含彩蛋档）判定，不由发送端指定。
     * 字号与颜色不随报文走，由接收端播放页当前设置决定。
     */
    data class Danmaku(
        val text: String,
        val color: Int? = null,
        val sender: String = "",
        val atMs: Long = 0L,
        val position: Int = 0,
        val repeat: Int = 1,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("text", text).put("color", color ?: JSONObject.NULL)
            .put("sender", sender).put("at", atMs)
            .put("pos", position).put("rep", repeat)

        companion object {
            fun fromJson(json: JSONObject): Danmaku? {
                val text = LanProtocol.safeText(json.optString("text"), 80).takeIf { it.isNotBlank() } ?: return null
                val colorValue = json.opt("color")
                val color = (colorValue as? Number)?.toInt()
                return Danmaku(
                    text = text,
                    color = color,
                    sender = LanProtocol.safeText(json.optString("sender"), 40),
                    atMs = json.optLong("at"),
                    position = danmakuPosition(json.optInt("pos", 0)),
                    repeat = danmakuRepeat(json.optInt("rep", 1)),
                )
            }
        }
    }

    /** 离线片源互传的描述。 */
    data class FileOffer(
        val transferId: Long,
        val name: String,
        val size: Long,
        /** CACHE / BACKUP / MEDIA */
        val kind: String = "MEDIA",
        val sender: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("transferId", transferId).put("name", name).put("size", size)
            .put("kind", kind).put("sender", sender)

        companion object {
            fun fromJson(json: JSONObject): FileOffer? {
                val name = LanProtocol.safeText(json.optString("name"), 180).takeIf { it.isNotBlank() } ?: return null
                val size = json.optLong("size")
                if (size <= 0L || size > 2L * 1024 * 1024 * 1024) return null
                return FileOffer(
                    transferId = json.optLong("transferId"),
                    name = name,
                    size = size,
                    kind = LanProtocol.safeText(json.optString("kind"), 24).ifBlank { "MEDIA" },
                    sender = LanProtocol.safeText(json.optString("sender"), 40),
                )
            }
        }
    }

    /**
     * 局域网双向资料合并（纯逻辑，不依赖 Android）。
     *
     * 合并规则与时延/冲突处理：
     * - 收藏、稍后看：按 id 取并集，元数据缺失的字段用另一侧补齐。
     * - 历史进度：按 series.id 比较 updatedAt，取较新的一条（不倒退）。
     * - 观看统计：按 (day, seriesId) 取 seconds 较大者（两端都看同一部不重复累加）；
     *   会话流水按 (seriesId, startAt, seconds) 去重后并集。
     */
    object SyncMerge {
        fun favorites(local: List<Series>, remote: List<Series>): List<Series> {
            val merged = LinkedHashMap<String, Series>()
            local.forEach { merged[it.id] = it }
            remote.forEach { incoming ->
                val cur = merged[incoming.id]
                merged[incoming.id] = if (cur == null) incoming else mergeSeries(cur, incoming)
            }
            return merged.values.toList()
        }

        fun history(local: List<BackupProgress>, remote: List<BackupProgress>): List<BackupProgress> {
            val merged = LinkedHashMap<String, BackupProgress>()
            local.forEach { merged[it.series.id] = it }
            remote.forEach { incoming ->
                val cur = merged[incoming.series.id]
                if (cur == null || incoming.updatedAt > cur.updatedAt) {
                    merged[incoming.series.id] = incoming
                }
            }
            return merged.values.toList()
        }

        /** 观看时长按天聚合：day -> seriesId -> 秒数。 */
        fun watchDays(local: Map<String, Map<String, Long>>, remote: Map<String, Map<String, Long>>): Map<String, Map<String, Long>> {
            val out = LinkedHashMap<String, MutableMap<String, Long>>()
            local.forEach { (day, bySeries) ->
                out.getOrPut(day) { LinkedHashMap() }.putAll(bySeries)
            }
            remote.forEach { (day, bySeries) ->
                val target = out.getOrPut(day) { LinkedHashMap() }
                bySeries.forEach { (sid, seconds) ->
                    target[sid] = maxOf(target[sid] ?: 0L, seconds)
                }
            }
            return out
        }

        data class SessionKey(val seriesId: String, val startAt: Long, val seconds: Long)
        data class SessionRow(
            val seriesId: String, val title: String, val type: String,
            val startAt: Long, val endAt: Long, val seconds: Long,
        ) {
            val key get() = SessionKey(seriesId, startAt, seconds)
        }

        fun sessions(local: List<SessionRow>, remote: List<SessionRow>): List<SessionRow> {
            val seen = LinkedHashSet<SessionKey>()
            val out = ArrayList<SessionRow>()
            (local + remote).forEach { row ->
                if (seen.add(row.key)) out += row
            }
            return out.sortedBy { it.startAt }
        }

        private fun mergeSeries(a: Series, b: Series): Series = a.copy(
            title = a.title.ifBlank { b.title },
            cover = a.cover.ifBlank { b.cover },
            tags = a.tags.ifBlank { b.tags },
            badge = a.badge.ifBlank { b.badge },
            description = a.description.ifBlank { b.description },
            episodes = if (a.episodes.size >= b.episodes.size) a.episodes else b.episodes,
            heat = a.heat.ifBlank { b.heat },
            rank = if (a.rank > 0) a.rank else b.rank,
            badgeInfo = if (a.badgeInfo.text.isNotBlank()) a.badgeInfo else b.badgeInfo,
        )
    }
}
