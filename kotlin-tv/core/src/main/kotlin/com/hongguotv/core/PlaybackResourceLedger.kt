// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.IdentityHashMap

/**
 * 播放会话级资源账本：登记每个 ExoPlayer / RemoteVideo 的创建与释放，
 * 用于识别重复释放、未释放泄漏，并在会话退出时强制回收遗漏资源。
 *
 * 纯 JVM、线程安全；按引用身份而非 equals 跟踪（播放器/流没有值相等语义）。
 */
class PlaybackResourceLedger {
    enum class ReleaseOutcome { RELEASED, ALREADY_RELEASED, UNKNOWN }

    data class Snapshot(
        val livePlayers: Int,
        val liveRemotes: Int,
        val createdPlayers: Long,
        val releasedPlayers: Long,
        val createdRemotes: Long,
        val releasedRemotes: Long,
        val duplicateReleases: Long,
        val unknownReleases: Long,
        val peakLivePlayers: Int,
        val peakLiveRemotes: Int,
    ) {
        val liveTotal: Int get() = livePlayers + liveRemotes
    }

    data class Leaks(val players: List<Any>, val remotes: List<Any>) {
        val isEmpty: Boolean get() = players.isEmpty() && remotes.isEmpty()
    }

    /**
     * 按引用身份记录「已释放但对象仍存活」的实例，用于让重复释放仍返回 ALREADY_RELEASED；
     * 只持弱引用，资源被业务侧松手后即可 GC，避免账本随长时间播放无限堆积对象与内存。
     */
    private class WeakIdentitySet {
        private val refs = HashMap<WeakReference<Any>, Boolean>()
        private val queue = ReferenceQueue<Any>()

        @Synchronized fun add(value: Any) {
            expunge()
            refs[WeakReference(value, queue)] = true
        }

        @Synchronized fun contains(value: Any): Boolean {
            expunge()
            return refs.keys.any { it.get() === value }
        }

        private fun expunge() {
            while (true) {
                val cleared = queue.poll() ?: break
                refs.remove(cleared)
            }
        }
    }

    private val lock = Any()
    /** 只保存仍存活（未释放）的资源；释放后立即摘除强引用。 */
    private val players = IdentityHashMap<Any, Boolean>()
    private val remotes = IdentityHashMap<Any, Boolean>()
    private val releasedPlayersSet = WeakIdentitySet()
    private val releasedRemotesSet = WeakIdentitySet()
    private var createdPlayers = 0L
    private var releasedPlayers = 0L
    private var createdRemotes = 0L
    private var releasedRemotes = 0L
    private var duplicateReleases = 0L
    private var unknownReleases = 0L
    private var peakLivePlayers = 0
    private var peakLiveRemotes = 0

    fun trackPlayer(resource: Any) {
        synchronized(lock) {
            if (players.containsKey(resource)) return
            players[resource] = true
            createdPlayers++
            val live = players.size
            if (live > peakLivePlayers) peakLivePlayers = live
        }
    }

    fun releasePlayer(resource: Any): ReleaseOutcome =
        release(players, releasedPlayersSet, resource, isPlayer = true)

    fun trackRemote(resource: Any) {
        synchronized(lock) {
            if (remotes.containsKey(resource)) return
            remotes[resource] = true
            createdRemotes++
            val live = remotes.size
            if (live > peakLiveRemotes) peakLiveRemotes = live
        }
    }

    fun releaseRemote(resource: Any): ReleaseOutcome =
        release(remotes, releasedRemotesSet, resource, isPlayer = false)

    private fun release(
        table: IdentityHashMap<Any, Boolean>,
        released: WeakIdentitySet,
        resource: Any,
        isPlayer: Boolean,
    ): ReleaseOutcome = synchronized(lock) {
        when {
            table.remove(resource) != null -> {
                released.add(resource)
                if (isPlayer) releasedPlayers++ else releasedRemotes++
                ReleaseOutcome.RELEASED
            }
            released.contains(resource) -> {
                duplicateReleases++
                ReleaseOutcome.ALREADY_RELEASED
            }
            else -> {
                unknownReleases++
                ReleaseOutcome.UNKNOWN
            }
        }
    }

    fun openPlayers(): List<Any> = synchronized(lock) { players.keys.toList() }

    fun openRemotes(): List<Any> = synchronized(lock) { remotes.keys.toList() }

    /** 取出仍存活资源并标记为已释放：会话退出时用来检测/回收泄漏。 */
    fun forceReleaseOpen(): Leaks = synchronized(lock) {
        val openPlayers = players.keys.toList()
        val openRemotes = remotes.keys.toList()
        players.clear()
        remotes.clear()
        openPlayers.forEach { releasedPlayersSet.add(it); releasedPlayers++ }
        openRemotes.forEach { releasedRemotesSet.add(it); releasedRemotes++ }
        Leaks(openPlayers, openRemotes)
    }

    fun snapshot(): Snapshot = synchronized(lock) {
        Snapshot(
            livePlayers = players.size,
            liveRemotes = remotes.size,
            createdPlayers = createdPlayers,
            releasedPlayers = releasedPlayers,
            createdRemotes = createdRemotes,
            releasedRemotes = releasedRemotes,
            duplicateReleases = duplicateReleases,
            unknownReleases = unknownReleases,
            peakLivePlayers = peakLivePlayers,
            peakLiveRemotes = peakLiveRemotes,
        )
    }
}
