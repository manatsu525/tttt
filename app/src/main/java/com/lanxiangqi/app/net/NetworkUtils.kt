package com.lanxiangqi.app.net

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

object NetworkUtils {

    fun getLocalIpAddress(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallback: String? = null
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.")) {
                            return ip
                        }
                        if (fallback == null) fallback = ip
                    }
                }
            }
            fallback
        } catch (_: Exception) {
            null
        }
    }

    fun getBroadcastAddresses(): List<InetAddress> {
        val result = ArrayList<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            if (interfaces != null) {
                for (intf in interfaces) {
                    if (!intf.isUp || intf.isLoopback) continue
                    for (interfaceAddress in intf.interfaceAddresses) {
                        val broadcast = interfaceAddress.broadcast
                        if (broadcast != null) {
                            result.add(broadcast)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (result.isEmpty()) {
            try {
                result.add(InetAddress.getByName("255.255.255.255"))
            } catch (_: Exception) {
            }
        }
        return result
    }

    /** 本机所有私网 IPv4 地址（用于扫描同网段 /24） */
    fun getLocalIpv4Addresses(): List<Inet4Address> {
        val result = ArrayList<Inet4Address>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return result
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && addr.isSiteLocalAddress) {
                        result.add(addr)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }
}
