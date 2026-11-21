package com.lanxiangqi.app.net

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 自动搜索局域网房间，三路并行：
 * 1. 被动接收主机的 UDP 广播；
 * 2. 主动发 UDP 搜索请求，主机单播回复；
 * 3. 兜底：对本机所在 /24 网段逐个探测主机的 TCP 探测端口（路由器屏蔽广播时也能找到）。
 */
class RoomScanner(private val onRoomFound: (DiscoveredRoom) -> Unit) {

    private val active = AtomicBoolean(false)
    private var udpSocket: DatagramSocket? = null
    private var sweepPool: ExecutorService? = null

    fun start() {
        if (active.getAndSet(true)) return
        try {
            val ds = DatagramSocket(null)
            ds.reuseAddress = true
            ds.broadcast = true
            ds.bind(InetSocketAddress(LanProtocol.UDP_DISCOVERY_PORT))
            ds.soTimeout = 1000
            udpSocket = ds
            Thread({ receiveLoop(ds) }, "RoomScanner-UdpRecv").start()
        } catch (_: Exception) {
            udpSocket = null
        }
        sweepPool = Executors.newFixedThreadPool(48)
        Thread({ queryLoop() }, "RoomScanner-Query").start()
    }

    fun stop() {
        active.set(false)
        try {
            udpSocket?.close()
        } catch (_: Exception) {
        }
        udpSocket = null
        sweepPool?.shutdownNow()
        sweepPool = null
    }

    private fun receiveLoop(ds: DatagramSocket) {
        val buf = ByteArray(1024)
        while (active.get() && !ds.isClosed) {
            try {
                val packet = DatagramPacket(buf, buf.size)
                ds.receive(packet)
                val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                parseRoom(msg, packet.address?.hostAddress)?.let(onRoomFound)
            } catch (_: Exception) {
            }
        }
    }

    private fun queryLoop() {
        var round = 0
        while (active.get()) {
            sendUdpQuery()
            // 第一轮立即扫网段，之后每 4 轮（约 8 秒）扫一次
            if (round % 4 == 0) sweepSubnets()
            round++
            try {
                Thread.sleep(2000)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun sendUdpQuery() {
        val payload = LanProtocol.discover().toByteArray(Charsets.UTF_8)
        val targets = LinkedHashSet<InetAddress>(NetworkUtils.getBroadcastAddresses())
        try {
            targets.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {
        }
        val ds = udpSocket
        for (addr in targets) {
            try {
                val packet = DatagramPacket(payload, payload.size, addr, LanProtocol.UDP_QUERY_PORT)
                if (ds != null && !ds.isClosed) {
                    ds.send(packet)
                } else {
                    DatagramSocket().use { tmp ->
                        tmp.broadcast = true
                        tmp.send(packet)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun sweepSubnets() {
        val pool = sweepPool ?: return
        val selfIps = HashSet<String>()
        val prefixes = LinkedHashSet<String>()
        for (addr in NetworkUtils.getLocalIpv4Addresses()) {
            val ip = addr.hostAddress ?: continue
            selfIps.add(ip)
            prefixes.add(ip.substringBeforeLast('.'))
        }
        val tasks = ArrayList<java.util.concurrent.Future<*>>()
        for (prefix in prefixes) {
            for (i in 1..254) {
                val ip = "$prefix.$i"
                if (ip in selfIps) continue
                if (!active.get()) return
                try {
                    tasks.add(pool.submit { probe(ip) })
                } catch (_: Exception) {
                    return
                }
            }
        }
        for (t in tasks) {
            try {
                t.get(5, TimeUnit.SECONDS)
            } catch (_: Exception) {
            }
        }
    }

    private fun probe(ip: String) {
        if (!active.get()) return
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, LanProtocol.TCP_PROBE_PORT), 350)
                s.soTimeout = 800
                val line = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8)).readLine()
                if (line != null) parseRoom(line, ip)?.let(onRoomFound)
            }
        } catch (_: Exception) {
        }
    }

    private fun parseRoom(msg: String, sourceIp: String?): DiscoveredRoom? {
        return try {
            val obj = JSONObject(msg)
            if (obj.optString("type") != LanProtocol.TYPE_ROOM_ANNOUNCE) return null
            if (obj.optBoolean("full", false)) return null
            // 优先用数据包实际来源地址，避免主机多网卡时上报的 IP 不可达
            val ip = sourceIp?.takeIf { it.isNotBlank() } ?: obj.optString("hostIp")
            if (ip.isBlank()) return null
            DiscoveredRoom(
                roomName = obj.optString("roomName", "象棋房间"),
                hostIp = ip,
                port = obj.optInt("port", LanProtocol.TCP_PORT)
            )
        } catch (_: Exception) {
            null
        }
    }
}
