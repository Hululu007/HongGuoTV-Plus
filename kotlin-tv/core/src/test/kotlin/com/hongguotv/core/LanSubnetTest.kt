// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSubnetTest {

    @Test
    fun slash24_keepsClassicHostRange() {
        val local = LanSubnet.Local("192.168.1.100", 24)
        val hosts = LanSubnet.orderedHosts(local)
        assertEquals(254, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
        assertEquals("192.168.1.254", hosts.last())
        // orderedHosts 是子网全部可用主机（含本机）；scanTargets 会剔除本机地址。
        assertTrue(hosts.contains("192.168.1.100"))
        assertEquals(254, LanSubnet.hostCount(local))
    }

    @Test
    fun missingMask_fallsBackToSlash24() {
        val hosts = LanSubnet.orderedHosts(LanSubnet.Local("192.168.31.7", null))
        assertEquals(254, hosts.size)
        assertTrue(hosts.all { it.startsWith("192.168.31.") })
    }

    @Test
    fun slash23_coversBothAdjacent24Blocks() {
        val local = LanSubnet.Local("192.168.1.100", 23)
        val hosts = LanSubnet.orderedHosts(local)
        assertEquals(510, hosts.size)
        // 本机所在 /24 优先（整块 256 个可用主机），再扫相邻段。
        assertEquals("192.168.1.0", hosts[0])
        assertEquals("192.168.1.254", hosts[254])
        assertEquals("192.168.0.1", hosts[255])
        assertEquals("192.168.0.255", hosts[509])
        assertFalse(hosts.contains("192.168.0.0"))
        assertTrue(hosts.contains("192.168.1.0"))
    }

    @Test
    fun slash16_isCappedAndStartsWithOwnBlock() {
        val local = LanSubnet.Local("10.20.30.40", 16)
        val hosts = LanSubnet.orderedHosts(local)
        assertEquals(LanSubnet.MAX_SCAN_TARGETS, hosts.size)
        assertEquals("10.20.30.0", hosts.first())
        // 本机 /24 块整块 256 个地址在前，再按距离展开相邻 /24 块。
        assertEquals("10.20.30.255", hosts[255])
        assertEquals("10.20.29.0", hosts[256])
        assertEquals("10.20.31.0", hosts[512])
    }

    @Test
    fun slash25_staysInsideSubnet() {
        val hosts = LanSubnet.orderedHosts(LanSubnet.Local("192.168.1.200", 25))
        assertEquals(126, hosts.size)
        assertEquals("192.168.1.129", hosts.first())
        assertEquals("192.168.1.254", hosts.last())
    }

    @Test
    fun slash30_hasTwoHosts() {
        val hosts = LanSubnet.orderedHosts(LanSubnet.Local("192.168.1.5", 30))
        assertEquals(listOf("192.168.1.5", "192.168.1.6"), hosts)
    }

    @Test
    fun pointToPointAnd32_fallBackToSlash24() {
        val hosts = LanSubnet.orderedHosts(LanSubnet.Local("192.168.1.5", 32))
        assertEquals(254, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
    }

    @Test
    fun hugeSlash8_isClampedTo16AndCapped() {
        val local = LanSubnet.Local("10.1.2.3", 8)
        val hosts = LanSubnet.orderedHosts(local)
        assertEquals(LanSubnet.MAX_SCAN_TARGETS, hosts.size)
        assertTrue(hosts.all { it.startsWith("10.1.") })
    }

    @Test
    fun scanTargets_putsPreferredFirstAndExcludesSelfAndRespectsLimit() {
        val locals = listOf(
            LanSubnet.Local("192.168.1.100", 24),
            LanSubnet.Local("192.168.1.100", 24),
        )
        val targets = LanSubnet.scanTargets(locals, listOf("1.2.3.4", "192.168.1.100", "bad", "1.2.3.4"), limit = 10)
        assertEquals(10, targets.size)
        assertEquals("1.2.3.4", targets.first())
        assertFalse(targets.contains("192.168.1.100"))
        assertEquals(targets.size, targets.toSet().size)
        assertTrue(targets.drop(1).all { it.startsWith("192.168.1.") })
    }

    @Test
    fun scanTargets_multiInterfaceMergesWithoutDuplicates() {
        val targets = LanSubnet.scanTargets(
            listOf(
                LanSubnet.Local("192.168.1.10", 24),
                LanSubnet.Local("10.0.0.5", 24),
            ),
            limit = 600,
        )
        // 每段 /24 各排除本机地址：254 × 2 - 2 = 506。
        assertEquals(506, targets.size)
        assertEquals(506, targets.toSet().size)
    }

    @Test
    fun tunnelInterfacesAreExcludedFromLanAddresses() {
        assertTrue(LanProtocol.isTunnelInterfaceName("tun0"))
        assertTrue(LanProtocol.isTunnelInterfaceName("tun1"))
        assertTrue(LanProtocol.isTunnelInterfaceName("utun3"))
        assertTrue(LanProtocol.isTunnelInterfaceName("tap0"))
        assertTrue(LanProtocol.isTunnelInterfaceName("wg0"))
        assertTrue(LanProtocol.isTunnelInterfaceName("ppp0"))
        assertTrue(LanProtocol.isTunnelInterfaceName("TUN0"))
        assertFalse(LanProtocol.isTunnelInterfaceName("wlan0"))
        assertFalse(LanProtocol.isTunnelInterfaceName("eth0"))
        assertFalse(LanProtocol.isTunnelInterfaceName("rmnet_data0"))
        assertFalse(LanProtocol.isTunnelInterfaceName(null))
        assertTrue(LanProtocol.isCellularInterfaceName("rmnet_data0"))
        assertTrue(LanProtocol.isCellularInterfaceName("ccmni1"))
        assertTrue(LanProtocol.isCellularInterfaceName("wwan0"))
        assertFalse(LanProtocol.isCellularInterfaceName("wlan0"))
        assertFalse(LanProtocol.isCellularInterfaceName("eth0"))
        // 本机即便开着 VPN（tun0 占用 10.x 私有段）或蜂窝分配 CGNAT 10.x，枚举出的局域网地址也不含这些网卡。
        val interfaces = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val excludedIps = interfaces.filter {
            LanProtocol.isTunnelInterfaceName(it.name) || LanProtocol.isCellularInterfaceName(it.name)
        }.flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>().toSet()
        val lanIps = LanProtocol.localLanAddresses()
        assertTrue(lanIps.none { it in excludedIps })
    }

    @Test
    fun discoveryBroadcastTargets_followPhysicalAddressesOnly() {
        val wifi = LanProtocol.parseLanIpv4("192.168.31.20")!!
        val targets = LanDiscovery.computeBroadcastTargets(listOf(wifi))
        assertTrue(targets.any { it.hostAddress == "255.255.255.255" })
        assertTrue(targets.none { it.hostAddress?.startsWith("10.") == true })

        // 纯蜂窝/VPN、拿不到物理局域网 IPv4：绝不发 255.255.255.255 盲广播。
        val empty = LanDiscovery.computeBroadcastTargets(emptyList())
        assertTrue(empty.isEmpty())

        // 非站点本地地址（如公网地址误传）也不触发受限广播。
        val publicIp = java.net.InetAddress.getByName("8.8.8.8") as java.net.Inet4Address
        assertTrue(LanDiscovery.computeBroadcastTargets(listOf(publicIp)).isEmpty())

        // 回环测试允许 127.0.0.1。
        val loop = LanProtocol.parseLanIpv4("127.0.0.1", allowLoopback = true)!!
        val loopTargets = LanDiscovery.computeBroadcastTargets(listOf(loop), allowLoopback = true)
        assertTrue(loopTargets.any { it.hostAddress == "127.0.0.1" })
        assertTrue(loopTargets.none { it.hostAddress == "255.255.255.255" })
    }

    @Test
    fun broadcastAndNetworkMath() {
        val ip = LanSubnet.parseIpv4("192.168.1.100")!!
        assertEquals("192.168.1.0", LanSubnet.formatIpv4(LanSubnet.network(ip, 24)))
        assertEquals("192.168.1.255", LanSubnet.formatIpv4(LanSubnet.broadcast(ip, 24)))
        assertEquals("192.168.0.0", LanSubnet.formatIpv4(LanSubnet.network(ip, 23)))
        assertEquals("192.168.1.255", LanSubnet.formatIpv4(LanSubnet.broadcast(ip, 23)))
    }
}
