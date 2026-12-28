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
        assertEquals(0, sent.first().getInt("seq"))
        assertEquals(1, sent[1].getInt("seq"))
        assertEquals(outcome.totalParts, sent.first().getInt("total"))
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
            val res = LanSyncAssembler.accept(
                peerId = "tv-1",
                syncId = w.getString("syncId"),
                total = w.getInt("total"),
                seq = w.getInt("seq"),
                chunk = w.getJSONObject("part"),
                now = 1_000L + index,
            )
            assertTrue("未收齐不得提交半包", res is LanSyncAssembler.Result.Progress)
        }
        val last = reordered.last()
        val complete = LanSyncAssembler.accept(
            peerId = "tv-1",
            syncId = last.getString("syncId"),
            total = last.getInt("total"),
            seq = last.getInt("seq"),
            chunk = last.getJSONObject("part"),
            now = 2_000L,
        )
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

        val first = LanSyncAssembler.accept("tv-1", "tx-abort", 3, 0, JSONObject().put("favorites", JSONArray()), 1_000L)
        assertTrue(first is LanSyncAssembler.Result.Progress)
        assertEquals(1, LanSyncAssembler.pendingCount())
        LanSyncAssembler.abort("tv-1", "tx-abort")
        assertEquals(0, LanSyncAssembler.pendingCount())
        val second = LanSyncAssembler.accept("tv-1", "tx-abort", 3, 1, JSONObject().put("favorites", JSONArray()), 1_100L)
        assertTrue(second is LanSyncAssembler.Result.Progress)
        val third = LanSyncAssembler.accept("tv-1", "tx-abort", 3, 2, JSONObject().put("favorites", JSONArray()), 1_200L)
        assertTrue("中止后的剩余分片不得凑成完整包", third is LanSyncAssembler.Result.Progress)
        LanSyncAssembler.clear()
    }

    @Test fun newTransactionIsolatesOldPartialChunks() {
        LanSyncAssembler.clear()
        val oldPart = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "stale")))
        val newPart = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "fresh")))
        LanSyncAssembler.accept("tv-1", "old-tx", 2, 0, oldPart, now = 1_000L, txCreatedAt = 1_000L)
        // 同设备新事务到达，旧事务残留分片必须被隔离。
        val p1 = LanSyncAssembler.accept("tv-1", "new-tx", 2, 0, newPart, now = 1_100L, txCreatedAt = 1_100L)
        assertTrue(p1 is LanSyncAssembler.Result.Progress)
        assertEquals(1, LanSyncAssembler.pendingCount())
        // 乱序到达的旧事务尾片不得误清新事务，也不得与新事务混装。
        val stale = LanSyncAssembler.accept("tv-1", "old-tx", 2, 1, oldPart, now = 1_200L, txCreatedAt = 1_000L)
        assertTrue(stale is LanSyncAssembler.Result.Dropped)
        val complete = LanSyncAssembler.accept("tv-1", "new-tx", 2, 1, newPart, now = 1_300L, txCreatedAt = 1_100L)
        assertTrue(complete is LanSyncAssembler.Result.Complete)
        val items = (complete as LanSyncAssembler.Result.Complete).payload.getJSONArray("favorites")
        assertEquals(2, items.length())
        assertEquals("fresh", items.getJSONObject(0).getString("id"))
        assertEquals("fresh", items.getJSONObject(1).getString("id"))
    }

    @Test fun duplicateChunkAndTtlExpiry() {
        LanSyncAssembler.clear()
        val chunk = JSONObject().put("favorites", JSONArray().put(JSONObject().put("id", "dup")))
        LanSyncAssembler.accept("tv-1", "tx-ttl", 2, 0, chunk, 1_000L)
        LanSyncAssembler.accept("tv-1", "tx-ttl", 2, 0, chunk, 1_010L)
        // 过期清理应在下一次 accept 时淘汰旧事务。
        val expiredAt = 1_010L + LanSyncAssembler.SYNC_ASSEMBLY_TTL_MS + 1L
        val res = LanSyncAssembler.accept(
            "tv-1", "tx-ttl", 2, 1, chunk,
            now = expiredAt, txCreatedAt = expiredAt,
        )
        assertTrue(res is LanSyncAssembler.Result.Progress)
        assertEquals(1, LanSyncAssembler.pendingCount())
        LanSyncAssembler.clear()
        assertEquals(0, LanSyncAssembler.pendingCount())
    }
}
