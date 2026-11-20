package com.lanxiangqi.app.net

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class LanServer(
    private val roomName: String,
    private val listener: Listener
) {
    interface Listener {
        fun onServerStarted(ip: String?, port: Int)
        fun onClientConnected()
        fun onMessageReceived(json: String)
        fun onClientDisconnected(reason: String)
        fun onError(message: String)
    }

    private val running = AtomicBoolean(false)
    private val advertising = AtomicBoolean(false)
    private val sendExecutor = Executors.newSingleThreadExecutor()

    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var writer: BufferedWriter? = null
    private var udpSocket: DatagramSocket? = null

    fun start() {
        if (running.getAndSet(true)) return
        Thread({
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(LanProtocol.TCP_PORT))
                serverSocket = ss

                val ip = NetworkUtils.getLocalIpAddress()
                listener.onServerStarted(ip, LanProtocol.TCP_PORT)
                startUdpBroadcast(ip)

                while (running.get()) {
                    val socket = ss.accept()
                    if (clientSocket != null && !clientSocket!!.isClosed) {
                        // 房间已满，拒绝多余连接
                        try {
                            socket.close()
                        } catch (_: Exception) {
                        }
                        continue
                    }
                    clientSocket = socket
                    advertising.set(false)
                    writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                    listener.onClientConnected()
                    readLoop(socket)
                }
            } catch (e: Exception) {
                if (running.get()) {
                    listener.onError("主机服务异常: ${e.message}")
                }
            }
        }, "LanServer-Accept").start()
    }

    private fun startUdpBroadcast(initialIp: String?) {
        advertising.set(true)
        Thread({
            try {
                val ds = DatagramSocket()
                ds.broadcast = true
                udpSocket = ds
                while (running.get()) {
                    if (advertising.get()) {
                        val ip = NetworkUtils.getLocalIpAddress() ?: initialIp
                        if (ip != null) {
                            val payload = LanProtocol.roomAnnounce(roomName, ip, LanProtocol.TCP_PORT)
                                .toByteArray(Charsets.UTF_8)
                            for (addr in NetworkUtils.getBroadcastAddresses()) {
                                try {
                                    val packet = DatagramPacket(
                                        payload,
                                        payload.size,
                                        addr,
                                        LanProtocol.UDP_DISCOVERY_PORT
                                    )
                                    ds.send(packet)
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }
                    Thread.sleep(1500)
                }
            } catch (_: Exception) {
            }
        }, "LanServer-UdpBroadcast").start()
    }

    private fun readLoop(socket: Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            while (running.get() && !socket.isClosed) {
                val line = reader.readLine() ?: break
                if (line.isNotBlank()) {
                    listener.onMessageReceived(line)
                }
            }
        } catch (_: Exception) {
        } finally {
            closeClient()
            if (running.get()) {
                advertising.set(true)
                listener.onClientDisconnected("对手已断开连接")
            }
        }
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

    private fun closeClient() {
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        try {
            clientSocket?.close()
        } catch (_: Exception) {
        }
        writer = null
        clientSocket = null
    }

    fun stop() {
        running.set(false)
        advertising.set(false)
        closeClient()
        try {
            udpSocket?.close()
        } catch (_: Exception) {
        }
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        sendExecutor.shutdownNow()
    }
}
