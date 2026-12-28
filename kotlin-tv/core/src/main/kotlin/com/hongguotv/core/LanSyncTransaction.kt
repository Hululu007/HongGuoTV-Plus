// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import java.util.UUID

/**
 * 局域网分片同步的事务管理（纯 JVM，便于单测）。
 *
 * 发送端用 [LanSyncSender] 为每轮同步分配全局唯一 [syncId]，任意一片超限或发送失败即终止本轮；
 * 接收端用 [LanSyncAssembler] 按事务组装，只在全部分片到齐后提交完整负载，
 * 并支持 [LanProtocol.Type.SYNC_ABORT] 中止与同 peer 新事务隔离旧半包。
 */
object LanSyncSender {
    /** 与接收端一致的分片总数上限。 */
    const val MAX_SYNC_PARTS = LanSyncAssembler.MAX_SYNC_PARTS

    data class Outcome(
        val syncId: String,
        val sentParts: Int,
        val totalParts: Int,
        val ok: Boolean,
        val oversized: Boolean,
    )

    /**
     * 以明确事务 ID 发送一轮同步负载；任一片超限或 [send] 返回 false 立即终止，
     * 绝不继续发送后续分片。调用方在失败时把 [Outcome.syncId] 通过 SYNC_ABORT 通知对端。
     */
    fun send(
        payload: JSONObject,
        maxFrameBytes: Int = LanProtocol.MAX_JSON_BYTES,
        send: (JSONObject) -> Boolean,
    ): Outcome {
        val syncId = UUID.randomUUID().toString()
        val parts = LanSyncChunker.split(payload)
        if (parts.size > MAX_SYNC_PARTS) {
            return Outcome(syncId, 0, parts.size, ok = false, oversized = true)
        }
        var sent = 0
        val sentAt = System.currentTimeMillis()
        parts.forEachIndexed { index, part ->
            val wrapper = JSONObject()
                .put("syncId", syncId)
                .put("ts", sentAt)
                .put("seq", index)
                .put("total", parts.size)
                .put("part", part)
            if (wrapper.toString().toByteArray(Charsets.UTF_8).size > maxFrameBytes) {
                return Outcome(syncId, sent, parts.size, ok = false, oversized = true)
            }
            if (!send(wrapper)) {
                return Outcome(syncId, sent, parts.size, ok = false, oversized = false)
            }
            sent++
        }
        return Outcome(syncId, sent, parts.size, ok = true, oversized = false)
    }

    /** 构造中止指定事务的控制帧负载。 */
    fun abortFrame(syncId: String): JSONObject = JSONObject().put("syncId", syncId)
}

/** 接收端分片同步组装器：仅主线程访问，方法同步以保证事务状态一致。 */
object LanSyncAssembler {
    const val MAX_SYNC_PARTS = 128
    const val MAX_SYNC_ASSEMBLY_BYTES = 8 * 1024 * 1024
    const val SYNC_ASSEMBLY_TTL_MS = 30_000L
    /** 同时组装的分片同步任务上限（全局），防止大量未完成任务累积 JSON 分片。 */
    const val MAX_INCOMING_SYNCS = 8
    /** 单台设备同时在途的同步任务上限。 */
    const val MAX_INCOMING_SYNCS_PER_PEER = 2
    /** 全部未完成同步任务的总字节上限。 */
    const val MAX_INCOMING_SYNC_TOTAL_BYTES = 16 * 1024 * 1024
    const val MAX_SYNC_ID_LENGTH = 64

    sealed class Result {
        object Dropped : Result()
        object Progress : Result()
        data class Complete(val payload: JSONObject) : Result()
    }

    private data class IncomingSync(
        val total: Int,
        val parts: Array<JSONObject?>,
        var bytes: Int,
        val createdAt: Long,
        var updatedAt: Long,
    )

    private val tasks = HashMap<String, IncomingSync>()

