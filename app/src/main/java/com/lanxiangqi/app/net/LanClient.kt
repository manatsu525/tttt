package com.lanxiangqi.app.net

import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredRoom(
    val roomName: String,
    val hostIp: String,
    val port: Int,
    val lastSeenMs: Long = System.currentTimeMillis()
)

class LanClient(private val listener: Listener? = null) {

    interface Listener {
        fun onConnected()
        fun onMessageReceived(json: String)
        fun onDisconnected(reason: String)
        fun onError(message: String)
    }

    private val running = AtomicBoolean(false)
    private val sendExecutor = Executors.newSingleThreadExecutor()
    private var socket: Socket? = null
    private var writer: BufferedWriter? = null

    fun connect(hostIp: String, port: Int = LanProtocol.TCP_PORT) {
        if (running.getAndSet(true)) return
        Thread({
            try {
                val s = Socket()
                s.connect(InetSocketAddress(hostIp, port), 5000)
                socket = s
                writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
                listener?.onConnected()
                send(LanProtocol.hello())

                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                while (running.get() && !s.isClosed) {
                    val line = reader.readLine() ?: break
                    if (line.isNotBlank()) {
                        listener?.onMessageReceived(line)
                    }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    listener?.onError("连接失败: ${e.message ?: "无法连接到主机"}")
                }
            } finally {
                val wasRunning = running.getAndSet(false)
                closeSocket()
                if (wasRunning) {
                    listener?.onDisconnected("与主机断开连接")
                }
            }
        }, "LanClient-Tcp").start()
    }

    fun send(json: String) {
        sendExecutor.execute {
            try {
                val w = writer ?: return@execute
                w.write(json)
                w.newLine()
                w.flush()
            } catch (_: Exception) {
            }
        }
    }

    private fun closeSocket() {
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        writer = null
        socket = null
    }

    fun disconnect() {
        running.set(false)
        closeSocket()
        sendExecutor.shutdownNow()
    }

    companion object {
        fun startRoomDiscovery(
            activeFlag: AtomicBoolean,
            onRoomFound: (DiscoveredRoom) -> Unit
        ): DatagramSocket? {
            return try {
                val ds = DatagramSocket(null)
                ds.reuseAddress = true
                ds.bind(InetSocketAddress(LanProtocol.UDP_DISCOVERY_PORT))
                ds.soTimeout = 1000
                Thread({
                    val buf = ByteArray(1024)
                    while (activeFlag.get() && !ds.isClosed) {
                        try {
                            val packet = DatagramPacket(buf, buf.size)
                            ds.receive(packet)
                            val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                            val obj = JSONObject(msg)
                            if (obj.optString("type") == LanProtocol.TYPE_ROOM_ANNOUNCE) {
                                val roomName = obj.optString("roomName", "象棋房间")
                                val hostIp = obj.optString("hostIp", packet.address?.hostAddress ?: "")
                                val port = obj.optInt("port", LanProtocol.TCP_PORT)
                                if (hostIp.isNotBlank()) {
                                    onRoomFound(DiscoveredRoom(roomName, hostIp, port))
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                    try {
                        ds.close()
                    } catch (_: Exception) {
                    }
                }, "LanClient-UdpDiscover").start()
                ds
            } catch (_: Exception) {
                null
            }
        }
    }
}
