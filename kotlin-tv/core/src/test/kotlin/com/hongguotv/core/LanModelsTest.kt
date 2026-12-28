// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LanModelsTest {
    @Test fun playbackRoundTrip() {
        val pb = LanModels.Playback(
            seriesId = "hongguo:123", title = "悲仙路", cover = "https://x/c.jpg",
            episodeId = "ep-9", episodeIndex = 8, episodeCount = 40, episodeLabel = "第9集",
            positionMs = 125_000L, durationMs = 600_000L, playing = true,
            episodes = listOf("ep-1", "ep-2", "ep-9"), senderName = "客厅电视",
        )
        val parsed = LanModels.Playback.fromJson(JSONObject(pb.toJson().toString()))
        assertEquals(pb, parsed)
    }

    @Test fun droppedDanmakuRoundTrip() {
        val pb = LanModels.Playback(
            seriesId = "s1", episodeId = "e1", positionMs = 30_000L,
            droppedDanmaku = listOf(
                LanModels.DroppedDanmaku("前方高能预警", 29_600L, 12),
                LanModels.DroppedDanmaku("这波反转太顶了", 31_200L, 3),
            ),
        )
        assertEquals(pb, LanModels.Playback.fromJson(JSONObject(pb.toJson().toString())))
        // 旧版报文没有该字段：按空列表处理，不影响其它字段。
        val legacy = LanModels.Playback.fromJson(JSONObject().put("seriesId", "s1"))
        assertTrue(legacy.droppedDanmaku.isEmpty())
        // 空文本与超量条目被清洗/截断，避免恶意或异常报文撑大状态。
        val raw = JSONObject().put("droppedDanmaku", org.json.JSONArray().apply {
            put(JSONObject().put("text", "   ").put("offsetMs", 1L))
            put(JSONObject().put("text", "正常弹幕").put("offsetMs", -5L).put("repeat", 9999))
            for (i in 0 until 40) put(JSONObject().put("text", "弹幕$i").put("offsetMs", i.toLong()))
        })
        val parsed = LanModels.Playback.fromJson(raw)
        assertEquals(LanModels.DROPPED_DANMAKU_MAX, parsed.droppedDanmaku.size)
        assertEquals("正常弹幕", parsed.droppedDanmaku.first().text)
        assertEquals(0L, parsed.droppedDanmaku.first().offsetMs)
        assertEquals(999, parsed.droppedDanmaku.first().repeat)
    }

    @Test fun idlePlaybackAndWatchdog() {
        assertEquals(LanProtocol.Type.PLAY_IDLE, LanProtocol.Type.from("play_idle"))
        val envelope = LanProtocol.envelope(LanProtocol.Type.PLAY_IDLE, JSONObject().put("senderName", "客厅电视"))
        val (decodedType, decodedData) = LanProtocol.decodeEnvelope(envelope.toString().toByteArray(Charsets.UTF_8))!!
        assertEquals(LanProtocol.Type.PLAY_IDLE, decodedType)
        assertEquals("客厅电视", decodedData.optString("senderName"))
        // 未知消息类型对旧端安全忽略（decodeEnvelope 返回 null 而不是抛错或断流）。
        val unknown = envelope.put("t", "future_unknown_type").toString().toByteArray(Charsets.UTF_8)
        assertNull(LanProtocol.decodeEnvelope(unknown))
        // 空 Playback 默认即未播放态。
        val idle = LanModels.Playback(senderName = "客厅电视")
        val parsedIdle = LanModels.Playback.fromJson(JSONObject(idle.toJson().toString()))
        assertEquals("", parsedIdle.seriesId)
        assertFalse(parsedIdle.playing)
        assertEquals("客厅电视", parsedIdle.senderName)

        // 从未收到过播放状态（含建连首包未到）：不误触发索取或清空。
        assertEquals(LanModels.PlaybackWatchdog.Decision(false, false), LanModels.PlaybackWatchdog.evaluate(10_000L, 0L, 0L))
        // 4.5s 内仍有心跳：不动作。
        assertEquals(LanModels.PlaybackWatchdog.Decision(false, false), LanModels.PlaybackWatchdog.evaluate(14_499L, 10_000L, 0L))
        // 静默满 4.5s 且从未索取过：立即发 STATE_REQUEST，但暂不删卡片。
        assertEquals(LanModels.PlaybackWatchdog.Decision(true, false), LanModels.PlaybackWatchdog.evaluate(14_500L, 10_000L, 0L))
        // 1.5s 后又到 tick：请求被节流，不刷屏。
        assertEquals(LanModels.PlaybackWatchdog.Decision(false, false), LanModels.PlaybackWatchdog.evaluate(16_000L, 10_000L, 14_500L))
        // 静默超 15s 仍无回应：清空残留卡片，同时按节流继续索取。
        assertEquals(LanModels.PlaybackWatchdog.Decision(true, true), LanModels.PlaybackWatchdog.evaluate(25_000L, 10_000L, 20_000L))
        // 时钟回拨/时间戳异常时不误判过期。
        assertEquals(LanModels.PlaybackWatchdog.Decision(false, false), LanModels.PlaybackWatchdog.evaluate(5_000L, 10_000L, 0L))
    }

    @Test fun transferWatchdog() {
        // 未确认接收：60 秒才超时，59 秒时（差 1s 满 60s）尚未超时。
        assertFalse(LanModels.TransferWatchdog.isExpired(59_000L, 1_000L, outgoing = true, accepted = false))
        assertTrue(LanModels.TransferWatchdog.isExpired(61_000L, 1_000L, outgoing = true, accepted = false))
        // 已确认接收的发送方与接收方：45 秒无字节进展即超时。
        assertFalse(LanModels.TransferWatchdog.isExpired(45_999L, 1_000L, outgoing = true, accepted = true))
        assertFalse(LanModels.TransferWatchdog.isExpired(45_999L, 1_000L, outgoing = false, accepted = false))
        assertTrue(LanModels.TransferWatchdog.isExpired(46_000L, 1_000L, outgoing = false, accepted = false))
        // 未初始化或时钟回拨不误判。
        assertFalse(LanModels.TransferWatchdog.isExpired(99_000L, 0L, outgoing = true, accepted = false))
        assertFalse(LanModels.TransferWatchdog.isExpired(5_000L, 10_000L, outgoing = false, accepted = false))
    }

    @Test fun playbackActualVolumeRoundTrip() {
        val pb = LanModels.Playback(volume = 47, volumeLevel = 7, volumeMax = 15)
        val parsed = LanModels.Playback.fromJson(JSONObject(pb.toJson().toString()))
        assertEquals(47, parsed.volume)
        assertEquals(7, parsed.volumeLevel)
        assertEquals(15, parsed.volumeMax)
        // 老电视只报百分比时，档位字段保持未知，手机端回退到百分比显示。
        val legacy = LanModels.Playback.fromJson(JSONObject().put("volume", 30))
        assertEquals(30, legacy.volume)
        assertEquals(-1, legacy.volumeLevel)
        assertEquals(0, legacy.volumeMax)
        // 异常/超大档位字段直接丢弃，避免对端报文污染本地显示与滑条范围。
        val bogus = LanModels.Playback.fromJson(JSONObject()
            .put("volume", 50).put("volumeLevel", 99999).put("volumeMax", 5000))
        assertEquals(-1, bogus.volumeLevel)
        assertEquals(0, bogus.volumeMax)
    }

    @Test fun volumeLevelPercentConversionRoundTrip() {
        // 常见电视音量档位（15 档 / 100 档）下，档位 → 百分比 → 档位都能精确还原，
        // 保证手机端 ±1 微调在真实系统刻度上就是 ±1 档。
        for (max in listOf(1, 15, 30, 100)) {
            for (level in 0..max) {
                val percent = LanModels.volumePercent(level, max)
                assertEquals(level, LanModels.volumeLevel(percent, max))
            }
        }
        assertEquals(-1, LanModels.volumePercent(3, 0))
        assertEquals(-1, LanModels.volumeLevel(50, 0))
        assertEquals(-1, LanModels.volumeLevel(-1, 15))
    }

    @Test fun commandAndDanmaku() {
        val cmd = LanModels.Command(LanProtocol.Action.SEEK, positionMs = 30_000L)
        assertEquals(cmd, LanModels.Command.fromJson(JSONObject(cmd.toJson().toString())))
        val d = LanModels.Danmaku("好看！", 0xFFFFFF, "手机", 12L)
        assertEquals(d, LanModels.Danmaku.fromJson(JSONObject(d.toJson().toString())))
        assertNull(LanModels.Danmaku.fromJson(JSONObject().put("text", "   ")))
        assertNull(LanModels.Command.fromJson(JSONObject()))
    }

    @Test fun danmakuPositionRepeatAndSeasonCommand() {
        val d = LanModels.Danmaku(
            text = "太燃了", color = null, sender = "手机", atMs = 99L,
            position = 2, repeat = 999,
        )
        assertEquals(d, LanModels.Danmaku.fromJson(JSONObject(d.toJson().toString())))
        assertEquals(0, LanModels.danmakuPosition(-5))
        assertEquals(3, LanModels.danmakuPosition(9))
        assertEquals(1, LanModels.danmakuRepeat(0))
        assertEquals(999, LanModels.danmakuRepeat(5000))
        // 老端报文缺字段时回退到兼容默认
        val legacy = LanModels.Danmaku.fromJson(JSONObject().put("text", "老弹幕"))
        assertEquals(0, legacy?.position)
        assertEquals(1, legacy?.repeat)

        val cmd = LanModels.Command(LanProtocol.Action.SERIES, episodeIndex = 7, seriesId = "season-2")
        assertEquals(cmd, LanModels.Command.fromJson(JSONObject(cmd.toJson().toString())))
    }

    @Test fun remoteKeyCommandRoundTrip() {
        assertEquals(LanProtocol.Action.KEY, LanProtocol.Action.from("key"))
        val cmd = LanModels.Command(LanProtocol.Action.KEY, keyCode = 19) // KEYCODE_DPAD_UP
        assertEquals(cmd, LanModels.Command.fromJson(JSONObject(cmd.toJson().toString())))
        // 旧端报文缺 keyCode 时回退到 0
        val legacy = LanModels.Command.fromJson(JSONObject().put("action", "key"))
        assertEquals(0, legacy?.keyCode)
    }

    @Test fun speedAndSleepPlaybackRoundTrip() {
        val pb = LanModels.Playback(
            title = "悲仙路", speed = 1.5f,
            sleepMode = LanModels.Sleep.MINUTES, sleepValue = 30,
            sleepRemainingMs = 90_000L, sleepEpisodesLeft = 0,
            sleepAction = LanModels.Sleep.ACTION_PAUSE,
        )
        assertEquals(pb, LanModels.Playback.fromJson(JSONObject(pb.toJson().toString())))

        val byEpisodes = LanModels.Playback(
            title = "悲仙路", speed = 3f,
            sleepMode = LanModels.Sleep.EPISODES, sleepValue = 2,
            sleepRemainingMs = 0L, sleepEpisodesLeft = 2,
            sleepAction = LanModels.Sleep.ACTION_EXIT,
        )
        assertEquals(byEpisodes, LanModels.Playback.fromJson(JSONObject(byEpisodes.toJson().toString())))

        // 旧版电视不报倍速/睡眠字段：默认 1×、关闭、动作暂停，不影响原有播控显示。
        val legacy = LanModels.Playback.fromJson(JSONObject().put("title", "旧电视"))
        assertEquals(1f, legacy.speed)
        assertEquals(LanModels.Sleep.OFF, legacy.sleepMode)
        assertEquals(0, legacy.sleepValue)
        assertEquals(0L, legacy.sleepRemainingMs)
        assertEquals(0, legacy.sleepEpisodesLeft)
        assertEquals(LanModels.Sleep.ACTION_PAUSE, legacy.sleepAction)

        // 异常报文：非档位倍速回退 1×，模式/动作越界归一，非法数值清零。
        val bogus = LanModels.Playback.fromJson(JSONObject()
            .put("speed", 9.5).put("sleepMode", 9).put("sleepValue", -4)
            .put("sleepRemainingMs", -100L).put("sleepEpisodesLeft", 5000).put("sleepAction", 7))
        assertEquals(1f, bogus.speed)
        assertEquals(LanModels.Sleep.EPISODES, bogus.sleepMode)
        assertEquals(0, bogus.sleepValue)
        assertEquals(0L, bogus.sleepRemainingMs)
        assertEquals(999, bogus.sleepEpisodesLeft)
        assertEquals(LanModels.Sleep.ACTION_PAUSE, bogus.sleepAction)
    }

    @Test fun speedAndSleepCommandRoundTrip() {
        assertEquals(LanProtocol.Action.SPEED, LanProtocol.Action.from("speed"))
        assertEquals(LanProtocol.Action.SLEEP, LanProtocol.Action.from("sleep"))

        val speed = LanModels.Command(LanProtocol.Action.SPEED, speed = 2.25f)
        assertEquals(speed, LanModels.Command.fromJson(JSONObject(speed.toJson().toString())))

        // 0.75× 慢放档：归一与跨端 JSON 往返都不能被当成非法值回退到 1×。
        val slow = LanModels.Command(LanProtocol.Action.SPEED, speed = 0.75f)
        assertEquals(slow, LanModels.Command.fromJson(JSONObject(slow.toJson().toString())))
        assertEquals(0.75f, PlaybackSpeed.normalize(0.75f))
        assertEquals(0.75f, PlaybackSpeed.options.first())
        assertEquals(0, PlaybackSpeed.indexOf(0.75f))

        val sleep = LanModels.Command(
            LanProtocol.Action.SLEEP, sleepMode = LanModels.Sleep.EPISODES,
            sleepValue = 3, sleepAction = LanModels.Sleep.ACTION_EXIT,
        )
        assertEquals(sleep, LanModels.Command.fromJson(JSONObject(sleep.toJson().toString())))

        val cancel = LanModels.Command(LanProtocol.Action.SLEEP, sleepMode = LanModels.Sleep.OFF)
        assertEquals(cancel, LanModels.Command.fromJson(JSONObject(cancel.toJson().toString())))

        // 旧端报文缺字段：倍速 0 表示未携带，睡眠模式关闭、动作暂停、数值不越界。
        val legacy = LanModels.Command.fromJson(JSONObject().put("action", "sleep"))
        assertEquals(0f, legacy?.speed)
        assertEquals(LanModels.Sleep.OFF, legacy?.sleepMode)
        assertEquals(0, legacy?.sleepValue)
        assertEquals(LanModels.Sleep.ACTION_PAUSE, legacy?.sleepAction)
        val clamped = LanModels.Command.fromJson(JSONObject()
            .put("action", "sleep").put("sleepMode", -2).put("sleepValue", 99999).put("sleepAction", 5))
        assertEquals(LanModels.Sleep.OFF, clamped?.sleepMode)
        assertEquals(999, clamped?.sleepValue)
        assertEquals(LanModels.Sleep.ACTION_PAUSE, clamped?.sleepAction)
    }

    @Test fun handoffAckAndFallbackPacket() {
        val pb = LanModels.Playback("s1", "剧A", episodes = listOf("e1", "e2"), positionMs = 5_000L)
        val full = LanModels.handoffJson(pb, 42L)
        assertEquals(42L, full.optLong("requestId"))
        assertEquals(2, full.optJSONArray("episodes")!!.length())
        val lean = LanModels.handoffJson(pb, 42L, includeEpisodes = false)
        assertEquals(0, lean.optJSONArray("episodes")!!.length())
        assertEquals(5_000L, lean.optLong("positionMs"))

        val ack = LanModels.HandoffAck(42L, true, "剧A")
        assertEquals(ack, LanModels.HandoffAck.fromJson(JSONObject(ack.toJson().toString())))
        assertEquals(LanProtocol.Type.HANDOFF_ACK, LanProtocol.Type.from("handoff_ack"))
        assertEquals(LanProtocol.Type.SYNC_REQUEST, LanProtocol.Type.from("sync_request"))
    }

    @Test fun syncMergeFavoritesAndHistory() {
        val a = Series("s1", "剧A", cover = "", tags = "古装", episodes = listOf("e1"))
        val b = Series("s1", "", cover = "https://c", tags = "", episodes = listOf("e1", "e2"))
        val merged = LanModels.SyncMerge.favorites(listOf(a), listOf(b))
        assertEquals(1, merged.size)
        assertEquals("剧A", merged[0].title)
        assertEquals("https://c", merged[0].cover)
        assertEquals("古装", merged[0].tags)
        assertEquals(2, merged[0].episodes.size)

        val old = BackupProgress(a, "e1", 0, 1000L, 60_000L, false, 100L)
        val newer = BackupProgress(a, "e2", 1, 5000L, 60_000L, false, 200L)
        assertEquals("e2", LanModels.SyncMerge.history(listOf(old), listOf(newer)).first().episodeId)
        assertEquals("e2", LanModels.SyncMerge.history(listOf(newer), listOf(old)).first().episodeId)
    }

    @Test fun syncMergeWatchTimeAndSessions() {
        val local = mapOf("2026-12-22" to mapOf("s1" to 100L, "s2" to 40L))
        val remote = mapOf("2026-12-22" to mapOf("s1" to 60L, "s3" to 30L))
        val merged = LanModels.SyncMerge.watchDays(local, remote)
        assertEquals(100L, merged["2026-12-22"]!!["s1"])
        assertEquals(40L, merged["2026-12-22"]!!["s2"])
        assertEquals(30L, merged["2026-12-22"]!!["s3"])

        val row = LanModels.SyncMerge.SessionRow("s1", "剧A", "short", 1000L, 2000L, 60L)
        assertEquals(1, LanModels.SyncMerge.sessions(listOf(row), listOf(row)).size)
        assertEquals(2, LanModels.SyncMerge.sessions(listOf(row), listOf(row.copy(startAt = 3000L))).size)
    }

    @Test fun playbackCarriesDroppedFocusAndVisibleDanmaku() {
        val focus = LanModels.DroppedDanmaku("焦点没排上", 61_000L, repeat = 18, fromFocus = true)
        val scroll = LanModels.DroppedDanmaku("滚动没排上", 62_000L, repeat = 6, fromFocus = false)
        val visible = LanModels.DroppedDanmaku("此刻正常显示", 58_000L, repeat = 9, fromFocus = true)
        val pb = LanModels.Playback(
            seriesId = "s1", episodeIndex = 2, positionMs = 60_000L,
            droppedDanmaku = listOf(focus, scroll),
            visibleDanmaku = listOf(visible),
        )
        val decoded = LanModels.Playback.fromJson(JSONObject(pb.toJson().toString()))
        assertEquals(listOf(focus, scroll), decoded.droppedDanmaku)
        assertEquals(listOf(visible), decoded.visibleDanmaku)
        assertTrue(decoded.droppedDanmaku[0].fromFocus)
        assertEquals(18, decoded.droppedDanmaku[0].repeat)
        // 旧端不带 visibleDanmaku 字段时保持兼容默认值。
        val legacyJson = JSONObject(pb.toJson().toString())
        legacyJson.remove("visibleDanmaku")
        legacyJson.optJSONArray("droppedDanmaku")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.remove("focus")
        }
        val legacy = LanModels.Playback.fromJson(legacyJson)
        assertEquals(emptyList<LanModels.DroppedDanmaku>(), legacy.visibleDanmaku)
        assertFalse(legacy.droppedDanmaku[0].fromFocus)
    }
}