    /**
     * 收一片并维护事务状态：
     * - 同 peer 出现更新的事务（按发送端 ts）时清理其旧在途事务，迟到的旧事务分片直接丢弃；
     * - 只有全部分片到齐且合并成功才返回 [Result.Complete]，否则绝不提交半包；
     * - 重复分片不重复累计字节数。
     */
    @Synchronized
    fun accept(
        peerId: String,
        syncId: String,
        total: Int,
        seq: Int,
        chunk: JSONObject,
        now: Long = System.currentTimeMillis(),
        txCreatedAt: Long = now,
    ): Result {
        val id = syncId.take(MAX_SYNC_ID_LENGTH)
        if (id.isBlank() || total !in 1..MAX_SYNC_PARTS || seq !in 0 until total) return Result.Dropped
        val size = chunk.toString().toByteArray(Charsets.UTF_8).size
        if (size > LanProtocol.MAX_JSON_BYTES) return Result.Dropped
        tasks.entries.removeAll { now - it.value.updatedAt > SYNC_ASSEMBLY_TTL_MS }

        val key = "$peerId|$id"
        val peerPrefix = "$peerId|"
        val current = tasks.entries.filter { it.key.startsWith(peerPrefix) }.maxByOrNull { it.value.createdAt }
        if (current != null && current.key != key) {
            if (txCreatedAt < current.value.createdAt) {
                // 乱序到达的旧事务迟到分片：直接丢弃，避免误清新事务。
                return Result.Dropped
            }
            // 更新的事务开始：清理同一设备的旧在途事务，避免新旧半包混装。
            tasks.keys.filter { it.startsWith(peerPrefix) && it != key }.forEach { tasks.remove(it) }
        }
        val existing = tasks[key]
        // 同一 syncId 被声明成不同分片总数：旧组装作废。
        if (existing != null && existing.total != total) tasks.remove(key)
        var entry = tasks[key]
        if (entry == null) {
            if (tasks.size >= MAX_INCOMING_SYNCS) {
                tasks.entries.minByOrNull { it.value.updatedAt }?.key?.let { tasks.remove(it) }
            }
            var totalBytes = tasks.values.sumOf { it.bytes.toLong() }
            if (totalBytes + size > MAX_INCOMING_SYNC_TOTAL_BYTES) {
                val oldestFirst = tasks.entries.sortedBy { it.value.updatedAt }
                for ((oldKey, oldEntry) in oldestFirst) {
                    if (totalBytes + size <= MAX_INCOMING_SYNC_TOTAL_BYTES) break
                    if (tasks.remove(oldKey) != null) totalBytes -= oldEntry.bytes.toLong()
                }
                if (totalBytes + size > MAX_INCOMING_SYNC_TOTAL_BYTES) return Result.Dropped
            }
            entry = IncomingSync(total, arrayOfNulls(total), 0, txCreatedAt, now).also { tasks[key] = it }
        }
        val active = entry
        if (active.parts[seq] == null) active.bytes += size
        if (active.bytes > MAX_SYNC_ASSEMBLY_BYTES) {
            tasks.remove(key)
            return Result.Dropped
        }
        active.parts[seq] = chunk
        active.updatedAt = now
        if (!active.parts.all { it != null }) return Result.Progress
        tasks.remove(key)
        val merged = runCatching { LanSyncChunker.merge(active.parts.filterNotNull()) }.getOrNull()
            ?: return Result.Dropped
        return Result.Complete(merged)
    }

    /** 中止事务：收到 SYNC_ABORT 或连接重建时丢弃已缓存分片；[syncId] 为空则清该 peer 全部事务。 */
    @Synchronized
    fun abort(peerId: String, syncId: String) {
        val id = syncId.take(MAX_SYNC_ID_LENGTH)
        if (id.isBlank()) {
            val prefix = "$peerId|"
            tasks.keys.removeAll { it.startsWith(prefix) }
        } else {
            tasks.remove("$peerId|$id")
        }
    }

    /** 断连/停通道时清空全部在途事务。 */
    @Synchronized
    fun clear() {
        tasks.clear()
    }

    /** 当前在途事务数（诊断/单测用）。 */
    @Synchronized
    fun pendingCount(): Int = tasks.size
}
