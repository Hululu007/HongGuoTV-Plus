// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LanSyncTransactionTest {
    private fun payload(count: Int, tag: String = "a"): JSONObject {
        val arr = JSONArray()
        repeat(count) { i ->
            arr.put(JSONObject().put("id", "$tag-$i").put("title", "${tag}标题${i}_${"x".repeat(64)}"))
        }
        return JSONObject().put("favorites", arr).put("manualSync", true)
    }

    private fun acceptWrapper(
        peerId: String,
        w: JSONObject,
        now: Long,
    ): LanSyncAssembler.Result = LanSyncAssembler.accept(
        peerId = peerId,
        syncId = w.getString("syncId"),
        total = w.getInt("total"),
        seq = w.getInt("seq"),
        chunk = w.getJSONObject("part"),
        now = now,
        txEpoch = w.optString("txEpoch"),
        txSeq = w.optLong("txSeq", -1L),
    )

    @Test fun senderStopsImmediatelyOnFailedChunk() {
        val sent = mutableListOf<JSONObject>()
        val outcome = LanSyncSender.send(payload(6000)) { wrapper ->
            sent += wrapper
            sent.size < 2 // 第 2 片发送失败
        }
        assertFalse(outcome.ok)
        assertFalse(outcome.oversized)
        assertTrue("负载应被切成多片", outcome.totalParts >= 3)
        assertEquals("失败后不得继续发送后续分片", 2, sent.size)
        assertEquals(outcome.syncId, sent.first().getString("syncId"))
        assertTrue(sent.all { it.getString("syncId") == outcome.syncId })
        assertTrue(outcome.txEpoch.isNotBlank())
        assertTrue(outcome.txSeq > 0L)
        assertTrue(sent.all { it.getString("txEpoch") == outcome.txEpoch })
        assertTrue(sent.all { it.getLong("txSeq") == outcome.txSeq })
        assertEquals(0, sent.first().getInt("seq"))
        assertEquals(1, sent[1].getInt("seq"))
        assertEquals(outcome.totalParts, sent.first().getInt("total"))
    }

    @Test fun senderUsesProcessEpochAndMonotonicSequenceWithoutClock() {
        val a = LanSyncSender.nextTransactionId()
        val b = LanSyncSender.nextTransactionId()
        assertEquals(a.first, b.first)
        assertTrue("同一发送进程内事务序号必须单调递增", b.second > a.second)
    }

    @Test fun senderStopsWhenFrameOversized() {
        val sent = mutableListOf<JSONObject>()
        val outcome = LanSyncSender.send(payload(40), maxFrameBytes = 1024) { sent += it; true }
        assertFalse(outcome.ok)
        assertTrue(outcome.oversized)
        assertTrue("超限分片不得发送", sent.isEmpty())
        assertTrue(outcome.syncId.isNotBlank())
    }

    @Test fun completeOnlyAfterAllChunksArrive_evenOutOfOrder() {
        val wrappers = mutableListOf<JSONObject>()
        val outcome = LanSyncSender.send(payload(6000)) { wrappers += it; true }
        assertTrue(outcome.ok)
        assertEquals(outcome.totalParts, wrappers.size)

        LanSyncAssembler.clear()
        val reordered = wrappers.reversed()
        reordered.dropLast(1).forEachIndexed { index, w ->
            val res = acceptWrapper("tv-1", w, 1_000L + index)
            assertTrue("未收齐不得提交半包", res is LanSyncAssembler.Result.Progress)
        }
        val last = reordered.last()
        val complete = acceptWrapper("tv-1", last, 2_000L)
        assertTrue(complete is LanSyncAssembler.Result.Complete)
        val merged = (complete as LanSyncAssembler.Result.Complete).payload
        assertEquals(6000, merged.getJSONArray("favorites").length())
        assertTrue(merged.getBoolean("manualSync"))
        assertEquals(0, LanSyncAssembler.pendingCount())
    }

    @Test fun abortClearsPendingAssembly() {
        LanSyncAssembler.clear()
        val a = LanSyncSender.abortFrame("tx-abort")
        assertEquals("tx-abort", a.getString("syncId"))
        assertTrue(LanProtocol.decodeEnvelope(
            LanProtocol.envelope(LanProtocol.Type.SYNC_ABORT, a).toString().toByteArray(Charsets.UTF_8),
        )?.first == LanProtocol.Type.SYNC_ABORT)

        val first = LanSyncAssembler.accept(
            "tv-1", "tx-abort", 3, 0, JSONObject().put("favorites", JSONArray()),
            1_000L, txEpoch = "e1", txSeq = 1L,
        )
        assertTrue(first is LanSyncAssembler.Result.Progress)
        assertEquals(1, LanSyncAssembler.pendingCount())
        LanSyncAssembler.abort("tv-1", "tx-abort")
        assertEquals(0, LanSyncAssembler.pendingCount())
        val second = LanSyncAssembler.accept(
            "tv-1", "tx-abort", 3, 1, JSONObject().put("favorites", JSONArray()),
            1_100L, txEpoch = "e1", txSeq = 1L,
        )
        assertTrue("已中止事务的迟到分片不得复活", second is LanSyncAssembler.Result.Dropped)
        val third = LanSyncAssembler.accept(
            "tv-1", "tx-abort", 3, 2, JSONObject().put("favorites", JSONArray()),
            1_200L, txEpoch = "e1", txSeq = 1L,
        )
        assertTrue("中止后的剩余分片不得凑成完整包", third is LanSyncAssembler.Result.Dropped)
        // 同一设备后续更高序号的新事务不受影响。
        val fresh = LanSyncAssembler.accept(
            "tv-1", "tx-after-abort", 3, 0, JSONObject().put("favorites", JSONArray()),
            1_300L, txEpoch = "e1", txSeq = 2L,
        )
        assertTrue(fresh is LanSyncAssembler.Result.Progress)
        LanSyncAssembler.clear()
    }

    @Test fun newTransactionIsolatesOldPartialChunks() {
        LanSyncAssembler.clear()
        val oldPart = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "stale")))
        val newPart = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "fresh")))
        LanSyncAssembler.accept("tv-1", "old-tx", 2, 0, oldPart, now = 1_000L, txEpoch = "e1", txSeq = 1L)
        // 同设备序号更高的新事务到达，旧事务残留分片必须被隔离。
        val p1 = LanSyncAssembler.accept("tv-1", "new-tx", 2, 0, newPart, now = 1_100L, txEpoch = "e1", txSeq = 2L)
        assertTrue(p1 is LanSyncAssembler.Result.Progress)
        assertEquals(1, LanSyncAssembler.pendingCount())
        // 乱序到达的旧事务尾片不得误清新事务，也不得与新事务混装。
        val stale = LanSyncAssembler.accept("tv-1", "old-tx", 2, 1, oldPart, now = 1_200L, txEpoch = "e1", txSeq = 1L)
        assertTrue(stale is LanSyncAssembler.Result.Dropped)
        val complete = LanSyncAssembler.accept("tv-1", "new-tx", 2, 1, newPart, now = 1_300L, txEpoch = "e1", txSeq = 2L)
        assertTrue(complete is LanSyncAssembler.Result.Complete)
        val items = (complete as LanSyncAssembler.Result.Complete).payload.getJSONArray("favorites")
        assertEquals(2, items.length())
        assertEquals("fresh", items.getJSONObject(0).getString("id"))
        assertEquals("fresh", items.getJSONObject(1).getString("id"))
    }

    @Test fun clockRollbackOfEitherSideDoesNotRejectNewTransaction() {
        LanSyncAssembler.clear()
        val stale = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "stale")))
        val fresh = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "fresh")))
        // 发送端 ts 大幅回拨、接收端 now 也回拨，但单调 txSeq 递增：新事务必须正常被接受。
        LanSyncAssembler.accept("tv-1", "tx-old", 2, 0, stale, now = 100_000L, txEpoch = "e1", txSeq = 7L)
        val first = LanSyncAssembler.accept(
            "tv-1", "tx-new", 2, 0, fresh,
            now = 1_000L, txEpoch = "e1", txSeq = 8L,
        )
        assertTrue("单调序号递增的新事务不得因时钟回拨被拒绝", first is LanSyncAssembler.Result.Progress)
        val dropped = LanSyncAssembler.accept(
            "tv-1", "tx-old", 2, 1, stale,
            now = 900L, txEpoch = "e1", txSeq = 7L,
        )
        assertTrue(dropped is LanSyncAssembler.Result.Dropped)
        val complete = LanSyncAssembler.accept(
            "tv-1", "tx-new", 2, 1, fresh,
            now = 800L, txEpoch = "e1", txSeq = 8L,
        )
        assertTrue(complete is LanSyncAssembler.Result.Complete)
        val items = (complete as LanSyncAssembler.Result.Complete).payload.getJSONArray("favorites")
        assertEquals("fresh", items.getJSONObject(0).getString("id"))
        assertEquals("fresh", items.getJSONObject(1).getString("id"))
        LanSyncAssembler.clear()
    }

    @Test fun newSenderEpochImmediatelySupersedesOldSender() {
        LanSyncAssembler.clear()
        val oldPart = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "old")))
        val newPart = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "new")))
        LanSyncAssembler.accept("tv-2", "tx-old", 2, 0, oldPart, now = 1_000L, txEpoch = "boot-A", txSeq = 99L)
        // 发送端进程重启：epoch 变化且序号从 1 重新计数，旧事务立即作废。
        val p1 = LanSyncAssembler.accept("tv-2", "tx-new", 2, 0, newPart, now = 1_050L, txEpoch = "boot-B", txSeq = 1L)
        assertTrue(p1 is LanSyncAssembler.Result.Progress)
        assertEquals(1, LanSyncAssembler.pendingCount())
        val stale = LanSyncAssembler.accept("tv-2", "tx-old", 2, 1, oldPart, now = 1_100L, txEpoch = "boot-A", txSeq = 99L)
        assertTrue(stale is LanSyncAssembler.Result.Dropped)
        val complete = LanSyncAssembler.accept("tv-2", "tx-new", 2, 1, newPart, now = 1_150L, txEpoch = "boot-B", txSeq = 1L)
        assertTrue(complete is LanSyncAssembler.Result.Complete)
        LanSyncAssembler.clear()
    }

    @Test fun legacyChunksWithoutSequenceStillAssemble() {
        LanSyncAssembler.clear()
        val part = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "legacy")))
        val p1 = LanSyncAssembler.accept("tv-3", "legacy-tx", 2, 0, part, now = 1_000L)
        val p2 = LanSyncAssembler.accept("tv-3", "legacy-tx", 2, 1, part, now = 1_100L)
        assertTrue(p1 is LanSyncAssembler.Result.Progress)
        assertTrue(p2 is LanSyncAssembler.Result.Complete)
        assertEquals(2, (p2 as LanSyncAssembler.Result.Complete).payload.getJSONArray("favorites").length())
        LanSyncAssembler.clear()
    }

    @Test fun duplicateChunkAndTtlExpiry() {
        LanSyncAssembler.clear()
        val chunk = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "dup")))
        LanSyncAssembler.accept("tv-1", "tx-ttl", 2, 0, chunk, 1_000L, txEpoch = "e1", txSeq = 3L)
        LanSyncAssembler.accept("tv-1", "tx-ttl", 2, 0, chunk, 1_010L, txEpoch = "e1", txSeq = 3L)
        // 过期清理应在下一次 accept 时淘汰旧事务；其迟到分片不得复活。
        val expiredAt = 1_010L + LanSyncAssembler.SYNC_ASSEMBLY_TTL_MS + 1L
        val stale = LanSyncAssembler.accept(
            "tv-1", "tx-ttl", 2, 1, chunk,
            now = expiredAt, txEpoch = "e1", txSeq = 3L,
        )
        assertTrue(stale is LanSyncAssembler.Result.Dropped)
        val fresh = LanSyncAssembler.accept(
            "tv-1", "tx-after-ttl", 2, 0, chunk,
            now = expiredAt, txEpoch = "e1", txSeq = 4L,
        )
        assertTrue(fresh is LanSyncAssembler.Result.Progress)
        assertEquals(1, LanSyncAssembler.pendingCount())
        LanSyncAssembler.clear()
        assertEquals(0, LanSyncAssembler.pendingCount())
    }
}
