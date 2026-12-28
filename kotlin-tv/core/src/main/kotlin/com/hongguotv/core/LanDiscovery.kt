// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.json.JSONObject
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 局域网设备发现：UDP 广播心跳 + 被动监听，只认 IPv4 站点本地地址。
 *
 * 两端都绑定 [LanProtocol.DISCOVERY_PORT]（SO_REUSEADDR），各自周期广播自己的
 * [LanProtocol.Device]（含角色、TCP 端口、设备名）；收到对端广播即更新设备表并回调。
 * 超过 [LanProtocol.DEVICE_TTL_MS] 未见心跳的设备自动移除。
 */
class LanDiscovery(
    private val address: Inet4Address,
    private val self: LanProtocol.Device,
    private val onDevicesChanged: (List<LanProtocol.Device>) -> Unit,
    private val allowLoopback: Boolean = false,
    private val beaconIntervalMs: Long = LanProtocol.BEACON_INTERVAL_MS,
    private val deviceTtlMs: Long = LanProtocol.DEVICE_TTL_MS,
    /**
     * 把广播 socket 显式绑定到物理 Wi-Fi 网络（绕开 VPN TUN），返回是否绑定成功。
     * 绑定失败时本类只收不发（除回环测试外不再发任何广播），绝不退化为走默认路由把广播灌进 VPN。
     */
    private val bindSocketToLan: (DatagramSocket) -> Boolean = { true },
    /** 提供当前物理 Wi-Fi / 有线的 IPv4 列表（与绑定 socket 的网络同源），用于计算子网广播目标。 */
    private val lanAddressesProvider: () -> List<Inet4Address> = { listOf(address) },
) : Closeable {
    private val stopped = AtomicBoolean(false)
    private val devices = ConcurrentHashMap<String, LanProtocol.Device>()
    private val socket: DatagramSocket
    private val physicalBindOk: Boolean
    /** 网卡/Wi-Fi 切换后需要动态刷新，否则一直往旧网段发广播，必须重启发现服务才能连上。 */
    @Volatile private var targets: List<InetAddress>
    private val beaconBytes: ByteArray
    private val thread: Thread

    init {
        require(LanProtocol.isLanAddress(address, allowLoopback)) { "发现服务必须绑定局域网 IPv4" }
        // 必须绑定通配地址 0.0.0.0:9898 才能收到发往广播地址（子网广播 / 255.255.255.255）的 UDP 包。
        // 若绑定具体单播 IP，内核只投递目的地址等于该单播 IP 的包，广播心跳会被丢弃，
        // 这正是「同一 Wi-Fi 却互相搜不到」的根因。
        socket = DatagramSocket(null).apply {
            reuseAddress = true
            broadcast = true
            soTimeout = 300
            bind(InetSocketAddress(LanProtocol.DISCOVERY_PORT))
        }
        // 先绑定物理网络再算广播目标：避免受限/子网广播被默认路由送进 VPN 的 tun0 触发隧道内转发环路。
        physicalBindOk = runCatching { bindSocketToLan(socket) }.getOrDefault(false)
        targets = computeTargets()
        beaconBytes = LanProtocol.envelope(
            LanProtocol.Type.BEACON,
            self.copy(address = address.hostAddress).toJson().put("ts", System.currentTimeMillis()),
        ).toString().toByteArray(Charsets.UTF_8)
        thread = Thread({ serve() }, "hongguotv-lan-discovery").apply { isDaemon = true; start() }
    }

    /** 只向已绑定的物理局域网网段发广播；物理网卡绑定失败或纯蜂窝/VPN 时不发受限广播。 */
    private fun computeTargets(): List<InetAddress> {
        if (!physicalBindOk) {
            return if (allowLoopback) listOf(InetAddress.getByName("127.0.0.1")) else emptyList()
        }
        return computeBroadcastTargets(lanAddressesProvider(), allowLoopback)
    }

    companion object {
        /** close() 等待发现线程退出的上限，避免异常阻塞调用线程。 */
        const val CLOSE_JOIN_TIMEOUT_MS = 1_000L

        /** 纯函数：由物理局域网 IPv4 列表计算子网广播 + 255.255.255.255，供单测直接验证边界。 */
        internal fun computeBroadcastTargets(
            lanAddrs: List<Inet4Address>,
            allowLoopback: Boolean = false,
        ): List<InetAddress> = linkedSetOf<InetAddress>().apply {
            val usable = lanAddrs.filter { it.isSiteLocalAddress }
            usable.forEach { addr ->
                LanProtocol.subnetBroadcast(addr)?.let { add(it) }
            }
            if (usable.isNotEmpty()) add(InetAddress.getByName("255.255.255.255"))
            if (allowLoopback) add(InetAddress.getByName("127.0.0.1"))
        }.toList()
    }

    fun devices(): List<LanProtocol.Device> {
        prune()
        return devices.values.sortedBy { it.name }
    }

    override fun close() {
        stopped.set(true)
        runCatching { socket.close() }
        // 有限等待服务线程退出，避免快速反复启停时新旧广播线程并存、重复绑定端口。
        // 若从发现线程自身回调链进入 close，则跳过等待以防自死锁。
        if (Thread.currentThread() != thread) {
            runCatching { thread.join(CLOSE_JOIN_TIMEOUT_MS) }
        }
    }

    private fun serve() {
        var lastBeacon = 0L
        var lastPrune = 0L
        var lastTargetsRefresh = 0L
        val buffer = ByteArray(LanProtocol.MAX_JSON_BYTES.coerceAtMost(8192))
        try {
            while (!stopped.get()) {
                val now = System.currentTimeMillis()
                if (now - lastTargetsRefresh >= 3_000L) {
                    lastTargetsRefresh = now
                    val refreshed = computeTargets()
                    if (refreshed != targets) targets = refreshed
                }
                if (now - lastBeacon >= beaconIntervalMs) {
                    lastBeacon = now
                    broadcastBeacon()
                }
                if (now - lastPrune >= 500L) {
                    lastPrune = now
                    if (prune()) notifyChanged()
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    handle(packet)
                } catch (_: SocketTimeoutException) {
                    // 周期性回到循环顶部发心跳与清理。
                }
            }
        } catch (_: Exception) {
            // 关闭 socket 会使 receive 抛异常，正常退出。
        }
    }

    private fun broadcastBeacon() {
        val packet = DatagramPacket(beaconBytes, beaconBytes.size)
        for (target in targets) {
            runCatching {
                packet.address = target
                packet.port = LanProtocol.DISCOVERY_PORT
                socket.send(packet)
            }
        }
    }

    private fun handle(packet: DatagramPacket) {
        if (!LanProtocol.isLanAddress(packet.address, allowLoopback)) return
        val payload = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
        val decoded = LanProtocol.decodeEnvelope(payload) ?: return
        if (decoded.first != LanProtocol.Type.BEACON) return
        val device = LanProtocol.Device.fromJson(
            decoded.second,
            address = packet.address.hostAddress,
            seenAt = System.currentTimeMillis(),
        )?.copy(address = packet.address.hostAddress.orEmpty()) ?: return
        if (device.id == self.id) return
        if (device.tcpPort <= 0 || device.tcpPort > 65535) return
        val previous = devices[device.id]
        devices[device.id] = device
        if (previous == null || previous.name != device.name || previous.tcpPort != device.tcpPort || previous.address != device.address) {
            notifyChanged()
        }
    }

    /** 移除超时设备；返回是否有变化。 */
    private fun prune(): Boolean {
        val cutoff = System.currentTimeMillis() - deviceTtlMs
        val expired = devices.entries.filter { it.value.lastSeenMs < cutoff }.map { it.key }
        return if (expired.isEmpty()) false else {
            expired.forEach { devices.remove(it) }
            true
        }
    }

    private fun notifyChanged() {
        val snapshot = devices.values.sortedBy { it.name }
        runCatching { onDevicesChanged(snapshot) }
    }
}
